package io.github.resetsai.witherstorm.flex;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import io.github.resetsai.witherstorm.flex.motion.StormAim;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.IOUtilities;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Beat;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.network.PacketDistributor;

/** A single creative-mode block volume. Cue playback alone never grants terrain privileges. */
final class StormStage extends SavedData {
    static final String FILE="witherstorm_stage";
    static final Factory<StormStage> FACTORY=new Factory<>(StormStage::new,StormStage::read);
    private UUID id=UUID.randomUUID();
    private StormPolicy policy=new StormPolicy(id,null);
    private BlockPos origin=BlockPos.ZERO;
    private int divisor=1;
    private long epoch,switchTick;
    private StormPacket.Mode mode=StormPacket.Mode.STOP;
    private Cue prior=StormScore.idle(),cue=StormScore.idle();
    private final Set<ServerPlayer> watching=new HashSet<>();
    private boolean refresh,streamed;
    StormWork work;
    BlockPos focus;
    private StormVolley volley;
    private StormPatrol patrol;
    private final StormDraft[] drafts=new StormDraft[StormBeam.HEADS];
    private final StormEscape escape=new StormEscape();
    private StormClamp clamp;
    private boolean firing;
    private long bondRevision;

    StormWork work() {
        if (work==null) work=new StormWork(id);
        return work;
    }

    // Read the live grant at effect time. The operator who originally
    // started an attack is never an authority for this check.
    private static StormStage live(ServerLevel world,UUID id) {
        if (world!=world.getServer().overworld()) return null;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage!=null && stage.mode==StormPacket.Mode.LIVE && stage.id.equals(id)?stage:null;
    }

    static UUID liveId(ServerLevel world) {
        if (world!=world.getServer().overworld()) return null;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage!=null && stage.mode!=StormPacket.Mode.STOP ? stage.id : null;
    }

    static boolean clamping(ServerLevel world,UUID id,StormClamp trial) {
        var stage=live(world,id);
        return stage!=null && stage.clamp==trial;
    }

    static boolean active(ServerLevel world,UUID id,long epoch) {
        var stage=live(world,id);
        return stage!=null && stage.epoch==epoch;
    }

    static StormWork currentWork(ServerLevel world,UUID id,long epoch) {
        var stage=live(world,id);
        return stage!=null && stage.epoch==epoch && stage.work!=null && stage.work.current(world.getGameTime())
                ?stage.work:null;
    }

    static UUID bondId(ServerLevel world,UUID id) {
        var stage=live(world,id);
        return stage==null?null:stage.policy.manager();
    }

    static long bondVersion(ServerLevel world,UUID id) {
        var stage=live(world,id);
        return stage==null?-1:stage.bondRevision;
    }

    static ServerPlayer bonded(ServerLevel world,UUID id) {
        var user=bondId(world,id);
        if (user==null) return null;
        var player=world.getPlayerByUUID(user);
        return player instanceof ServerPlayer p && !p.isRemoved() && p.level()==world?p:null;
    }

    /** Effect guard only. Pets are excluded from targeting separately.
     * Moving a mount or ejecting any rider can also move the bonded player. */
    static boolean protectedByBond(ServerLevel world,UUID id,Entity entity) {
        var stage=live(world,id);
        return stage!=null && stage.carriesManager(world,entity);
    }

    private boolean carriesManager(ServerLevel world,Entity entity) {
        var user=policy.manager();
        if (user==null || entity==null || entity.level()!=world) return false;
        Entity root=entity.getRootVehicle();
        if (user.equals(root.getUUID())) return true;
        return root.isVehicle() && root.getSelfAndPassengers()
                .anyMatch(e->e.level()==world && user.equals(e.getUUID()));
    }

    /** Covers the mount, any rider and the actual block supporting their feet.
     * Always re-read ownership after protection callbacks and before the debit. */
    static boolean nearBond(ServerLevel world,UUID id,BlockPos block) {
        var user=bonded(world,id);
        if (user==null) return false;
        var zone=new net.minecraft.world.phys.AABB(block).inflate(1.e-4);
        return user.getRootVehicle().getSelfAndPassengers().anyMatch(e->
                e.level()==world && zone.intersects(e.getBoundingBox().expandTowards(0,-.0625,0)));
    }

    static boolean permittedTarget(ServerLevel world,UUID id,BlockPos pos) {
        var stage=live(world,id);
        return stage!=null && stage.work!=null && stage.work.permitted(world,pos);
    }

    static boolean canTarget(ServerLevel world,LivingEntity target) {
        if (target==null || target.level()!=world || world!=world.getServer().overworld()) return false;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage!=null && stage.mode==StormPacket.Mode.LIVE && stage.policy.allows(stage.id,target)
                && !stage.carriesManager(world,target);
    }

    static double huntRange(ServerLevel world) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage!=null && stage.mode==StormPacket.Mode.LIVE?stage.policy.range():0;
    }

    static StormEscape memory(ServerLevel world,UUID id) {
        var stage=live(world,id);
        return stage==null?null:stage.escape;
    }

    static boolean recentlyPulled(ServerLevel world,LivingEntity actor) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage!=null && stage.mode==StormPacket.Mode.LIVE && stage.escape.passive(actor,world.getGameTime());
    }

    static String configure(CommandSourceStack src,boolean adminOnly,java.util.function.Consumer<StormPolicy> edit) {
        var world=src.getServer().overworld();
        require(src.getLevel()==world,"请在主世界管理风暴");
        return select(world,null).apply(src,adminOnly,edit);
    }

    private String apply(CommandSourceStack src,boolean adminOnly,java.util.function.Consumer<StormPolicy> edit) {
        var actor=src.getPlayer();
        require(mode!=StormPacket.Mode.STOP,"请先放置整模");
        require(StormConfig.admin(src) || !adminOnly && actor!=null && policy.manages(id,actor.getUUID()),
                "只有管理员或这座风暴的受托人可以修改配置");
        if (edit!=null) {
            var before=policy.manager();
            edit.accept(policy);
            escape.clear();
            if (!java.util.Objects.equals(before,policy.manager())) bondRevision++;
            setDirty();
            // Revoke synchronously. A transfer and revocation in one tick must not
            // restore a cached shot at the newly protected subject's old position.
            var world=src.getServer().overworld();
            // Delegated configuration is not permission to change a live shot's
            // recipient. Even a same-tick grant and reversal consumes this permit.
            if (patrol!=null) patrol.signals.forget();
            if (patrol!=null && patrol.active()) endPatrol(world,"配置已修改，实测授权失效",true);
            if (work!=null) work.recheckTargets(world);
            revokeUnsafe(world,world.getGameTime());
        }
        return policy.status();
    }

    private static final java.util.Map<ServerPlayer,Long> RING_KD_SEQ=StormSupport.actorMap();
    private static final java.util.Map<ServerPlayer,Long> RING_KD_TICK=StormSupport.actorMap();

    static StageHand hand(ServerLevel world) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        return stage==null?null:stage.work().hand(stage.mode!=StormPacket.Mode.STOP);
    }

    static void protectBlock(ServerLevel world,BlockPos pos,long protectUntil) {
        if (world!=world.getServer().overworld() || pos==null) return;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage!=null && stage.work!=null) stage.work.protectBlock(world,pos,protectUntil);
    }

    static void knockdownMelee(ServerPlayer player,RingKnockdownPacket packet) {
        var world=player.serverLevel();
        if (world!=world.getServer().overworld() || world.noSave) return;
        long seq=packet.sequence();
        if (seq<=0L || seq==Long.MAX_VALUE) return;
        long tick=world.getGameTime();
        if (seq<=RING_KD_SEQ.getOrDefault(player,0L)
                || tick-RING_KD_TICK.getOrDefault(player,-100L)<3) return;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode!=StormPacket.Mode.LIVE || !stage.id.equals(packet.stageId())
                || stage.work==null || !stage.work.hasFlights()) return;
        try {
            var res=stage.work.knockdownMelee(player,packet,StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
            if (res!=null) {
                RING_KD_SEQ.put(player,seq);
                RING_KD_TICK.put(player,tick);
            }
        } catch (IllegalStateException ex) {
            LogUtils.getLogger().warn("Ring melee knockdown failed: {}",ex.getMessage());
        }
    }

    static void requestFlowResync(ServerPlayer player,FlowPacket.Resync packet) {
        var world=player.serverLevel();
        if (world!=world.getServer().overworld() || !present(world,player)) return;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode==StormPacket.Mode.STOP
                || !stage.id.equals(packet.structure()) || stage.work==null
                || !stage.watching.contains(player)) return;
        stage.work.requestFlowResync(player,stage.id,world.getGameTime());
    }

    static void requestScarResync(ServerPlayer player,StormScarPacket.Resync packet) {
        var world=player.serverLevel();
        if (world!=world.getServer().overworld() || !present(world,player)) return;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode==StormPacket.Mode.STOP
                || !stage.id.equals(packet.id()) || !stage.watching.contains(player)) return;
        StormScars.requestResync(player,stage.id,world.getGameTime());
    }

    static void knockdownExplosion(ServerLevel world,Vec3 blastCenter,double blastRadius) {
        if (world!=world.getServer().overworld() || world.noSave) return;
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode!=StormPacket.Mode.LIVE || stage.work==null || !stage.work.hasFlights()) return;
        try {
            stage.work.knockdownExplosion(world,blastCenter,blastRadius,StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
        } catch (RuntimeException ex) {
            LogUtils.getLogger().error("Ring explosion knockdown failed",ex);
        }
    }

    private void reset(ServerLevel world) {
        escape.clear();
        if (clamp!=null) clamp.close();
        clamp=null;
        // STOP forbids a live focus. On a full reset there is no transition
        // to animate, so release the draft before closing the patrol.
        focus=null;
        stopDraft();
        endPatrol(world,"已停机或切换场景",false);
        if (volley!=null) {
            volley.cancel(world,watching,"已退出当前动作");
            volley=null;
        }
        StormShotLink.clear(world,watching);
        if (work!=null) work.reset();
    }

    // SavedData writes asynchronously. A new stage must be recoverable before taking a block.
    private void durable(ServerLevel world) {
        require(!world.noSave,"世界停止保存期间暂停拆取");
        var storage=world.getDataStorage();
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
        try {
            var data=storage.readTagFromDisk(FILE,null,
                    SharedConstants.getCurrentVersion().getDataVersion().getVersion()).getCompound("data");
            require(data.hasUUID("Id") && data.getUUID("Id").equals(id)
                    && data.equals(save(new CompoundTag(),world.registryAccess())),"整模标识或绑定未持久化，暂停拆取");
        } catch (IOException e) {
            throw new IllegalStateException("无法核验整模标识，暂停拆取",e);
        }
    }

    static StormStage read(CompoundTag tag,HolderLookup.Provider access) {
        var stage=new StormStage();
        if (tag.getInt("Format")!=1) throw new IllegalArgumentException("Invalid volume stage");
        stage.id=tag.getUUID("Id");
        stage.origin=BlockPos.of(tag.getLong("Origin"));
        stage.divisor=tag.getInt("Divisor");
        if (stage.divisor<1 || stage.divisor>128) throw new IllegalArgumentException("Invalid display scale");
        stage.mode=StormPacket.Mode.valueOf(tag.getString("Mode"));
        stage.policy=stage.mode==StormPacket.Mode.STOP?new StormPolicy(stage.id,null):StormPolicy.load(stage.id,tag);
        stage.epoch=Math.max(0,tag.getLong("Epoch"));
        // A live command, an operator and a permission to dig are not restored on startup.
        return stage;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access) {
        tag.putInt("Format",1);
        tag.putUUID("Id",id);
        tag.putLong("Origin",origin.asLong());
        tag.putInt("Divisor",divisor);
        // A bite ticket, including the actor's permissions, never survives a reload.
        tag.putString("Mode",(clamp==null?mode:StormPacket.Mode.BIND).name());
        tag.putLong("Epoch",epoch);
        tag.put("Targeting",policy.save());
        return tag;
    }

    private List<Cue> extraCues() {
        if (clamp!=null || mode!=StormPacket.Mode.LIVE) return List.of();
        List<Cue> extras=null;
        for (int h=0;h<StormBeam.HEADS;h++) {
            if (drafts[h]!=null && h!=cue.lead()) {
                if (extras==null) extras=new ArrayList<>(StormBeam.HEADS-1);
                extras.add(drafts[h].cue());
            }
        }
        return extras==null?List.of():extras;
    }

    StormPacket packet(long tick) {
        if (clamp!=null || mode==StormPacket.Mode.BIND || mode==StormPacket.Mode.STOP)
            return new StormPacket(id,tick,origin,divisor,mode,epoch,prior,cue,focus,StormPaths.EMPTY,null,
                    clamp==null?null:clamp.sample());
        return new StormPacket(id,tick,origin,divisor,mode,epoch,prior,cue,focus,StormPaths.EMPTY,null,null,
                List.of(),extraCues(),switchTick);
    }
    StormPacket display(ServerLevel world,long tick) {
        if (clamp!=null || mode==StormPacket.Mode.BIND || mode==StormPacket.Mode.STOP) return packet(tick);
        var base=packet(tick);
        var w=work();
        var beams=new ArrayList<StormPacket.Light>(StormBeam.HEADS);
        for (int h=0;h<StormBeam.HEADS;h++) {
            var l=w.beam.light(h);
            if (l==null && drafts[h]!=null && w.current(tick))
                l=drafts[h].light(world,w.frame(),base,w.window);
            if (l!=null) beams.add(l);
        }
        return new StormPacket(id,tick,origin,divisor,mode,epoch,prior,cue,focus,w.paths(),null,null,
                beams,base.extraCues(),switchTick);
    }
    StormDraft activeDraft(int head) { return head>=0 && head<StormBeam.HEADS?drafts[head]:null; }
    StormPatrol activePatrol() { return patrol; }
    private void changed() {
        refresh=true;
        setDirty();
    }

    private void endPatrol(ServerLevel world,String reason,boolean notify) {
        if (patrol==null) return;
        long time=world.getGameTime();
        boolean pulling=patrol.pulling();
        patrol.end(time,reason,notify);
        patrol=null;
        if (pulling && hasDraft()) withdraw(time);
        if (volley!=null) {
            volley.cancel(world,watching,reason);
            if (volley.cue.equals(cue)) withdraw(time);
            volley=null;
        }
    }

    private void scan(StormPacket display) {
        if (volley!=null || patrol==null) return;
        if (patrol.multi()) { scanMulti(display); return; }
        if (hasDraft()) return;
        var next=patrol.scan(display,work().frame());
        if (next!=null) {
            prior(display.serverTime());
            switch (next) {
                case StormVolley shot -> { volley=shot; cue=shot.cue; }
                case StormDraft pull -> { drafts[pull.cue().lead()]=pull; cue=pull.cue(); focus=pull.focus(); }
            }
            refresh=true;
        }
    }

    private void scanMulti(StormPacket display) {
        var op=patrol.operator();
        var world=op.serverLevel();
        long time=display.serverTime();
        var w=work();
        var frame=w.frame();
        var rig=frame.rig();
        var base=packet(time);
        double range=huntRange(world);
        for (int h=0;h<StormBeam.HEADS;h++) {
            if (hasDraft(h) || w.beam.armed(h) || !patrol.ready(h,time)) continue;
            var headCenter=patrol.center(h);
            if (!StormEyeLedger.canSee(world,h) || range<=0 || range>StormDraft.RADIUS
                    || op.distanceToSqr(Vec3.atCenterOf(headCenter))>StormRay.MAX*StormRay.MAX
                    || !TendrilTrace.loaded(world,headCenter) || !world.mayInteract(op,headCenter)) {
                patrol.scanned(h,time);
                continue;
            }
            int mask=StormPatrol.reachable(rig,StormPacket.target(headCenter,origin,1),range,StormPatrol.Mode.PULL);
            if ((mask&(1<<h))==0) { patrol.scanned(h,time); continue; }
            var occupied=new java.util.HashSet<UUID>();
            for (int k=0;k<StormBeam.HEADS;k++) {
                if (k!=h && drafts[k]!=null && drafts[k].lockedSubject()!=null) occupied.add(drafts[k].lockedSubject());
            }
            var hunt=StormHunt.scan(op,base,frame,h,headCenter,patrol.signals,StormHunt.Use.PULL,occupied,true);
            patrol.scanned(h,time);
            if (hunt==null || hunt.cue().discharge()) continue;
            if (!hasDraft()) {
                var pull=StormDraft.observe(op,base,hunt,true);
                if (pull!=null) {
                    prior(time);
                    drafts[h]=pull;
                    cue=pull.cue();
                    focus=pull.focus();
                    patrol.locked(h,time);
                    refresh=true;
                    base=packet(time);
                }
            } else {
                var shared=rig.frame(base.sample(rig,time+94));
                var sol=StormAim.solve(shared,h,StormPacket.target(hunt.aim(),origin,1));
                if (!sol.reachable()) continue;
                var secCue=new Cue(Beat.PULL,time,h,sol.yaw(),sol.pitch(),-1,id.getLeastSignificantBits()+time);
                var candExtras=new ArrayList<Cue>(base.extraCues().size()+1);
                candExtras.addAll(base.extraCues());
                candExtras.add(secCue);
                var candPacket=new StormPacket(id,time,origin,divisor,mode,epoch,prior,cue,focus,
                        StormPaths.EMPTY,null,null,List.of(),candExtras,switchTick);
                if (!StormDraft.reachableInSharedPose(candPacket,rig,h,hunt.aim(),secCue,time)) continue;
                var pull=StormDraft.observeSecondary(op,candPacket,hunt,secCue,true);
                if (pull!=null) {
                    drafts[h]=pull;
                    patrol.locked(h,time);
                    refresh=true;
                    base=packet(time);
                }
            }
        }
    }

    private void withdraw(long time) { withdraw(time,true); }

    private void withdraw(long time,boolean cancelled) {
        if (patrol!=null && !patrol.multi() && cancelled) patrol.cancelled(time);
        int head=cue.lead();
        prior(time);
        cue=StormScore.withdraw(time,head);
        refresh=true;
        LogUtils.getLogger().info("STORM_WITHDRAW t={} h={} old={} age={}",time,head,prior.beat(),time-prior.start());
    }

    private void revokeUnsafe(ServerLevel world,long time) {
        if (mode!=StormPacket.Mode.LIVE || work==null) return;
        var base=packet(time);
        boolean hadDraft=hasDraft();
        boolean allCompleted=true;
        boolean lostPrimary=false;
        for (int h=0;h<StormBeam.HEADS;h++) {
            var d=drafts[h];
            if (d==null || d.valid(world,base)) continue;
            boolean done=d.complete(time);
            if (!done) allCompleted=false;
            if (d.cue().equals(cue) && d.focus().equals(focus)) lostPrimary=true;
            stopDraft(h);
            if (patrol!=null && patrol.multi()) patrol.released(h,time,done);
        }
        if (hadDraft && !hasDraft()) {
            withdraw(time,!allCompleted);
        } else if (lostPrimary) {
            promoteDraft(time);
        } else if (!hasDraft() && focus!=null && !work.permitted(world,focus)) {
            withdraw(time,true);
        }
        String revoked=volley==null?null:volley.revocation(world);
        if (revoked!=null) {
            volley.cancel(world,watching,revoked);
            if (volley.cue.equals(cue)) withdraw(time);
            volley=null;
            if (patrol!=null && patrol.marked()) endPatrol(world,"当前目标已失效",true);
        }
    }

    static void update(ServerLevel world) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode==StormPacket.Mode.STOP) return;
        try {
            var asset=StormAssets.load();
            if (!asset.isDone()) return;
            var rig=asset.join();
            long time=world.getGameTime();
            if (stage.clamp!=null && !stage.clamp.advance(time)) {
                StormSupport.reset(world);
                stage.reset(world);
                stage.mode=StormPacket.Mode.BIND;
                stage.epoch=time;
                stage.cue=stage.prior=StormScore.idle();
                stage.switchTick=0;
                stage.changed();
            }
            if (stage.patrol!=null && !stage.patrol.valid(world,stage.packet(time)))
                stage.endPatrol(world,"授权、时限、观察点或场景已改变",true);
            if (stage.patrol!=null) stage.patrol.signals.update(time);
            stage.escape.tick(time,e->e.level()==world && world.getEntity(e.getUUID())==e
                    && canTarget(world,e) && TendrilTrace.loaded(world,e.blockPosition()));
            stage.revokeUnsafe(world,time);
            stage.work().tick(world,stage.packet(time),rig);
            var display=stage.display(world,time);
            boolean dropped=false;
            boolean droppedPrimary=false;
            for (int h=0;h<StormBeam.HEADS;h++) {
                var d=stage.drafts[h];
                if (d!=null && !d.visible(world,display,stage.work)) {
                    if (d.cue().equals(stage.cue) && d.focus().equals(stage.focus)) droppedPrimary=true;
                    stage.stopDraft(h);
                    if (stage.patrol!=null && stage.patrol.multi()) stage.patrol.released(h,time,false);
                    dropped=true;
                }
            }
            if (dropped) {
                if (!stage.hasDraft()) stage.withdraw(time);
                else if (droppedPrimary) stage.promoteDraft(time);
                display=stage.display(world,time);
            }
            StormSupport.accept(world,display,stage.work().frame());
            if (stage.clamp!=null) {
                var active=stage.clamp;
                active.finishFrame(stage.work);
                if (stage.clamp!=active) return;
            }
            if (stage.hasDraft()) StormDraft.tickAll(stage.drafts,world,display,stage.work,stage.escape);
            stage.publish(world,display);
            if (stage.volley!=null) {
                stage.firing=true;
                try {
                    if (!stage.volley.tick(world,display,stage.work().frame(),stage.watching)) {
                        if (stage.volley.cancelled() && stage.cue.equals(stage.volley.cue)) stage.withdraw(time);
                        stage.volley=null;
                        if (stage.patrol!=null && stage.patrol.marked())
                            stage.endPatrol(world,"本次单体试射授权已用尽",true);
                    } else if (stage.cue!=stage.volley.cue) {
                        // Same start and shoulder, sampled before either end moves.
                        stage.prior=stage.cue;
                        stage.cue=stage.volley.cue;
                        stage.refresh=true;
                    }
                } finally { stage.firing=false; }
            } else stage.scan(display);
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("Stopping volume presentation",error);
            stage.stop(world);
        }
    }

    private void stop(ServerLevel world) {
        StormSupport.reset(world);
        mode=StormPacket.Mode.STOP;
        policy=new StormPolicy(id,null);
        reset(world);
        cue=prior=StormScore.idle();
        switchTick=0;
        changed();
        publish(world,packet(world.getGameTime()));
    }

    // Keep the existing outer cutoff. Crossing it again by one block must
    // not trigger another asynchronous volume bake and full GPU upload.
    static boolean near(StormPacket.Mode mode,int divisor,double distanceSquared,boolean retaining) {
        double leave=Math.min(8192,6600.0/divisor+320);
        double range=retaining?leave:leave-Math.clamp(600./divisor,16.,192.);
        return mode!=StormPacket.Mode.STOP && distanceSquared<=range*range;
    }

    private static boolean present(ServerLevel world,ServerPlayer player) {
        return player.serverLevel()==world && !player.isRemoved() && !player.hasDisconnected();
    }
    static void sendWindow(ServerLevel world,StormWindowPacket packet) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || !stage.id.equals(packet.id())) return;
        for (var player:stage.watching)
            if (present(world,player) && near(stage.mode,stage.divisor,player.distanceToSqr(
                    stage.origin.getX(),stage.origin.getY(),stage.origin.getZ()),true))
                PacketDistributor.sendToPlayer(player,packet);
    }

    private void publish(ServerLevel world,StormPacket state) {
        watching.removeIf(p->{
            if (present(world,p)) return false;
            StormScars.unwatch(p);
            return true;
        });
        for (var player:world.players()) {
            if (!present(world,player)) continue;
            double distance=player.distanceToSqr(origin.getX(),origin.getY(),origin.getZ());
            if (near(mode,divisor,distance,watching.contains(player))) {
                boolean initial=watching.add(player);
                if (initial || refresh || state.liveUpdates() || streamed || state.serverTime()%20==0)
                    PacketDistributor.sendToPlayer(player,state);
                StormScars.publish(player,state,initial);
                StormSupport.publish(player,state,initial || refresh);
            } else if (watching.remove(player)) {
                StormScars.unwatch(player);
                PacketDistributor.sendToPlayer(player,new StormPacket(id,state.serverTime(),origin,divisor,
                        StormPacket.Mode.STOP,epoch,prior,cue));
            }
        }
        streamed=state.liveUpdates();
        refresh=false;
    }

    private static ServerPlayer operator(CommandSourceStack src) throws CommandSyntaxException {
        var player=src.getPlayerOrException();
        require(player.isCreative() && player.serverLevel()==player.serverLevel().getServer().overworld()
                && src.hasPermission(2) && player.hasPermissions(2),"请用主世界创造模式管理员操作");
        return player;
    }

    private boolean hasDraft() {
        for (var d:drafts) if (d!=null) return true;
        return false;
    }

    private boolean hasDraft(int head) {
        return head>=0 && head<StormBeam.HEADS && drafts[head]!=null;
    }

    private void stopDraft(int head) {
        if (head<0 || head>=StormBeam.HEADS || drafts[head]==null) return;
        drafts[head].end();
        drafts[head]=null;
    }

    private void stopDraft() {
        for (int h=0;h<StormBeam.HEADS;h++) stopDraft(h);
    }

    private void promoteDraft(long time) {
        for (var d:drafts) {
            if (d!=null) {
                prior=focus==null?packet(time).current(time):packet(time).aimed(work().frame().rig(),time);
                cue=d.cue();
                focus=d.focus();
                switchTick=time;
                refresh=true;
                return;
            }
        }
    }

    private String draftStatus() {
        var sb=new StringBuilder();
        for (var d:drafts) {
            if (d==null) continue;
            if (!sb.isEmpty()) sb.append(" · ");
            sb.append(d.status());
        }
        return sb.toString();
    }

    private void prior(long time) {
        prior=focus==null?packet(time).current(time):packet(time).aimed(work().frame().rig(),time);
        focus=null;
        switchTick=0;
        stopDraft();
        if (work!=null) work.beam.reset();
    }

    private void transition(long time) {
        require(mode!=StormPacket.Mode.LIVE || cue.start()<=0 || time-cue.start()>=StormScore.INTERRUPT_TICKS,
                "当前动作还在过渡，稍后可切换");
    }

    private static StormStage select(ServerLevel world,BlockPos pos) {
        var storage=world.getDataStorage();
        var stage=storage.get(FACTORY,FILE);
        if (pos!=null) {
            require(pos.getY()>=-2032 && pos.getY()<=2031 && world.hasChunkAt(pos)
                    && world.getWorldBorder().isWithinBounds(pos),"原点区块未载入或坐标越界，原点 Y 要在 −2032 到 2031");
            if (stage==null) {
                var old=world.getServer().getWorldPath(LevelResource.ROOT).resolve("data/"+FILE+".dat");
                require(Files.notExists(old,java.nio.file.LinkOption.NOFOLLOW_LINKS),"整模档案未正确读取，已保留原档");
                stage=new StormStage();
                storage.set(FILE,stage);
            }
        }
        require(stage!=null && (pos!=null || stage.mode!=StormPacket.Mode.STOP),
                "请先用 /flex storm show 放置整模");
        require(!stage.firing,"正在结算上一刻的发射");
        require(stage.work==null || !stage.work.busy(),"正在提交上一刻的材料");
        return stage;
    }

    private static int success(CommandSourceStack src,String cmd,long time,String message) {
        src.sendSuccess(()->Component.literal(message),false);
        LogUtils.getLogger().info("STORM_STAGE t={} op={} {}",time,cmd,message);
        return 1;
    }

    private static int fail(CommandSourceStack src,RuntimeException e) {
        src.sendFailure(Component.literal(e.getMessage()==null?"当前动作不可用":e.getMessage()));
        return 0;
    }

    private static int run(CommandSourceStack src,BlockPos pos,int scale,String cmd,Beat beat,int lead,int yaw,int pitch,int hit)
            throws CommandSyntaxException {
        try {
            var world=operator(src).serverLevel();
            var stage=select(world,pos);
            long time=world.getGameTime();
            if (pos!=null) {
                StormSupport.reset(world);
                stage.reset(world);
                stage.mode=StormPacket.Mode.LIVE;
                stage.origin=pos.immutable();
                stage.divisor=scale;
                stage.cue=stage.prior=StormScore.idle();
                stage.switchTick=0;
                stage.epoch=time;
                StormAssets.load();
                stage.changed();
            } else if ("stop".equals(cmd)) stage.stop(world);
            else if ("bind".equals(cmd) || "demo".equals(cmd)) {
                StormSupport.reset(world);
                stage.reset(world);
                stage.mode="demo".equals(cmd)?StormPacket.Mode.DEMO:StormPacket.Mode.BIND;
                stage.epoch=time;
                stage.cue=stage.prior=StormScore.idle();
                stage.switchTick=0;
                stage.changed();
            } else if (beat!=null) {
                require(stage.clamp==null,"请先用 /flex storm bind 退出夹咬试验");
                if (beat!=Beat.HURT) stage.transition(time);
                stage.endPatrol(world,"手动动作接管",false);
                stage.prior(time);
                stage.cue=new Cue(beat,time,lead,yaw,pitch,hit,stage.id.getLeastSignificantBits()+time);
                stage.mode=StormPacket.Mode.LIVE;
                stage.changed();
            }
            if ("measure".equals(cmd)) {
                var volume=stage.work().frame().rig().design().volume();
                var bounds=volume.bounds();
                String sizes=String.format(Locale.ROOT,
                        "原稿 %d × %d × %d · Y %d 至 %d · %d 非空气格 · 1/%d · 绑定高度 %.3f 世界格",
                        bounds.x1()-bounds.x0(),bounds.y1()-bounds.y0(),bounds.z1()-bounds.z0(),
                        bounds.y0(),bounds.y1()-1,volume.blockCount(),stage.divisor,
                        (bounds.y1()-bounds.y0())/(double)stage.divisor);
                return success(src,cmd,time,sizes);
            }
            String info="整模 "+stage.mode+" · "+stage.packet(time).current(time).beat()+" · 1/"+stage.divisor+
                    " · 原点 "+stage.origin.toShortString()+" · "+stage.work().status()+(!stage.hasDraft()?"":" · "+stage.draftStatus())
                    +(stage.clamp==null?"":" · "+stage.clamp.status());
            return success(src,cmd,time,info);
        } catch (IllegalStateException|IllegalArgumentException e) { return fail(src,e); }
    }

    private String strike(ServerPlayer player,int head,BlockPos pos,long time,int radius,String command) {
        boolean pull=command.equals("draft");
        boolean concurrentDraft=pull && hasDraft() && cue.beat()==Beat.PULL && !cue.discharge();
        if (!concurrentDraft) transition(time);
        var world=player.serverLevel();
        var w=work();
        require(volley==null && patrol==null,"请等上次试射结束或停止巡视");
        if (pull) {
            require(!w.beam.armed() && (head<0 || !hasDraft(head)),"上一次光束尚未结算");
        } else {
            require(!(head<0 ? w.beam.armed() : w.beam.armed(head)) && !hasDraft(),"上一次光束尚未结算");
        }
        boolean corner=command.equals("corner");
        var frame=w.frame();
        require(w.permitted(world,pos),"光束目标与本体或配对玩家重合，或无法确认安全");
        var target=StormPacket.target(pos,origin,divisor);
        long seed=id.getLeastSignificantBits()+time;
        int chosenHead;
        StormLift lift=null;
        Cue chosenCue;
        if (concurrentDraft) {
            require(divisor==1,"本次牵引仅限 1∶1 试验");
            var rig=frame.rig();
            var base=packet(time);
            var sharedPreview=rig.frame(base.sample(rig,time+94));
            int hStart=head>=0?head:0, hEnd=head>=0?head:StormBeam.HEADS-1;
            int foundHead=-1;
            Cue foundCue=null;
            StormPacket foundPacket=null;
            StormFrame foundAligned=null;
            String denyReason="副眼在当前共享姿态下无法触达目标";
            boolean sawDark=false, sawHealthy=false;
            for (int h=hStart;h<=hEnd;h++) {
                if (hasDraft(h) || w.beam.armed(h)) {
                    if (head>=0) denyReason="上一次光束尚未结算";
                    continue;
                }
                if (StormEyeLedger.sample(world,h).dark()) {
                    sawDark=true;
                    if (head>=0) denyReason="该眼已失能，请修复后重新授权";
                    continue;
                }
                sawHealthy=true;
                var sol=StormAim.solve(sharedPreview,h,target);
                if (!sol.reachable()) {
                    denyReason=sol.reason();
                    continue;
                }
                var secCue=new Cue(Beat.PULL,time,h,sol.yaw(),sol.pitch(),-1,seed);
                var candExtras=new ArrayList<Cue>(base.extraCues().size()+1);
                candExtras.addAll(base.extraCues());
                candExtras.add(secCue);
                var candPacket=new StormPacket(id,time,origin,divisor,mode,epoch,prior,cue,focus,
                        StormPaths.EMPTY,null,null,List.of(),candExtras,switchTick);
                if (!StormDraft.reachableInSharedPose(candPacket,rig,h,pos,secCue,time)) {
                    denyReason="副眼在当前共享姿态下无法触达目标";
                    continue;
                }
                foundHead=h;
                foundCue=secCue;
                foundPacket=candPacket;
                foundAligned=rig.frame(candPacket.sample(rig,time+94));
                break;
            }
            if (foundCue==null && head<0 && sawDark && !sawHealthy)
                denyReason="所有可用眼均已失能，请修复后重新授权";
            require(foundCue!=null,denyReason);
            chosenHead=foundHead;
            chosenCue=foundCue;
            require(frame.eye(chosenHead).distance(target)<StormRay.MAX*divisor,"超出光束射程");
            drafts[chosenHead]=new StormDraft(player,foundPacket,pos,chosenCue,foundAligned);
        } else {
            var plan=StormAim.plan(frame,head,target,time,seed);
            if (head<0 && plan.reachable() && StormEyeLedger.sample(world,plan.head()).dark()) {
                boolean sawHealthy=false;
                String altReason="三眼均已失能，请修复后重新授权";
                StormAim.Plan fallback=null;
                for (int h=0;h<StormBeam.HEADS;h++) {
                    if (h==plan.head() || StormEyeLedger.sample(world,h).dark()) continue;
                    sawHealthy=true;
                    if (pull && (hasDraft(h) || w.beam.armed(h))) {
                        altReason="上一次光束尚未结算";
                        continue;
                    }
                    var alt=StormAim.plan(frame,h,target,time,seed);
                    if (!alt.reachable()) {
                        altReason=alt.reason();
                        continue;
                    }
                    if (frame.eye(h).distance(target)>=StormRay.MAX*divisor) {
                        altReason="超出光束射程";
                        continue;
                    }
                    fallback=alt;
                    break;
                }
                if (fallback!=null) plan=fallback;
                else if (sawHealthy) require(false,altReason);
            }
            require(plan.reachable(),plan.reason());
            require(!StormEyeLedger.sample(world,plan.head()).dark(),
                    head>=0?"该眼已失能，请修复后重新授权":"三眼均已失能，请修复后重新授权");
            chosenHead=plan.head();
            chosenCue=plan.cue();
            if (pull) require(!hasDraft(chosenHead) && !w.beam.armed(chosenHead),"上一次光束尚未结算");
            require(frame.eye(chosenHead).distance(target)<StormRay.MAX*divisor,"超出光束射程");
            if (!pull) {
                durable(world);
                w.ready(world);
            }
            var outgoing=packet(time).aimed(frame.rig(),time);
            if (radius>0 || pull) {
                require(divisor==1,"本次牵引仅限 1∶1 试验");
                var rig=frame.rig();
                var aligned=rig.frame(StormScore.sample(time+94,StormAim.track(rig,time+94,chosenCue,target)));
                var toEye=aligned.eye(chosenHead).sub(target);
                var face=net.minecraft.core.Direction.getNearest(toEye.x,toEye.y,toEye.z);
                var turn=corner?StormLift.secondary(face,new Vec3(toEye.x,toEye.y,toEye.z)):null;
                if (pull) drafts[chosenHead]=new StormDraft(player,packet(time),pos,chosenCue,aligned);
                else lift=new StormLift(player,id,pos,face,radius,turn);
            }
            if (!pull) w.beam.arm(player,pos,chosenCue,lift);
            prior=outgoing;
            cue=chosenCue;
            focus=pos.immutable();
            switchTick=0;
        }
        changed();
        if (pull) return "授权 "+chosenHead+" 号头在瞄点 "+StormDraft.MANUAL_RADIUS+" 格内试验受力，不拆方块";
        if (lift!=null) return "授权 "+chosenHead+" 号头牵引半径 "+radius+(corner?" 的单拐角 · ":" 的表层 · ")+lift.status();
        return "授权 "+chosenHead+" 号头瞄准 "+pos.toShortString()+" · 仅拆取这一格，遮挡即停";
    }

    private static int order(CommandSourceStack src,String cmd,int g,Vec3 target,BlockPos a,BlockPos b)
            throws CommandSyntaxException {
        return order(src,cmd,g,target,a,b,0);
    }

    private static int order(CommandSourceStack src,String cmd,int g,Vec3 target,BlockPos a,BlockPos b,int radius)
            throws CommandSyntaxException {
        try {
            var owner=operator(src);
            var world=owner.serverLevel();
            var stage=select(world,null);
            long time=world.getGameTime();
            require(stage.clamp==null,"请先用 /flex storm bind 退出夹咬试验");
            require(stage.mode==StormPacket.Mode.LIVE,"请先用 /flex storm idle 切回自由动作");
            var work=stage.work();
            String result=switch (cmd) {
                case "reach" -> work.aim(owner,g,target);
                case "arm" -> work.arm(g);
                case "release" -> {
                    if (g<0 && stage.patrol!=null && stage.patrol.pulling())
                        stage.endPatrol(world,"已收回牵引授权",false);
                    if (g<0 && (stage.focus!=null || stage.hasDraft())) {
                        stage.prior(time);
                        stage.cue=new Cue(Beat.IDLE,time,1,0,0,-1,time);
                    }
                    yield work.release(g);
                }
                case "dig" -> {
                    stage.durable(world);
                    work.ready(world);
                    yield work.dig(owner,g,a,b);
                }
                case "halt" -> work.stop(g);
                case "watch","mark","pull","engage","multi" -> {
                    stage.transition(time);
                    require(stage.patrol==null && stage.volley==null && !stage.hasDraft() && !work.beam.armed(),
                            "请等试射和取料结束，或先停止上次巡视");
                    boolean isMulti=cmd.equals("multi");
                    var type=isMulti?StormPatrol.Mode.PULL:StormPatrol.Mode.valueOf(cmd.toUpperCase(Locale.ROOT));
                    var patrol=isMulti?StormPatrol.multi(owner,stage.packet(time),work.frame(),g,a)
                            :new StormPatrol(owner,stage.packet(time),g,a,type);
                    stage.prior(time);
                    stage.cue=new Cue(Beat.IDLE,time,1,0,0,-1,time);
                    stage.patrol=patrol;
                    String message=isMulti?"三头独立自主巡视牵引，按名单搜寻并各自停驻与收光，不发射、不拆方块"
                            :switch (type) {
                        case MARK -> "只允许对首个锁定活体造成一次试验伤害，不破坏地形";
                        case WATCH -> "巡视排练，不伤害、不破坏";
                        case PULL -> "按名单巡视，区内可真实牵引周围实体，不发射、不拆方块";
                        case ENGAGE -> "按名单选择区内真实牵引或一次单体实射，最多请求 2 点基础伤害，不拆方块";
                    };
                    yield message+" · "+patrol.status(time);
                }
                case "unwatch" -> {
                    stage.endPatrol(world,"管理员停止",false);
                    yield "已停止巡视";
                }
                case "watching" -> stage.patrol==null?"未开启巡视":stage.patrol.status(time);
                case "rehearse","fire","hunt" -> {
                    require(stage.patrol==null,"请先停止巡视");
                    stage.transition(time);
                    require(stage.volley==null && !stage.hasDraft() && !work.beam.armed(),"上次试射或取料尚未结束");
                    boolean live=cmd.equals("fire");
                    var order=cmd.equals("hunt")?StormVolley.hunt(owner,stage.packet(time),work.frame(),g,a)
                            :StormVolley.request(owner,stage.packet(time),work.frame(),g,a,live);
                    stage.prior(time);
                    stage.cue=order.cue;
                    stage.volley=order;
                    yield (live?"授权试射，命中指定位置时允许局部爆破":cmd.equals("hunt")?"按名单索敌排练，不破坏地形":"排练，不破坏地形")
                            +" · "+g+" 号头"+(cmd.equals("hunt")?"观察中心 ":"瞄准 ")+a.toShortString();
                }
                case "strike","lift","corner","draft" -> stage.strike(owner,g,a,time,radius,cmd);
                default -> throw new IllegalArgumentException("未知动作");
            };
            stage.refresh=true;
            return success(src,cmd,time,result);
        } catch (IllegalStateException|IllegalArgumentException e) { return fail(src,e); }
    }

    private static int spawn(com.mojang.brigadier.context.CommandContext<CommandSourceStack> c,int divisor)
            throws CommandSyntaxException {
        var src=c.getSource();
        var pos=BlockPosArgument.getBlockPos(c,"origin");
        var manager=EntityArgument.getPlayer(c,"manager");
        try {
            var stage=select(operator(src).serverLevel(),pos);
            require(stage.mode==StormPacket.Mode.STOP,"已有活动风暴，转交请用 /stormconfig manager");
            var rules=new StormPolicy(stage.id,manager.getUUID());
            if (run(src,pos,divisor,"spawn",null,0,0,0,-1)==0) return 0;
            stage.policy=rules;
            stage.setDirty();
            src.sendSuccess(()->Component.literal("管理玩家 "+manager.getGameProfile().getName()+" · "+rules.status()),false);
            return 1;
        } catch (IllegalStateException|IllegalArgumentException e) { return fail(src,e); }
    }

    private static int clamp(CommandSourceStack src,int head,BlockPos target,int length,String action)
            throws CommandSyntaxException {
        try {
            var owner=operator(src);
            var world=owner.serverLevel();
            var stage=select(world,null);
            long time=world.getGameTime();
            if (target==null) {
                var trial=new StormClamp(owner,stage.packet(time),stage.work().frame().rig(),head);
                StormSupport.reset(world);
                stage.reset(world);
                stage.clamp=trial;
                stage.mode=StormPacket.Mode.LIVE;
                stage.epoch=time;
                stage.cue=stage.prior=StormScore.idle();
                stage.switchTick=0;
                stage.changed();
                return success(src,"clamp",time,trial.status());
            }
            require(stage.clamp!=null,"请先用 /flex storm clamp open 选定头部");
            if ("prime".equals(action)) return success(src,"prime",time,stage.clamp.prime(owner,target,length));
            String result=stage.clamp.start(owner,target,length,"press".equals(action),()->{
                stage.work().ready(world);
                stage.durable(world);
            });
            return success(src,"clamp",time,result);
        } catch (IllegalStateException|IllegalArgumentException e) { return fail(src,e); }
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        var root=literal("storm");
        var pressure=literal("clamp").then(literal("open").then(argument("head",integer(0,2))
                .executes(c->clamp(c.getSource(),getInteger(c,"head"),null,0,"open"))));
        for (String action:new String[]{"test","prime","press"})
            pressure.then(literal(action).then(argument("base",BlockPosArgument.blockPos())
                    .then(argument("height",integer(1,32)).executes(c->clamp(c.getSource(),-1,
                            BlockPosArgument.getBlockPos(c,"base"),getInteger(c,"height"),action)))));
        root.then(pressure);
        root.then(StormWindow.command(world->select(world,null).work()));
        root.then(literal("spawn").then(argument("origin",BlockPosArgument.blockPos())
                .then(argument("manager",EntityArgument.player()).executes(c->spawn(c,1))
                        .then(argument("divisor",integer(1,128)).executes(c->spawn(c,getInteger(c,"divisor")))))));
        root.then(literal("show").then(argument("origin",BlockPosArgument.blockPos())
                .executes(c->run(c.getSource(),BlockPosArgument.getBlockPos(c,"origin"),1,"show",null,0,0,0,-1))
                .then(argument("divisor",integer(1,128)).executes(c->run(c.getSource(),
                        BlockPosArgument.getBlockPos(c,"origin"),getInteger(c,"divisor"),"show",null,0,0,0,-1)))));
        for (String cmd:new String[]{"bind","stop","demo","status","measure"})
            root.then(literal(cmd).executes(c->run(c.getSource(),null,0,cmd,null,0,0,0,-1)));
        for (var b:Beat.values()) {
            var name=b.name().toLowerCase(Locale.ROOT);
            var beat=literal(name).executes(c->run(c.getSource(),null,0,name,b,1,7,-9,b==Beat.HURT?3:-1));
            if (b==Beat.HURT) beat.then(argument("group",integer(0,20)).executes(c->
                    run(c.getSource(),null,0,name,b,1,0,0,getInteger(c,"group"))));
            else if (b!=Beat.IDLE) beat.then(argument("lead",integer(0,2))
                    .executes(c->run(c.getSource(),null,0,name,b,getInteger(c,"lead"),7,-9,-1))
                    .then(argument("yaw",integer(-30,30)).then(argument("pitch",integer(-30,30))
                        .executes(c->run(c.getSource(),null,0,name,b,getInteger(c,"lead"),
                                getInteger(c,"yaw"),getInteger(c,"pitch"),-1)))));
            root.then(beat);
        }
        root.then(literal("reach").then(argument("group",integer(2,20))
                .then(argument("point",Vec3Argument.vec3()).executes(c->order(c.getSource(),"reach",
                        getInteger(c,"group"),Vec3Argument.getVec3(c,"point"),null,null)))));
        for (String op:new String[]{"arm","halt","release"}) {
            var action=literal(op).then(argument("group",integer(2,20)).executes(c->
                    order(c.getSource(),op,getInteger(c,"group"),null,null,null)));
            if (op.equals("release")) action.executes(c->order(c.getSource(),op,-1,null,null,null));
            root.then(action);
        }
        root.then(literal("dig").then(argument("group",integer(2,20))
                .then(argument("from",BlockPosArgument.blockPos()).then(argument("to",BlockPosArgument.blockPos())
                    .executes(c->order(c.getSource(),"dig",getInteger(c,"group"),null,
                            BlockPosArgument.getBlockPos(c,"from"),BlockPosArgument.getBlockPos(c,"to")))))));
        root.then(literal("patrol")
                .then(literal("status").executes(c->order(c.getSource(),"watching",0,null,null,null)))
                .then(literal("stop").executes(c->order(c.getSource(),"unwatch",0,null,null,null)))
                .then(literal("engage").then(argument("head",integer(-1,2))
                        .then(argument("center",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),"engage",
                                getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"center"),null)))))
                .then(literal("multi").executes(c->order(c.getSource(),"multi",-1,null,null,null))
                        .then(argument("head",integer(-1,2))
                                .executes(c->order(c.getSource(),"multi",getInteger(c,"head"),null,null,null))
                                .then(argument("center",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),"multi",
                                        getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"center"),null)))))
                .then(literal("pull").then(argument("head",integer(-1,2))
                        .then(argument("center",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),"pull",
                                getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"center"),null)))))
                .then(literal("mark").then(argument("head",integer(-1,2))
                        .then(argument("center",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),"mark",
                                getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"center"),null)))))
                .then(literal("start").then(argument("head",integer(-1,2))
                        .then(argument("center",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),"watch",
                                getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"center"),null))))));
        for (String op:new String[]{"rehearse","fire","hunt"})
            root.then(literal(op).then(argument("head",integer(0,2))
                    .then(argument("cell",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),op,
                            getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"cell"),null)))));
        root.then(literal("lift").then(argument("head",integer(-1,2))
                .then(argument("cell",BlockPosArgument.blockPos()).then(argument("radius",integer(1,3))
                        .executes(c->order(c.getSource(),"lift",getInteger(c,"head"),null,
                                BlockPosArgument.getBlockPos(c,"cell"),null,getInteger(c,"radius")))
                        .then(literal("corner").executes(c->order(c.getSource(),"corner",getInteger(c,"head"),null,
                                BlockPosArgument.getBlockPos(c,"cell"),null,getInteger(c,"radius"))))))));
        for (String action:new String[]{"strike","draft"}) root.then(literal(action).then(argument("head",integer(-1,2))
                .then(argument("cell",BlockPosArgument.blockPos()).executes(c->order(c.getSource(),action,
                        getInteger(c,"head"),null,BlockPosArgument.getBlockPos(c,"cell"),null)))));
        return root;
    }
}
