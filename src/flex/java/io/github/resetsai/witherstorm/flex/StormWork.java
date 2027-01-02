package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.ArmDirector;
import io.github.resetsai.witherstorm.flex.motion.StormBite;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Runtime services for one saved stage ID. An order cannot survive a change of binding. */
final class StormWork {
    private final UUID id;
    final StageSupply supply;
    private final CarryNet hands=new CarryNet();
    private final TendrilCut cut;
    private final FlowBroadcast broadcast=new FlowBroadcast();
    private final TentacleWake wake=new TentacleWake();
    private final StormContact[] contacts=new StormContact[21];
    private final StormFrame[] lastDebitedFrame=new StormFrame[21];
    private final ServerPlayer[] controllers=new ServerPlayer[21];
    final StormWindow window=new StormWindow();
    final StormBeam beam;
    final FeedThrottle feedThrottle=new FeedThrottle();
    private final BiFunction<ServerLevel,UUID,ServerPlayer> session;
    private ArmDirector director;
    private RepairDispatch repairDispatch;
    private boolean recover=true,busy,pinching;
    private StormFrame accepted;
    private StormPacket.Pressure clamp;
    private long attempted=Long.MIN_VALUE;
    private long tick=Long.MIN_VALUE;
    private long lastPublishedTick=Long.MIN_VALUE;
    private int publishCount, resetCount;
    private Vec3 anchor;
    private int divisor;

    StormWork(UUID id) {
        this(id,(world,key)->world.getServer().getPlayerList().getPlayer(key));
    }

    // The operator of a running order must be the same connection at every gate.
    StormWork(UUID id,BiFunction<ServerLevel,UUID,ServerPlayer> session) {
        this.id=id;
        this.session=session;
        supply=new StageSupply(id);
        cut=new TendrilCut(id,session,this::canDebit);
        beam=new StormBeam(session);
    }

    private Vector3d model(Vec3 v) {
        return new Vector3d(v.x-anchor.x,v.y-anchor.y,v.z-anchor.z).mul(divisor);
    }
    private double radius() { return 3000./divisor; }

    StageHand hand(boolean visible) {
        return new StageHand(id,supply,hands,visible && accepted!=null,
                (a,b)->!visible || accepted!=null && window.ray(accepted,model(a),model(b)).clear(),
                pos->!visible || accepted!=null && window.box(accepted,model(Vec3.atLowerCornerOf(pos)),
                        model(Vec3.atLowerCornerOf(pos).add(1,1,1))).clear());
    }

    TentacleWake wake() { return wake; }
    FlowBroadcast broadcast() { return broadcast; }
    int publishCount() { return publishCount; }
    int resetCount() { return resetCount; }

    boolean requestFlowResync(ServerPlayer player,UUID stageId,long now) {
        return broadcast.requestResync(player,stageId,now);
    }

    private void publishCoalesced(ServerLevel world) {
        if (anchor==null) return;
        long now=world.getGameTime();
        if (lastPublishedTick==now) return;
        lastPublishedTick=now;
        publishCount++;
        broadcast.publish(world,id,anchor,radius(),supply.time(),supply.units());
    }

    boolean hasFlights() {
        return !supply.units().isEmpty();
    }

    void protectBlock(ServerLevel world,BlockPos pos,long protectUntil) {
        supply.protectBlock(world,pos,protectUntil);
    }

    StageSupply.KnockdownResult knockdownMelee(ServerPlayer player,RingKnockdownPacket packet,int protectTicks) {
        if (busy() || accepted==null || anchor==null || player.serverLevel().noSave) return null;
        return RingKnockdown.tryMeleeKnockdown(supply,player,packet,protectTicks,
                (a,b)->window.ray(accepted,model(a),model(b)).clear(),wake);
    }

    StageSupply.KnockdownResult knockdownMelee(ServerPlayer player,UUID unitId,int protectTicks) {
        if (busy() || accepted==null || anchor==null || player.serverLevel().noSave) return null;
        return RingKnockdown.tryMeleeKnockdown(supply,player,unitId,protectTicks,
                (a,b)->window.ray(accepted,model(a),model(b)).clear(),wake);
    }

    List<StageSupply.KnockdownResult> knockdownExplosion(ServerLevel world,Vec3 blastCenter,double blastRadius,int protectTicks) {
        if (busy() || accepted==null || world.noSave || !hasFlights()) return List.of();
        return RingKnockdown.knockdownExplosion(supply,world,blastCenter,blastRadius,protectTicks,wake);
    }

    int sweepProjectiles(ServerLevel world,int protectTicks) {
        if (busy() || accepted==null || world.noSave || !hasFlights()) return 0;
        return RingKnockdown.sweepProjectiles(supply,world,protectTicks,wake);
    }

    boolean current(long time) { return !busy() && time==tick && accepted!=null && anchor!=null; }

    boolean clearBody(ServerLevel world,BlockPos target,int reach) {
        if (reach<0 || !current(world.getGameTime())) return false;
        Vec3 at=Vec3.atLowerCornerOf(target);
        double hi=1.+reach;
        return window.box(accepted,model(at.add(-reach,-reach,-reach)),model(at.add(hi,hi,hi))).clear();
    }

    // Commands run either before or after this tick's accepted sample. Only the
    // current sample may debit a block. This test never loads the authored world.
    boolean permitted(ServerLevel world,BlockPos pos) {
        long now=world.getGameTime();
        return accepted!=null && (tick==now || tick==now-1) && clearCell(world,pos,-1);
    }

    private boolean clearCell(ServerLevel world,BlockPos pos,int arm) {
        if (StormStage.nearBond(world,id,pos)
                || nearBondedPet(world,id,pos)
                || supply.isProtectedFromSuction(pos)
                || StormSupport.attachmentsIn(world,new AABB(pos))) return false;
        Vec3 at=Vec3.atLowerCornerOf(pos);
        var a=model(at);
        var b=model(at.add(1,1,1));
        return (arm<0?window.box(accepted,a,b):window.contact(accepted,a,b,arm)).clear();
    }

    /** Fail-closed support guard for bonded-player pets and any vehicle carrying them (owner may be offline). */
    static boolean nearBondedPet(ServerLevel world,UUID id,BlockPos block) {
        if (!TendrilTrace.loaded(world,block)) return true;
        UUID owner=StormStage.bondId(world,id);
        if (owner==null) return false;
        var zone=new AABB(block).inflate(1.e-4);
        var search=zone.expandTowards(0,.0625,0);
        return !world.getEntitiesOfClass(Entity.class,search,e->
                e.level()==world && !e.isRemoved()
                && zone.intersects(e.getBoundingBox().expandTowards(0,-.0625,0))
                && e.getRootVehicle().getSelfAndPassengers().anyMatch(p->
                        p.level()==world && !p.isRemoved()
                        && p instanceof OwnableEntity pet
                        && owner.equals(pet.getOwnerUUID()))).isEmpty();
    }

    /** The source must have been real overworld material outside the body.
     * Only the arm providing an actual touch may overlap at debit time. */
    private boolean canDebit(ServerLevel world,int group,BlockPos pos) {
        return accepted!=null && tick==world.getGameTime()
                && !beam.claimedByOther(pos,group,tick)
                && clearCell(world,pos,TendrilCut.group(group)?group:-1);
    }

    void recheckTargets(ServerLevel world) {
        if (director==null || accepted==null) return;
        for (int g=0;g<controllers.length;g++) if (controllers[g]!=null) {
            var target=director.target(g);
            if (target==null) continue;
            var at=anchor.add(target.x()/divisor,target.y()/divisor,target.z()/divisor);
            if (!clearCell(world,BlockPos.containing(at),g)) release(g);
        }
        for (int h=0;h<StormBeam.HEADS;h++)
            if (beam.armed(h) && !permitted(world,beam.target(h))) beam.reset(h);
    }

    boolean busy() { return busy || pinching; }
    void reset() {
        resetCount++;
        window.reset();
        beam.resetAll();
        cut.stop();
        feedThrottle.reset();
        if (repairDispatch!=null) repairDispatch.reset();
        supply.setTargetProjector(null);
        wake.reset();
        Arrays.fill(contacts,null);
        Arrays.fill(lastDebitedFrame,null);
        Arrays.fill(controllers,null);
        broadcast.reset();
        director=null;
        accepted=null;
        clamp=null;
        recover=true;
        tick=Long.MIN_VALUE;
        lastPublishedTick=Long.MIN_VALUE;
    }
    StormPaths paths() { return StormPaths.capture(director); }

    private void receive(ServerLevel world,List<TendrilCut.Receipt> receipts) {
        for (var held:receipts) {
            boolean ok=false;
            try {
                ok=supply.receive(world,held,anchor,radius());
            } catch (StageSupplyFile.PreCommitException ex) {
                LogUtils.getLogger().warn("Storm supply receive rolled back before commit: {}",ex.getMessage());
            } catch (IllegalStateException ex) {
                LogUtils.getLogger().error("Storm supply receive post-commit verification failed; supply paused",ex);
            }
            LogUtils.getLogger().info("STORM_SUPPLY receipt={} group={} pos={} accepted={} {}",
                    held.id(),held.group(),held.source().toShortString(),ok,supply.status());
            if (!ok) {
                recover=true;
                cut.stop();
                beam.reset();
            }
        }
    }

    private boolean present(ServerLevel world,ServerPlayer player) {
        return player!=null && !player.isRemoved() && player.serverLevel()==world && player.isCreative()
                && player.isAlive() && !player.hasDisconnected() && player.hasPermissions(2)
                && player.mayBuild() && session.apply(world,player.getUUID())==player;
    }

    void tick(ServerLevel world,StormPacket state,io.github.resetsai.witherstorm.flex.motion.StormRig rig) {
        require(!busy() && id.equals(state.id()) && state.serverTime()==world.getGameTime(),"整模姿态与世界时钟不同步");
        if (tick==state.serverTime()) return;
        busy=true;
        try {
            if (tick!=Long.MIN_VALUE && tick+1!=state.serverTime()) {
                if (state.serverTime()==tick+2) {
                    // Single forward skipped tick: keep broadcast watchers & wake intact; only stop transient debit sweeps.
                    cut.stop();
                    Arrays.fill(contacts,null);
                    Arrays.fill(lastDebitedFrame,null);
                } else {
                    reset();
                }
            }
            tick=state.serverTime();
            anchor=Vec3.atLowerCornerOf(state.origin());
            divisor=state.divisor();
            var before=accepted;
            if (director==null) director=new ArmDirector(rig);
            if (repairDispatch==null) {
                repairDispatch=new RepairDispatch(rig);
                supply.setRepairKnockdownHandler((flightId,targetPos,nowTick)->repairDispatch.releaseLease(flightId,targetPos,nowTick,true));
            }
            for (int i=0;i<controllers.length;i++)
                if (controllers[i]!=null && !present(world,controllers[i])) release(i);
            clamp=state.pressure();
            accepted=state.mode()==StormPacket.Mode.BIND ? rig.rest()
                    :state.pressure()!=null ? rig.frame(state.sample(rig,tick))
                    :director.update(state.sample(rig,tick));
            window.tick(world,state,accepted);
            recheckTargets(world);
            if (world.noSave) {
                cut.stop();
                beam.reset();
                broadcast.reset();
                Arrays.fill(contacts,null);
                Arrays.fill(lastDebitedFrame,null);
                feedThrottle.reset();
                if (repairDispatch!=null) repairDispatch.reset();
                supply.setTargetProjector(null);
                wake.reset();
                recover=true;
                return;
            }
            if (recover && !supply.isFailed()) {
                try {
                    supply.recover(world,anchor,radius());
                    recover=false;
                } catch (StageSupplyFile.PreCommitException ex) {
                    LogUtils.getLogger().warn("Storm supply recover rolled back before commit: {}",ex.getMessage());
                } catch (IllegalStateException ex) {
                    LogUtils.getLogger().error("Storm supply recover post-commit verification failed; supply paused",ex);
                    recover=false;
                }
            }
            if (!supply.isFailed()) {
                try {
                    supply.load(world);
                } catch (IllegalStateException ex) {
                    LogUtils.getLogger().error("Storm supply load failed; supply paused",ex);
                }
            }
            if (!supply.isFailed()) {
                try {
                    RingCapacity.sync(supply,divisor,radius());
                } catch (StageSupplyFile.PreCommitException ex) {
                    LogUtils.getLogger().warn("Ring capacity sync rolled back before commit: {}",ex.getMessage());
                } catch (IllegalStateException ex) {
                    LogUtils.getLogger().error("Ring capacity sync post-commit verification failed; supply paused",ex);
                }
            }
            if (!supply.isFailed()) {
                try {
                    supply.tick(world,anchor,radius());
                } catch (StageSupplyFile.PreCommitException ex) {
                    LogUtils.getLogger().warn("Stage supply tick rolled back before commit: {}",ex.getMessage());
                } catch (IllegalStateException ex) {
                    LogUtils.getLogger().error("Stage supply tick post-commit verification failed; supply paused",ex);
                }
            }
            boolean allowDebit=!supply.isFailed() && feedThrottle.allowDebit(tick);
            long debitStart=allowDebit ? feedThrottle.begin() : 0L;
            var beamReceipts=beam.update(world,accepted,state,cut,window,allowDebit);
            receive(world,beamReceipts);
            boolean didWork=!beamReceipts.isEmpty() || cut.debitUsed(tick);
            if (allowDebit) {
                if (!supply.isFailed()) {
                    var abortedPeels=beam.pendingAbortedPeels();
                    if (!abortedPeels.isEmpty()) {
                        didWork=true;
                        try {
                            if (supply.releasePeel(abortedPeels)) beam.clearAbortedPeels();
                        } catch (StageSupplyFile.PreCommitException ex) {
                            LogUtils.getLogger().warn("Aborted peel release rolled back before commit: {}",ex.getMessage());
                        } catch (IllegalStateException ex) {
                            LogUtils.getLogger().error("Aborted peel release post-commit verification failed; supply paused",ex);
                        }
                    }
                }
                for (int g=0;g<contacts.length;g++) if (contacts[g]!=null) {
                    if (supply.isFailed()) break;
                    var contact=contacts[g];
                    var from=lastDebitedFrame[g]!=null ? lastDebitedFrame[g] : before;
                    if (from==null) cut.stop(g);
                    if (cut.active(g)) {
                        var armReceipts=cut.tickPaths(world,g,contact.paths(from,accepted));
                        if (cut.active(g)) lastDebitedFrame[g]=accepted;
                        receive(world,armReceipts);
                        didWork|=!armReceipts.isEmpty() || cut.debitUsed(tick);
                    }
                    if (!cut.active(g)) {
                        contacts[g]=null;
                        lastDebitedFrame[g]=null;
                    }
                }
                if (didWork) {
                    long debitNs=feedThrottle.elapsed(debitStart);
                    int cooldown=feedThrottle.record(tick,debitNs);
                    if (cooldown>0) {
                        LogUtils.getLogger().debug("STORM_FEED_THROTTLE tick={} costMs={} avgMs={} cooldown={}",
                                tick,debitNs/1_000_000.,feedThrottle.averageNs()/1_000_000.,cooldown);
                    }
                }
            } else {
                for (int g=0;g<contacts.length;g++) if (contacts[g]!=null) {
                    if (cut.active(g)) cut.deferThrottle(g,tick);
                    else {
                        contacts[g]=null;
                        lastDebitedFrame[g]=null;
                    }
                }
            }
            if (!supply.isFailed()) {
                supply.setTargetProjector(accepted==null ? null : FlowPath.projector(state.origin(),divisor,accepted));
                if (accepted!=null && anchor!=null) {
                    int controlledMask=0;
                    if (state.mode()!=StormPacket.Mode.BIND && state.pressure()==null && director!=null) {
                        for (int g=0;g<21;g++) if (director.controlled(g)) controlledMask|=1<<g;
                    }
                    wake.record(supply.time(),accepted,state.origin(),divisor,anchor,radius(),controlledMask);
                }
            }
            if (hasFlights()) {
                try {
                    RingKnockdown.sweepProjectiles(supply,world,StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS,wake);
                } catch (StageSupplyFile.PreCommitException ex) {
                    LogUtils.getLogger().warn("Ring projectile sweep rolled back before commit: {}",ex.getMessage());
                } catch (IllegalStateException ex) {
                    LogUtils.getLogger().error("Ring projectile sweep post-commit verification failed; supply paused",ex);
                }
            }
            if (!supply.isFailed() && divisor==1 && repairDispatch!=null) {
                var bodyLevel=world.getServer().getLevel(StormGenerator.KEY);
                var wounds=StormScars.bodyWounds();
                var vol=StormScars.activeVolume();
                if (bodyLevel!=null && !bodyLevel.noSave && wounds!=null && vol!=null) {
                    try {
                        var origin=state.origin();
                        var connectivity=new BodyConnectivity(bodyLevel,wounds,vol);
                        repairDispatch.tick(bodyLevel,supply,wounds,vol,anchor,radius(),BlockPos.ZERO,feedThrottle,
                                bodyPos->supply.isProtectedFromSuction(origin.offset(bodyPos)),connectivity.predicate());
                    } catch (IllegalStateException ex) {
                        LogUtils.getLogger().error("Repair dispatch failed; supply paused",ex);
                    }
                }
            }
            publishCoalesced(world);
        } finally { busy=false; }
    }

    StormFrame frame() {
        require(accepted!=null && director!=null,"等待原稿姿态就绪");
        return accepted;
    }

    private void validArm(int g) {
        frame();
        require(TendrilCut.group(g),"触手组号为 2 至 9、16 至 20");
    }

    void ready(ServerLevel world) {
        frame();
        require(!world.noSave,"世界停止保存期间暂停拆取");
        supply.recover(world,anchor,radius());
        require(cut.pending(world)==null,"上笔材料未交付，请检查原区块或稍后重试");
    }

    /** A closed box would intersect the two authored surfaces by design.
     * Only the open interior of the complete post must be empty. */
    boolean outsideMouth(ServerLevel world,BlockPos base,int height) {
        if (busy || clamp==null || tick!=world.getGameTime() || divisor!=1 || height<1 || height>32) return false;
        var region=new net.minecraft.world.phys.AABB(base).expandTowards(0,height-1,0);
        if (StormSupport.attachmentsIn(world,region)) return false;
        for (int i=0;i<height;i++) {
            var cell=base.above(i);
            if (StormStage.nearBond(world,id,cell) || nearBondedPet(world,id,cell) || supply.isProtectedFromSuction(cell)) return false;
        }
        var at=Vec3.atLowerCornerOf(base);
        double e=1.e-6;
        return window.box(accepted,model(at.add(e,e,e)),model(at.add(1-e,height-e,1-e))).clear();
    }

    /** Use the same durable journal and circulation receipts, but a
     * single-use contact guard. Never weaken a ray or arm's own veto. */
    boolean pinch(ServerPlayer owner,int head,BlockPos base,int height,StormBite.Stop stop,
                  java.util.function.BooleanSupplier opposed) {
        var world=owner.serverLevel();
        int group=10+head*2;
        if (busy() || attempted==tick || beam.claimedByOther(base,group,tick) || !present(world,owner) || !opposed.getAsBoolean() || !outsideMouth(world,base,height)
                || clamp.head()!=head || clamp.before()!=clamp.after() || clamp.after()!=stop.gape()
                || stop.kind()!=StormBite.Kind.PINCH || stop.touch()==null) return false;
        var p=stop.touch();
        var from=p.from();
        var a=anchor.add(from.x(),from.y(),from.z());
        var b=new Vec3(p.px()+anchor.x,base.getY(),p.pz()+anchor.z);
        if (!(b.x>base.getX() && b.x<base.getX()+1 && b.z>base.getZ() && b.z<base.getZ()+1
                && a.y<b.y && a.distanceTo(b)<.002001)) return false;
        var path=new TendrilCut.Sweep(a,b);
        var once=new TendrilCut(id,session,(level,g,pos)->level==world && g==group && pos.equals(base)
                && outsideMouth(level,base,height));
        once.pinch(owner,head,base,opposed);
        attempted=tick;
        pinching=true;
        try {
            var paid=once.tick(world,group,List.of(path));
            if (paid.isEmpty()) recover=true;
            receive(world,paid);
            return !paid.isEmpty();
        } catch (RuntimeException failure) {
            recover=true;
            throw failure;
        } finally {
            pinching=false;
        }
    }

    String aim(ServerPlayer owner,int g,Vec3 target) {
        validArm(g);
        require(present(owner.serverLevel(),owner),"操作者不可用");
        var position=model(target);
        require(FlowPath.valid(target) && position.lengthSquared()<=8192.*8192.,"目标不在整模坐标范围内");
        require(permitted(owner.serverLevel(),BlockPos.containing(target)),
                "触手目标与本体或配对玩家重合，或无法确认安全");
        // Retargeting must not carry a previous player's dig authorization along.
        stop(g);
        director.set(g,position);
        controllers[g]=owner;
        return "已提交 "+g+" 号臂目标，未授权拆取";
    }

    String release(int g) {
        if (g<0) {
            Arrays.fill(controllers,null);
            Arrays.fill(contacts,null);
            Arrays.fill(lastDebitedFrame,null);
            if (director!=null) director.clear();
            beam.reset();
            cut.stop();
            return "已下令全部收回并停止拆取";
        }
        validArm(g);
        controllers[g]=null;
        director.clear(g);
        stop(g);
        return "正在收回 "+g+" 号臂，已停止该臂拆取";
    }

    String dig(ServerPlayer owner,int g,BlockPos a,BlockPos b) {
        validArm(g);
        require(director.target(g)!=null && controllers[g]==owner,"请先由同一玩家指定这条触手的目标");
        require(!a.equals(b) || permitted(owner.serverLevel(),a),
                "拆取点与本体或配对玩家重合，或无法确认安全");
        var contact=new StormContact(accepted,anchor,divisor,g,a,b);
        String result=cut.start(owner,g,a,b);
        contacts[g]=contact;
        lastDebitedFrame[g]=null;
        return result+" · 仅限真实扫过的天然格";
    }

    String stop(int g) {
        validArm(g);
        contacts[g]=null;
        lastDebitedFrame[g]=null;
        return cut.stop(g);
    }

    String arm(int g) {
        validArm(g);
        var tip=StormContact.tip(accepted,anchor,divisor,g);
        var state=director.result(g);
        var reason=director.reason(g);
        return String.format(Locale.ROOT,"%d 号臂 · 实材尖端 %.3f %.3f %.3f · %s%s%s%s",g,tip.x,tip.y,tip.z,
                state==null?"自由":state.phase().name(),state==null?"":String.format(Locale.ROOT,
                        " · 偏差 %.4f 格",state.error()/divisor),cut.active(g)?" · 可拆取":"",
                reason.isEmpty()?"":" · "+reason);
    }

    String status() {
        return cut.status()+" · "+(beam.armed()?"单格光束待执行":"未授权光束拆格")+" · "+supply.status();
    }
}
