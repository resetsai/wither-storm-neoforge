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

    /** Package-private marker for centrelines already validated against speed, strain and Guard sweeps. */
    interface ValidatedControl extends Control {
        default boolean skipRelax(ArmPath path) { return true; }
    }

    private static final Vector3dc ZERO=new Vector3d();
    private record Knot(Vector3dc rest,Vector3dc next,Vector3dc mRest,Vector3dc mNext,Quaterniond rotation) {}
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
        var still=new Knot(ZERO,ZERO,ZERO,ZERO,new Quaterniond());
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
    public Vector3dc restStation(int group,int index) { return knots[group][index].rest; }
    public Vector3dc restTangent(int group,int index) { return knots[group][index].mRest; }
    public Vector3dc stationTangent(int group,int index) { return knots[group][index].mNext; }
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
        // Zero tangents keep span 0 (pivot), span 1 (rigid q around pivot), and span 2 (hinge) exact.
        table[0]=new Knot(h.pivot(),h.pivot(),ZERO,ZERO,new Quaterniond());
        table[1]=new Knot(h.pivot(),h.pivot(),ZERO,ZERO,q);
        table[2]=new Knot(h.hinge(),hinge,ZERO,ZERO,q);
        table[3]=new Knot(h.hinge(),hinge,ZERO,ZERO,jaw);
        return table;
    }

    private void arm(ArmPath a,Control control) {
        var next=a.copy();
        int n=a.size();
        var table=knots[a.group()]=new Knot[n];
        var rots=new Quaterniond[n];
        double[] rolls=new double[n];
        for (int i=a.root()+1;i<n && action!=null && !action.fixedArms();i++) {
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
        if (!(control instanceof ValidatedControl vc && vc.skipRelax(a)))
            CoupledCurvatureSolver.relax(a,next,rolls,CoupledCurvatureSolver.Budget.DEFAULT);
        var previous=new Quaterniond();
        Vector3d oldT=null,newT=null;
        for (int i=0;i<n;i++) {
            if (!next[i].isFinite() || i<=a.root() && next[i].distanceSquared(a.point(i))>1.e-24)
                throw new IllegalArgumentException("Invalid control or detached branch");
            if (i<=a.root()) next[i].set(a.point(i));
            if (i>0) {
                double ratio=next[i].distance(next[i-1])/a.segment(i);
                if (!(ratio>=.90 && ratio<=1.10)) throw new IllegalArgumentException("Segment strain outside limits");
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
                if (rotation.dot(rots[i-1])<0) rotation.set(-rotation.x,-rotation.y,-rotation.z,-rotation.w);
                // Minimal degenerate safety fallback if a non-converged synthetic pose still exceeds limits.
                var prev=rots[i-1];
                double length=a.segment(i), width=Math.max(a.radius(i-1),a.radius(i));
                double angle=2*Math.acos(Math.min(1.0,Math.abs(prev.dot(rotation))));
                double rate=angle*width/length;
                if (a.group()<4 && rate>.167) {
                    double peak=4*Math.tan(angle*.25)*width/length;
                    double limited=.167+.066*Math.tanh((peak-.167)/.066);
                    double t=4*Math.atan(limited*length/(4*width))/angle;
                    prev.slerp(rotation,t,rotation);
                } else if (rate>.20) {
                    double t=(.20+.075*Math.tanh((rate-.20)/.075))/rate;
                    prev.slerp(rotation,t,rotation);
                }
            }
            rots[i]=rotation;
            if (i>=a.root()) {
                oldT=tangent(a,null,i);
                newT=tangent(a,next,i);
                if (i==a.root()) previous=new Quaterniond().rotationTo(oldT,newT);
            }
        }
        // Per-station Catmull-Rom / one-sided chord tangents with bit-exact root clamp.
        for (int i=0;i<n;i++) {
            Vector3d mr, mn;
            if (i==0) {
                mr=new Vector3d(a.point(1)).sub(a.point(0));
                mn=new Vector3d(next[1]).sub(next[0]);
            } else if (i==n-1) {
                mr=new Vector3d(a.point(n-1)).sub(a.point(n-2));
                mn=new Vector3d(next[n-1]).sub(next[n-2]);
            } else {
                mr=new Vector3d(a.point(i+1)).sub(a.point(i-1)).mul(.5);
                mn=new Vector3d(next[i+1]).sub(next[i-1]).mul(.5);
            }
            if (i<=a.root()) mn.set(mr);
            table[i]=new Knot(a.point(i),next[i],mr,mn,rots[i]);
        }
    }

    private static Vector3d tangent(ArmPath a,Vector3d[] points,int i) {
        var p=points==null ? a.point(i):points[i];
        var t=new Vector3d(p).sub(points==null?a.point(i-1):points[i-1]).normalize();
        if (i<a.last()) t.add(new Vector3d(points==null?a.point(i+1):points[i+1]).sub(p).normalize()).normalize();
        if (!t.isFinite()) throw new IllegalArgumentException("Folded centreline");
        return t;
    }

    /**
     * Evaluate Cubic Hermite curve at w in [0,1].
     * {@code dest} must not alias {@code p0}, {@code m0}, {@code p1}, or {@code m1}.
     */
    public static Vector3d hermite(Vector3dc p0,Vector3dc m0,Vector3dc p1,Vector3dc m1,double w,Vector3d dest) {
        double w2=w*w, w3=w2*w;
        double h00=2*w3-3*w2+1, h10=w3-2*w2+w, h01=-2*w3+3*w2, h11=w3-w2;
        return dest.set(
            h00*p0.x()+h10*m0.x()+h01*p1.x()+h11*m1.x(),
            h00*p0.y()+h10*m0.y()+h01*p1.y()+h11*m1.y(),
            h00*p0.z()+h10*m0.z()+h01*p1.z()+h11*m1.z());
    }

    /**
     * Evaluate Cubic Hermite derivative H'(w) at w in [0,1].
     * {@code dest} must not alias {@code p0}, {@code m0}, {@code p1}, or {@code m1}.
     */
    public static Vector3d hermiteDeriv(Vector3dc p0,Vector3dc m0,Vector3dc p1,Vector3dc m1,double w,Vector3d dest) {
        double w2=w*w;
        double d00=6*w2-6*w, d10=3*w2-4*w+1, d01=-6*w2+6*w, d11=3*w2-2*w;
        return dest.set(
            d00*p0.x()+d10*m0.x()+d01*p1.x()+d11*m1.x(),
            d00*p0.y()+d10*m0.y()+d01*p1.y()+d11*m1.y(),
            d00*p0.z()+d10*m0.z()+d01*p1.z()+d11*m1.z());
    }

    /**
     * Exact de Casteljau / Hermite sub-curve Bézier control points for w in [lo, hi].
     * {@code b0..b3} must not alias any input ({@code p0}, {@code m0}, {@code p1}, {@code m1}) or each other.
     */
    public static void bezierSub(Vector3dc p0,Vector3dc m0,Vector3dc p1,Vector3dc m1,
                                 double lo,double hi,Vector3d b0,Vector3d b1,Vector3d b2,Vector3d b3) {
        double s=(hi-lo)/3.0;
        hermite(p0,m0,p1,m1,lo,b0);
        hermiteDeriv(p0,m0,p1,m1,lo,b1).mul(s).add(b0);
        hermite(p0,m0,p1,m1,hi,b3);
        hermiteDeriv(p0,m0,p1,m1,hi,b2).mul(-s).add(b3);
    }

    /** Same reference point, C1 Cubic Hermite centreline and shortest quaternion blend as the vertex shader. */
    public Vector3d deform(StormRig.Skin skin,Vector3d position) {
        return deform(knots[skin.group()],skin,position);
    }

    private static Vector3d deform(Knot[] frames,StormRig.Skin skin,Vector3d position) {
        var a=frames[skin.first()];
        var b=frames[skin.first()+1];
        double w=skin.mix();
        var q=a.rotation.nlerp(b.rotation,w,new Quaterniond());
        var rest=hermite(a.rest,a.mRest,b.rest,b.mRest,w,new Vector3d());
        var next=hermite(a.next,a.mNext,b.next,b.mNext,w,new Vector3d());
        if (q.w==1. && q.x==0. && q.y==0. && q.z==0.
                && rest.x()==next.x() && rest.y()==next.y() && rest.z()==next.z()) return position;
        return q.transform(position.sub(rest)).add(next);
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
            dest[n+4]=(float)f.rest.x(); dest[n+5]=(float)f.rest.y();
            dest[n+6]=(float)f.rest.z(); dest[n+7]=(float)f.mRest.x();
            dest[n+8]=(float)f.next.x(); dest[n+9]=(float)f.next.y();
            dest[n+10]=(float)f.next.z(); dest[n+11]=(float)f.mRest.y();
            dest[n+12]=(float)f.mNext.x(); dest[n+13]=(float)f.mNext.y();
            dest[n+14]=(float)f.mNext.z(); dest[n+15]=(float)f.mRest.z();
        }
    }
}
