package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Trial 1:1 mouth path. Coordinates use posed model units and exclude the stage origin. */
public final class StormDischarge {
    private StormDischarge() {}

    public static final int RELEASE=72, WIDTH=16;
    public static final double MIN=160, MAX=384;
    static final double DEPTH=-46;
    static double down(int head) { return head==1 ? 100 : 86; }

    /** The head frame is a coordinate chart. No projectile ever starts at the optical aperture. */
    public static Vector3d mouth(StormFrame frame,int head) {
        var mount=frame.rig().head(head);
        var p=mount.local(0,-down(head),DEPTH);
        return frame.project(new StormRig.Skin(mount.group(),0,1),p);
    }

    private static StormScore.Cue cue(int head,double time,long seed,double y,double p) {
        return new StormScore.Cue(StormScore.Beat.PULL,time,head,y,p,11+2*head,seed);
    }

    /** The steady root can lean either way. Resolve yaw, then the elevation
     * needed for a ray offset below the pivot, then test the resulting pose. */
    public static StormScore.Cue plan(StormRig rig,int head,Vector3dc target,long time,long seed) {
        if (head<0 || head>2 || time<0 || target==null || !target.isFinite()) return null;
        var h=rig.head(head);
        for (int branch=0;branch<(head==1?2:1);branch++) {
            var probe=StormScore.sample(time+RELEASE,cue(head,time,seed^branch,0,0));
            var d=new Vector3d(target).sub(probe.dx(),probe.dy(),probe.dz());
            StormRig.rotate(probe.yaw(),probe.pitch(),probe.roll()).transformInverse(d);
            h.basis().transformInverse(d.sub(h.pivot()));
            if (d.z<=0 || d.length()<=down(head)) return null;
            double yaw=Math.toDegrees(Math.atan2(d.x,d.z));
            double pitch=Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))+Math.asin(down(head)/d.length()));
            if (Math.abs(yaw)>StormReach.YAW || Math.abs(pitch)>StormReach.PITCH) continue;
            var order=cue(head,time,seed^branch,yaw,pitch);
            var proposed=StormScore.sample(time+RELEASE,order);
            if (proposed.clock()!=order.start()+RELEASE) continue;
            var headView=new StormFrame.Preview(rig,proposed,head);
            var muzzle=headView.projectFace(h.local(0,-down(head),DEPTH));
            if (aligned(proposed.head(head),headView.forward(),muzzle,target)) return order;
        }
        return null;
    }

    /** Only for estimating time of flight before release. The real launch
     * remains tied to the measured aperture in the accepted full frame. */
    public static double distance(StormRig rig,StormScore.Cue order,Vector3dc target) {
        int head=order.lead();
        var pose=StormScore.sample(order.start()+RELEASE,order);
        var view=new StormFrame.Preview(rig,pose,head);
        return view.projectFace(rig.head(head).local(0,-down(head),DEPTH)).distance(target);
    }

    /** Always remeasure after the server has accepted the current material pose. */
    public static boolean aligned(StormFrame frame,StormScore.Cue order,Vector3dc target) {
        if (frame==null || frame.action()==null || order==null || !order.discharge()
                || frame.action().clock()!=order.start()+RELEASE || target==null || !target.isFinite()) return false;
        int i=order.lead();
        return aligned(frame.action().head(i),frame.forward(i),mouth(frame,i),target);
    }

    private static boolean aligned(StormScore.Head state,Vector3d axis,Vector3dc muzzle,Vector3dc target) {
        if (state.gape()<.95 || state.power()<.99 || state.charge()!=0) return false;
        var d=new Vector3d(target).sub(muzzle);
        double length=d.dot(axis);
        return length>=MIN && length<=MAX && d.cross(axis).lengthSquared()<1.e-8;
    }

    /** Swept world-axis cube, including both endpoints. A conservative answer or
     * exhausted spatial budget cancels the request instead of skipping a cell. */
    public static boolean clear(StormFrame frame,Vector3dc from,Vector3dc to) {
        if (frame==null || from==null || to==null || !from.isFinite() || !to.isFinite()
                || from.distanceSquared(to)>16.001*16.001) return false;
        double r=WIDTH*.5+.001;
        var a=new Vector3d(from).min(to).sub(r,r,r);
        var b=new Vector3d(from).max(to).add(r,r,r);
        return StormSpatial.box(frame,a,b).clear();
    }

    public static boolean outlet(StormFrame frame,int head) {
        var start=mouth(frame,head);
        var axis=frame.forward(head);
        for (int k=0;k<9;k++) {
            var end=new Vector3d(start).fma(16,axis);
            if (!clear(frame,start,end)) return false;
            start=end;
        }
        return true;
    }
}
