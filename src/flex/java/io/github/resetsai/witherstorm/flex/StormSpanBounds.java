package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.lang.ref.WeakReference;
import org.joml.Matrix4fc;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Bounds each span by the closed domain of its *actual* station pairs.
 * The view and light may share the same world-local box, never a cull bit. */
final class StormSpanBounds {
    private static final class Scratch {
        final Vector3d center=new Vector3d(),diff=new Vector3d(),a=new Vector3d();
        final Quaterniond q=new Quaterniond();
        // One weak handle per observed frame. A long-hidden page should not
        // pin a whole expired rig pose, nor should the scratch object pin it.
        WeakReference<StormFrame> last=new WeakReference<>(null);
    }
    private static final ThreadLocal<Scratch> LOCAL=ThreadLocal.withInitial(Scratch::new);
    private final double[] low=new double[StormRig.CAPACITY], high=new double[StormRig.CAPACITY];
    private final double[] radius2=new double[StormRig.CAPACITY];
    private final StormFrame rest;
    private final double cx,cy,cz,rx,ry,rz;
    private final int family;
    private long active;
    private WeakReference<StormFrame> cached;
    double x,y,z,u,v,w;
    private boolean valid;

    StormSpanBounds(Bounds b,int family,StormFrame rest) {
        this.rest=rest;
        this.family=family;
        rx=(b.x1()-b.x0())*.5;
        ry=(b.y1()-b.y0())*.5;
        rz=(b.z1()-b.z0())*.5;
        cx=b.x0()+rx;
        cy=b.y0()+ry;
        cz=b.z0()+rz;
        java.util.Arrays.fill(low,1.);
    }

    void include(StormRig.Skin k,int[] xyz) {
        int i=k.first();
        double t=(float)k.mix();
        active|=1L<<i;
        low[i]=Math.min(low[i],t);
        high[i]=Math.max(high[i],t);
        var a=rest.station(family,i);
        var b=rest.station(family,i+1);
        double x=xyz[0]-a.x()-(b.x()-a.x())*t;
        double y=xyz[1]-a.y()-(b.y()-a.y())*t;
        double z=xyz[2]-a.z()-(b.z()-a.z())*t;
        radius2[i]=Math.max(radius2[i],x*x+y*y+z*z);
    }

    boolean update(StormFrame frame) {
        if (cached!=null && cached.refersTo(frame)) return valid;
        valid=false;
        if (active==0) return false;
        var s=LOCAL.get();
        if (!s.last.refersTo(frame)) s.last=new WeakReference<>(frame);
        cached=s.last;
        double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=-x0,y1=x1,z1=x1;
        for (long bits=active;bits!=0;bits&=bits-1) {
            int i=Long.numberOfTrailingZeros(bits);
            double t=.5*(low[i]+high[i]), dt=.5*(high[i]-low[i]);
            var p=frame.station(family,i);
            var p1=frame.station(family,i+1);
            var r=rest.station(family,i);
            var r1=rest.station(family,i+1);
            var q=frame.orientation(family,i);
            var q1=frame.orientation(family,i+1);
            double dot=Math.abs(q.dot(q1));
            if (!(dot>1e-4)) return false; // Hemisphere choice may be ambiguous in float.
            dot=Math.min(1,dot);
            var rot=s.q.set(q).nlerp(q1,t);
            // Bound displacement from rotating about a moving station pair.
            // Linearize the translations exactly. The angular speed of shortest
            // unit-quaternion nlerp is at most 4*tan(angle/4) per unit weight.
            var mid=s.center.set(cx,cy,cz).sub(s.a.set(r).lerp(r1,t));
            rot.transform(mid).add(s.a.set(p).lerp(p1,t));
            var d=s.diff.set(r1).sub(r);
            rot.transform(d).negate().add(p1).sub(p);
            double turn=Math.min(2.,4*dt*Math.sqrt((1-dot)/(1+dot)));
            double guard=1.+turn*Math.sqrt(radius2[i]);
            var ex=rot.transform(s.a.set(rx,0,0));
            double X=Math.abs(ex.x),Y=Math.abs(ex.y),Z=Math.abs(ex.z);
            rot.transform(ex.set(0,ry,0));
            X+=Math.abs(ex.x);Y+=Math.abs(ex.y);Z+=Math.abs(ex.z);
            rot.transform(ex.set(0,0,rz));
            X+=Math.abs(ex.x)+guard+dt*Math.abs(d.x);
            Y+=Math.abs(ex.y)+guard+dt*Math.abs(d.y);
            Z+=Math.abs(ex.z)+guard+dt*Math.abs(d.z);
            x0=Math.min(x0,mid.x-X);y0=Math.min(y0,mid.y-Y);z0=Math.min(z0,mid.z-Z);
            x1=Math.max(x1,mid.x+X);y1=Math.max(y1,mid.y+Y);z1=Math.max(z1,mid.z+Z);
        }
        x=.5*(x1+x0);y=.5*(y1+y0);z=.5*(z1+z0);
        u=x1-x;v=y1-y;w=z1-z;
        valid=Double.isFinite(x+y+z+u+v+w);
        return valid;
    }

    private boolean outside(double a,double b,double c,double d) {
        return a*x+b*y+c*z+d+Math.abs(a)*u+Math.abs(b)*v+Math.abs(c)*w < -1.;
    }

    boolean visible(StormFrame frame,Matrix4fc m) {
        if (m==null || !update(frame)) return true;
        double a=m.m03(),b=m.m13(),c=m.m23(),d=m.m33();
        if (Math.abs(d)>65536 || Math.abs(m.m30())>65536 || Math.abs(m.m31())>65536) return true;
        return !outside(a,b,c,d)
                && !outside(a+m.m00(),b+m.m10(),c+m.m20(),d+m.m30())
                && !outside(a-m.m00(),b-m.m10(),c-m.m20(),d-m.m30())
                && !outside(a+m.m01(),b+m.m11(),c+m.m21(),d+m.m31())
                && !outside(a-m.m01(),b-m.m11(),c-m.m21(),d-m.m31());
    }
}
