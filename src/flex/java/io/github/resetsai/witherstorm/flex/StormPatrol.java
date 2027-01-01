package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormReach;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;

/** Temporary observation warrant. One head and at most one launch per motion.
 * A reload restores neither this object nor a cached target or launch privilege. */
final class StormPatrol {
    private static final long LIFETIME=2400;
    private static final long ACTIVE_LIFETIME=400;
    static final long MULTI_LIFETIME=24000;
    sealed interface Order permits StormVolley,StormDraft {}
    enum Mode { WATCH, MARK, PULL, ENGAGE }
    final Mode mode;
    final boolean multi;
    final StormSignals signals;
    private final ServerPlayer operator;
    private final UUID stage;
    private final long epoch,start;
    private final BlockPos center;
    private final BlockPos[] headCenters=new BlockPos[StormBeam.HEADS];
    private final long[] headNext=new long[StormBeam.HEADS];
    private final int[] headScans=new int[StormBeam.HEADS];
    private final int[] headLocks=new int[StormBeam.HEADS];
    private final int[] headAborts=new int[StormBeam.HEADS];
    private final int requested;
    private long checked,next;
    private int scans,locks,aborted,cursor=1;
    private boolean shotClaimed;

    StormPatrol(ServerPlayer operator,StormPacket stage,int requested,BlockPos center,Mode mode) {
        this(operator,stage,requested,center,new BlockPos[]{center,center,center},mode,false);
    }

    static StormPatrol multi(ServerPlayer operator,StormPacket stage,StormFrame frame,int requested,BlockPos center) {
        var world=operator.serverLevel();
        if (center!=null) {
            require(operator.distanceToSqr(Vec3.atCenterOf(center))<=StormRay.MAX*StormRay.MAX
                    && TendrilTrace.loaded(world,center) && world.mayInteract(operator,center),
                    "指定观察点必须在已激活主世界光束射程内且有交互权限");
        }
        var rig=frame.rig();
        double radius=StormStage.huntRange(world);
        var centers=new BlockPos[StormBeam.HEADS];
        for (int h=0;h<StormBeam.HEADS;h++) {
            boolean useExplicit=center!=null && (requested==h
                    || requested<0 && StormReach.eye(rig,h,StormPacket.target(center,stage.origin(),1),
                    radius,StormDraft.NEAR,StormDraft.FAR));
            if (useExplicit) {
                centers[h]=center.immutable();
            } else {
                var m=rig.head(h);
                var e=m.eye();
                var f=m.forward();
                var anchor=Vec3.atLowerCornerOf(stage.origin()).add(e.x()+f.x()*150.,e.y()+f.y()*150.,e.z()+f.z()*150.);
                centers[h]=BlockPos.containing(anchor);
            }
        }
        BlockPos anchorCenter=center!=null?center.immutable():centers[1];
        return new StormPatrol(operator,stage,requested,anchorCenter,centers,Mode.PULL,true);
    }

    private StormPatrol(ServerPlayer operator,StormPacket stage,int requested,BlockPos center,
                        BlockPos[] centers,Mode mode,boolean multi) {
        this.mode=mode;
        this.multi=multi;
        this.operator=operator;
        this.stage=stage.id();
        this.epoch=stage.epoch();
        this.start=checked=stage.serverTime();
        this.next=start+12;
        this.requested=requested;
        this.center=center.immutable();
        for (int h=0;h<StormBeam.HEADS;h++) {
            this.headCenters[h]=centers[h].immutable();
            this.headNext[h]=start+12+h*6L;
        }
        require(!active() || StormStage.huntRange(operator.serverLevel())<=StormDraft.RADIUS,
                (mode==Mode.ENGAGE?"联合实测":pulling()?"近场牵引":"单体实测")+"请先将观察半径调至 8～24 格");
        require(requested>=-1 && requested<=2 && valid(operator.serverLevel(),stage),
                multi?"请在活动的 1∶1 风暴主世界内开启三头自主巡视"
                        :"请在活动的 1∶1 风暴附近指定 96 格内已激活的主世界观察点");
        var signalCenters=!multi ? new BlockPos[]{this.center}
                : requested>=0 ? new BlockPos[]{this.headCenters[requested]}
                : this.headCenters;
        this.signals=new StormSignals(operator.serverLevel(),signalCenters);
    }

    boolean active() { return mode!=Mode.WATCH; }
    boolean marked() { return mode==Mode.MARK || mode==Mode.ENGAGE; }
    boolean pulling() { return mode==Mode.PULL || mode==Mode.ENGAGE; }
    boolean multi() { return multi; }
    ServerPlayer operator() { return operator; }
    BlockPos center(int head) { return headCenters[head]; }
    int headLocks(int head) { return headLocks[head]; }
    int headAborts(int head) { return headAborts[head]; }
    int headScans(int head) { return headScans[head]; }
    private long lifetime() { return multi?MULTI_LIFETIME:(active()?ACTIVE_LIFETIME:LIFETIME); }

    boolean ready(int head,long time) {
        return multi && (requested<0 || requested==head) && time>=headNext[head];
    }

    void scanned(int head,long time) {
        scans++;
        headScans[head]++;
        headNext[head]=time+16+Math.floorMod(stage.hashCode()+headScans[head]*5+head*3,7);
    }

    void locked(int head,long time) {
        locks++;
        headLocks[head]++;
        headNext[head]=time+StormScore.duration(StormScore.Beat.PULL)+12
                +Math.floorMod(stage.hashCode()+headLocks[head]*11+head*7,29);
        LogUtils.getLogger().info("STORM_PATROL_LOCK t={} stage={} n={} h={} scans={} multi=true",
                time,stage,locks,head,headScans[head]);
    }

    void released(int head,long time,boolean completed) {
        if (completed) {
            headNext[head]=time+12+Math.floorMod(stage.hashCode()+headLocks[head]*11+head*7,29);
        } else {
            aborted++;
            headAborts[head]++;
            headNext[head]=time+StormScore.INTERRUPT_TICKS+12;
        }
    }

    boolean valid(ServerLevel world,StormPacket state) {
        long now=world.getGameTime();
        if (now!=state.serverTime() || now<checked || now>checked+1 || now-start>=lifetime()
                || active() && StormStage.huntRange(world)>StormDraft.RADIUS
                || !stage.equals(state.id()) || epoch!=state.epoch() || state.mode()!=StormPacket.Mode.LIVE
                || state.divisor()!=1 || world.noSave || world!=world.getServer().overworld()
                || operator.serverLevel()!=world || operator.isRemoved() || operator.hasDisconnected()
                || !operator.isAlive() || !operator.isCreative() || !operator.mayBuild() || !operator.hasPermissions(2)
                || world.getPlayerByUUID(operator.getUUID())!=operator) return false;
        if (multi) {
            if (operator.distanceToSqr(Vec3.atCenterOf(state.origin()))>StormRay.MAX*StormRay.MAX) return false;
        } else {
            if (operator.distanceToSqr(Vec3.atCenterOf(center))>96.*96
                    || !TendrilTrace.loaded(world,center) || !world.mayInteract(operator,center)) return false;
        }
        checked=now;
        return true;
    }

    /** A cheap rejection only. Unreachable eyes do not consume an observation
     * interval. Where several cones overlap, keep the rotating preference. */
    static int reachable(StormRig rig,Vector3dc center,double radius,Mode mode) {
        int mask=0;
        for (int h=0;h<3;h++) {
            if (mode!=Mode.PULL && StormReach.mouth(rig,h,center,radius)
                    || (mode==Mode.PULL || mode==Mode.ENGAGE)
                    && StormReach.eye(rig,h,center,radius,StormDraft.NEAR,StormDraft.FAR))
                mask|=1<<h;
        }
        return mask;
    }

    static int nextHead(int cursor,int mask) {
        for (int i=0;i<3;i++) {
            int head=(cursor+i)%3;
            if ((mask&1<<head)!=0) return head;
        }
        return -1;
    }

    Order scan(StormPacket state,StormFrame frame) {
        long time=state.serverTime();
        if (shotClaimed) return null;
        if (time<next || time-state.cue().start()<StormScore.INTERRUPT_TICKS) return null;
        // A quiet scan visits one eye only. A complete rotation still shares the
        // same action track, acquisition budget and one head's firing authority.
        scans++;
        next=time+16+Math.floorMod(stage.hashCode()+scans*5,7);
        int head=requested, mask=0;
        if (requested<0) {
            mask=reachable(frame.rig(),StormPacket.target(center,state.origin(),1),
                    StormStage.huntRange(operator.serverLevel()),mode);
            head=nextHead(cursor,mask);
            if (head<0) return null;
            cursor=(head+1)%3;
        }
        var use=switch (mode) {
            case PULL -> StormHunt.Use.PULL;
            case WATCH, MARK -> StormHunt.Use.SHOT;
            case ENGAGE -> StormHunt.Use.ENGAGE;
        };
        var hunt=StormHunt.scan(operator,state,frame,head,center,signals,use);
        if (hunt==null) return null;
        boolean shot=hunt.cue().discharge();
        if (shot ? mode==Mode.PULL : !pulling()) return null;
        Order order=shot?StormVolley.observe(operator,state,hunt,mode):StormDraft.observe(operator,state,hunt);
        if (order==null) return null;
        shotClaimed=shot && marked();
        locks++;
        next=time+StormScore.duration(StormScore.Beat.PULL)+12+Math.floorMod(stage.hashCode()+locks*11,29);
        LogUtils.getLogger().info("STORM_PATROL_LOCK t={} stage={} n={} h={} scans={} autoMask={}",time,stage,locks,head,scans,mask);
        return order;
    }

    void cancelled(long time) {
        aborted++;
        // Release the shoulders. Search afresh, never retry a stale aim point.
        next=time+StormScore.INTERRUPT_TICKS+12;
    }

    String status(long time) {
        if (multi) {
            return "三头自主牵引 · 头号 "+(requested<0?"全部":requested)
                    +" · 各头锁定 "+headLocks[0]+"/"+headLocks[1]+"/"+headLocks[2]
                    +"，撤销 "+headAborts[0]+"/"+headAborts[1]+"/"+headAborts[2]
                    +" · 剩余 "+Math.max(0,start+lifetime()-time)+" 刻";
        }
        String prefix=switch (mode) {
            case WATCH -> "观察中心 ";
            case MARK -> "限一次实测，观察中心 ";
            case PULL -> "近场牵引，观察中心 ";
            case ENGAGE -> "牵引和一次单体实射，观察中心 ";
        };
        return prefix+center.toShortString()+" · 头号 "+(requested<0?"轮换":requested)
                +" · 已观察 "+scans+" 次，锁定 "+locks+" 次，撤销 "+aborted+" 次 · 剩余 "+Math.max(0,start+lifetime()-time)+" 刻";
    }

    void end(long time,String reason,boolean notify) {
        signals.close();
        LogUtils.getLogger().info("STORM_PATROL_END t={} stage={} locks={} aborted={} scans={} reason={}",
                time,stage,locks,aborted,scans,reason);
        if (notify && !operator.isRemoved() && !operator.hasDisconnected())
            operator.sendSystemMessage(Component.literal("已停止巡视，"+reason));
    }
}
