package io.github.resetsai.witherstorm.flex;

import java.util.Collections;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** One server-owned accepted clock for neck, jaws and two arms. No world writes or ray queries. */
final class BodyAction {
    record Frame(Motion.Stage stage,List<Quaterniondc> controls,HeadMotion.Pose head) {}
    record Aim(double yaw,double pitch) {}

    /** In the hub frame, forward is -Z, positive yaw is toward -X and pitch is up. */
    static Aim aim(Vec3 from,Vec3 target) {
        var d=target.subtract(from);
        if (!(d.lengthSqr()>1e-12 && Double.isFinite(d.lengthSqr())))
            return new Aim(Double.NaN,Double.NaN);
        double yaw=d.horizontalDistanceSqr()<1e-12 ? 0 : Math.toDegrees(Math.atan2(-d.x,-d.z));
        return new Aim(yaw,Math.toDegrees(Math.atan2(d.y,d.horizontalDistance())));
    }

    private record Beat(Motion.Stage stage,int age) {
        private static final Beat IDLE=new Beat(Motion.Stage.DONE,0);
        Beat next(HeadMotion.Phase phase) {
            var next=switch (stage) {
                case WATCH -> age>=17 ? Motion.Stage.LOAD : stage;
                case LOAD -> age>=35 ? Motion.Stage.REACH : stage;
                case REACH -> age>=134 ? Motion.Stage.BRAKE : stage;
                case BRAKE -> age>=53 ? Motion.Stage.CONTACT : stage;
                case CONTACT -> switch (phase) {
                    case HIT, MISS -> Motion.Stage.RETURN;
                    case FIRE, FOLLOW -> stage;
                    default -> age>=27 ? Motion.Stage.RETURN : stage;
                };
                case RECOIL -> age>=27 ? Motion.Stage.RETURN : stage;
                case RETURN -> age>=209 ? Motion.Stage.SETTLE : stage;
                case SETTLE -> age>=17 && phase==HeadMotion.Phase.REST ? Motion.Stage.DONE : stage;
                default -> Motion.Stage.DONE;
            };
            return next==Motion.Stage.DONE ? IDLE : new Beat(next,next==stage?age+1:0);
        }
    }

    private final HeadMotion.Tuning cfg;
    private final PairedMotion arms=new PairedMotion();
    private HeadMotion head;
    private Beat beat=Beat.IDLE;
    private Frame accepted;
    private Vec3 target;
    private long last=-1,clock;
    private boolean hurtHeld,queuedHurt,queuedHit;
    private int side;
    private record Proposal(long tick,Beat beat,Frame frame,HeadMotion head,HeadMotion.Pose result,boolean hurt) {}
    private Proposal pending;

    BodyAction() { this(1,1); }
    BodyAction(double neckScale,double jawScale) {
        cfg=new HeadMotion.Tuning(24,4,20,28,17*neckScale,12*neckScale,6*neckScale,12*jawScale,27*jawScale);
        head=new HeadMotion(cfg);
        accepted=new Frame(beat.stage,Collections.nCopies(9,new Quaterniond()),head.pose());
    }

    /** Angles may exceed a newly reduced tuning, but must be inside the original absolute envelope. */
    BodyAction(double neckScale,double jawScale,double yaw,double pitch,double roll,double upper,double lower) {
        this(neckScale,jawScale);
        if (!(Math.abs(yaw)<=17 && Math.abs(pitch)<=12 && Math.abs(roll)<=6
                && upper>=0 && upper<=12 && lower>=0 && lower<=27))
            throw new IllegalArgumentException("Invalid stored head pose");
        beat=new Beat(Motion.Stage.SETTLE,0);
        head=HeadMotion.settling(cfg,yaw,pitch,roll,upper,lower);
        accepted=new Frame(beat.stage,accepted.controls,head.pose());
    }

    HeadMotion.Pose head() { return head.pose(); }
    Vec3 target() { return target; }
    boolean ready() { return pending==null && beat==Beat.IDLE && !queuedHurt && !hurtHeld; }

    boolean bind(Vec3 point) {
        if (!ready() || point==null || !Double.isFinite(point.lengthSqr())) return false;
        target=point;
        beat=new Beat(Motion.Stage.WATCH,0);
        return true;
    }

    /** Call between proposals when the authoritative target is no longer available. */
    void cancel() {
        if (pending!=null) throw new IllegalStateException("Unresolved body proposal");
        if (target!=null) beat=new Beat(Motion.Stage.RETURN,0);
        target=null;
    }

    /** sight verifies the accepted bore against this target. hit confirms a prior firing tick.
     * The preview never contains a damage token. hitSide is -1 left, 1 right or 0 central. */
    Frame update(long acceptedTick,double desiredYaw,double desiredPitch,boolean sight,boolean hit,
                 boolean hurt,int hitSide) {
        if (pending!=null) throw new IllegalStateException("Unresolved body proposal");
        if (acceptedTick<0 || hitSide < -1 || hitSide>1) throw new IllegalArgumentException("Invalid body input");
        if (acceptedTick<=last) {
            pending=new Proposal(acceptedTick,beat,accepted,head,head.pose(),hurtHeld);
            return accepted;
        }
        if (hurt && !hurtHeld && !queuedHurt) {
            queuedHurt=true;
            side=hitSide;
        }
        var phase=head.pose().phase();
        if (hit && (phase==HeadMotion.Phase.FIRE || phase==HeadMotion.Phase.FOLLOW)) queuedHit=true;
        var current=queuedHurt ? new Beat(Motion.Stage.RECOIL,0) : beat;
        var stage=current.stage;
        boolean finite=Double.isFinite(desiredYaw) && Double.isFinite(desiredPitch);
        boolean line=target!=null && finite && sight && !queuedHurt;
        var next=head.fork();
        var result=stage==Motion.Stage.DONE ? next.idle(acceptedTick,clock)
                : next.step(acceptedTick,stage,desiredYaw,desiredPitch,line,false,queuedHurt,queuedHit);
        var q=arms.update(acceptedTick,stage,finite?desiredYaw:0,queuedHurt?side:0);
        var frame=new Frame(stage,q,next.pose());
        pending=new Proposal(acceptedTick,current,frame,next,result,hurt);
        return frame;
    }

    /** Exactly one resolution per proposal. Only the return value can authorise this tick's output. */
    HeadMotion.Pose resolve(boolean allow) {
        var offer=pending;
        if (offer==null) throw new IllegalStateException("No body proposal");
        pending=null;
        if (offer.tick<=last) return head.pose();
        arms.resolve(allow);
        if (!allow) {
            head.loseSight();
            return head.pose();
        }
        last=offer.tick;
        clock++;
        hurtHeld=offer.hurt;
        queuedHit=queuedHurt=false;
        accepted=offer.frame;
        head=offer.head;
        beat=offer.beat.next(offer.result.phase());
        if (beat.stage==Motion.Stage.RETURN || beat.stage==Motion.Stage.RECOIL) target=null;
        if (beat==Beat.IDLE && offer.beat!=Beat.IDLE) head=new HeadMotion(cfg);
        return offer.result;
    }
}
