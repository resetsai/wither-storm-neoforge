package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Rest coordinates remain the exact curved authoring chart. Only the motion parameter is straight. */
public final class ArmPath {
    private final StormDesign.Arm arm;
    private final Vector3d[] raw,normal,rest;
    private final double[] length,along,radii;
    private final int root;
    private final double total;

    ArmPath(StormDesign.Arm arm,List<StormVolume.Point> points) {
        this.arm=arm;
        int n=points.size();
        raw=new Vector3d[n];
        normal=new Vector3d[n];
        length=new double[n];
        for (int i=0;i<n;i++) {
            var p=points.get(i);
            raw[i]=new Vector3d(p.x()+.5,p.y()+.5,p.z()+.5);
            if (i>0) {
                double d=raw[i].distance(raw[i-1]);
                if (!(d>0)) throw new IllegalArgumentException("Coincident path markers");
                length[i]=length[i-1]+d;
            }
        }
        total=length[n-1];
        for (int i=0;i<n;i++) {
            normal[i]=new Vector3d();
            if (i>0) normal[i].add(new Vector3d(raw[i]).sub(raw[i-1]).normalize());
            if (i+1<n) normal[i].add(new Vector3d(raw[i+1]).sub(raw[i]).normalize());
            if (normal[i].lengthSquared()<1e-8) throw new IllegalArgumentException("Reversing path");
            normal[i].normalize();
            length[i]/=total;
        }
        // Keep every authored corner. Extra stations split long straight runs, never cut the block grid.
        var samples=new ArrayList<Double>();
        samples.add(0.);
        int base=0;
        for (int i=1;i<n;i++) {
            int steps=(int)Math.ceil((length[i]-length[i-1])*22);
            for (int j=1;j<=steps;j++) {
                double at=j==steps ? length[i]:length[i-1]+(length[i]-length[i-1])*j/steps;
                if (base==0 && at>=arm.root()) {
                    if ((at-arm.root())*total > 0.28*arm.radii().get(i)
                            && (arm.root()-samples.getLast())*total > 0.28*arm.radii().get(i)) {
                        base=samples.size();
                        samples.add(arm.root());
                    } else base=samples.size();
                }
                samples.add(at);
            }
        }
        along=samples.stream().mapToDouble(Double::doubleValue).toArray();
        if (along.length>48 || base==0 || base>=along.length-2) throw new IllegalArgumentException("Invalid control count");
        root=base;
        rest=new Vector3d[along.length];
        radii=new double[along.length];
        for (int i=0;i<along.length;i++) {
            int j=interval(length,along[i]);
            double u=(along[i]-length[j])/(length[j+1]-length[j]);
            rest[i]=raw[j].lerp(raw[j+1],u,new Vector3d());
            radii[i]=arm.radii().get(j)*(1-u)+arm.radii().get(j+1)*u;
        }
    }

    private static int interval(double[] knots,double t) {
        int i=Arrays.binarySearch(knots,t);
        return Math.clamp(i<0?-i-2:i,0,knots.length-2);
    }

    public String id() { return arm.id(); }
    public int group() { return arm.index(); }
    public int size() { return rest.length; }
    public int last() { return rest.length-1; }
    public int root() { return root; }
    public double s(int i) { return along[i]; }
    public double radius(int i) { return radii[i]; }
    public double length() { return total; }
    public double reach() { return (1-along[root])*total; }
    public double segment(int end) { return (along[end]-along[end-1])*total; }
    public Vector3dc point(int i) { return rest[i]; }
    public Vector3d[] copy() {
        var result=new Vector3d[size()];
        for (int i=0;i<size();i++) result[i]=new Vector3d(rest[i]);
        return result;
    }

    private static double plane(double x,double y,double z,Vector3d base,Vector3d normal) {
        return (x-base.x)*normal.x+(y-base.y)*normal.y+(z-base.z)*normal.z;
    }

    /** Material coordinates use bisectors across bends. The nearer chord alone jumps at an inside elbow. */
    public double coordinate(double x,double y,double z) {
        double best=Double.POSITIVE_INFINITY,rawBest=best,s=0,rawS=0;
        double a=plane(x,y,z,raw[0],normal[0]);
        for (int j=1;j<raw.length;j++) {
            Vector3d p=raw[j-1],q=raw[j];
            double dx=q.x-p.x,dy=q.y-p.y,dz=q.z-p.z;
            double rx=x-p.x,ry=y-p.y,rz=z-p.z;
            double t=Math.clamp((dx*rx+dy*ry+dz*rz)/(dx*dx+dy*dy+dz*dz),0,1);
            double distance=Math.fma(rx-t*dx,rx-t*dx,Math.fma(ry-t*dy,ry-t*dy,(rz-t*dz)*(rz-t*dz)));
            double b=plane(x,y,z,q,normal[j]);
            if (distance<rawBest) {
                rawBest=distance;
                rawS=length[j-1]+t*(length[j]-length[j-1]);
            }
            if ((a>=0 || j==1) && (b<=0 || j==raw.length-1) && distance<best && a>b) {
                best=distance;
                s=length[j-1]+Math.clamp(a/(a-b),0,1)*(length[j]-length[j-1]);
            }
            a=b;
        }
        // A nearest-chord switch at an inside elbow can straddle the movable root.
        // Keep the continuous bisector chart all the way through the joint. The SVOL
        // parent contact vertices are checked against this same chart by StormArmAudit.
        return Double.isFinite(best)?s:rawS;
    }

    public double station(double s) {
        int j=interval(along,s);
        return j+Math.clamp((s-along[j])/(along[j+1]-along[j]),0,1);
    }

    static double smooth(double u) {
        u=Math.clamp(u,0,1);
        return u*u*u*(10+u*(6*u-15));
    }
}
