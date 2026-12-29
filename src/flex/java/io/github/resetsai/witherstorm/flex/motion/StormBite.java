package io.github.resetsai.witherstorm.flex.motion;

import static java.lang.Math.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Continuous sweep of authored, rigid tooth boxes against a stationary upright
 * prism in bind coordinates. The skull is fixed. A single tooth touching the
 * side of a post is an obstruction, not permission to take its bottom cell.
 */
public final class StormBite {
    public enum Kind { CLEAR, BRUSH, PINCH, INITIAL, UNCERTAIN }
    /** x,y,z are the lower tooth's actual source address. px and pz lie on
     * the post's lower face. Present only on a verified opposing contact. */
    public record Touch(int x,int y,int z,Vector3dc from,double px,double pz) {}
    public record Stop(Kind kind,double gape,Touch touch) {}
    private record Box(Vector3dc center,double[] half,double speed,boolean tooth) {}

    private final StormRig rig;
    private final StormVolume volume;
    private final StormRig.Mount mount;
    private final Vector3dc axis,hinge;
    private final Quaterniond far;
    private final int enamel,root;
    private final double start,span,limit,sag;

    public StormBite(StormRig rig,int head) {
        if (head<0 || head>2) throw new IllegalArgumentException("Invalid head");
        this.rig=rig;
        mount=rig.head(head);
        hinge=mount.hinge();
        axis=mount.basis().transform(new Vector3d(1,0,0)).normalize();
        volume=rig.design().volume();
        enamel=volume.palette().indexOf("minecraft:sea_lantern");
        root=volume.palette().indexOf("minecraft:calcite");
        limit=mount.open()?.012:.075;
        start=mount.angle(1);
        span=start-mount.angle(limit);
        double end=mount.open()?start-span:start;
        far=new Quaterniond().rotationAxis(end,axis.x(),axis.y(),axis.z());
        sag=1-cos(.5*end);
    }

    private boolean tooth(int s) { return s==enamel || s==root; }
    public double limit() { return limit; }

    /** x,y,z are the lower corner of a 1 x height x 1 vertical post. */
    public Stop close(int x,int y,int z,int height) {
        if (height<1 || height>32 || abs((long)x)>32768 || abs((long)y)>32768 || abs((long)z)>32768)
            throw new IllegalArgumentException("Invalid post");
        for (int j=y;j<y+height;j++) {
            int group=volume.groupAt(x,j,z);
            if (group>=0 && group!=mount.group()+1) return new Stop(Kind.INITIAL,1,null);
        }
        boolean upper=volume.groupAt(x,y+height,z)==mount.group()
                && tooth(volume.stateAt(x,y+height,z));
        return new Trial(x,y,z,height).close(upper);
    }

    /** Collision boxes are local to the model in the fixed 1:1 trial.
     * No box in this set can issue a tooth witness or debit any material. */
    public record Obstacle(double x,double y,double z,double X,double Y,double Z) {
        public Obstacle {
            if (!(x>=-32768 && y>=-32768 && z>=-32768 && X<=32768 && Y<=32768 && Z<=32768
                    && x<X && y<Y && z<Z && X-x<=32 && Y-y<=48 && Z-z<=32))
                throw new IllegalArgumentException("Invalid jaw obstacle");
        }
    }

    /** The earliest stop, and the box which imposed it (-1 for the original
     * post). A simultaneous load on another face never authorizes extraction. */
    public record Restraint(Stop stop,int part,int bearings) {
        private Restraint(Stop stop,int part) { this(stop,part,stop.kind==Kind.PINCH?1:0); }
        public boolean wedged() { return part>=0 && bearings>1; }
    }

    private static final class Budget {
        int remaining=131072;
    }

    public Restraint constrain(Stop post,java.util.List<Obstacle> parts) {
        var earliest=new Restraint(post,-1);
        if (parts.isEmpty() || post.kind==Kind.INITIAL || post.kind==Kind.UNCERTAIN) return earliest;
        var unknown=new Restraint(new Stop(Kind.UNCERTAIN,1,null),-1);
        if (parts.size()>96) return unknown;
        var work=new Budget();
        double x=32768,y=x,z=x,X=-x,Y=X,Z=X;
        var targets=new ArrayList<Trial>(parts.size());
        for (var p:parts) {
            x=min(x,p.x);y=min(y,p.y);z=min(z,p.z);
            X=max(X,p.X);Y=max(Y,p.Y);Z=max(Z,p.Z);
            if (X-x>32 || Y-y>48 || Z-z>32) return unknown;
            var t=new Trial(p.x,p.y,p.z,p.X,p.Y,p.Z,work);
            // At closure the upper jaw and the rest of the model stay in bind.
            var limits=new StormVolume.Bounds((int)floor(p.x),(int)floor(p.y),(int)floor(p.z),
                    (int)ceil(p.X),(int)ceil(p.Y),(int)ceil(p.Z));
            volume.forEach(limits,(a,b,c,d,e,f,s,g)->{ if (g!=mount.group()+1) t.occupied=true; });
            if (t.occupied) return new Restraint(new Stop(Kind.INITIAL,1,null),targets.size());
            targets.add(t);
        }
        // Cull against the small union once. Only potentially touching raw
        // boxes need the individual arc bounds, subdivision and 15-axis sweep.
        var bounds=new Trial(x,y,z,X,Y,Z,work);
        bounds.parts=targets;
        volume.forGroup(mount.group()+1,bounds::candidate);
        if (work.remaining<0) return unknown;
        // Count only opposite teeth at this same first angle. The reference
        // post often lies below a taller neighbour's stop and bears no load.
        double[] opposing=new double[targets.size()+1];
        int count=0;
        if (post.kind==Kind.PINCH) opposing[count++]=post.gape;
        for (int i=0;i<targets.size();i++) {
            var p=parts.get(i);
            // A full-height, one-cell-wide post is the only auxiliary shape
            // on which the existing finite-area footprint test is meaningful.
            boolean column=p.X==p.x+1 && p.Z==p.z+1 && p.Y-p.y<=32 && p.x==floor(p.x)
                    && p.z==floor(p.z) && p.y==floor(p.y) && p.Y==floor(p.Y);
            boolean upper=column && volume.groupAt((int)p.x,(int)p.Y,(int)p.z)==mount.group()
                    && tooth(volume.stateAt((int)p.x,(int)p.Y,(int)p.z));
            var stop=targets.get(i).close(upper);
            if (stop.kind==Kind.INITIAL || stop.kind==Kind.UNCERTAIN) return new Restraint(stop,i);
            if (stop.kind==Kind.PINCH) opposing[count++]=stop.gape;
            if ((stop.kind==Kind.BRUSH || stop.kind==Kind.PINCH) && (stop.gape>=earliest.stop.gape
                    || earliest.part<0 && stop.gape>=post.gape-1.e-8))
                earliest=new Restraint(new Stop(Kind.BRUSH,max(stop.gape,earliest.stop.gape),null),i);
        }
        if (earliest.part<0) return earliest;
        int bearings=0;
        for (int i=0;i<count;i++) if (abs(opposing[i]-earliest.stop.gape)<=1.e-8) bearings++;
        return new Restraint(earliest.stop,earliest.part,bearings);
    }

    private final class Trial {
        private static final double EPS=1.e-8;
        private final double[][] endAxes=new double[3][3];
        private final double x,y,z;
        private final Budget budget;
        private ArrayList<Trial> parts;
        private boolean occupied;
        private final Vector3d target,p=new Vector3d();
        private final double[] a,t=new double[3];
        private final double[][] r=new double[3][3];
        private final Quaterniond rotation=new Quaterniond();
        private final Vector3d temp=new Vector3d();
        private double distance;
        private final Vector3d normal=new Vector3d();

        Trial(int x,int y,int z,int height) {
            this(x,y,z,x+1,y+height,z+1,null);
        }

        Trial(double x,double y,double z,double X,double Y,double Z,Budget budget) {
            this.x=x;this.y=y;this.z=z;
            this.budget=budget;
            a=new double[]{.5*(X-x),.5*(Y-y),.5*(Z-z)};
            target=new Vector3d(x+a[0],y+a[1],z+a[2]).sub(hinge);
            for (int j=0;j<3;j++) {
                far.transform(temp.zero().setComponent(j,1));
                for (int i=0;i<3;i++) endAxes[i][j]=temp.get(i);
            }
        }

        // A nearly parallel face converges very slowly with the radius
        // bound alone. Project the extreme vertex velocity on the current
        // separating axis and bound acceleration by the same radius. The
        // plane is fixed throughout this substep, even as the box rotates.
        double advance(Box box) {
            normal.cross(axis,temp).negate();
            double speed=temp.dot(p)+temp.dot(target);
            for (int j=0;j<3;j++)
                speed+=box.half[j]*abs(temp.x*r[0][j]+temp.y*r[1][j]+temp.z*r[2][j]);
            double disc=sqrt(speed*speed+2*box.speed*distance);
            double second=speed>=0 ? 2*distance/(disc+speed) : (disc-speed)/box.speed;
            return max(distance/box.speed,second);
        }

        void observe(double d,int index,double n) {
            if (d>distance) {
                distance=d;
                normal.zero().setComponent(index,n);
            }
        }

        // Largest signed gap along the 15 separating axes of an AABB and an
        // OBB. The sign of the normal is from the moving tooth to the post.
        void gap(Box box,double progress) {
            rotation.rotationAxis(start-progress,axis.x(),axis.y(),axis.z());
            rotation.transform(box.center,p).sub(target);
            t[0]=p.x;t[1]=p.y;t[2]=p.z;
            for (int j=0;j<3;j++) {
                rotation.transform(temp.zero().setComponent(j,1));
                for (int i=0;i<3;i++) r[i][j]=temp.get(i);
            }
            distance=Double.NEGATIVE_INFINITY;
            double[] b=box.half;
            for (int i=0;i<3;i++) {
                double d=abs(t[i])-a[i];
                for (int j=0;j<3;j++) d-=abs(r[i][j])*b[j];
                observe(d,i,-signum(t[i]));
            }
            for (int j=0;j<3;j++) {
                double dot=0,rad=b[j];
                for (int i=0;i<3;i++) {
                    dot+=t[i]*r[i][j];
                    rad+=a[i]*abs(r[i][j]);
                }
                if (abs(dot)-rad>distance) {
                    distance=abs(dot)-rad;
                    normal.set(r[0][j],r[1][j],r[2][j]).mul(-signum(dot));
                }
            }
            for (int i=0;i<3;i++) for (int j=0;j<3;j++) {
                int u=(i+1)%3,v=(i+2)%3,U=(j+1)%3,V=(j+2)%3;
                double du=-r[v][j],dv=r[u][j];
                double length=sqrt(du*du+dv*dv);
                if (length<1.e-9) continue;
                double dot=t[u]*du+t[v]*dv;
                double rad=a[u]*abs(du)+a[v]*abs(dv)+b[U]*abs(r[i][V])+b[V]*abs(r[i][U]);
                if ((abs(dot)-rad)/length>distance) {
                    distance=(abs(dot)-rad)/length;
                    normal.zero().setComponent(u,du).setComponent(v,dv).mul(-signum(dot)/length);
                }
            }
        }

        private final double[] weight=new double[2];
        private final ArrayList<Box> candidates=new ArrayList<>();
        private final Vector3d c=new Vector3d(),e=new Vector3d(),h=new Vector3d();
        private boolean uncertain;

        // Any point on the arc is at most r*(1-cos(angle/2)) away
        // from the chord. This also bounds the blended dark attachment.
        // If nonrigid material could enter this post, don't grant a bite.
        void candidate(int x0,int y0,int z0,int x1,int y1,int z1,int s,int g) {
            if (uncertain || budget!=null && --budget.remaining<0 || mount.open() && (x>=x1 || x+2*a[0]<=x0)) return;
            c.set((x0+x1)*.5,(y0+y1)*.5,(z0+z1)*.5).sub(hinge);
            h.set((x1-x0)*.5,(y1-y0)*.5,(z1-z0)*.5);
            double plane=c.dot(axis)-target.dot(axis);
            double spread=abs(axis.x())*(h.x+a[0])+abs(axis.y())*(h.y+a[1])+abs(axis.z())*(h.z+a[2]);
            if (abs(plane)>spread+EPS) return;
            double radius=c.cross(axis,temp).length()+h.length();
            double slack=radius*sag+EPS;
            far.transform(c,e);
            for (int i=0;i<3;i++) {
                double extent=abs(endAxes[i][0])*h.x+abs(endAxes[i][1])*h.y+abs(endAxes[i][2])*h.z;
                if (target.get(i)-a[i]>max(c.get(i)+h.get(i),e.get(i)+extent)+slack ||
                        target.get(i)+a[i]<min(c.get(i)-h.get(i),e.get(i)-extent)-slack) return;
            }
            if (parts!=null) {
                for (var t:parts) {
                    if (budget.remaining<0) return;
                    t.candidate(x0,y0,z0,x1,y1,z1,s,g);
                }
                return;
            }
            if (!rigid(x0,y0,z0,x1,y1,z1)) {
                int n=max(x1-x0,max(y1-y0,z1-z0));
                if (n<=1) {
                    if (flexible.size()>=2048) uncertain=true;
                    else flexible.add(new StormVolume.Point(x0,y0,z0));
                    return;
                }
                int X=x1-x0==n?(x0+x1)>>1:x1;
                int Y=X==x1 && y1-y0==n?(y0+y1)>>1:y1;
                int Z=X==x1 && Y==y1?(z0+z1)>>1:z1;
                candidate(x0,y0,z0,X,Y,Z,s,g);
                candidate(X==x1?x0:X,Y==y1?y0:Y,Z==z1?z0:Z,x1,y1,z1,s,g);
                return;
            }
            if (candidates.size()>=4096) uncertain=true;
            else candidates.add(new Box(new Vector3d(c),new double[]{h.x,h.y,h.z},radius,tooth(s)));
        }

        // The same angular bound also holds for an nlerped corner. Over
        // this stroke its angle is monotone in the imposed rotation. The
        // chord and sagitta enclose its arc, and the union box contains the
        // triangles spanning all eight corners, even at different weights.
        private final Quaterniond q=new Quaterniond();
        private final Vector3d lo=new Vector3d(),hi=new Vector3d();
        private final Vector3d[] corners=new Vector3d[8];
        private final double[] blend=new double[8];
        private final ArrayList<StormVolume.Point> flexible=new ArrayList<>();

        boolean separated(StormVolume.Point at,double best) {
            for (int i=0;i<8;i++) {
                int x=at.x()+(i&1),y=at.y()+(i>>1&1),z=at.z()+(i>>2&1);
                var skin=rig.bind(mount.group()+1,x,y,z);
                blend[i]=skin.first()==2?skin.mix():0;
                if (corners[i]==null) corners[i]=new Vector3d();
                corners[i].set(x,y,z).sub(hinge);
            }
            return clearArc(0,best,5);
        }

        private double angle(double turn,double w) {
            return 2*atan2(w*sin(turn*.5),1-w+w*cos(turn*.5));
        }

        private void include(Vector3d point,double angle,double slack) {
            q.rotationAxis(angle,axis.x(),axis.y(),axis.z()).transform(point,temp);
            lo.min(temp.add(-slack,-slack,-slack));
            hi.max(temp.add(2*slack,2*slack,2*slack));
        }

        private boolean clearArc(double from,double to,int steps) {
            if (budget!=null && --budget.remaining<0) return false;
            lo.set(Double.POSITIVE_INFINITY);
            hi.set(Double.NEGATIVE_INFINITY);
            for (int i=0;i<8;i++) {
                double a0=angle(start-from,blend[i]),a1=angle(start-to,blend[i]);
                double slack=corners[i].length()*(1-cos((a1-a0)*.5))+EPS;
                include(corners[i],a0,slack);
                include(corners[i],a1,slack);
            }
            for (int i=0;i<3;i++)
                if (hi.get(i)<target.get(i)-a[i] || lo.get(i)>target.get(i)+a[i]) return true;
            double mid=.5*(from+to);
            return steps>0 && clearArc(from,mid,steps-1) && clearArc(mid,to,steps-1);
        }

        boolean rigid(int x0,int y0,int z0,int x1,int y1,int z1) {
            if (mount.open()) {
                rig.design().centralJaw.range(z0-mount.eye().z(),z1-mount.eye().z(),
                        y0-mount.eye().y(),y1-mount.eye().y(),weight);
                return weight[0]==1;
            }
            double d=Double.POSITIVE_INFINITY,y=d;
            for (int i=0;i<8;i++) {
                int X=(i&1)==0?x0:x1,Y=(i&2)==0?y0:y1,Z=(i&4)==0?z0:z1;
                d=min(d,mount.depth(X,Y,Z));
                y=min(y,mount.height(X,Y,Z));
            }
            return StormRig.jawMix(d-1.e-8,y-1.e-8)==1;
        }

        // Safe advance in radians. With a fixed hinge every material point
        // travels at most (largest radius * change of angle). In particular,
        // even a tooth which enters and leaves within a single tick is tested.
        Stop close(boolean upper) {
            double best=span,ny=0;
            Box chosen=null;
            if (budget==null) volume.forGroup(mount.group()+1,this::candidate);
            if (uncertain) return new Stop(Kind.UNCERTAIN,1,null);
            for (var box:candidates) {
                double u=0;
                for (int step=0;;step++) {
                    if (budget!=null && --budget.remaining<0) return new Stop(Kind.UNCERTAIN,1,null);
                    gap(box,u);
                    if (!Double.isFinite(distance)) return new Stop(Kind.UNCERTAIN,1,null);
                    if (distance<=EPS) {
                        if (u==0) return new Stop(Kind.INITIAL,1,null);
                        if (chosen==null || u<best) {
                            best=u;
                            chosen=box;
                            ny=normal.y;
                        }
                        break;
                    }
                    if (distance>box.speed*(best-u)+EPS || u>=best) break;
                    if (step==95) return new Stop(Kind.UNCERTAIN,1,null);
                    u=min(best,u+advance(box));
                }
            }
            for (var cell:flexible)
                if (!separated(cell,best)) return new Stop(Kind.UNCERTAIN,1,null);
            if (chosen==null) return new Stop(Kind.CLEAR,limit,null);
            double gape=max(limit,1-(1-limit)*best/span);
            // A positive approach speed, a real upper tooth and a finite
            // patch on the bottom of this very post are all required.
            if (upper && chosen.tooth && ny>.45) {
                var hit=footprint(chosen,best);
                if (hit!=null) return new Stop(Kind.PINCH,gape,hit);
            }
            return new Stop(Kind.BRUSH,gape,null);
        }

        // Intersect the bottom face with the moving box just beyond the
        // limiting angle (<= 0.002 block travel). This is a virtual lookahead;
        // the accepted closure stops at first contact. Never debit a tangent.
        Touch footprint(Box box,double u) {
            gap(box,min(span,u+.002/box.speed));
            if (!(distance< -1.e-7)) return null;
            var poly=new ArrayList<Vector3d>();
            for (int i:new int[]{0,1,3,2}) {
                var q=new Vector3d(x+(i&1),y,z+(i>>1)).sub(hinge);
                poly.add(rotation.transformInverse(q).sub(box.center));
            }
            for (int j=0;j<3;j++) for (int sign=-1;sign<=1;sign+=2) {
                var out=new ArrayList<Vector3d>();
                var prev=poly.getLast();
                double d0=sign*prev.get(j)-box.half[j];
                for (var cur:poly) {
                    double d1=sign*cur.get(j)-box.half[j];
                    if ((d0>0)!=(d1>0)) out.add(prev.lerp(cur,d0/(d0-d1),new Vector3d()));
                    if (d1<=0) out.add(cur);
                    prev=cur;
                    d0=d1;
                }
                if (out.size()<3) return null;
                poly=out;
            }
            // Repeated edge vertices can survive all six clip planes.
            // Require genuine area on the post floor, even for a grazing tip.
            var base=poly.getFirst();
            var area=new Vector3d();
            for (int i=2;i<poly.size();i++) {
                var edge=poly.get(i-1).sub(base,new Vector3d());
                area.add(edge.cross(poly.get(i).sub(base,temp)));
            }
            if (!(area.lengthSquared()>1.e-20)) return null;
            var center=new Vector3d();
            for (var q:poly) center.add(q);
            center.div(poly.size()).add(box.center);
            var at=rotation.transform(center,new Vector3d());
            if (at.cross(axis,temp).y<=1.e-5) return null;
            at.add(hinge);
            if (!(at.x>x+1.e-6 && at.x<x+1-1.e-6 && at.z>z+1.e-6 && at.z<z+1-1.e-6)) return null;
            var from=q.rotationAxis(start-u,axis.x(),axis.y(),axis.z()).transform(center,new Vector3d()).add(hinge);
            if (!(from.y<y-1.e-7 && from.distance(at)<.002001)) return null;
            center.add(hinge);
            int i=(int)floor(center.x),j=(int)floor(center.y),k=(int)floor(center.z);
            if (volume.groupAt(i,j,k)!=mount.group()+1 || !tooth(volume.stateAt(i,j,k))) return null;
            return new Touch(i,j,k,from,at.x,at.z);
        }
    }
}
