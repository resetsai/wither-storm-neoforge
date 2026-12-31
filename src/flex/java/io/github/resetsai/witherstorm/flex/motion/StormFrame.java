package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Pure kinematics. All offsets are absolute model blocks before the world transform. */
public final class StormFrame {
    @FunctionalInterface
    public interface Control {
        /** Replace the proposed centreline in place, retaining the dock and material station order. */
        void solve(ArmPath path,Vector3d[] points);
    }

    private record Knot(Vector3dc rest,Vector3dc next,Quaterniond rotation) {}
    private final Knot[][] knots=new Knot[21][];
    private final StormRig rig;
    private final Quaterniond root;
    private final Vector3d offset;
    private final StormScore.Pose action;

    StormFrame(StormRig rig,StormScore.Pose action,Control control) {
        this.rig=rig;
        this.action=action;
        root=action==null ? new Quaterniond() : StormRig.rotate(action.yaw(),action.pitch(),action.roll());
        offset=action==null ? new Vector3d() : new Vector3d(action.dx(),action.dy(),action.dz());
        var still=new Knot(new Vector3d(),new Vector3d(),new Quaterniond());
        knots[0]=knots[1]=new Knot[]{still,still};
        for (var arm:rig.arms()) arm(arm,control);
        for (int j=0;j<3;j++) {
            var h=rig.head(j);
            var pose=action==null ? new StormScore.Head(0,0,0,h.open()?1:0,0,0):action.head(j);
            knots[h.group()]=knots[h.group()+1]=headKnots(h,pose);
        }
    }

    public StormRig rig() { return rig; }
    public StormScore.Pose action() { return action; }
    public Quaterniondc rotation() { return root; }
    public Vector3dc offset() { return offset; }
    public Vector3dc station(int group,int index) { return knots[group][index].next; }
    public Quaterniondc orientation(int group,int index) { return knots[group][index].rotation; }

    private static Knot[] headKnots(StormRig.Mount h,StormScore.Head attitude) {
        var inv=h.basis().conjugate(new Quaterniond());
        var delta=StormRig.rotate(attitude.yaw(),attitude.pitch(),attitude.roll());
        var q=new Quaterniond(h.basis()).mul(delta).mul(inv).normalize();
        var hinge=q.transform(new Vector3d(h.hinge()).sub(h.pivot())).add(h.pivot());
        double gape=Math.clamp(attitude.gape(),0,1);
        // Only the middle mandible was built open. Its teeth travel up and back on closure.
        var jaw=new Quaterniond(q).mul(h.basis()).rotateX(h.angle(gape)).mul(inv).normalize();
        var table=new Knot[4];
        table[0]=new Knot(h.pivot(),h.pivot(),new Quaterniond());
        table[1]=new Knot(h.pivot(),h.pivot(),q);
        table[2]=new Knot(h.hinge(),hinge,q);
        table[3]=new Knot(h.hinge(),hinge,jaw);
        return table;
    }

    private void arm(ArmPath a,Control control) {
        var next=a.copy();
        var table=knots[a.group()]=new Knot[a.size()];
        double[] rolls=new double[a.size()];
        for (int i=a.root()+1;i<a.size() && action!=null && !action.fixedArms();i++) {
            double mid=(a.s(i-1)+a.s(i))*.5;
            var bend=action.bend(a.group(),mid);
            double onset=ArmPath.smooth((mid-a.s(a.root()))/(a.group()>=4 && a.group()<=9 ? .07 : .15));
            var q=StormRig.rotate(bend.yaw()*onset,bend.pitch()*onset,bend.roll()*onset);
            var step=new Vector3d(a.point(i)).sub(a.point(i-1));
            q.transform(step).mul(1+(bend.stretch()-1)*onset);
            next[i].set(next[i-1]).add(step);
            rolls[i]=Math.toRadians(bend.roll()*onset*.26);
        }
        if (action!=null && !action.fixedArms() && a.group()>=16) SanctumMotion.guide(a,next,action);
        else if (action!=null && !action.fixedArms()) {
            ArmRoam.guide(a,next,action);
            ArmLanes.guide(a,next);
        }
        if (control!=null) control.solve(a,next);
        var previous=new Quaterniond();
        Vector3d oldT=null,newT=null;
        for (int i=0;i<a.size();i++) {
            if (!next[i].isFinite() || i<=a.root() && next[i].distanceSquared(a.point(i))>1.e-12)
                throw new IllegalArgumentException("Invalid control or detached branch");
            if (i>0) {
                double ratio=next[i].distance(next[i-1])/a.segment(i);
                if (ratio<.90 || ratio>1.10) throw new IllegalArgumentException("Segment strain outside limits");
            }
            Quaterniond rotation;
            if (i<=a.root()) rotation=new Quaterniond();
            else {
                var old=tangent(a,null,i);
                var current=tangent(a,next,i);
                // Transport the authored cross-section between successive bisectors. No fixed up
                // axis, so an arm passing through vertical cannot flip 180 degrees.
                var oldTransport=new Quaterniond().rotationTo(oldT,old);
                var newTransport=new Quaterniond().rotationTo(newT,current);
                previous=newTransport.mul(previous).mul(oldTransport.conjugate()).normalize();
                rotation=new Quaterniond().rotationAxis(rolls[i],current.x,current.y,current.z).mul(previous).normalize();
                if (rotation.dot(table[i-1].rotation)<0) rotation.set(-rotation.x,-rotation.y,-rotation.z,-rotation.w);
                // A short, thick section can fold even when the centreline is clear.
                // Bound the change of transported orientation per radius. Keep the
                // unconstrained parallel transport as the reference for the next slice.
                var prev=table[i-1].rotation;
                double length=a.segment(i), width=Math.max(a.radius(i-1),a.radius(i));
                double angle=2*Math.acos(Math.min(1,prev.dot(rotation)));
                double rate=angle*width/length;
                if (a.group()<4 && rate>.167) {
                    // A long falling wrist sweeps a larger angle than a root oscillation.
                    // Bound the nlerp peak 4*tan(angle/4), not just its mean angular rate.
                    double peak=4*Math.tan(angle*.25)*width/length;
                    double limited=.167+.066*Math.tanh((peak-.167)/.066);
                    double t=4*Math.atan(limited*length/(4*width))/angle;
                    prev.slerp(rotation,t,rotation);
                    if (rate>.42) previous.slerp(rotation,Math.min(.65,(rate-.42)/.20));
                } else if (rate>.20) {
                    double t=(.20+.075*Math.tanh((rate-.20)/.075))/rate;
                    prev.slerp(rotation,t,rotation);
                    previous.slerp(rotation,.50);
                }
            }
            table[i]=new Knot(a.point(i),next[i],rotation);
            if (i>=a.root()) {
                oldT=tangent(a,null,i);
                newT=tangent(a,next,i);
                if (i==a.root()) previous=new Quaterniond().rotationTo(oldT,newT);
            }
        }
    }

    private static Vector3d tangent(ArmPath a,Vector3d[] points,int i) {
        var p=points==null ? a.point(i):points[i];
        var t=new Vector3d(p).sub(points==null?a.point(i-1):points[i-1]).normalize();
        if (i<a.last()) t.add(new Vector3d(points==null?a.point(i+1):points[i+1]).sub(p).normalize()).normalize();
        if (!t.isFinite()) throw new IllegalArgumentException("Folded centreline");
        return t;
    }

    /** Same reference point, translated centreline and shortest quaternion blend as the vertex shader. */
    public Vector3d deform(StormRig.Skin skin,Vector3d position) {
        return deform(knots[skin.group()],skin,position);
    }

    private static Vector3d deform(Knot[] frames,StormRig.Skin skin,Vector3d position) {
        var a=frames[skin.first()];
        var b=frames[skin.first()+1];
        double w=skin.mix();
        var q=a.rotation.nlerp(b.rotation,w,new Quaterniond());
        position.fma(w-1,a.rest).fma(-w,b.rest);
        return q.transform(position).fma(1-w,a.next).fma(w,b.next);
    }

    public Vector3d transform(Vector3d point) { return root.transform(point).add(offset); }
    public Vector3d project(StormRig.Skin skin,Vector3d point) { return transform(deform(skin,point)); }
    public Vector3d toLocal(Vector3d point) { return root.transformInverse(point.sub(offset)); }

    /** Each eye is measured from the very same transformed material coordinates as the mesh. */
    public Vector3d eye(int i) {
        var h=rig.head(i);
        return eye(rig,h,knots[h.group()],root,offset);
    }

    private static Vector3d eye(StormRig rig,StormRig.Mount h,Knot[] table,Quaterniond root,Vector3dc offset) {
        // All three centre rays exit a stepped iris on its world +Z face, two original
        // lattice planes from the eye. A distance of two is still in glass on both sides.
        var p=h.local(0,0,2/h.forward().z());
        return root.transform(deform(table,rig.bind(h.group(),p.x,p.y,p.z),p)).add(offset);
    }

    public Vector3d forward(int i) {
        var h=rig.head(i);
        return forward(h,knots[h.group()],root);
    }

    private static Vector3d forward(StormRig.Mount h,Knot[] table,Quaterniond root) {
        return root.transform(table[1].rotation.transform(new Vector3d(h.forward()))).normalize();
    }

    /** Prospective head kinematics. Not a StormFrame, so this cannot be used
     * for clearance, surface contact, visibility or world-space hit tests. */
    static final class Preview {
        private final StormRig rig;
        private final StormRig.Mount h;
        private final Quaterniond root;
        private final Vector3d offset;
        private final Knot[] table;

        Preview(StormRig rig,StormScore.Pose pose,int index) {
            this.rig=rig;
            h=rig.head(index);
            root=StormRig.rotate(pose.yaw(),pose.pitch(),pose.roll());
            offset=new Vector3d(pose.dx(),pose.dy(),pose.dz());
            table=headKnots(h,pose.head(index));
        }

        Vector3dc offset() { return offset; }
        Vector3d eye() { return StormFrame.eye(rig,h,table,root,offset); }
        Vector3d forward() { return StormFrame.forward(h,table,root); }
        Vector3d projectFace(Vector3d p) {
            return root.transform(deform(table,new StormRig.Skin(h.group(),0,1),p)).add(offset);
        }
    }

    public void palette(int group,float[] dest) {
        var frames=knots[group];
        for (int i=0;i<frames.length;i++) {
            var f=frames[i];int n=i*16;
            dest[n]=(float)f.rotation.x; dest[n+1]=(float)f.rotation.y;
            dest[n+2]=(float)f.rotation.z; dest[n+3]=(float)f.rotation.w;
            dest[n+4]=(float)f.rest.x(); dest[n+5]=(float)f.rest.y(); dest[n+6]=(float)f.rest.z();
            dest[n+8]=(float)f.next.x(); dest[n+9]=(float)f.next.y(); dest[n+10]=(float)f.next.z();
        }
    }
}
