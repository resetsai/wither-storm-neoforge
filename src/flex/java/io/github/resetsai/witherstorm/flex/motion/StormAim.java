package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Inverse sight and motion-window planning in model coordinates. Never grants a world hit. */
public final class StormAim {
    private StormAim() {}

    private static final double YAW=StormReach.YAW, PITCH=StormReach.PITCH;
    private static final int FIRST=StormBody.LOCK_FIRST,LAST=StormBody.LOCK_LAST;
    static final int REFERENCE=94;
    private static final StormBody[] LEFT=offsets(-1),RIGHT=offsets(1);

    private static StormBody[] offsets(int direction) {
        var offsets=new StormBody[2*(LAST-FIRST)+1];
        for (int k=0;k<offsets.length;k++) offsets[k]=StormBody.steadyPull(FIRST+.5*k,direction);
        return offsets;
    }
    private static final String INVALID="目标坐标或时间无效", BEHIND="目标位于头部基座后方";
    private static final String CLOSE="目标过近或位于眼面以内", SIDE="牵引期间目标超出偏航范围";
    private static final String HEIGHT="牵引期间目标超出俯仰范围", CROSS="目标太近，中央头会在蓄力中途换侧";

    public record Solution(double yaw,double pitch,double range,String reason) {
        public boolean reachable() { return reason.isEmpty(); }
    }

    /** maxMiss bounds the uncorrected, fixed cue across the power window, in original model units. */
    public record Plan(int head,Cue cue,double maxMiss,String reason) {
        public boolean reachable() { return cue!=null; }
    }

    /** Measured only on the accepted frame. A good line still requires a real first-hit query. */
    public record Measurement(double error,double miss,double distance,double power) {
        public boolean within(double radius) {
            return distance>0 && Double.isFinite(radius) && miss<=radius;
        }
    }

    public static Measurement measure(StormFrame frame,int head,Vector3dc target) {
        if (head<0 || head>2 || target==null || !target.isFinite())
            return new Measurement(180,Double.POSITIVE_INFINITY,-1,0);
        var delta=new Vector3d(target).sub(frame.eye(head));
        var axis=frame.forward(head);
        double along=delta.dot(axis);
        double miss=delta.cross(axis).length();
        if (!Double.isFinite(miss) || !Double.isFinite(along))
            return new Measurement(180,Double.POSITIVE_INFINITY,-1,0);
        double angle=along==0 && miss==0 ? 180 : Math.toDegrees(Math.atan2(miss,along));
        var pose=frame.action();
        return new Measurement(angle,miss,along,pose==null?0:pose.head(head).power());
    }

    // The eye translates on a sphere about the neck pivot. Subtracting today's eye position
    // instead of the pivot would leave parallax at every other head angle.
    private static Solution inverse(StormRig.Mount h,Vector3d inBody,double pad) {
        var d=h.basis().transformInverse(inBody.sub(h.pivot()));
        double planar=Math.hypot(d.x,d.z);
        double length=Math.hypot(planar,d.y);
        if (!Double.isFinite(length)) return invalid(INVALID);
        double yaw=Math.toDegrees(Math.atan2(d.x,d.z));
        double pitch=Math.toDegrees(Math.atan2(d.y,planar));
        double range=length-h.eye().distance(h.pivot())-2/h.forward().z();
        double margin=Math.toDegrees(Math.asin(Math.min(1,pad/Math.max(1,planar))));
        String reason=d.z<=0 ? BEHIND : range<=pad+1.e-7 ? CLOSE
                : Math.abs(yaw)+margin>YAW+1.e-10 ? SIDE : Math.abs(pitch)+margin>PITCH+1.e-10 ? HEIGHT : "";
        return new Solution(yaw,pitch,range,reason);
    }

    private static Solution invalid(String reason) {
        return new Solution(Double.NaN,Double.NaN,-1,reason);
    }

    /** Invert today's actual rigid root and the selected head's own authored basis. */
    public static Solution solve(StormFrame frame,int head,Vector3dc target) {
        if (head<0 || head>2 || target==null || !target.isFinite()) return invalid(INVALID);
        return inverse(frame.rig().head(head),frame.toLocal(new Vector3d(target)),0);
    }

    private static Solution solve(StormRig rig,Pose p,int head,Vector3dc target,double pad) {
        var inBody=new Vector3d(target).sub(p.dx(),p.dy(),p.dz());
        StormRig.rotate(p.yaw(),p.pitch(),p.roll()).transformInverse(inBody);
        return inverse(rig.head(head),inBody,pad);
    }

    private static Plan denied(int head,String reason) {
        return new Plan(head,null,Double.POSITIVE_INFINITY,reason);
    }

    /** head -1 selects once at acquisition. A named head is never silently replaced. */
    public static Plan plan(StormFrame accepted,int head,Vector3dc target,double start,long seed) {
        if (head< -1 || head>2 || target==null || !target.isFinite() || !Double.isFinite(start)
                || start<0 || Math.ulp(start)>.125) return denied(head,INVALID);
        Plan best=null;
        double score=Double.POSITIVE_INFINITY;
        for (int i=0;i<3;i++) {
            if (head>=0 && i!=head) continue;
            // PULL shifts the root four units to its active side. The middle mount can choose
            // either side via the seed. Pick a consistent branch before issuing the cue.
            for (int side=0;side<=(i==1?1:0);side++) {
                var candidate=inspect(accepted.rig(),i,target,start,seed^side);
                double cost=measure(accepted,i,target).error();
                if (candidate.reachable()) cost+=candidate.maxMiss()*.01;
                else cost+=1000+(candidate.reason().equals(CROSS)?1:0);
                if (best==null || cost<score) { best=candidate; score=cost; }
            }
        }
        return best;
    }

    // In the steady interval the body has no rotational drift. Its translation speed is
    // bounded by 0.13 model units/tick. A half-tick sample has at most 0.033 units of slack.
    private static Plan inspect(StormRig rig,int i,Vector3dc target,double start,long seed) {
        // Only a zero-yaw planning probe, never the accepted firing cue. In this
        // interval the locked root has no rotation or discharge recoil. Cache
        // translations, not visibility, rig contents, or the result for a target.
        var offsets=(i==1?(seed&1)==0:i==0)?LEFT:RIGHT;
        var local=new Vector3d();
        var mount=rig.head(i);
        double lowY=YAW,highY=-YAW,lowP=PITCH,highP=-PITCH;
        final double pad=.033;
        for (int k=2*FIRST;k<=2*LAST;k++) {
            var shift=offsets[k-2*FIRST];
            var a=inverse(mount,local.set(target).sub(shift.dx(),shift.dy(),shift.dz()),pad);
            if (!a.reachable()) return denied(i,a.reason());
            if (i==1) {
                double margin=Math.toDegrees(Math.asin(pad/((a.range()+184)*Math.cos(Math.toRadians(a.pitch())))));
                if (((seed&1)==0?a.yaw():-a.yaw())+margin>1) return denied(i,CROSS);
            }
            if (k>=136 && k<=256) {
                lowY=Math.min(lowY,a.yaw()); highY=Math.max(highY,a.yaw());
                lowP=Math.min(lowP,a.pitch()); highP=Math.max(highP,a.pitch());
            }
        }
        var cue=new Cue(Beat.PULL,start,i,(lowY+highY)*.5,(lowP+highP)*.5,-1,seed);
        // Measure the real aperture at one fully charged frame. A fixed cue keeps the same
        // physical axis and emitter offset at all the other power samples.
        var reference=new StormFrame.Preview(rig,sample(start+REFERENCE,cue),i);
        var delta=new Vector3d(target).sub(reference.eye()).add(reference.offset());
        var axis=reference.forward();
        double miss=0;
        var d=new Vector3d();
        for (int k=136;k<=256;k++) {
            var p=offsets[k-2*FIRST];
            d.set(delta).sub(p.dx(),p.dy(),p.dz());
            if (d.dot(axis)<=pad) return denied(i,CLOSE);
            miss=Math.max(miss,d.cross(axis).length());
        }
        if (!Double.isFinite(miss)) return denied(i,INVALID);
        return new Plan(i,cue,miss+pad,"");
    }

    /** Estimate only. The accepted full-body pose and a live world ray still
     * decide whether the target and each nearby body can actually be pulled. */
    public static double range(StormRig rig,Cue cue,Vector3dc target) {
        if (cue==null || cue.beat()!=Beat.PULL || cue.discharge() || target==null || !target.isFinite())
            return Double.NaN;
        double tick=cue.start()+REFERENCE;
        var view=new StormFrame.Preview(rig,sample(tick,track(rig,tick,cue,target)),cue.lead());
        return view.eye().distance(target);
    }

    private static double ease(double u) {
        u=Math.clamp(u,0,1);
        return u*u*u*(10+u*(6*u-15));
    }

    /**
     * Replace only the cue argument of sample/interrupt before generating this frame. Keep
     * the original base for later ticks. Run the same pure computation on both endpoints.
     */
    public static Cue track(StormRig rig,double tick,Cue base,Vector3dc target) {
        double age=tick-base.start();
        if (base.beat()!=Beat.PULL || !(age>32 && age<147) || target==null || !target.isFinite()) return base;
        var a=solve(rig,sample(tick,base),base.lead(),target,0);
        if (!Double.isFinite(a.yaw())) return base;
        double yaw=Math.clamp(a.yaw(),-YAW,YAW);
        if (base.lead()==1) {
            boolean right=Math.abs(base.yaw())>1 ? base.yaw()>0 : (base.seed()&1)!=0;
            yaw=right ? Math.max(-1,yaw) : Math.min(1,yaw);
        }
        double w=ease(Math.min(age-32,147-age)/17);
        double y=(1-w)*base.yaw()+w*yaw;
        double p=(1-w)*base.pitch()+w*Math.clamp(a.pitch(),-PITCH,PITCH);
        return new Cue(Beat.PULL,base.start(),base.lead(),y,p,base.affected(),base.seed());
    }
}
