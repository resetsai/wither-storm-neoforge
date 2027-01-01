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
    private final double[] length,along,radii,planeScale;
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
        // In the rear chamber the authored wrist turns 72° then 56° in
        // adjacent spans. Exact bisectors crowd the inner face of that hook.
        // Share the turn across three stations, leaving the socket untouched.
        planeScale=new double[n];
        Arrays.fill(planeScale,1);
        var original=normal.clone();
        var blendWeight=new double[n];
        for (int j=1;j<n-1;j++) {
            double weight=bendBlend(raw,j);
            if (weight<=0) continue;
            for (int i=Math.max(1,j-2);i<=Math.min(n-2,j+2);i++) {
                if (length[i-1]<=arm.root()) continue;
                if (weight>blendWeight[i]) blendWeight[i]=weight;
            }
        }
        for (int i=1;i<n-1;i++) if (blendWeight[i]>0) {
            var joint=new Vector3d(original[i]).add(original[i-1]).add(original[i+1]);
            if (joint.lengthSquared()>1.e-8) {
                joint.normalize();
                if (blendWeight[i]>=1) {
                    normal[i]=joint;
                } else {
                    var tmp=original[i].lerp(joint,blendWeight[i],new Vector3d());
                    if (tmp.lengthSquared()>1.e-8) normal[i]=tmp.normalize();
                }
            }
        }
        // Convert signed distances to the two planes into distances along
        // their common chord. Its centreline retains its arclength parameter.
        for (int i=1;i<n;i++) if (original[i-1]!=normal[i-1] || original[i]!=normal[i]) {
            var d=new Vector3d(raw[i]).sub(raw[i-1]);
            double left=d.dot(normal[i-1]),right=d.dot(normal[i]);
            if (left>1.e-8 && right>1.e-8) planeScale[i]=right/left;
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

    // Adjacent forward tangents differing by more than sixty degrees.
    private static boolean sharp(Vector3d[] points,int j) {
        var a=new Vector3d(points[j]).sub(points[j-1]);
        var b=new Vector3d(points[j+1]).sub(points[j]);
        return a.dot(b)<.5*a.length()*b.length();
    }

    // Continuous quintic smoothstep blend weight from 15 deg (0) to 60 deg (1).
    private static double bendBlend(Vector3d[] points,int j) {
        var a=new Vector3d(points[j]).sub(points[j-1]);
        var b=new Vector3d(points[j+1]).sub(points[j]);
        double denom=a.length()*b.length();
        if (!(denom>0.0 && Double.isFinite(denom))) return 0.0;
        double cos=Math.clamp(a.dot(b)/denom,-1.0,1.0);
        double deg=Math.toDegrees(Math.acos(cos));
        return smooth((deg-15.0)/45.0);
    }

    /** Only for deciding which bends need individual block faces during baking. */
    public boolean sharp(int station) { return station>root && station<last() && sharp(rest,station); }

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

    static double plane(double x,double y,double z,Vector3dc base,Vector3dc normal) {
        return (x-base.x())*normal.x()+(y-base.y())*normal.y()+(z-base.z())*normal.z();
    }

    double signedPlane(int j,double x,double y,double z) {
        return plane(x,y,z,raw[j],normal[j]);
    }

    double chordParameter(int j,double x,double y,double z) {
        Vector3d p=raw[j-1],q=raw[j];
        double dx=q.x-p.x,dy=q.y-p.y,dz=q.z-p.z;
        double rx=x-p.x,ry=y-p.y,rz=z-p.z;
        return Math.clamp((dx*rx+dy*ry+dz*rz)/(dx*dx+dy*dy+dz*dz),0,1);
    }

    double chordDistanceSquared(int j,double x,double y,double z,double t) {
        Vector3d p=raw[j-1],q=raw[j];
        double dx=q.x-p.x,dy=q.y-p.y,dz=q.z-p.z;
        double rx=x-p.x,ry=y-p.y,rz=z-p.z;
        return Math.fma(rx-t*dx,rx-t*dx,Math.fma(ry-t*dy,ry-t*dy,(rz-t*dz)*(rz-t*dz)));
    }

    double chordDistance(int j,double x,double y,double z) {
        return Math.sqrt(chordDistanceSquared(j,x,y,z,chordParameter(j,x,y,z)));
    }

    void chordRange(int j,double x,double y,double z,double hx,double hy,double hz,double eps,double[] out) {
        Vector3d p=raw[j-1],q=raw[j];
        double dx=q.x-p.x,dy=q.y-p.y,dz=q.z-p.z;
        double lenSq=dx*dx+dy*dy+dz*dz;
        double d=(x-p.x)*dx+(y-p.y)*dy+(z-p.z)*dz;
        double r=Math.abs(dx)*hx+Math.abs(dy)*hy+Math.abs(dz)*hz+eps;
        out[0]=Math.clamp((d-r)/lenSq,0,1);
        out[1]=Math.clamp((d+r)/lenSq,0,1);
    }

    boolean admissible(int j,double lo,double hi) {
        return (lo>=0 || j==1) && (hi<=0 || j==raw.length-1) && lo>hi;
    }

    /** Material coordinates use shared planes across bends. The nearer chord alone jumps at an inside elbow. */
    public double coordinate(double x,double y,double z) {
        double best=Double.POSITIVE_INFINITY,rawBest=best,s=0,rawS=0;
        double a=signedPlane(0,x,y,z);
        for (int j=1;j<raw.length;j++) {
            double t=chordParameter(j,x,y,z);
            double distance=chordDistanceSquared(j,x,y,z,t);
            double b=signedPlane(j,x,y,z);
            if (distance<rawBest) {
                rawBest=distance;
                rawS=length[j-1]+t*(length[j]-length[j-1]);
            }
            if (admissible(j,a,b) && distance<best) {
                best=distance;
                s=length[j-1]+fraction(j,a,b)*(length[j]-length[j-1]);
            }
            a=b;
        }
        // A nearest-chord switch at an inside elbow can straddle the movable root.
        // Keep the continuous bisector chart all the way through the joint. The SVOL
        // parent contact vertices are checked against this same chart by StormArmAudit.
        return Double.isFinite(best)?s:rawS;
    }

    // Closed bounds include the high corners of the final material cell.
    // Pick exact extrema of each signed plane by the signs of its normal.
    private double extent(int j,StormVolume.Bounds box,boolean maximum) {
        Vector3d n=normal[j];
        return signedPlane(j,
                (n.x>=0)==maximum?box.x1():box.x0(),
                (n.y>=0)==maximum?box.y1():box.y0(),
                (n.z>=0)==maximum?box.z1():box.z0());
    }

    long candidates(StormVolume.Bounds box) {
        if (raw.length>Long.SIZE) return 0;
        long result=0;
        for (int j=1;j<raw.length;j++) {
            if (j>1 && extent(j-1,box,true)<-1.e-9) continue;
            if (j<raw.length-1 && extent(j,box,false)>1.e-9) continue;
            result|=1L<<j;
        }
        return result;
    }

    // A single admissible chart is independent of chord distance. Keep the
    // general path for overlapping charts (including ties), or a missing chart.
    double coordinate(long candidates,int x,int y,int z) {
        int match=0;
        double a=0,b=0;
        for (long left=candidates;left!=0;left&=left-1) {
            int j=Long.numberOfTrailingZeros(left);
            double lo=signedPlane(j-1,x,y,z);
            if (lo<0 && j>1) continue;
            double hi=signedPlane(j,x,y,z);
            if (!admissible(j,lo,hi)) continue;
            if (match!=0) return coordinate(x,y,z);
            match=j;
            a=lo;
            b=hi;
        }
        return match==0?coordinate(x,y,z):length[match-1]+fraction(match,a,b)*(length[match]-length[match-1]);
    }

    // The hit-test interval and the vertex binder must use identical planes.
    int markers() { return raw.length; }
    Vector3dc marker(int i) { return raw[i]; }
    Vector3dc normal(int i) { return normal[i]; }
    double position(int i) { return length[i]; }

    double fraction(int j,double a,double b) {
        if (a<=0) return 0;
        if (b>=0) return 1;
        double scaled=a*planeScale[j];
        return scaled/(scaled-b);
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
