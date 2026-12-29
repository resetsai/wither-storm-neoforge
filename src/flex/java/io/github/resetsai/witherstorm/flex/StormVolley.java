package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormDischarge;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** One transient order on one accepted timeline. Cues and saved data never grant fire permission. */
final class StormVolley implements StormPatrol.Order {
    private final ServerPlayer owner;
    private BlockPos target;
    private BlockState expected;
    private final boolean armed;
    private final StormHunt hunt;
    private final StormPacket stage;
    StormScore.Cue cue;
    private StormLead lead;
    private StormShot shot;
    private StormFrame previous;
    private long last;
    private boolean done,patrol,marked;

    private StormVolley(ServerPlayer owner,BlockPos target,BlockState expected,boolean armed,
                        StormPacket state,StormScore.Cue cue,StormHunt hunt) {
        this.owner=owner;
        this.target=target.immutable();
        this.expected=expected;
        this.armed=armed;
        this.hunt=hunt;
        this.stage=state;
        this.cue=cue;
        this.last=state.serverTime();
    }

    private static Vec3 vec(Vector3dc v) { return new Vec3(v.x(),v.y(),v.z()); }

    static StormVolley request(ServerPlayer owner,StormPacket stage,StormFrame frame,int head,
                               BlockPos target,boolean armed) {
        var world=owner.serverLevel();
        require(stage.mode()==StormPacket.Mode.LIVE && stage.divisor()==1,"仅在 1∶1 自由动作中试射");
        require(world.getGameTime()==stage.serverTime() && TendrilTrace.loaded(world,target),
                "靶格必须在主世界已激活的区块");
        require(StormStage.permittedTarget(world,stage.id(),target),"靶格与本体或配对玩家重合，或无法确认安全");
        var block=world.getBlockState(target);
        require(!block.isAir() && block.getFluidState().isEmpty() && !block.hasBlockEntity()
                        && block.isCollisionShapeFullBlock(world,target),"请指定不含流体和方块实体的实心靶格");
        require(!armed || StormImpact.ordinary(block),"该材料不在本轮授权试射范围内");
        var p=StormPacket.target(target,stage.origin(),1);
        var cue=StormDischarge.plan(frame.rig(),head,p,stage.serverTime(),
                stage.id().getLeastSignificantBits()+stage.serverTime());
        require(cue!=null,"瞄准受限，请将靶格放在选中头的口前 160 至 384 格、偏航 ±18°、俯仰 ±12° 内");
        var request=new StormVolley(owner,target,block,armed,stage,cue,null);
        require(request.valid(world),"请在靶格 96 格内使用拥有建造权限的创造管理员");
        return request;
    }

    /** Snapshot the observed point once. The live subject only grants permission to finish aiming. */
    static StormVolley hunt(ServerPlayer owner,StormPacket stage,StormFrame frame,int head,BlockPos center) {
        var world=owner.serverLevel();
        require(stage.mode()==StormPacket.Mode.LIVE && stage.divisor()==1
                && world.getGameTime()==stage.serverTime(),"仅在 1∶1 自由动作中索敌");
        var hunt=StormHunt.search(owner,stage,frame,head,center);
        var request=new StormVolley(owner,hunt.aim(),world.getBlockState(hunt.aim()),false,stage,hunt.cue(),hunt);
        require(request.valid(world),"请在目标 96 格内使用拥有建造权限的创造管理员");
        return request;
    }

    static StormVolley observe(ServerPlayer owner,StormPacket stage,StormHunt hunt,StormPatrol.Mode mode) {
        var world=owner.serverLevel();
        if (hunt==null || !hunt.cue().discharge() || world.getBlockEntity(hunt.aim())!=null) return null;
        var request=new StormVolley(owner,hunt.aim(),world.getBlockState(hunt.aim()),false,stage,hunt.cue(),hunt);
        request.patrol=true;
        request.marked=mode==StormPatrol.Mode.MARK || mode==StormPatrol.Mode.ENGAGE;
        if (mode==StormPatrol.Mode.ENGAGE) request.lead=new StormLead(hunt.subject().getBoundingBox().getCenter());
        return request.valid(world)?request:null;
    }

    boolean cancelled() { return shot==null || shot.state()==StormShot.State.CANCELLED; }

    String revocation(ServerLevel world) {
        // An eye supplies a living lock only while the shot is in the mouth.
        // It cannot recall an actual projectile or turn one toward a new target.
        if (shot==null && hunt!=null && !StormEyeLedger.canSee(world,cue.lead()))
            return "已取消，锁定目标的眼已失能或无法核验";
        boolean invalid=(marked || shot==null) && hunt!=null
                && !StormHunt.eligible(world,hunt.center(),hunt.subject());
        if (invalid || marked && StormStage.huntRange(world)>24
                || shot==null && !StormStage.permittedTarget(world,stage.id(),target))
            return "已取消，目标离场、名单或观察半径已改变";
        return null;
    }

    private boolean valid(ServerLevel world) {
        return !world.noSave && world.getServer().overworld()==world && owner.serverLevel()==world
                && world.getServer().getPlayerList().getPlayer(owner.getUUID())==owner
                && !owner.hasDisconnected() && !owner.isRemoved() && owner.isAlive() && owner.isCreative()
                && owner.mayBuild() && owner.hasPermissions(2) && owner.distanceToSqr(Vec3.atCenterOf(target))<=96.*96
                && TendrilTrace.loaded(world,target) && world.getBlockState(target)==expected
                && world.getBlockEntity(target)==null && world.mayInteract(owner,target);
    }

    /** One additional clear-space test at most. The initial lock, target
     * policy, original time line and launch budget remain in force. */
    private void observeLead(ServerLevel world,StormPacket current,StormFrame frame,long age) {
        var subject=hunt.subject();
        var memory=StormStage.memory(world,stage.id());
        boolean drift=memory!=null && memory.passive(subject,last);
        lead.sample(age,subject.getBoundingBox().getCenter(),drift);
        if (age!=StormLead.DECIDE) return;
        var window=lead;
        lead=null;
        var old=StormPacket.target(target,stage.origin(),1);
        double flight=StormDischarge.distance(frame.rig(),cue,old)/StormShot.SPEED;
        var point=window.predict(Vec3.atCenterOf(hunt.center()),StormStage.huntRange(world),flight);
        if (point==null || point.equals(target) || !world.isInWorldBounds(point)
                || !world.getWorldBorder().isWithinBounds(point) || !TendrilTrace.loaded(world,point)
                || owner.distanceToSqr(Vec3.atCenterOf(point))>96.*96
                || !world.getBlockState(point).isAir() || world.getBlockEntity(point)!=null
                || !world.mayInteract(owner,point) || !StormStage.permittedTarget(world,stage.id(),point)
                || !new StormMark(subject,hunt.center()).allowed(world,owner,stage.id(),point)) return;
        var at=StormPacket.target(point,stage.origin(),1);
        var adjusted=StormDischarge.plan(frame.rig(),cue.lead(),at,stage.serverTime(),cue.seed());
        if (adjusted==null || !StormScore.sameMount(cue,adjusted)
                || !hunt.clearAhead(world,current,frame,point)) return;
        LogUtils.getLogger().info("STORM_LEAD t={} h={} subject={} age={} original={} aim={}",
                last,cue.lead(),subject.getUUID(),age,target.toShortString(),point.toShortString());
        target=point;
        expected=world.getBlockState(point);
        cue=adjusted;
    }

    private void report(String result) {
        LogUtils.getLogger().info("STORM_VOLLEY id={} h={} target={} live={} age={} result={}",
                stage.id(),cue.lead(),target.toShortString(),armed || marked,last-stage.serverTime(),result);
        if (!patrol && !owner.hasDisconnected() && !owner.isRemoved()) owner.sendSystemMessage(Component.literal(result));
    }

    boolean cancel(ServerLevel world,Iterable<ServerPlayer> audience,String reason) {
        if (!done) {
            done=true;
            if (shot!=null) {
                shot.cancel();
                StormShotLink.publish(world,shot,audience);
            }
            report(reason);
        }
        return false;
    }

    boolean tick(ServerLevel world,StormPacket current,StormFrame frame,Iterable<ServerPlayer> audience) {
        if (done) return false;
        long tick=world.getGameTime();
        if (tick!=current.serverTime() || tick<last || tick>last+1 || !stage.id().equals(current.id())
                || stage.epoch()!=current.epoch() || !stage.origin().equals(current.origin())
                || current.divisor()!=1 || current.mode()!=StormPacket.Mode.LIVE || !cue.equals(current.cue())
                || !valid(world))
            return cancel(world,audience,"已取消，靶格、时钟、动作或授权已改变");
        // No aim correction after launch. Direct hits still recheck the live grant.
        String revoked=revocation(world);
        if (revoked!=null) return cancel(world,audience,revoked);
        if (tick==last) return true;
        last=tick;
        long age=tick-stage.serverTime();
        if (patrol && shot==null && (age%StormLead.CADENCE==0 || age==StormDischarge.RELEASE)) {
            if (!hunt.visible(world,current,frame)) return cancel(world,audience,"已取消，巡视目标已被遮挡");
            if (lead!=null) observeLead(world,current,frame,age);
        }
        if (age<StormDischarge.RELEASE) return true;
        if (frame.action()==null || frame.action().clock()!=tick)
            return cancel(world,audience,"当前姿态过期，取消发射");
        var origin=Vec3.atLowerCornerOf(stage.origin());
        if (shot==null) {
            var p=StormPacket.target(target,stage.origin(),1);
            if (!StormDischarge.aligned(frame,cue,p) || !StormDischarge.outlet(frame,cue.lead()))
                return cancel(world,audience,"口腔受阻或靶线偏离，取消发射");
            Vec3 from=origin.add(vec(StormDischarge.mouth(frame,cue.lead())));
            var axis=vec(frame.forward(cue.lead()));
            if (hunt==null)
                shot=StormShot.launch(owner,stage.id(),stage.epoch(),cue.lead(),from,axis,target,armed,false);
            else if (marked)
                shot=StormShot.launchMarked(owner,stage.id(),stage.epoch(),cue.lead(),from,axis,target,
                        hunt.subject(),hunt.center());
            else
                shot=StormShot.launchDry(owner,stage.id(),stage.epoch(),cue.lead(),from,axis,target);
            if (shot==null) return cancel(world,audience,"飞行授权失效，取消发射");
            StormShotLink.publish(world,shot,audience);
            previous=frame;
            report((marked?"已放出单体试射":armed?"已发射":"已模拟发射")+" · "+cue.lead()+" 号头");
            return true;
        }
        Vec3 from=shot.position().subtract(origin);
        var a=new Vector3d(from.x,from.y,from.z);
        var b=new Vector3d(a).add(shot.velocity().x,shot.velocity().y,shot.velocity().z);
        if (!StormDischarge.clear(previous,a,b) || !StormDischarge.clear(frame,a,b))
            return cancel(world,audience,"弹道与本体相交或净空未知，停止飞行");
        previous=frame;
        boolean flying=shot.tick(world,stage.id(),stage.epoch());
        StormShotLink.publish(world,shot,audience);
        if (!flying) {
            done=true;
            report(switch (shot.state()) {
                case HIT -> shot.exploded()?"靶区命中，已结算":"接触停止，未爆破";
                case EXPIRED -> "已到达本轮飞行上限";
                default -> "已取消飞行";
            });
        }
        return flying;
    }
}
