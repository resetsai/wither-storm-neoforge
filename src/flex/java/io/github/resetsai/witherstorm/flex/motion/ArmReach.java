package io.github.resetsai.witherstorm.flex.motion;

import java.util.Objects;
import org.joml.Intersectiond;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** State of a single arm in model coordinates. Advance once per accepted game tick. */
public final class ArmReach {
    private static final double TOUCH=.01;

    public enum Phase { IDLE, REACHING, CONTACT, LIMIT, BLOCKED, RETURNING }

    /** Error measures tip distance, or worst station residual on return.
     *  InRange is only a directional upper bound. Reached verifies the actual tip. */
    public record Result(Phase phase,Vector3dc tip,double error,double maxMove,boolean inRange) {
        public boolean reached() { return phase==Phase.CONTACT; }
    }

    /** One moving capsule. Radius includes the conservative allowance for interpolation.
     *  This may be called repeatedly, so keep it read-only and do not retain its vectors. */
    @FunctionalInterface
    public interface Clearance {
        boolean clear(int end,Vector3dc oldA,Vector3dc oldB,Vector3dc newA,Vector3dc newB,double radius);
    }
    public static final Clearance OPEN=(i,a,b,c,d,r)->true;

    private final ArmPath path;
    private final boolean directed,giant;
    private final int root,tip;
    private final Vector3d[] pose,next,dir,steer,inertia,live,velocity;
    private final double[] length,goal,weight,cos,radius,cone,travel,pad;
    private final Vector3d work=new Vector3d(),edge=new Vector3d(),gap=new Vector3d(),aim=new Vector3d();
    private final Matrix3d metric=new Matrix3d();
    private final Vector3d lastAim=new Vector3d(),intent=new Vector3d();
    private final Vector3d goalAxis=new Vector3d(),pole=new Vector3d(),restAxis=new Vector3d();
    private boolean started,tracked,compact,home,redirect;
    private int lead=-1,retreat;
    private double turnout,curve;
    private double previousMove,baseError;

    public ArmReach(ArmPath path) { this(path,false); }

    ArmReach(ArmPath path,boolean directed) {
        this.directed=directed;
        this.path=Objects.requireNonNull(path);
        giant=directed && path.group()<=3;
        root=path.root();
        tip=path.last();
        int n=path.size();
        pose=path.copy();
        next=path.copy();
        dir=path.copy();
        steer=path.copy();
        inertia=path.copy();
        live=path.copy();
        velocity=path.copy();
        length=new double[n];
        goal=new double[n];
        weight=new double[n];
        cos=new double[n];
        radius=new double[n];
        cone=new double[n];
        travel=new double[n];
        pad=new double[n];
        for (int i=1;i<=tip;i++) {
            inertia[i].zero();
            velocity[i].zero();
            radius[i]=Math.max(path.radius(i-1),path.radius(i));
            dir[i].sub(path.point(i-1)).normalize();
            if (i<=root) continue;
            // Thicker and shorter segments turn less. Authored corners retain their
            // original range plus six degrees for the underlying motion score.
            double s=(path.s(i)-path.s(root))/(1-path.s(root));
            weight[i]=Math.min(1,.21+3.8*s);
            // The first free joint drives the chain. Retain mass at the shoulder without a dead zone.
            if (giant) weight[i]=.13+.87*ArmPath.smooth(s/.32);
            double bend=Math.min(.83,.84*Math.min(path.segment(i),path.segment(i-1))/path.radius(i-1));
            if (i==root+1) bend=Math.min(.50,bend);
            double limit=Math.max(dir[i].angle(dir[i-1])+.11,bend);
            cos[i]=Math.cos(limit);
            cone[i]=Math.min(Math.PI,cone[i-1]+limit);
        }
    }

    /** Reapply without ticking, for instance during an additional render pass. */
    public void apply(Vector3d[] points) {
        if (points.length!=pose.length) throw new IllegalArgumentException("Wrong arm");
        if (started) for (int i=root+1;i<=tip;i++) points[i].set(pose[i]);
    }

    /**
     * Arc-preserving interpolation between two successive accepted poses. The output must
     * be separate from both inputs. Angles and lengths are fitted in segment space, so
     * rotating a link cannot shorten the chain at an intermediate partial tick.
     */
    public static void interpolate(ArmPath path,Vector3dc[] a,Vector3dc[] b,double t,Vector3d[] out) {
        if (!(t>=0 && t<=1) || a.length!=path.size() || b.length!=path.size() || out.length!=path.size()
                || a==out || b==out) throw new IllegalArgumentException("Invalid interpolation");
        var chord=new Vector3d();
        for (int i=0;i<out.length;i++) {
            if (i<=path.root()) out[i].set(path.point(i));
            else {
                double d=a[i].distance(a[i-1])*(1-t)+b[i].distance(b[i-1])*t;
                chord.set(b[i]).sub(b[i-1]);
                out[i].set(a[i]).sub(a[i-1]).lerp(chord,t).normalize(d).add(out[i-1]);
            }
        }
    }

    /** Null target follows the live base pose. Speed is the maximum displacement of ANY station. */
    public Result tick(Vector3dc target,Vector3d[] points,double speed,Clearance clearance) {
        Objects.requireNonNull(clearance);
        if (!(speed>0 && Double.isFinite(speed)) || target!=null && (!target.isFinite()
                || !Double.isFinite(target.distance(pose[root]))) || points.length!=pose.length)
            throw new IllegalArgumentException("Invalid control");
        home=directed && target==null;
        compact=giant && target!=null;
        double restGap=readBase(points,target==null);
        boolean inside=target!=null && bound(target);
        // Send a turn down the chain once per large intent. Do not restart the
        // wave for a continuously moving target or a rejected trial.
        if (compact) {
            retreat=0;
            if (lead<0 || aim.distance(intent)>.12*path.reach()) {
                // A moving aim is continuous. A fresh, distant order after tracking
                // should bank away from its old velocity before building new speed.
                redirect=tracked;
                lead=aim.distance(pose[tip])>.10*path.reach() ? 0:13;
            } else if (lead<13) lead++;
            intent.set(aim);
        } else lead=-1;
        boolean idle=target==null && restGap<=speed && Math.min(restGap,baseError)<(directed ? .095:.025)*speed;
        boolean hold=inside && pose[tip].distance(target)<=TOUCH;
        if (target!=null && !hold) {
            steerTip(speed);
            for (int i=root+1;i<=tip;i++) {
                steer[i].sub(dir[i]).mul(.58).fma(.44,inertia[i]);
                steer[i].fma(-steer[i].dot(dir[i]),dir[i]);
                if (compact && lead<13) {
                    double u=(path.s(i)-path.s(root))/(1-path.s(root));
                    steer[i].mul(ArmPath.smooth((lead+3.-9*u)/5));
                }
            }
        }
        boolean accepted=false;
        double throttle=compact && lead<4 ? (redirect?.08:.15):.18;
        double max=Math.min(speed,previousMove+throttle*speed);
        double amount=1,moved=0;
        if (hold) {
            for (int i=root+1;i<=tip;i++) next[i].set(pose[i]);
            accepted=safe(clearance);
        } else if (idle) {
            for (int i=root+1;i<=tip;i++) next[i].set(points[i]);
            idle=safe(clearance);
            accepted=idle;
            if (idle) moved=restGap;
        }
        if (!idle && !hold) {
            // Near home the live score supplies the spacing. Keep the hard
            // swept clearance test even when the soft repulsion fades out.
            if (!home || restGap>speed*3) separate();
            if (inside && aim.distance(pose[tip])<Math.min(.5*speed,.014*path.reach())) refine();
            boolean filtered=false;
            for (int tries=0;tries<12;tries++) {
                moved=advance(amount);
                if (moved>max) amount*=.985*max/moved;
                else if (!filtered && easeTurn(amount,speed)) {
                    filtered=true;
                    amount=1;
                } else if (safe(clearance)) {
                    accepted=true;
                    break;
                } else amount*=.5;
            }
        }
        tracked=accepted && inside;
        if (tracked) lastAim.set(aim);
        if (!accepted) moved=0;
        restGap=0;
        for (int i=root+1;i<=tip;i++) {
            if (moved==0) inertia[i].zero();
            else inertia[i].set(next[i]).sub(next[i-1]).normalize().sub(dir[i]);
            if (accepted) velocity[i].set(next[i]).sub(pose[i]);
            else velocity[i].zero();
            if (accepted) pose[i].set(next[i]);
            restGap=Math.max(restGap,pose[i].distance(points[i]));
        }
        previousMove=moved;
        baseError=restGap;
        double error=target==null ? restGap : pose[tip].distance(target);
        Phase phase=!accepted ? Phase.BLOCKED : target==null ? (idle ? Phase.IDLE:Phase.RETURNING)
                : !inside ? Phase.LIMIT : error<=TOUCH ? Phase.CONTACT : Phase.REACHING;
        apply(points);
        return new Result(phase,new Vector3d(pose[tip]),error,moved,inside);
    }

    private double readBase(Vector3d[] points,boolean returning) {
        double restGap=0;
        for (int i=0;i<=tip;i++) {
            if (!points[i].isFinite() || i<=root && points[i].distanceSquared(path.point(i))>1.e-12)
                throw new IllegalArgumentException("Invalid base");
            if (i<=root) continue;
            double base=points[i].distance(points[i-1]);
            if (base<.96*path.segment(i)-1.e-8 || base>1.04*path.segment(i)+1.e-8)
                throw new IllegalArgumentException("Invalid base strain");
            if (!started) {
                pose[i].set(points[i]);
                live[i].set(points[i]).sub(points[i-1]).normalize();
            }
            restGap=Math.max(restGap,points[i].distance(pose[i]));
            length[i]=dir[i].set(pose[i]).sub(pose[i-1]).length();
            dir[i].div(length[i]);
            goal[i]=returning ? base : path.segment(i);
            // Follow the moving base with angular feed-forward instead of homing on a stale start pose.
            work.set(points[i]).sub(points[i-1]).div(base);
            if (returning) {
                steer[i].set(work).sub(dir[i]).mul(.20).fma(.44,inertia[i]);
                if (work.distanceSquared(live[i])<.01) steer[i].fma(.36,work).fma(-.36,live[i]);
                steer[i].fma(-steer[i].dot(dir[i]),dir[i]);
            }
            live[i].set(work);
        }
        if (home && giant) unfold(restGap);
        started=true;
        return restGap;
    }

    // Avoid folding the wrist back through a compressed arc when the live
    // tangent is nearly opposite. Fade an outward bias and smooth local turns.
    private void unfold(double restGap) {
        if (retreat==0) turnout=ArmPath.smooth((restGap/path.reach()-.20)/.32);
        double w=turnout*(1-ArmPath.smooth((retreat-6)/36.));
        if (retreat<42) retreat++;
        double tension=.22*ArmPath.smooth(restGap/(.25*path.reach()));
        if (w>0) work.set(path.group()==2 ? -.96:.70,-.06,path.group()==2 ? .33:.72).normalize();
        if (w>0) for (int i=root+1;i<=tip;i++) {
            var turn=edge.set(work).sub(dir[i]).mul(.20).fma(.44,inertia[i]);
            turn.fma(-turn.dot(dir[i]),dir[i]);
            steer[i].lerp(turn,w);
        }
        for (int i=root+1;i<=tip;i++) {
            work.set(dir[i-1]).add(dir[Math.min(tip,i+1)]);
            steer[i].fma(tension,work).fma(-tension*work.dot(dir[i]),dir[i]);
        }
    }

    // Support bound in the target direction. Each link has a cumulative steering cone.
    // The true range can be smaller due to self-clearance, obstacles or a curved approach.
    private boolean bound(Vector3dc target) {
        double d=aim.set(target).sub(pose[root]).length();
        if (d==0) { aim.set(target); return false; }
        double angle=dir[root].angle(aim),limit=path.reach();
        for (int i=root+1;i<=tip && cone[i]<angle;i++)
            limit-=path.segment(i)*(1-Math.cos(angle-cone[i]));
        if (d>limit) aim.mul(limit/d);
        aim.add(pose[root]);
        if (d>limit+1.e-7) return false;
        // A requested tip inside the immovable dock cannot be reached without crossing it.
        for (int j=1;j<=root;j++) {
            double along=work.set(target).sub(pose[j-1]).dot(dir[j]);
            work.fma(-Math.clamp(along,0,path.segment(j)),dir[j]);
            if (work.lengthSquared()<square(radius[j]+radius[tip])) return false;
        }
        return true;
    }

    // Each unit tangent admits the transverse component I-dd' of a displacement. Solve
    // the 3x3 tip-space system for all joints together. Tangent diffusion spreads flex.
    private void steerTip(double speed) {
        gap.set(aim).sub(pose[tip]);
        double distance=gap.length();
        gap.mul(Math.min(.27,.076*path.reach()/Math.max(distance,1.e-9)));
        // Feed forward only a continuous sweep. An abrupt retarget is a new intent,
        // not an extrapolation of the previous strike. Solve the steady angular servo
        // response v = .58 * (.27 + lead) * v + .44 * v for its feed-forward gain.
        if (tracked && lastAim.distance(aim)<.75*speed)
            gap.fma(.56/.58-.27,work.set(aim).sub(lastAim));
        double smooth=Math.min(.42,distance/path.reach()*1.8);
        // A straight chain cannot shorten to first order. Seed its null space with
        // the authored bend when compressing, rather than picking a random world axis.
        boolean seed=pose[tip].distance(pose[root])>.999*path.reach()
                && aim.distance(pose[root])<.998*path.reach();
        double arc=0,bias=0;
        if (compact) {
            double ratio=goalAxis.set(aim).sub(pose[root]).length()/path.reach();
            // A compressed arm needs a gentler arc across the joint cones.
            curve=.44+.06*ArmPath.smooth((ratio-.40)/.10);
            if (ratio>1.e-6) {
                goalAxis.normalize();
                pole.set(path.group()==2 ? -1:1,0,path.group()==2 ? .23:.85).normalize();
                pole.fma(-pole.dot(goalAxis),goalAxis);
                bias=Math.min(1,pole.length()*2)*Math.min(.13,1.3*distance/path.reach());
                if (bias>0) pole.normalize();
                // Approximate half-angle of a circular arc with this chord length.
                arc=Math.sqrt(6*Math.max(0,1-ratio))*(1+.24*(1-ratio));
            }
        }
        double damping=.00004*path.reach();
        double xx=damping,yy=damping,zz=damping,xy=0,xz=0,yz=0;
        for (int i=root+1;i<=tip;i++) {
            var d=dir[i];
            var v=steer[i].set(dir[i-1]).add(dir[Math.min(tip,i+1)]).mul(smooth*.5);
            if (seed) v.fma(.025/path.segment(i),work.set(path.point(i)).sub(path.point(i-1)));
            if (bias>0) {
                double s=(path.s(i)-path.s(root))/(1-path.s(root));
                double angle=arc*(1-2*s);
                double outer=ArmPath.smooth(s/.33);
                restAxis.set(path.point(i)).sub(path.point(i-1)).normalize();
                v.fma(bias*outer*Math.sin(angle),pole)
                    .fma(bias*(.27*(1-outer)+outer*Math.cos(angle)),goalAxis)
                    .fma(bias*.73*(1-outer),restAxis);
            }
            v.fma(-v.dot(d),d);
            gap.fma(-length[i],v).fma(length[i]-goal[i],d);
            double h=length[i]*weight[i];
            xx+=h*(1-d.x*d.x); yy+=h*(1-d.y*d.y); zz+=h*(1-d.z*d.z);
            xy-=h*d.x*d.y; xz-=h*d.x*d.z; yz-=h*d.y*d.z;
        }
        metric.set(xx,xy,xz,xy,yy,yz,xz,yz,zz).invert().transform(gap);
        for (int i=root+1;i<=tip;i++) {
            var d=dir[i];
            steer[i].fma(weight[i],gap).fma(1-weight[i]*gap.dot(d),d).normalize();
        }
    }

    // Joint cones can remove part of the predicted velocity. Near a sweep, share the
    // residual across the flexible portion, then run all the usual motion guards.
    private void refine() {
        if (directed) {
            // Reuse the local tip Jacobian before the usual speed and sweep checks.
            // These are trial chords, never an extra time step or a tip snap.
            for (int pass=0;pass<3;pass++) {
                advance(1);
                gap.set(aim).sub(next[tip]);
                if (gap.lengthSquared()<1.e-6) return;
                metric.transform(gap);
                for (int i=root+1;i<=tip;i++)
                    steer[i].set(next[i]).sub(next[i-1]).normalize().fma(weight[i],gap).sub(dir[i]);
            }
            return;
        }
        advance(1);
        gap.set(aim).sub(next[tip]).mul(1.2/path.reach());
        for (int i=root+1;i<=tip;i++)
            steer[i].set(next[i]).sub(next[i-1]).normalize().fma(weight[i],gap).sub(dir[i]);
    }

    // A reversal should turn through the previous motion rather than swapping velocity
    // instantly. Contact limits, segment lengths and clearance take precedence.
    private boolean easeTurn(double fraction,double speed) {
        double largest=0;
        for (int i=root+1;i<=tip;i++)
            largest=Math.max(largest,work.set(next[i]).sub(pose[i]).sub(velocity[i]).lengthSquared());
        double turn=compact && redirect && lead<8 ? .14:.24;
        if (largest<=square(turn*speed)) return false;
        double alpha=turn*speed/Math.sqrt(largest);
        for (int i=root+1;i<=tip;i++) {
            steer[i].set(next[i]).sub(next[i-1]).normalize().sub(dir[i]).mul(alpha).fma(1-alpha,inertia[i]);
            goal[i]=length[i]+fraction*(goal[i]-length[i]);
        }
        return true;
    }

    private double advance(double fraction) {
        double largest=0;
        edge.set(dir[root]);
        double bend=giant ? Math.cos(compact ? curve:.44):-1;
        for (int i=root+1;i<=tip;i++) {
            work.set(dir[i]).fma(fraction,steer[i]).normalize();
            double dot=work.dot(edge);
            // A live authored pose may start slightly beyond a local cone. Never force
            // it back inside in a single frame, and do not increase that excess.
            double coneLimit=Math.max(cos[i],bend);
            // Never strand a released arm outside the curvature of its live score.
            if (home) coneLimit=Math.min(coneLimit,live[i].dot(i==root+1?dir[root]:live[i-1]));
            double lower=Math.min(coneLimit,dir[i].dot(dir[i-1]));
            if (dot<lower) work.fma(-dot,edge).normalize(Math.sqrt(1-lower*lower)).fma(lower,edge);
            double len=length[i]+fraction*(goal[i]-length[i]);
            next[i].set(next[i-1]).fma(len,work);
            largest=Math.max(largest,next[i].distanceSquared(pose[i]));
            edge.set(work);
        }
        return Math.sqrt(largest);
    }

    // Project the relative velocity of nearby, non-neighbouring portions onto the
    // separating halfspace. Only intermediate tangents change, keeping the dock put.
    private void separate() {
        for (int i=root+1;i<=tip;i++) for (int j=1;j<i-1;j++) {
            double d=radius[i]+radius[j];
            double arc=(path.s(i-1)-path.s(j))*path.length();
            if (arc<1.25*d) continue;
            // Keep the square outer corners apart before the hard envelope test.
            if (giant && arc>=1.25*1.58*d) d*=1.62;
            var a=pose[i-1];var b=pose[i];var c=pose[j-1];var e=pose[j];
            double margin=d*1.5+path.reach()*.065;
            if (b.distanceSquared(e)>square(margin+path.segment(i)*1.04+path.segment(j)*1.04)) continue;
            double distance=Math.sqrt(Intersectiond.findClosestPointsLineSegments(a.x,a.y,a.z,b.x,b.y,b.z,
                    c.x,c.y,c.z,e.x,e.y,e.z,work,edge));
            if (distance>margin || distance<1.e-6) continue;
            double first=edge.distance(e)/c.distance(e), last=work.distance(a)/a.distance(b);
            var normal=work.sub(edge).div(distance);
            double closing=-.34*(distance-1.10*d),capacity=0;
            for (int k=Math.max(j,root+1);k<=i;k++) {
                double w=k==i ? last : k==j ? first : 1;
                closing-=w*length[k]*normal.dot(steer[k]);
                capacity+=length[k]*w*w*(1-square(normal.dot(dir[k])));
            }
            if (closing<=0 || capacity<=1.e-5) continue;
            double kick=closing/capacity;
            for (int k=Math.max(j,root+1);k<=i;k++) {
                double weight=kick*(k==i ? last : k==j ? first : 1);
                steer[k].fma(weight,normal).fma(-weight*normal.dot(dir[k]),dir[k]);
            }
        }
    }

    private boolean safe(Clearance check) {
        for (int i=root+1;i<=tip;i++) {
            double dot=dir[i].dot(work.set(next[i]).sub(next[i-1]).normalize());
            if (!(dot>=(giant ? .9953:.993))) return false;
            travel[i]=pose[i].distance(next[i]);
            // Normalising an interpolated chord deflects its endpoint by at most
            // length * (1 - cos(turn/2)). Sum along the chain for a safe swept radius.
            pad[i]=pad[i-1]+1.04*path.segment(i)*(1-Math.sqrt(Math.min(1,(1+dot)*.5)));
        }
        for (int i=root+1;i<=tip;i++) {
            for (int j=1;j<i-1;j++) {
                double d=radius[i]+radius[j];
                // Nearby links form the same thick tube and necessarily share volume.
                // Still reject centreline crossings and tight local reversals.
                double along=(path.s(i-1)-path.s(j))*path.length();
                if (along<1.25*d) d=.2*along;
                d+=pad[i]-pad[j-1];
                var a=next[i-1];var b=next[i];var c=next[j-1];var e=next[j];
                double bound=d+Math.max(travel[i-1],travel[i])+Math.max(travel[j-1],travel[j]);
                if (b.distanceSquared(e)>square(bound+(path.segment(i)+path.segment(j))*1.04)) continue;
                double sep=Intersectiond.findClosestPointsLineSegments(a.x,a.y,a.z,b.x,b.y,b.z,
                        c.x,c.y,c.z,e.x,e.y,e.z,work,edge);
                if (sep>bound*bound) continue;
                if (sep<d*d) return false;
                var n=work.sub(edge).normalize();
                if (Math.min(n.dot(pose[i-1]),n.dot(pose[i]))-
                        Math.max(n.dot(pose[j-1]),n.dot(pose[j]))<d) return false;
            }
        }
        if (check!=OPEN) for (int i=root+1;i<=tip;i++)
            if (!check.clear(i,pose[i-1],pose[i],next[i-1],next[i],radius[i]+pad[i])) return false;
        return true;
    }

    private static double square(double x) { return x*x; }
}
