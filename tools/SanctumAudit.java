package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.HashMap;
import org.joml.Intersectiond;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Original volume, server pose, no world transform. All units are original model blocks. */
public final class SanctumAudit {
    private static final int DIV=8;
    private static final class Box {
        final Vector3d lo=new Vector3d(Double.POSITIVE_INFINITY),hi=new Vector3d(Double.NEGATIVE_INFINITY);
        void reset() { lo.set(Double.POSITIVE_INFINITY);hi.set(Double.NEGATIVE_INFINITY); }
        void point(Vector3dc v) { lo.min(v); hi.max(v); }
        void include(Box b) { lo.min(b.lo); hi.max(b.hi); }
        boolean overlaps(Box b) {
            return hi.x>b.lo.x && hi.y>b.lo.y && hi.z>b.lo.z && lo.x<b.hi.x && lo.y<b.hi.y && lo.z<b.hi.z;
        }
    }

    private static final class Node {
        final Box box=new Box();
        final Node left,right;
        Node(Box[] list,int start,int end) {
            for (int i=start;i<end;i++) box.include(list[i]);
            if (start+1==end) {
                left=right=null;
            } else {
                int axis=box.hi.sub(box.lo,new Vector3d()).maxComponent();
                Arrays.sort(list,start,end,Comparator.comparingDouble(b->b.hi.get(axis)+b.lo.get(axis)));
                int mid=(start+end)/2;
                left=new Node(list,start,mid);
                right=new Node(list,mid,end);
            }
        }
        boolean touches(Box b) {
            return box.overlaps(b) && (left==null || left.touches(b) || right.touches(b));
        }
    }

    private static final class Low {
        double value=Double.POSITIVE_INFINITY;
        String where;
        void offer(double d,int g,int j,int h,int k,String scene) {
            if (value<=d) return;
            value=d;
            where=g+"."+j+"-"+h+"."+k+" "+scene;
        }
    }

    private static final class Sample {
        final Box rest=new Box(),moved=new Box();
        double radius;
        int last=-1;
        final HashMap<Integer,Sample[]> slices=new HashMap<>();
        void include(Vector3d v) {
            rest.point(v);
            radius=Math.max(radius,v.length());
        }
    }

    // One previously tight pose per arm. Replay all cells at that pose, including
    // corners the stratified samples in StormArmAudit did not happen to select.
    private static Pose witness(int g) {
        return switch(g) {
            case 16 -> sample(1504,idle());
            case 17 -> sample(21*137+96,new Cue(Beat.PULL,21*137,0,-12,-7,4,251+21*59));
            case 18 -> sample(682,idle());
            case 19 -> sample(72,new Cue(Beat.MOVE,0,0,-12,-7,6,251));
            case 20 -> sample(32*137+16,new Cue(Beat.HURT,32*137,2,16,-7,20,251+32*59));
            default -> throw new AssertionError("Unexpected arm");
        };
    }

    private static final int[] RING={1,3,2,6,4,5,1};
    private final Vector3d[] corners=new Vector3d[8];
    private final Vector3d cross=new Vector3d();

    private double determinant(Vector3d p,Vector3d a,Vector3d b,Vector3d c) {
        return a.sub(p,u).cross(b.sub(p,v),cross).dot(c.sub(p,d));
    }

    private final class Arm {
        final int g;
        final ArmPath p;
        final Sample[] bins;
        final double[] radius,extra;
        final int[] limit;
        final Box middle=new Box(),tip=new Box();
        final Low core=new Low(),self=new Low();
        long cells,vertices,candidates;
        String worst;
        int down;
        double tet=1,corner=1;
        Arm(int g) {
            this.g=g;
            p=rig.arm(g);
            bins=new Sample[p.last()*DIV];
            Arrays.setAll(bins,i->new Sample());
            radius=new double[p.last()];
            extra=new double[p.last()];
            limit=new int[p.last()];
            var witness=rig.frame(witness(g));
            volume.forGroup(g,(x,y,z,X,Y,Z,state,group)->{
                int sx=Y-y+1,sy=Z-z+1;
                int[] bin=new int[(X-x+1)*sx*sy];
                var verticesAtPose=new Vector3d[bin.length];
                var offsets=new Vector3d[bin.length];
                for(int i=x;i<=X;i++) for(int j=y;j<=Y;j++) for(int k=z;k<=Z;k++) {
                    var skin=rig.bind(g,i,j,k);
                    int n=skin.first();
                    int slot=n*DIV+Math.min(DIV-1,(int)(skin.mix()*DIV));
                    int index=((i-x)*sx+j-y)*sy+k-z;
                    bin[index]=slot;
                    verticesAtPose[index]=witness.deform(skin,new Vector3d(i,j,k));
                    var b=bins[slot];
                    p.point(n).lerp(p.point(n+1),skin.mix(),u);
                    v.set(i,j,k).sub(u);
                    b.include(v);
                    offsets[index]=new Vector3d(v);
                    radius[n]=Math.max(radius[n],b.radius);
                    vertices++;
                }
                // A voxel may straddle a station. Bound all eight corners together.
                for(int i=0;i<X-x;i++) for(int j=0;j<Y-y;j++) for(int k=0;k<Z-z;k++) {
                    int first=bins.length,last=-1,offset=(i*sx+j)*sy+k;
                    for(int t=0;t<8;t++) {
                        int index=offset+(t&1)*sx*sy+(t>>1&1)*sy+(t>>2);
                        corners[t]=verticesAtPose[index];
                        int n=bin[index];
                        first=Math.min(first,n);
                        last=Math.max(last,n);
                    }
                    for(int t=0;t<6;t++) tet=Math.min(tet,determinant(corners[0],
                            corners[RING[t]],corners[RING[t+1]],corners[7]));
                    for(int t=0;t<8;t++) {
                        double det=determinant(corners[t],corners[t^1],corners[t^2],corners[t^4]);
                        corner=Math.min(corner,(Integer.bitCount(t)&1)==0?det:-det);
                    }
                    // A broad root near a step, or a curling arm under a low vault, may
                    // possess different extreme X and Y corners. Keep complete cells
                    // together in narrow stripes so either candidate can be refined.
                    if (last>=p.root()*DIV) {
                        var stripe=bins[first].slices.computeIfAbsent((x+i)>>2,t->new Sample[bins.length]);
                        for(int t=0;t<8;t++) {
                            int index=offset+(t&1)*sx*sy+(t>>1&1)*sy+(t>>2);
                            int n=bin[index];
                            if (stripe[n]==null) stripe[n]=new Sample();
                            stripe[n].include(offsets[index]);
                        }
                    }
                    bins[first].last=Math.max(bins[first].last,last);
                    cells++;
                }
            });
            if (cells!=volume.groups().get(g).blockCount()) throw new AssertionError("Missing real cells");
            for(int i=0;i<p.last();i++) {
                int end=(i+1)*DIV-1;
                for(int j=i*DIV;j<(i+1)*DIV;j++) end=Math.max(end,bins[j].last);
                limit[i]=end;
                double length=0;
                for(int j=(i+1)*DIV;j<=end;j++) {
                    length+=p.segment(j/DIV+1)/DIV;
                    extra[i]=Math.max(extra[i],length+bins[j].radius-radius[i]);
                }
            }
        }

        // Quaternion interpolation is a rotation through the shortest arc. Its angular speed is
        // at most 4*tan(angle/4) per unit weight. Inflate the rotated residual box at the bin
        // midpoint by that bound times the largest measured radius and half the bin width.
        void envelope(StormFrame f,int i,Sample[] data) {
            var a=f.station(g,i);
            var b=f.station(g,i+1);
            var qa=f.orientation(g,i);
            var qb=f.orientation(g,i+1);
            double dot=Math.min(1,qa.dot(qb));
            if (dot<0) throw new AssertionError("Discontinuous quaternion sign");
            double angular=2*Math.sqrt((1-dot)/(1+dot))/DIV;
            for (int n=0;n<DIV;n++) {
                var s=data[i*DIV+n];
                if (s==null || s.radius==0) continue;
                double t=(n+.5)/DIV;
                double extra=angular*s.radius+1e-6;
                qa.nlerp(qb,t,q);
                m.set(q);
                s.rest.hi.sub(s.rest.lo,d).mul(.5);
                s.rest.lo.add(d,v);
                q.transform(v).add(a.lerp(b,t,u));
                u.set(
                    Math.abs(a.x()-b.x())/(2*DIV)+Math.abs(m.m00)*d.x+Math.abs(m.m10)*d.y+Math.abs(m.m20)*d.z+extra,
                    Math.abs(a.y()-b.y())/(2*DIV)+Math.abs(m.m01)*d.x+Math.abs(m.m11)*d.y+Math.abs(m.m21)*d.z+extra,
                    Math.abs(a.z()-b.z())/(2*DIV)+Math.abs(m.m02)*d.x+Math.abs(m.m12)*d.y+Math.abs(m.m22)*d.z+extra);
                v.sub(u,s.moved.lo);
                v.add(u,s.moved.hi);
            }
        }

        // A cell belongs to the interval of its first corner. Any corner past that
        // interval is covered explicitly by its depth bin and actual measured radius.
        double support(StormFrame f,int i,Vector3d normal) {
            double top=Math.max(f.station(g,i).dot(normal),f.station(g,i+1).dot(normal))+radius[i];
            for(int j=(i+1)*DIV;j<=limit[i];j++) {
                double a=f.station(g,j/DIV).dot(normal);
                double b=f.station(g,j/DIV+1).dot(normal);
                double t=(j%DIV+(b>a?1:0))/(double)DIV;
                top=Math.max(top,a+(b-a)*t+bins[j].radius);
            }
            return top;
        }

        boolean blocked(StormFrame f,int first,Sample s) {
            if (!environment.touches(bound)) return false;
            if (s.slices.isEmpty()) return true;
            refinements++;
            for (var stripe:s.slices.values()) {
                for(int i=first/DIV;i<=s.last/DIV;i++) envelope(f,i,stripe);
                bound.reset();
                for(int j=first;j<=s.last;j++) if(stripe[j]!=null) bound.include(stripe[j].moved);
                if (environment.touches(bound)) return true;
            }
            return false;
        }

        void inspect(StormFrame f,String scene,boolean patrol) {
            int fixed=p.root()*DIV;
            for(int j=0;j<p.last();j++) {
                var a=f.station(g,j);
                var b=f.station(g,j+1);
                if (j<p.root() && !p.point(j+1).equals(b)) throw new AssertionError("Root detached");
                error=Math.max(error,Math.abs(a.distance(b)-p.segment(j+1)));
                envelope(f,j,bins);
            }
            if (patrol) {
                double k=p.station(.5);
                var end=f.station(g,p.last());
                middle.point(f.station(g,(int)k).lerp(f.station(g,(int)k+1),k-(int)k,u));
                tip.point(end);
                if (end.y()<450 && end.y()<f.station(g,p.last()-1).y()) down++;
            }
            for(int j=0;j<bins.length;j++) {
                var s=bins[j];
                if (s.last<fixed) continue;
                bound.reset();
                for(int k=j;k<=s.last;k++) bound.include(bins[k].moved);
                double x=Math.max(0,Math.max(bound.lo.x-9,-9-bound.hi.x));
                double y=Math.max(0,Math.max(bound.lo.y-396,378-bound.hi.y));
                double z=Math.max(0,Math.max(bound.lo.z-9,-9-bound.hi.z));
                core.offer(Math.sqrt(x*x+y*y+z*z),g,j,0,0,scene);
                if (bound.lo.x<=-465 || bound.hi.x>=465 || bound.lo.y<=190 || bound.hi.y>=850
                        || bound.lo.z<=-400 || bound.hi.z>=400)
                    throw new AssertionError("Outside static query");
                if (blocked(f,j,s)) {
                    candidates++;
                    if (worst==null) worst=scene+" bin="+j+".."+s.last+" box="+bound.lo+".."+bound.hi;
                }
            }
        }
    }

    private final StormRig rig;
    private final StormVolume volume;
    private final Arm[] arms=new Arm[5];
    private final Node environment;
    private final Box bound=new Box();
    private final Matrix3d m=new Matrix3d();
    private final Vector3d u=new Vector3d(),v=new Vector3d(),d=new Vector3d();
    private final Quaterniond q=new Quaterniond();
    private final Low near=new Low(),closed=new Low();
    private int frames,refinements;
    private double error;

    private SanctumAudit(StormRig rig) {
        this.rig=rig;
        volume=rig.design().volume();
        var boxes=new ArrayList<Box>();
        volume.forEach(new StormVolume.Bounds(-465,190,-400,465,850,400),(x,y,z,X,Y,Z,s,g)->{
            if (g>1) return;
            var box=new Box();
            box.lo.set(x,y,z);
            box.hi.set(X,Y,Z);
            boxes.add(box);
        });
        environment=new Node(boxes.toArray(Box[]::new),0,boxes.size());
        for(int i=0;i<5;i++) arms[i]=new Arm(16+i);
    }

    private void test(Pose motion,String scene,boolean patrol) {
        var f=rig.frame(motion);
        frames++;
        for(var a:arms) a.inspect(f,scene,patrol);
        for(var a:arms) for(var b:arms) if (a.g<=b.g)
            for(int i=0;i<a.p.last();i++) for(int j=a==b?i+1:0;j<b.p.last();j++) {
                double radius=a.radius[i]+b.radius[j];
                if (a==b && (a.p.s(j)-a.p.s(i+1))*a.p.length()<radius+25) continue;
                var x=f.station(a.g,i);
                var z=f.station(b.g,j);
                double gap=a.extra[i]+b.extra[j];
                double test=radius+a.p.segment(i+1)+b.p.segment(j+1)+gap+25;
                if (x.distanceSquared(z)>test*test) continue;
                var y=f.station(a.g,i+1);
                var w=f.station(b.g,j+1);
                double d=Intersectiond.findClosestPointsLineSegments(x.x(),x.y(),x.z(),y.x(),y.y(),y.z(),
                        z.x(),z.y(),z.z(),w.x(),w.y(),w.z(),u,v);
                double distance=Math.sqrt(Math.max(0,d))-radius;
                if (a!=b) near.offer(distance,a.g,i,b.g,j,scene);
                double lower=distance-gap;
                if (lower<10 && d>0) {
                    var normal=v.sub(u).normalize();
                    lower=-a.support(f,i,normal)-b.support(f,j,normal.negate());
                }
                (a==b?a.self:closed).offer(lower,a.g,i,b.g,j,scene);
            }
    }

    private String range(Box box) {
        return String.format("%.1f/%.1f/%.1f",box.hi.x-box.lo.x,box.hi.y-box.lo.y,box.hi.z-box.lo.z);
    }

    // Measure the actual pose, including any subsequent lane or orientation changes.
    // These clock windows isolate one outward stroke per guard, from the first free
    // tangent to the tangents crossing 50% and 80% of the unpinned length.
    private void lead() {
        int[] open={241,130,42,170,129},close={292,200,94,230,220};
        var first=new Vector3dc[5][512];
        var shoulder=new Vector3d[5][512];
        var prev=new Vector3d[5][3];
        double[][] rate=new double[5][3];
        int[][] peak=new int[5][3];
        for(int t=0;t<512;t++) {
            var f=rig.frame(sample(t,idle()));
            for(int i=0;i<5;i++) {
                var a=arms[i];
                var p=a.p;
                int root=p.root();
                double start=p.s(root);
                double k=p.station(start+.1*(1-start));
                first[i][t]=f.station(a.g,root+1);
                shoulder[i][t]=f.station(a.g,(int)k).lerp(f.station(a.g,(int)k+1),k-(int)k,new Vector3d());
                if (t<open[i] || t>close[i]) continue;
                for(int j=0;j<3;j++) {
                    int n=j==0?root:(int)p.station(start+(j==1?.5:.8)*(1-start));
                    var x=f.station(a.g,n+1).sub(f.station(a.g,n),new Vector3d());
                    var y=prev[i][j];
                    if (y!=null) {
                        double theta=Math.abs(Math.atan2(x.x*y.y-x.y*y.x,x.x*y.x+x.y*y.y));
                        if (theta>rate[i][j]) {
                            rate[i][j]=theta;
                            peak[i][j]=t;
                        }
                    }
                    prev[i][j]=x;
                }
            }
        }
        for(int i=0;i<5;i++) {
            var p=arms[i].p;
            double a=diameter(first[i]),b=diameter(shoulder[i]);
            double launch=a/p.segment(p.root()+1),proximal=b/(.1*p.reach());
            var times=peak[i];
            System.out.printf("LEAD %d first=%.3f (%.1f%%) shoulder=%.3f (%.1f%%) peaks=%d/%d/%d%n",
                    p.group(),a,100*launch,b,100*proximal,times[0],times[1],times[2]);
            if (!(launch>.15 && proximal>.20 && times[0]<times[1] && times[1]<times[2]))
                throw new AssertionError("Missing or reversed root motion "+p.group());
        }
    }

    private static double diameter(Vector3dc[] path) {
        double largest=0;
        for(int i=0;i<path.length;i++) for(int j=0;j<i;j++)
            largest=Math.max(largest,path[i].distanceSquared(path[j]));
        return Math.sqrt(largest);
    }

    private void run(int step) {
        lead();
        for(int t=0;t<4096;t+=step) test(sample(t,idle()),"IDLE/"+t,true);
        for(var b:Beat.values()) if(b!=Beat.IDLE) for(int j=0;j<32;j++) {
            var cue=new Cue(b,j*179,j%3,15,-9,16+j%5,j*127);
            for(int t=0;t<=duration(b);t+=step*4)
                test(sample(cue.start()+t,cue),b+"/"+j+"/"+t,false);
        }
        for(int j=0;j<20;j++) {
            double start=117*j;
            var old=new Cue(j%2==0?Beat.GUARD:Beat.BITE,start-50,1,7,-4,16+j%5,j*127);
            var next=new Cue(Beat.HURT,start,0,-13,-7,16+j%5,j);
            for(double t=.5;t<INTERRUPT_TICKS;t+=step)
                test(interrupt(start+t,old,next),"INTERRUPT/"+j+"/"+t,false);
        }
        long vertices=0,cells=0;
        boolean ok=true;
        for(var a:arms) {
            vertices+=a.vertices;
            cells+=a.cells;
            System.out.printf("ARM %d mid=%s tip=%s tipY=%.1f..%.1f down=%d core=%.2f self=%.2f walls=%d%n",
                    a.g,range(a.middle),range(a.tip),a.tip.lo.y-320,a.tip.hi.y-320,
                    a.down,a.core.value,a.self.value,a.candidates);
            System.out.printf("  wholeCells=%d tet=%.5f corner=%.5f%n",a.cells,a.tet,a.corner);
            if(a.worst!=null) System.out.println("  "+a.worst);
            var mid=a.middle.hi.sub(a.middle.lo,u);
            var tip=a.tip.hi.sub(a.tip.lo,v);
            ok &= mid.x>60 && mid.y>24 && mid.z>23 && tip.x>145 && tip.y>155 && tip.z>78
                    && a.tip.lo.y<420 && a.tip.hi.y>550 && a.down>4096/(8*step)
                    && a.candidates==0 && a.core.value>0 && a.self.value>0 && a.tet>0 && a.corner>0;
        }
        System.out.printf("SANCTUM poses=%d refinements=%d cells=%d vertices=%d lengthError=%.3g pair=%.3f closed=%.3f %s%n",
                frames,refinements,cells,vertices,error,near.value,closed.value,closed.where);
        if (!ok || !(error<1e-8 && closed.value>0)) throw new AssertionError("Motion or separation regression");
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int step=args.length>1 ? Integer.parseInt(args[1]) : 1;
        if (step!=1 && step!=4) throw new IllegalArgumentException("Expected 1 or 4");
        new SanctumAudit(new StormRig(StormDesign.from(Path.of(args[0])))).run(step);
    }
}
