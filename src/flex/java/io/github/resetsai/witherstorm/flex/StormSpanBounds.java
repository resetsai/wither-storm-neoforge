package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.lang.ref.WeakReference;
import org.joml.Matrix4fc;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Bounds each span by the closed domain of its *actual* station pairs.
 * The view and light may share the same world-local box, never a cull bit. */
final class StormSpanBounds {
    private static final class Scratch {
        final Vector3d center=new Vector3d(),a=new Vector3d();
        final Vector3d r0=new Vector3d(),r1=new Vector3d(),r2=new Vector3d(),r3=new Vector3d();
        final Vector3d n0=new Vector3d(),n1=new Vector3d(),n2=new Vector3d(),n3=new Vector3d();
        final Vector3d[] rc={r0,r1,r2,r3};
        final Vector3d[] nc={n0,n1,n2,n3};
        final Quaterniond q=new Quaterniond();
        // One weak handle per observed frame. A long-hidden page should not
        // pin a whole expired rig pose, nor should the scratch object pin it.
        WeakReference<StormFrame> last=new WeakReference<>(null);
    }
    private static final ThreadLocal<Scratch> LOCAL=ThreadLocal.withInitial(Scratch::new);
    // Grouping weights changes only the conservative bounds, never the vertices.
    // Each bucket includes all corners in the original 64^3 page using that
    // pair and weight range. A triangle can join different buckets, so combine
    // all boxes before testing a clip plane.
    private static final int BANDS=8;
    private static final class Bucket {
        final int key;
        double low=1,high,radius2;
        int lx=Integer.MAX_VALUE,ly=lx,lz=lx,hx=Integer.MIN_VALUE,hy=hx,hz=hx;
        Bucket(int key) { this.key=key; }
    }
    private record Cache(WeakReference<StormFrame> frame,boolean valid,
                         double x,double y,double z,double u,double v,double w) {}
    private final StormFrame rest;
    private final int family;
    private Bucket[] active=new Bucket[4];
    // Only live during one page's emission. The retained array is sparse.
    private Bucket[] lookup=new Bucket[StormRig.CAPACITY*BANDS];
    private int count;
    private volatile Cache cache;
    double x,y,z,u,v,w;

    StormSpanBounds(int family,StormFrame rest) {
        this.rest=rest;
        this.family=family;
    }

    private Bucket find(int key) {
        if (lookup[key]!=null) return lookup[key];
        if (count==active.length) active=java.util.Arrays.copyOf(active,count*2);
        return lookup[key]=active[count++]=new Bucket(key);
    }

    void finish() {
        lookup=null;
    }

    void include(StormRig.Skin k,int[] xyz) {
        int i=k.first();
        double t=(float)k.mix();
        int key=i*BANDS+Math.min(BANDS-1,(int)(t*BANDS));
        var bucket=find(key);
        bucket.low=Math.min(bucket.low,t);
        bucket.high=Math.max(bucket.high,t);
        bucket.lx=Math.min(bucket.lx,xyz[0]);bucket.hx=Math.max(bucket.hx,xyz[0]);
        bucket.ly=Math.min(bucket.ly,xyz[1]);bucket.hy=Math.max(bucket.hy,xyz[1]);
        bucket.lz=Math.min(bucket.lz,xyz[2]);bucket.hz=Math.max(bucket.hz,xyz[2]);
        var s=LOCAL.get();
        StormFrame.hermite(rest.restStation(family,i),rest.restTangent(family,i),
                rest.restStation(family,i+1),rest.restTangent(family,i+1),t,s.a);
        double x=xyz[0]-s.a.x;
        double y=xyz[1]-s.a.y;
        double z=xyz[2]-s.a.z;
        bucket.radius2=Math.max(bucket.radius2,x*x+y*y+z*z);
    }

    boolean update(StormFrame frame) {
        Cache box=resolve(frame);
        if (box==null || !box.valid()) return false;
        x=box.x();y=box.y();z=box.z();u=box.u();v=box.v();w=box.w();
        return true;
    }

    private Cache resolve(StormFrame frame) {
        Cache prev=cache;
        if (prev!=null && prev.frame()!=null && prev.frame().refersTo(frame)) return prev;
        if (count==0) return null;
        var s=LOCAL.get();
        if (!s.last.refersTo(frame)) s.last=new WeakReference<>(frame);
        WeakReference<StormFrame> ref=s.last;
        double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=-x0,y1=x1,z1=x1;
        for (int j=0;j<count;j++) {
            var bucket=active[j];
            int i=bucket.key/BANDS;
            double rx=.5*(bucket.hx-bucket.lx),ry=.5*(bucket.hy-bucket.ly),rz=.5*(bucket.hz-bucket.lz);
            double cx=bucket.hx-rx,cy=bucket.hy-ry,cz=bucket.hz-rz;
            double lo=bucket.low, hi=bucket.high;
            double t=.5*(lo+hi), dt=.5*(hi-lo);
            var p=frame.station(family,i);
            var p1=frame.station(family,i+1);
            var mp=frame.stationTangent(family,i);
            var mp1=frame.stationTangent(family,i+1);
            var r=rest.restStation(family,i);
            var r1=rest.restStation(family,i+1);
            var mr=rest.restTangent(family,i);
            var mr1=rest.restTangent(family,i+1);
            var q=frame.orientation(family,i);
            var q1=frame.orientation(family,i+1);
            double dot=Math.abs(q.dot(q1));
            if (!(dot>1e-4)) {
                Cache invalid=new Cache(ref,false,0,0,0,0,0,0);
                cache=invalid;
                return invalid; // Hemisphere choice may be ambiguous in float.
            }
            dot=Math.min(1,dot);
            var rot=s.q.set(q).nlerp(q1,t);
            // Exact de Casteljau / Hermite sub-curve Bézier control points for w in [lo, hi].
            // E(w) = next(w) - R_mid * rest(w) is a cubic Bézier curve bounded by its 4 control points.
            StormFrame.bezierSub(r,mr,r1,mr1,lo,hi,s.r0,s.r1,s.r2,s.r3);
            StormFrame.bezierSub(p,mp,p1,mp1,lo,hi,s.n0,s.n1,s.n2,s.n3);
            double ex0=Double.POSITIVE_INFINITY,ey0=ex0,ez0=ex0,ex1=-ex0,ey1=ex1,ez1=ex1;
            Vector3d[] rc=s.rc;
            Vector3d[] nc=s.nc;
            for (int c=0;c<4;c++) {
                rot.transform(s.a.set(rc[c]));
                double dx=nc[c].x-s.a.x, dy=nc[c].y-s.a.y, dz=nc[c].z-s.a.z;
                ex0=Math.min(ex0,dx); ex1=Math.max(ex1,dx);
                ey0=Math.min(ey0,dy); ey1=Math.max(ey1,dy);
                ez0=Math.min(ez0,dz); ez1=Math.max(ez1,dz);
            }
            // Rotation error relative to R_mid: |R(w)-R_mid|*|p-rest(w)|.
            // Since bucket.radius2 stores max |p - rest(w_p)|^2, bound |rest(w) - rest(w_p)|
            // conservatively by adding the diameter of the rest sub-curve Bézier hull.
            double restLoX=Math.min(Math.min(s.r0.x,s.r1.x),Math.min(s.r2.x,s.r3.x));
            double restHiX=Math.max(Math.max(s.r0.x,s.r1.x),Math.max(s.r2.x,s.r3.x));
            double restLoY=Math.min(Math.min(s.r0.y,s.r1.y),Math.min(s.r2.y,s.r3.y));
            double restHiY=Math.max(Math.max(s.r0.y,s.r1.y),Math.max(s.r2.y,s.r3.y));
            double restLoZ=Math.min(Math.min(s.r0.z,s.r1.z),Math.min(s.r2.z,s.r3.z));
            double restHiZ=Math.max(Math.max(s.r0.z,s.r1.z),Math.max(s.r2.z,s.r3.z));
            double dxR=restHiX-restLoX, dyR=restHiY-restLoY, dzR=restHiZ-restLoZ;
            double restDiam=Math.sqrt(dxR*dxR+dyR*dyR+dzR*dzR);
            var mid=rot.transform(s.center.set(cx,cy,cz));
            double turn=Math.min(2.,4*dt*Math.sqrt((1-dot)/(1+dot)));
            double guard=1.+turn*(Math.sqrt(bucket.radius2)+restDiam);
            var ex=rot.transform(s.a.set(rx,0,0));
            double X=Math.abs(ex.x),Y=Math.abs(ex.y),Z=Math.abs(ex.z);
            rot.transform(ex.set(0,ry,0));
            X+=Math.abs(ex.x);Y+=Math.abs(ex.y);Z+=Math.abs(ex.z);
            rot.transform(ex.set(0,0,rz));
            X+=Math.abs(ex.x)+guard;
            Y+=Math.abs(ex.y)+guard;
            Z+=Math.abs(ex.z)+guard;
            x0=Math.min(x0,mid.x+ex0-X);y0=Math.min(y0,mid.y+ey0-Y);z0=Math.min(z0,mid.z+ez0-Z);
            x1=Math.max(x1,mid.x+ex1+X);y1=Math.max(y1,mid.y+ey1+Y);z1=Math.max(z1,mid.z+ez1+Z);
        }
        double cx=.5*(x1+x0),cy=.5*(y1+y0),cz=.5*(z1+z0);
        double cu=x1-cx,cv=y1-cy,cw=z1-cz;
        Cache next=new Cache(ref,Double.isFinite(cx+cy+cz+cu+cv+cw),cx,cy,cz,cu,cv,cw);
        cache=next;
        return next;
    }

    private static boolean outside(Cache box,double a,double b,double c,double d) {
        return a*box.x()+b*box.y()+c*box.z()+d+Math.abs(a)*box.u()+Math.abs(b)*box.v()+Math.abs(c)*box.w() < -1.;
    }

    boolean visible(StormFrame frame,Matrix4fc m) {
        if (m==null) return true;
        Cache box=resolve(frame);
        if (box==null || !box.valid()) return true;
        double a=m.m03(),b=m.m13(),c=m.m23(),d=m.m33();
        if (Math.abs(d)>65536 || Math.abs(m.m30())>65536 || Math.abs(m.m31())>65536) return true;
        return !outside(box,a,b,c,d)
                && !outside(box,a+m.m00(),b+m.m10(),c+m.m20(),d+m.m30())
                && !outside(box,a-m.m00(),b-m.m10(),c-m.m20(),d-m.m30())
                && !outside(box,a+m.m01(),b+m.m11(),c+m.m21(),d+m.m31())
                && !outside(box,a-m.m01(),b-m.m11(),c-m.m21(),d-m.m31());
    }
}
