package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Local queries on an accepted pose of the immutable source material.
 * Both endpoints are in original block units after the frame's root transform.
 * Only MISS permits treating the segment or box as unobstructed.
 */
public final class StormSpatial {
    private StormSpatial() {}

    public enum Status { HIT, MISS, UNKNOWN }
    public record Hit(int x,int y,int z,int state,int group,int axis,int sign,double distance,
                      Vector3dc point,Vector3dc normal,boolean inside) {}
    public record Result(Status status,Hit hit) {
        public boolean clear() { return status==Status.MISS; }
    }

    private static final Result UNKNOWN=new Result(Status.UNKNOWN,null),MISS=new Result(Status.MISS,null);
    private static final double EPS=1.e-8;
    private static final int MAX_REGIONS=16_384,MAX_CELLS=512;

    /** Nearest contact on a closed segment, including a point probe. */
    public static Result ray(StormFrame frame,Vector3dc from,Vector3dc to) {
        return query(frame,from,to,false,MAX_REGIONS,MAX_CELLS);
    }

    /** One witness of overlap with the closed posed-space AABB, not an enumeration. */
    public static Result box(StormFrame frame,Vector3dc min,Vector3dc max) {
        return query(frame,min,max,true,MAX_REGIONS,MAX_CELLS);
    }

    public static Result ray(StormFrame frame,Vector3dc from,Vector3dc to,StormSpatialOpening opening) {
        return query(frame,from,to,false,MAX_REGIONS,MAX_CELLS,opening);
    }

    public static Result box(StormFrame frame,Vector3dc min,Vector3dc max,StormSpatialOpening opening) {
        return query(frame,min,max,true,MAX_REGIONS,MAX_CELLS,opening);
    }

    /** Long line-of-sight test. The hand reach cap is unchanged. Query budgets still apply. */
    public static Result beam(StormFrame frame,Vector3dc from,Vector3dc to) {
        return beam(frame,from,to,null);
    }

    public static Result beam(StormFrame frame,Vector3dc from,Vector3dc to,StormSpatialOpening opening) {
        return query(frame,from,to,false,MAX_REGIONS,MAX_CELLS,opening,6144.*128);
    }

    // A caller sharing work across probes may reduce, never raise, the hard limits.
    static Result query(StormFrame frame,Vector3dc a,Vector3dc b,boolean box,int regions,int cells) {
        return query(frame,a,b,box,regions,cells,null);
    }

    private static Result query(StormFrame frame,Vector3dc a,Vector3dc b,boolean box,int regions,int cells,
                                StormSpatialOpening opening) {
        return query(frame,a,b,box,regions,cells,opening,256);
    }

    private static Result query(StormFrame frame,Vector3dc a,Vector3dc b,boolean box,int regions,int cells,
                                StormSpatialOpening opening,double reach) {
        return query(frame,a,b,box,regions,cells,opening,reach,-1);
    }

    private static Result query(StormFrame frame,Vector3dc a,Vector3dc b,boolean box,int regions,int cells,
                                StormSpatialOpening opening,double reach,int arm) {
        if (frame==null || !valid(a) || !valid(b) || regions<0 || cells<0) return UNKNOWN;
        if (box) {
            for (int i=0;i<3;i++) if (b.get(i)<a.get(i) || b.get(i)-a.get(i)>64) return UNKNOWN;
        } else if (a.distanceSquared(b)>reach*reach) return UNKNOWN;
        if (opening!=null && frame.rig().design().volume()!=opening.view.volume()) return UNKNOWN;
        return new Query(frame,a,b,box,opening).run(Math.min(regions,MAX_REGIONS),Math.min(cells,MAX_CELLS),arm);
    }

    /** Contact with an independently authorized, real overworld block. The
     * operating arm is the touching tool. All other authored regions retain
     * their full collision envelope, even other arms pursuing the same goal. */
    public static Result contactBox(StormFrame frame,Vector3dc min,Vector3dc max,
                                    StormSpatialOpening opening,int arm) {
        if (arm<2 || arm>9 && arm<16 || arm>20) return UNKNOWN;
        return query(frame,min,max,true,MAX_REGIONS,MAX_CELLS,opening,256,arm);
    }

    private static boolean valid(Vector3dc p) {
        return p!=null && p.isFinite() && p.lengthSquared()<1.e16;
    }

    private static final class Limit extends RuntimeException {
        private static final long serialVersionUID=1;
        Limit() { super(null,null,false,false); }
    }
    private static final Limit STOP=new Limit();
    private record Region(int group,int state,Bounds bounds,double entry) {}

    private static final class Query {
        final StormFrame frame;
        final StormSpatialOpening opening;
        final StormVolume volume;
        final StormSpatialBounds work;
        final PriorityQueue<Region> queue=new PriorityQueue<>(Comparator.comparingDouble(Region::entry));
        final boolean box;
        final Vector3d a,b,start,delta,local,step,lo,hi;
        final double length;
        final int[] common=new int[8];
        final Vector3d[] corners=vectors(8),polyA=vectors(12),polyB=vectors(12);
        final Vector3d u=new Vector3d(),v=new Vector3d(),w=new Vector3d(),n=new Vector3d();
        int regions,cells;
        double end=1;
        Hit hit;

        static Vector3d[] vectors(int count) {
            var list=new Vector3d[count];
            Arrays.setAll(list,i->new Vector3d());
            return list;
        }

        Query(StormFrame frame,Vector3dc a,Vector3dc b,boolean box,StormSpatialOpening opening) {
            this.frame=frame;
            this.opening=opening!=null && opening.empty()?opening:null;
            volume=frame.rig().design().volume();
            work=new StormSpatialBounds(frame);
            this.box=box;
            this.a=new Vector3d(a);
            this.b=new Vector3d(b);
            start=box?a.lerp(b,.5,new Vector3d()):this.a;
            delta=b.sub(a,new Vector3d());
            length=delta.length();
            local=frame.toLocal(new Vector3d(a));
            step=frame.toLocal(new Vector3d(b)).sub(local);
            lo=new Vector3d(Double.POSITIVE_INFINITY);
            hi=new Vector3d(Double.NEGATIVE_INFINITY);
            for (int i=0;i<8;i++) {
                frame.toLocal(u.set((i&1)==0?a.x():b.x(),(i&2)==0?a.y():b.y(),(i&4)==0?a.z():b.z()));
                lo.min(u);
                hi.max(u);
            }
        }

        Result run(int maxRegions,int maxCells,int arm) {
            regions=maxRegions;
            cells=maxCells;
            if (!lo.isFinite() || !hi.isFinite()) return UNKNOWN;
            try {
                var clip=new Bounds((int)Math.floor(lo.x-EPS),(int)Math.floor(lo.y-EPS),(int)Math.floor(lo.z-EPS),
                        (int)Math.ceil(hi.x+EPS),(int)Math.ceil(hi.y+EPS),(int)Math.ceil(hi.z+EPS));
                for (int g=0;g<2;g++) volume.forGroup(g,clip,this::occupied);
                for (int g=2;g<volume.groups().size();g++)
                    if (g!=arm) offer(g,0,volume.groups().get(g).bounds());
                while (!queue.isEmpty() && queue.peek().entry<=end) {
                    var r=queue.remove();
                    var p=r.bounds;
                    int x=p.x0(),y=p.y0(),z=p.z0(),X=p.x1(),Y=p.y1(),Z=p.z1();
                    int dx=X-x,dy=Y-y,dz=Z-z;
                    int size=Math.max(dx,Math.max(dy,dz));
                    if (r.state==0 && size<=16) {
                        volume.forGroup(r.group,p,this::occupied);
                    } else if (size==1) {
                        if (--cells<0) throw STOP;
                        if (opening==null || x!=opening.x || y!=opening.y || z!=opening.z) test(r);
                        if (hit!=null && (box || hit.inside)) break;
                    } else {
                        int i=dx==size?(x+X)>>1:X,j=dx<size && dy==size?(y+Y)>>1:Y;
                        int k=dx<size && dy<size?(z+Z)>>1:Z;
                        offer(r.group,r.state,new Bounds(x,y,z,i,j,k));
                        offer(r.group,r.state,new Bounds(i==X?x:i,j==Y?y:j,k==Z?z:k,X,Y,Z));
                    }
                }
                return hit==null?MISS:new Result(Status.HIT,hit);
            } catch (Limit exhausted) { return UNKNOWN; }
        }

        void occupied(int x,int y,int z,int X,int Y,int Z,int state,int group) {
            offer(group,state,new Bounds(x,y,z,X,Y,Z));
        }

        void offer(int g,int state,Bounds bounds) {
            if (--regions<0) throw STOP;
            work.set(g,bounds);
            if (!work.min.isFinite() || !work.max.isFinite()) throw STOP;
            double entry=entry(work.min,work.max);
            // With a ray, a weld can arrive earlier than the ordinary skin.
            // For an overlap query it only matters if the ordinary bounds miss.
            if (g>=2 && (box ? !Double.isFinite(entry) : entry>0)) {
                work.includeSeams(g,bounds);
                double weld=entry(work.min,work.max);
                if (weld<entry && work.mixed(g,bounds)) entry=weld;
            }
            if (entry<=end && (state!=0 || work.occupied(g,bounds)))
                queue.add(new Region(g,state,bounds,entry));
        }

        double entry(Vector3d min,Vector3d max) {
            if (hi.x+EPS<min.x || hi.y+EPS<min.y || hi.z+EPS<min.z
                    || lo.x-EPS>max.x || lo.y-EPS>max.y || lo.z-EPS>max.z)
                return Double.POSITIVE_INFINITY;
            if (box) {
                // A box needs one witness. Prioritize material near its
                // centre before inspecting the broad-phase corner padding.
                double distance=0;
                for (int i=0;i<3;i++) {
                    double p=.5*(lo.get(i)+hi.get(i));
                    double d=p-Math.clamp(p,min.get(i),max.get(i));
                    distance+=d*d;
                }
                return distance/(1+distance);
            }
            double first=0,last=end;
            for (int i=0;i<3;i++) {
                double d=step.get(i),p=local.get(i);
                if (d==0) continue;
                double from=(min.get(i)-EPS-p)/d,to=(max.get(i)+EPS-p)/d;
                first=Math.max(first,Math.min(from,to));
                last=Math.min(last,Math.max(from,to));
                if (last<first) return Double.POSITIVE_INFINITY;
            }
            return first;
        }

        void project(Region r) {
            int g=r.group,x=r.bounds.x0(),y=r.bounds.y0(),z=r.bounds.z0();
            boolean adjacent=opening!=null && Math.abs(x-opening.x)<=1 && Math.abs(y-opening.y)<=1
                    && Math.abs(z-opening.z)<=1;
            if (g>=2 && !adjacent) {
                Arrays.fill(common,g);
                var halo=new Bounds(x-1,y-1,z-1,x+2,y+2,z+2);
                volume.forEach(halo,(i,j,k,I,J,K,state,other)->{
                    if (other==g) return;
                    for (int c=0;c<8;c++) {
                        int X=x+(c&1),Y=y+(c>>1&1),Z=z+(c>>2);
                        if (X>=i && X<=I && Y>=j && Y<=J && Z>=k && Z<=K)
                            common[c]=StormRig.common(common[c],other);
                    }
                });
            }
            for (int i=0;i<8;i++) {
                int X=x+(i&1),Y=y+(i>>1&1),Z=z+(i>>2);
                var point=corners[i].set(X,Y,Z);
                if (g>=2) frame.deform(adjacent?StormPatch.corner(frame.rig(),opening.view,g,X,Y,Z)
                        :frame.rig().surface(g,common[i],X,Y,Z),point);
                frame.transform(point);
                if (!point.isFinite()) throw STOP;
            }
        }

        private static final int[] RING={1,3,2,6,4,5,1};
        double det(Vector3d p,Vector3d x,Vector3d y,Vector3d z) {
            return x.sub(p,u).cross(y.sub(p,v)).dot(z.sub(p,w));
        }

        // The six tetrahedra induce exactly the two native triangles on each face.
        boolean containsStart() {
            boolean inside=false;
            for (int i=0;i<6;i++) {
                var p=corners[0];
                var x=corners[RING[i]];
                var y=corners[RING[i+1]];
                var z=corners[7];
                double d=det(p,x,y,z);
                if (!(d>EPS)) throw STOP;
                if (det(start,x,y,z)>=-EPS && det(p,start,y,z)>=-EPS
                        && det(p,x,start,z)>=-EPS && det(p,x,y,start)>=-EPS) inside=true;
            }
            return inside;
        }

        void test(Region r) {
            project(r);
            if (containsStart()) {
                accept(r,-1,0,start,new Vector3d(),true);
                return;
            }
            for (int axis=0;axis<3;axis++) for (int sign=-1;sign<=1;sign+=2) {
                int i=(axis+(sign>0?1:2))%3,j=3-axis-i;
                int p=sign>0?1<<axis:0,m=p|1<<i,k=p|1<<j;
                triangle(r,axis,sign,corners[p],corners[m],corners[m|k]);
                triangle(r,axis,sign,corners[p],corners[m|k],corners[k]);
            }
        }

        void triangle(Region r,int axis,int sign,Vector3d x,Vector3d y,Vector3d z) {
            x.sub(z,u).cross(y.sub(z,v),n).normalize();
            if (!n.isFinite()) throw STOP;
            Vector3d p=box?clipBox(x,y,z):clipRay(x,y,z);
            if (p!=null) accept(r,axis,sign,p,n,false);
        }

        void accept(Region r,int axis,int sign,Vector3d p,Vector3d normal,boolean inside) {
            double distance=start.distance(p);
            if (hit!=null && distance>=hit.distance) return;
            var bounds=r.bounds;
            hit=new Hit(bounds.x0(),bounds.y0(),bounds.z0(),r.state,r.group,axis,sign,distance,
                    new Vector3d(p),new Vector3d(normal),inside);
            if (!box && length!=0) end=Math.min(1,distance/length+EPS);
        }

        Vector3d clipRay(Vector3d x,Vector3d y,Vector3d z) {
            double d0=a.sub(x,u).dot(n),d1=b.sub(x,v).dot(n);
            if (d0>EPS && d1>EPS || d0<-EPS && d1<-EPS) return null;
            double first=0,last=end;
            // Clip against the three edge half-planes, including coplanar rays.
            for (int i=0;i<3;i++) {
                n.cross(y.sub(x,u),w);
                double f=a.sub(x,u).dot(w),g=b.sub(x,v).dot(w);
                if (f<-EPS && g<-EPS) return null;
                if (f<-EPS) first=Math.max(first,(-EPS-f)/(g-f));
                if (g<-EPS) last=Math.min(last,(-EPS-f)/(g-f));
                if (last<first) return null;
                var tmp=x;
                x=y; y=z; z=tmp;
            }
            // Test the plane on the *clipped* interval. Solving first for t
            // can lose a grazing edge when both plane distances are tiny.
            double near=Math.fma(first,d1-d0,d0),far=Math.fma(last,d1-d0,d0);
            if (near>EPS && far>EPS || near<-EPS && far<-EPS) return null;
            double t=Math.abs(d0-d1)<EPS ? first : Math.max(first,Math.min(last,d0/(d0-d1)));
            return u.set(a).fma(t,delta);
        }

        // A contained box has its centre in the cell. Otherwise the intersection
        // has a witness on a face, even when none of the triangle vertices lie inside.
        Vector3d clipBox(Vector3d x,Vector3d y,Vector3d z) {
            Vector3d[] in=polyA,out=polyB;
            in[0].set(x); in[1].set(y); in[2].set(z);
            int size=3;
            for (int i=0;i<6;i++) {
                int axis=i/2,sign=(i&1)==0?1:-1;
                double edge=(sign==1?a:b).get(axis)-sign*EPS;
                int count=0;
                var prev=in[size-1];
                double d=sign*(prev.get(axis)-edge);
                for (int j=0;j<size;j++) {
                    var curr=in[j];
                    double e=sign*(curr.get(axis)-edge);
                    if ((d<0)!=(e<0)) prev.lerp(curr,d/(d-e),out[count++]);
                    if (e>=0) out[count++].set(curr);
                    prev=curr;
                    d=e;
                }
                if (count==0) return null;
                size=count;
                var swap=in;
                in=out; out=swap;
            }
            return in[0];
        }
    }
}
