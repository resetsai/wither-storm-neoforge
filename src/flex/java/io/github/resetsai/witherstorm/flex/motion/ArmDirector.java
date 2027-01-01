package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Objects;
import org.joml.Intersectiond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** One instance per animated rig. Owns manual intent and accepted centrelines, never terrain. */
public final class ArmDirector {
    private static final int GROUPS=21;
    private static final double TRACK=.032;
    private final StormRig rig;
    private final Task[] tasks=new Task[GROUPS];
    private StormFrame last;
    private Guard guard;

    private static final class Task {
        final ArmPath path;
        ArmReach solver;
        Vector3d target;
        final Vector3d[] old,now;
        ArmReach.Result state;
        String reason="";
        String retreat;
        boolean finished;
        boolean onScore=true;

        Task(ArmPath path) {
            this.path=path;
            old=path.copy();
            now=path.copy();
        }

        void seed(Vector3d[] points) {
            solver=new ArmReach(path,true);
            solver.tick(null,points,TRACK*path.reach(),ArmReach.OPEN);
        }

        void start(StormFrame accepted,StormFrame base) {
            int g=path.group();
            for (int i=0;i<path.size();i++) {
                old[i].set(accepted.station(g,i));
                now[i].set(base.station(g,i));
            }
            if (solver==null) seed(old);
            reason="";
        }
    }

    public ArmDirector(StormRig rig) { this.rig=Objects.requireNonNull(rig); }

    private ArmPath path(int g) {
        if (g<0 || g>=GROUPS || rig.arm(g)==null) throw new IllegalArgumentException("未知触手组 "+g);
        return rig.arm(g);
    }

    /** Target is (world - origin) * divisor. The changing body pose is inverted every tick. */
    public void set(int group,Vector3dc target) {
        var path=path(group);
        if (target==null || !target.isFinite() || !Double.isFinite(target.lengthSquared()))
            throw new IllegalArgumentException("触手目标坐标无效");
        if (tasks[group]==null) tasks[group]=new Task(path);
        var task=tasks[group];
        if (task.target==null || task.target.distance(target)>.06*path.reach()) task.retreat=null;
        task.target=new Vector3d(target);
        task.finished=false;
    }

    public void clear(int group) {
        path(group);
        if (tasks[group]!=null) tasks[group].target=null;
    }

    public void clear() {
        for (var task:tasks) if (task!=null) task.target=null;
    }

    public boolean active() {
        for (var task:tasks) if (task!=null && !task.finished) return true;
        return false;
    }

    public boolean active(int group) {
        return group>=0 && group<GROUPS && tasks[group]!=null && !tasks[group].finished;
    }

    /** Includes the final return frame, so observers can interpolate all the way home. */
    public boolean controlled(int group) { return result(group)!=null; }

    public ArmReach.Result result(int group) {
        var t=group>=0 && group<GROUPS ? tasks[group]:null;
        return t==null ? null:t.state;
    }

    public String reason(int group) {
        return controlled(group) ? tasks[group].reason:"";
    }

    public Vector3dc target(int group) {
        return !active(group) || tasks[group].target==null ? null:new Vector3d(tasks[group].target);
    }

    private static Vector3d[] copy(Vector3d[] points) {
        var out=new Vector3d[points.length];
        for (int i=0;i<out.length;i++) out[i]=new Vector3d(points[i]);
        return out;
    }

    public Vector3d[] previous(int group) { return controlled(group) ? copy(tasks[group].old):null; }
    public Vector3d[] current(int group) { return controlled(group) ? copy(tasks[group].now):null; }

    /** Tables use actual model group numbers. A null row leaves that arm on the score. */
    public static StormFrame.Control interpolate(Vector3dc[][] old,Vector3dc[][] next,double partial) {
        if (!(partial>=0 && partial<=1)) throw new IllegalArgumentException("触手补间时间无效");
        return new StormFrame.ValidatedControl() {
            @Override public boolean skipRelax(ArmPath path) {
                int g=path.group();
                return next!=null && g<next.length && next[g]!=null;
            }
            @Override public void solve(ArmPath path,Vector3d[] out) {
                int g=path.group();
                if (next==null || g>=next.length || next[g]==null) return;
                Vector3dc[] b=next[g],a=old==null || g>=old.length || old[g]==null ? b:old[g];
                validate(path,a);
                if (b!=a) validate(path,b);
                if (a==b || partial==0 || partial==1) {
                    var use=partial==0 ? a:b;
                    for (int i=path.root()+1;i<out.length;i++) out[i].set(use[i]);
                } else {
                    var dir=new Vector3d();
                    var step=new Vector3d();
                    for (int i=path.root()+1;i<out.length;i++) {
                        if (dir.set(a[i]).sub(a[i-1]).dot(step.set(b[i]).sub(b[i-1]))<=0)
                            throw new IllegalArgumentException("触手补间姿态反转");
                    }
                    ArmReach.interpolate(path,a,b,partial,out);
                }
            }
        };
    }

    private static void validate(ArmPath path,Vector3dc[] samples) {
        if (samples.length!=path.size()) throw new IllegalArgumentException("错误的触手站点数");
        for (int i=0;i<samples.length;i++) {
            var v=samples[i];
            if (v==null || !v.isFinite() || i<=path.root() && v.distanceSquared(path.point(i))>1.e-6
                    || i>path.root() && Math.abs(v.distance(samples[i-1])/path.segment(i)-1)>.0401)
                throw new IllegalArgumentException("无效的触手姿态");
        }
    }

    private void apply(ArmPath path,Vector3d[] points) {
        var t=tasks[path.group()];
        if (t!=null) for (int i=path.root()+1;i<path.size();i++) points[i].set(t.now[i]);
    }

    /** Advance exactly once. Reuse the returned immutable frame for all hits in this tick. */
    public StormFrame update(StormScore.Pose action) {
        var base=rig.frame(action);
        for (int g=0;g<GROUPS;g++) if (tasks[g]!=null && tasks[g].finished) tasks[g]=null;
        if (!active()) {
            guard=null;
            return last=base;
        }
        var accepted=last==null ? base:last;
        if (guard==null) guard=new Guard(rig);
        guard.heads(accepted,base);
        for (var p:rig.arms()) {
            var t=tasks[p.group()];
            if (t!=null) t.start(accepted,base);
            guard.occupy(p,accepted,t==null ? base:null,null);
        }
        // Model order, not command order, decides priority. Later arms also check
        // the whole accepted sweep of earlier arms, even on a surface rejection.
        for (var t:tasks) if (t!=null) {
            var p=t.path;
            var target=t.target==null ? null:base.toLocal(new Vector3d(t.target));
            guard.moving=t;
            guard.pursuing=target!=null;
            guard.interference=null;
            var denial=target==null ? null:guard.denial(target);
            if (target!=null && denial==null && t.retreat!=null) {
                denial=ArmReach.Phase.BLOCKED;
                t.reason=t.retreat;
            }
            if (denial==null) t.state=t.solver.tick(target,t.now,TRACK*p.reach(),guard);
            else {
                // Invalid intents do not drive into a fixed dock or towards a far-away
                // point. Follow the live score again while retrying the intent.
                var reason=t.reason;
                guard.pursuing=false;
                var home=t.solver.tick(null,t.now,TRACK*p.reach(),guard);
                if (home.phase()==ArmReach.Phase.IDLE) t.retreat=null;
                if (home.phase()==ArmReach.Phase.BLOCKED) t.state=home;
                else {
                    t.reason=reason;
                    t.state=new ArmReach.Result(denial,home.tip(),0,home.maxMove(),false);
                }
            }
            // A smaller step may still pass after a trial hits a moving limb.
            // Yield before that limb can run into a stationary end of travel.
            if (guard.interference!=null) t.retreat=guard.interference+"，退回后重试";
            guard.occupy(p,accepted,null,t.now);
        }
        StormFrame.Control directorControl=new StormFrame.ValidatedControl() {
            @Override public boolean skipRelax(ArmPath path) {
                int g=path.group();
                if (g<0 || g>=tasks.length) return false;
                return tasks[g]!=null;
            }
            @Override public void solve(ArmPath path,Vector3d[] points) { apply(path,points); }
        };
        var result=rig.frame(action,directorControl);
        boolean rebuild=false;
        for (var t:tasks) if (t!=null) {
            var p=t.path;
            int g=p.group();
            var state=t.state;
            var phase=state.phase();
            double moved=state.maxMove();
            // Keep a little extra surface margin to turn the smaller arms home.
            double margin=g>=4 && t.target!=null && t.retreat==null ? .215:.16;
            if (!surface(p,result,margin)) {
                t.retreat="截面转动过大，退回后重试";
                for (int i=0;i<p.size();i++) t.now[i].set(t.old[i]);
                t.seed(t.now);
                phase=ArmReach.Phase.BLOCKED;
                t.reason="截面转动过大";
                moved=0;
                rebuild=true;
            }
            var tip=base.transform(new Vector3d(t.now[p.last()]));
            double error=t.target==null ? 0:tip.distance(t.target);
            t.onScore=true;
            for (int i=p.root()+1;i<p.size();i++) {
                var live=base.station(g,i);
                if (!t.now[i].equals(live)) t.onScore=false;
                if (t.target==null) error=Math.max(error,t.now[i].distance(live));
            }
            if (phase==ArmReach.Phase.CONTACT && error>.01) phase=ArmReach.Phase.REACHING;
            t.finished=t.target==null && phase==ArmReach.Phase.IDLE;
            if (phase==ArmReach.Phase.LIMIT) t.reason="目标超过当前可达范围或进入固定根部";
            else if (phase!=ArmReach.Phase.BLOCKED) t.reason="";
            else if (t.reason.isEmpty()) t.reason="触手自身净空不足";
            t.state=new ArmReach.Result(phase,tip,error,moved,state.inRange());
        }
        return last=rebuild ? rig.frame(action,directorControl):result;
    }

    // Reject a rotated cross-section whose normal no longer supports the displaced
    // chord. Include the maximum derivative of normalized quaternion interpolation.
    private static boolean surface(ArmPath p,StormFrame f,double margin) {
        int g=p.group();
        var rest=new Vector3d();
        var delta=new Vector3d();
        var axis=new Vector3d();
        for (int i=p.root()+1;i<p.size();i++) {
            var a=f.orientation(g,i-1);
            var b=f.orientation(g,i);
            double angle=2*Math.acos(Math.min(1,Math.abs(a.dot(b))));
            rest.set(p.point(i)).sub(p.point(i-1)).normalize();
            delta.set(f.station(g,i)).sub(f.station(g,i-1));
            double forward=Math.min(a.transform(rest,axis).dot(delta),b.transform(rest,axis).dot(delta));
            double turn=4*Math.tan(.25*angle)*width(p,i);
            if (!(forward-turn>margin*p.segment(i))) return false;
        }
        return true;
    }

    private static double width(ArmPath p,int i) {
        return Math.max(p.radius(i-1),p.radius(i))*(p.group()<16 ? 1.58:2);
    }

    /** Mid-tick proxy padded by half the maximum endpoint motion. */
    private static final class Capsule {
        final Vector3d a=new Vector3d(),b=new Vector3d();
        final Vector3d u=new Vector3d(),v=new Vector3d(),w=new Vector3d(),z=new Vector3d();
        double width,r,loX,loY,loZ,hiX,hiY,hiZ;
        boolean staged;

        void sweep(Vector3dc u,Vector3dc v,Vector3dc w,Vector3dc z,double radius) {
            this.u.set(u); this.v.set(v); this.w.set(w); this.z.set(z);
            width=radius;
            u.lerp(w,.5,a);
            v.lerp(z,.5,b);
            r=radius+.5*Math.max(u.distance(w),v.distance(z));
            loX=Math.min(a.x,b.x)-r; hiX=Math.max(a.x,b.x)+r;
            loY=Math.min(a.y,b.y)-r; hiY=Math.max(a.y,b.y)+r;
            loZ=Math.min(a.z,b.z)-r; hiZ=Math.max(a.z,b.z)+r;
        }

        // Slot zero holds only the union of the link bounds for the broad phase.
        void cover(Capsule[] row) {
            loX=loY=loZ=Double.POSITIVE_INFINITY;
            hiX=hiY=hiZ=Double.NEGATIVE_INFINITY;
            for (int i=1;i<row.length;i++) {
                var h=row[i];
                loX=Math.min(loX,h.loX); hiX=Math.max(hiX,h.hiX);
                loY=Math.min(loY,h.loY); hiY=Math.max(hiY,h.hiY);
                loZ=Math.min(loZ,h.loZ); hiZ=Math.max(hiZ,h.hiZ);
            }
        }

        boolean overlaps(Capsule q) {
            return hiX>q.loX && hiY>q.loY && hiZ>q.loZ && loX<q.hiX && loY<q.hiY && loZ<q.hiZ;
        }

        // A separating plane can prove a tangential slide or retreat safe, even
        // if the (fatter) circumsphere of the sweep touches the other arm.
        boolean separated(Capsule q,Vector3d x,Vector3d y) {
            double gap=Intersectiond.findClosestPointsLineSegments(a.x,a.y,a.z,b.x,b.y,b.z,
                    q.a.x,q.a.y,q.a.z,q.b.x,q.b.y,q.b.z,x,y);
            if (gap>=(r+q.r)*(r+q.r)) return true;
            if (gap<=1.e-12) return false;
            var n=x.sub(y).normalize();
            double before=Math.max(q.u.dot(n),q.v.dot(n));
            double after=Math.max(q.w.dot(n),q.z.dot(n));
            // Preserve separation if an earlier proposal later fails the skin test.
            return Math.min(u.dot(n),v.dot(n))-before>=width+q.width
                    && Math.min(w.dot(n),z.dot(n))-(q.staged ? Math.max(before,after):after)>=width+q.width;
        }

        StormVolume.Bounds bounds() {
            return new StormVolume.Bounds((int)Math.floor(loX),(int)Math.floor(loY),(int)Math.floor(loZ),
                    (int)Math.ceil(hiX),(int)Math.ceil(hiY),(int)Math.ceil(hiZ));
        }
    }

    private static final class Guard implements ArmReach.Clearance,StormVolume.BoxConsumer {
        final StormRig rig;
        final StormVolume volume;
        final Capsule[][] occupied=new Capsule[GROUPS][];
        final Capsule candidate=new Capsule();
        final Vector3d x=new Vector3d(),y=new Vector3d();
        Task moving;
        String interference;
        boolean blocked,pursuing;
        StormFrame base;
        final Capsule[] self=new Capsule[StormRig.CAPACITY];

        Guard(StormRig rig) {
            this.rig=rig;
            volume=rig.design().volume();
            for (int i=1;i<self.length;i++) self[i]=new Capsule();
            for (var p:rig.arms()) {
                var slots=occupied[p.group()]=new Capsule[p.size()];
                for (int i=0;i<p.size();i++) slots[i]=new Capsule();
            }
            for (int g=10;g<16;g++) {
                var slots=occupied[g]=new Capsule[volume.groups().get(g).path().size()];
                for (int i=0;i<slots.length;i++) slots[i]=new Capsule();
            }
        }

        void heads(StormFrame last,StormFrame current) {
            base=current;
            for (int g=10;g<16;g++) {
                var points=volume.groups().get(g).path();
                Vector3d a=null,b=null;
                for (int i=0;i<points.size();i++) {
                    var p=points.get(i);
                    var skin=rig.bind(g,p.x(),p.y(),p.z());
                    var u=last.deform(skin,new Vector3d(p.x(),p.y(),p.z()));
                    var v=current.deform(skin,new Vector3d(p.x(),p.y(),p.z()));
                    if (i>0) occupied[g][i].sweep(a,u,b,v,(g&1)==0?150:130);
                    a=u; b=v;
                }
                occupied[g][0].cover(occupied[g]);
            }
        }

        void occupy(ArmPath p,StormFrame accepted,StormFrame base,Vector3d[] now) {
            int g=p.group();
            double pad=0;
            for (int i=1;i<p.size();i++) {
                var a=accepted.station(g,i-1);var b=accepted.station(g,i);
                var c=now!=null ? now[i-1]:base!=null ? base.station(g,i-1):a;
                var d=now!=null ? now[i]:base!=null ? base.station(g,i):b;
                if (now!=null && i>p.root()) {
                    double dot=x.set(b).sub(a).normalize().dot(y.set(d).sub(c).normalize());
                    pad+=1.04*p.segment(i)*(1-Math.sqrt(Math.clamp(.5*(1+dot),0,1)));
                }
                occupied[g][i].sweep(a,b,c,d,width(p,i)+pad);
                occupied[g][i].staged=now!=null;
            }
            occupied[g][0].cover(occupied[g]);
        }

        ArmReach.Phase denial(Vector3dc target) {
            var p=moving.path;
            double radius=width(p,p.last());
            for (int j=1;j<=p.root();j++) {
                var a=p.point(j-1);var b=p.point(j);
                double t=Math.clamp(x.set(target).sub(a).dot(y.set(b).sub(a))/y.lengthSquared(),0,1);
                if (x.fma(-t,y).lengthSquared()<square(radius+width(p,j))) return ArmReach.Phase.LIMIT;
            }
            candidate.sweep(target,target,target,target,radius);
            for (int g=10;g<16;g++) for (int j=1;j<occupied[g].length;j++) {
                var h=occupied[g][j];
                if (candidate.overlaps(h) && !candidate.separated(h,x,y)) {
                    moving.reason="目标位于头部活动区";
                    return ArmReach.Phase.BLOCKED;
                }
            }
            if (target.distance(p.point(p.root()))>p.reach()) return ArmReach.Phase.LIMIT;
            // Only the occupied capsules of this tick count. A shared point
            // remains assigned and is retried when the other arm moves away.
            for (int g=2;g<GROUPS;g++) if (g!=p.group() && (g<10 || g>=16)) {
                var row=occupied[g];
                if (!candidate.overlaps(row[0])) continue;
                for (int i=1;i<row.length;i++) if (candidate.overlaps(row[i]) && !candidate.separated(row[i],x,y)) {
                    moving.reason="目标处有触手 "+g+" 经过，等待腾空";
                    return ArmReach.Phase.BLOCKED;
                }
            }
            if (!outsideBody()) {
                moving.reason="目标位于主躯或内腔壁面";
                return ArmReach.Phase.BLOCKED;
            }
            return null;
        }

        private boolean reject(String why) {
            moving.reason=why;
            return false;
        }

        @Override public boolean clear(int i,Vector3dc a,Vector3dc b,Vector3dc c,Vector3dc d,double radius) {
            var p=moving.path;
            double pad=radius-Math.max(p.radius(i-1),p.radius(i));
            double reserve=pursuing ? (p.group()<16 ? .04:.09)*Math.max(p.radius(i-1),p.radius(i)):0;
            double r=width(p,i)+pad+reserve;
            var link=self[i];
            // The solver checks nominal self-clearance. For distant sections also
            // cover square corners, using the earlier links of this same trial.
            link.sweep(a,b,c,d,r);
            for (int j=1;j<i-1;j++) {
                double arc=(p.s(i-1)-p.s(j))*p.length();
                if (arc<(p.group()<16 ? 1.25:1.6)*(width(p,i)+width(p,j))) continue;
                var other=j<=p.root() ? occupied[p.group()][j]:self[j];
                if (link.overlaps(other) && !link.separated(other,x,y)) {
                    // Oversized corner proxies can touch on the unmodified score.
                    // Inherit only that same pair's exact passive sweep. The solver
                    // has already tested nominal self-clearance unconditionally.
                    if (pursuing || !moving.onScore || !followsScore(link,i) || !followsScore(other,j))
                        return reject("触手自身净空不足");
                }
            }
            for (int g=2;g<GROUPS;g++) if (g!=p.group()) {
                var row=occupied[g];
                if (!link.overlaps(row[0])) continue;
                for (int j=1;j<row.length;j++) if (link.overlaps(row[j])) {
                    if (!link.separated(row[j],x,y)) {
                        String why=g>=10 && g<16 ? "进入头部活动区":"与触手 "+g+" 的扫掠范围相交";
                        if (pursuing) interference=why;
                        return reject(why);
                    }
                }
            }

            // The ball cap at the root would extend well inside the socket. Taper
            // only that cap while keeping the full section outside the attachment.
            double start=(p.s(i-1)-p.s(p.root()))*p.length();
            double proxy=width(p,i);
            double shell=Math.min(proxy,.76*p.radius(p.root())+.58*start)+pad+reserve*Math.min(1,start/(2*proxy));
            candidate.sweep(a,b,c,d,shell);
            if (!outsideBody()) return reject("进入主躯或内腔壁面");
            // In the narrow inner cavity, leave a corridor towards the live pose.
            if (pursuing && p.group()>=16) {
                int g=p.group();
                candidate.sweep(c,d,base.station(g,i-1),base.station(g,i),shell);
                if (!outsideBody()) return reject("内腔退路不足");
            }
            return true;
        }

        private boolean followsScore(Capsule link,int i) {
            int g=moving.path.group();
            return link.w.equals(base.station(g,i-1)) && link.z.equals(base.station(g,i));
        }

        private boolean outsideBody() {
            blocked=false;
            var bounds=candidate.bounds();
            volume.forGroup(0,bounds,this);
            if (!blocked) volume.forGroup(1,bounds,this);
            return !blocked;
        }

        private static double square(double v) { return v*v; }

        private static double gap(double x,int low,int high) {
            return x-Math.clamp(x,low,high);
        }

        @Override public void accept(int x0,int y0,int z0,int x1,int y1,int z1,int state,int group) {
            var h=candidate;
            if (blocked || x0>=h.hiX || y0>=h.hiY || z0>=h.hiZ || x1<=h.loX || y1<=h.loY || z1<=h.loZ) return;
            // A closest point on an interior chord projects orthogonally to the
            // line. Inflate the sample sphere by the square of half the spacing.
            int n=Math.max(1,(int)Math.ceil(h.a.distance(h.b)*2/h.r));
            double margin=Math.max(h.u.distanceSquared(h.v),h.w.distanceSquared(h.z))*.25/(n*n);
            double m=square(h.r)+margin;
            for (int i=0;i<=n;i++) {
                double t=(double)i/n;
                var v=h.a.lerp(h.b,t,x);
                var normal=y.set(gap(v.x,x0,x1),gap(v.y,y0,y1),gap(v.z,z0,z1));
                if (normal.lengthSquared()>=m) continue;
                normal.normalize();
                double support=(normal.x>=0?x1:x0)*normal.x+(normal.y>=0?y1:y0)*normal.y+(normal.z>=0?z1:z0)*normal.z;
                double before=h.u.lerp(h.v,t,x).dot(normal);
                double after=h.w.lerp(h.z,t,x).dot(normal);
                if (!(Math.min(before,after)>=support+Math.sqrt(square(h.width)+margin))) {
                    blocked=true;
                    return;
                }
            }
        }
    }
}
