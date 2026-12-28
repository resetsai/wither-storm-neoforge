package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.*;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Compare actual lower-jaw material against a rigid rotation about the authored hinge. */
public final class StormJawRoot {
    private final StormRig rig;
    private final StormVolume volume;
    private final StormRig.Mount head;
    private final int g,h;
    private final int ox,oy,oz,n,nn;
    private final int[] delta;
    private final BitSet lower=new BitSet(),upper=new BitSet(),teeth=new BitSet();
    private final BitSet edge=new BitSet(),dental=new BitSet(),sockets=new BitSet(),contacts=new BitSet();
    private final List<Probe> probes=new ArrayList<>();
    private final List<Pair> pairs=new ArrayList<>();
    private record Probe(Vector3d point,StormRig.Skin skin,StormRig.Skin skull,int bin,boolean tooth) {}
    private record Pair(int high,int low) {}
    private Vector3d rest(int i) { return new Vector3d(ox+i%n,oy+i/n%(nn/n),oz+i/nn); }
    private Vector3d local(int i) { return head.basis().transformInverse(rest(i).sub(head.eye())); }
    private boolean at(BitSet set,int i) {
        for (int step:delta) if (set.get(i-step)) return true;
        return false;
    }
    private StormRig.Skin skin(int index,int owner) {
        var p=rest(index);
        return rig.surface(owner,at(upper,index)?g:owner,(int)p.x,(int)p.y,(int)p.z);
    }
    private StormJawRoot(StormRig rig,int h) {
        this.rig=rig; this.h=h; head=rig.head(h); g=head.group();
        volume=rig.design().volume();
        var box=volume.groups().get(g+1).bounds();
        ox=box.x0()-4; oy=box.y0()-4; oz=box.z0()-4;
        n=box.x1()+4-ox;
        nn=n*(box.y1()+4-oy);
        delta=new int[]{0,1,n,n+1,nn,nn+1,nn+n,nn+n+1};
        var region=new StormVolume.Bounds(ox,oy,oz,box.x1()+4,box.y1()+4,box.z1()+4);
        volume.forEach(region,(x,y,z,X,Y,Z,s,q)->{
            if (q!=g && q!=g+1) return;
            for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) {
                int start=(k-oz)*nn+(j-oy)*n-ox;
                (q==g?upper:lower).set(start+x,start+X);
                if (q==g+1 && (s==6 || s==17)) teeth.set(start+x,start+X);
            }
        });
        int faces=0;
        int[] near={1,n,nn};
        for (int p=lower.nextSetBit(0);p>=0;p=lower.nextSetBit(p+1)) {
            boolean surface=false;
            for (int j=0;j<3;j++) for (int bit=0;bit<=1;bit++) {
                int q=p+(2*bit-1)*near[j];
                if (!lower.get(q)) surface=true;
                if (upper.get(q)) {
                    faces++;
                    for (int k=0;k<8;k++) if ((k>>j&1)==bit) sockets.set(p+delta[k]);
                }
            }
            if (surface || teeth.get(p)) for (int step:delta) edge.set(p+step);
            if (!teeth.get(p)) continue;
            for (int step:delta) {
                dental.set(p+step);
                if (at(upper,p+step)) contacts.set(p+step);
            }
            for (int i=-1;i<=1;i++) for (int j=-1;j<=1;j++) for (int k=-1;k<=1;k++) {
                int q=p+i+j*n+k*nn;
                if (upper.get(q)) pairs.add(new Pair(q,p));
            }
        }
        if (faces!=volume.groups().get(g+1).attachment().faces()
                || contacts.cardinality()!=(h==0?28:19)) throw new AssertionError("Wrong seams");
        System.out.printf("ROOT g=%d voxels=%d teeth=%d faces=%d contactPairs=%d%n",g+1,
                lower.cardinality(),teeth.cardinality(),faces,pairs.size());
        for (var b:List.of(sockets,contacts,dental)) {
            var lo=new Vector3d(1e9); var hi=new Vector3d(-1e9);
            for (int p=b.nextSetBit(0);p>=0;p=b.nextSetBit(p+1)) {
                var a=local(p); lo.min(a); hi.max(a);
            }
            System.out.printf("ROOT_POINTS g=%d set=%s count=%d extent=[%.2f,%.2f;%.2f,%.2f;%.2f,%.2f]%n",
                    g+1,b==sockets?"socket":b==contacts?"molar":"teeth",b.cardinality(),
                    lo.x,hi.x,lo.y,hi.y,lo.z,hi.z);
        }
        for (int p=edge.nextSetBit(0);p>=0;p=edge.nextSetBit(p+1)) {
            var a=local(p);
            int bin=(int)floor((a.z+160)/20);
            var low=skin(p,g+1);
            var high=skin(p,g);
            if (sockets.get(p) && !low.equals(high)) throw new AssertionError("Split socket");
            if (bin>=0 && bin<9)
                probes.add(new Probe(rest(p),low,high,bin,dental.get(p)));
        }
    }

    private static final class Meter {
        double dy,ideal,error,peak;
        int n;
    }

    private void sampleAt(StormFrame f,int tick) {
        var up=new Quaterniond(f.orientation(g,1)).mul(head.basis()).transform(new Vector3d(0,1,0));
        var meters=new Meter[18];
        Arrays.setAll(meters,k->new Meter());
        var skull=new Vector3d();
        var jaw=new Vector3d();
        var full=new Vector3d();
        var rigid=new StormRig.Skin(g,2,1);
        for (var p:probes) {
            var m=meters[p.bin+(p.tooth?0:9)];
            f.deform(p.skull,skull.set(p.point));
            f.deform(p.skin,jaw.set(p.point));
            f.deform(rigid,full.set(p.point));
            m.dy+=skull.dot(up)-jaw.dot(up);
            m.ideal+=skull.dot(up)-full.dot(up);
            m.error+=jaw.distanceSquared(full);
            m.peak=max(m.peak,jaw.distance(full));
            m.n++;
        }
        for (int i=0;i<18;i++) {
            var m=meters[i]; if (m.n==0) continue;
            System.out.printf("ROOT_OPEN g=%d t=%d gape=%.4f %s z=%d n=%d drop=%.3f rigid=%.3f rms=%.3f max=%.3f%n",g+1,tick,
                    f.action()==null?0:f.action().head(h).gape(),i<9?"tooth":"gum",20*(i%9)-160,m.n,
                    m.dy/m.n,m.ideal/m.n,sqrt(m.error/m.n),m.peak);
        }
    }
    private static double gap(Vector3d[] a,Vector3d[] b,Vector3d axis) {
        double d=axis.lengthSquared();
        if (d<1.e-16) return -1;
        double l=1.e7,L=-1.e7,r=1.e7,R=-1.e7;
        for (int i=0;i<8;i++) {
            double u=axis.dot(a[i]),v=axis.dot(b[i]);
            l=min(u,l); L=max(u,L); r=min(v,r); R=max(v,R);
        }
        return max(l-R,r-L)/sqrt(d);
    }
    // A strict separating projection certifies all triangles between the eight corners.
    private static double separate(Vector3d[] a,Vector3d[] b,double stop) {
        var u=new Vector3d(); var v=new Vector3d(); var axis=new Vector3d();
        for (int i=0;i<8;i++) u.add(a[i]).sub(b[i]);
        double best=gap(a,b,u);
        if (best>=stop) return stop;
        for (var tri:new Vector3d[][]{a,b}) {
            for (int i=0;i<6;i++) for (int j=i+1;j<7;j++) for (int k=j+1;k<8;k++) {
                tri[j].sub(tri[i],u).cross(tri[k].sub(tri[i],v),axis);
                best=max(best,gap(a,b,axis));
                if (best>=stop) return stop;
            }
        }
        for (int i=0;i<7;i++) for (int j=i+1;j<8;j++)
            for (int k=0;k<7;k++) for (int l=k+1;l<8;l++) {
                a[j].sub(a[i],u).cross(b[l].sub(b[k],v),axis);
                best=max(best,gap(a,b,axis));
                if (best>=stop) return stop;
            }
        return best;
    }
    private static final class Hull {
        final Vector3d[] c=new Vector3d[8];
        final Vector3d lo=new Vector3d(1e7),hi=new Vector3d(-1e7);
        void include(Vector3d v) { lo.min(v); hi.max(v); }
        boolean near(Hull other,double pad) {
            return lo.x<=other.hi.x+pad && lo.y<=other.hi.y+pad && lo.z<=other.hi.z+pad
                    && hi.x>=other.lo.x-pad && hi.y>=other.lo.y-pad && hi.z>=other.lo.z-pad;
        }
    }

    private final class Clearance {
        final StormFrame frame;
        final Hull[] band={new Hull(),new Hull()};
        final List<Hull> molars=new ArrayList<>();
        int candidates,tests,rear;
        double bound=2.5;
        final Vector3d tmp=new Vector3d();
        final double sag;
        Clearance(StormFrame f) {
            frame=f;
            sag=1-abs(f.orientation(g,1).w());
            for (int p=teeth.nextSetBit(0);p>=0;p=teeth.nextSetBit(p+1)) {
                var a=local(p);
                if (a.z>=-140) continue;
                var cell=new Hull();
                for (int i=0;i<8;i++) {
                    int q=p+delta[i];
                    var v=f.deform(skin(q,g+1),rest(q));
                    cell.c[i]=v;
                    cell.include(v);
                    band[a.x<0?0:1].include(v);
                }
                molars.add(cell);
            }
            if (molars.isEmpty()) throw new AssertionError("Missing posterior teeth");
        }
        void check(int x,int y,int z,int X,int Y,int Z,int state,int group) {
            // The skull turns around one pivot. Every nlerped vertex is within
            // radius * (1-cos(theta/2)) of the chord between its two endpoints.
            Hull box=new Hull();
            double radius=0;
            for (int i=0;i<8;i++) {
                tmp.set((i&1)==0?x:X,(i&2)==0?y:Y,(i&4)==0?z:Z);
                box.include(tmp);
                radius=max(radius,tmp.distance(head.pivot()));
                box.include(frame.orientation(g,1).transform(tmp.sub(head.pivot())).add(head.pivot()));
            }
            double d=radius*sag+max(0,bound)+1.e-7;
            if (!box.near(band[0],d) && !box.near(band[1],d)) return;
            for (int i=x;i<X;i++) for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) {
                candidates++;
                Hull upper=new Hull();
                for (int r=0;r<8;r++) {
                    int px=i+(r&1),py=j+(r>>1&1),pz=k+(r>>2);
                    var binding=rig.corner(px,py,pz);
                    if (binding.first()!=0 || binding.group()!=0 && binding.group()!=g)
                        throw new AssertionError("Unexpected upper transform");
                    var v=frame.deform(binding,new Vector3d(px,py,pz));
                    upper.c[r]=v;
                    upper.include(v);
                }
                if (!upper.near(band[0],bound) && !upper.near(band[1],bound)) continue;
                rear++;
                for (var m:molars) if (m.near(upper,bound)) {
                    tests++;
                    double gap=separate(upper.c,m.c,bound);
                    if (gap<bound) {
                        bound=max(0,gap);
                        if (bound==0) throw new AssertionError("Unresolved overlap near upper "+i+","+j+","+k);
                    }
                }
            }
        }
    }
    private void clearance(StormFrame f,int tick) {
        var query=new Clearance(f);
        volume.forGroup(g,query::check);
        double margin=1.e7;
        for (var pair:pairs) {
            var a=new Vector3d[8]; var b=new Vector3d[8];
            for (int i=0;i<8;i++) {
                int s=pair.high+delta[i],t=pair.low+delta[i];
                a[i]=f.deform(skin(s,g),rest(s));
                b[i]=f.deform(skin(t,g+1),rest(t));
            }
            margin=min(margin,separate(a,b,margin));
        }
        System.out.printf("ROOT_GAP g=%d t=%d molarCells=%d upperCandidates=%d near=%d tests=%d lowerBound=%.6f originalPairs=%.6f%n",
                g+1,tick,query.molars.size(),query.candidates,query.rear,query.tests,query.bound,margin);
    }

    private static double det(Vector3d p,Vector3d a,Vector3d b,Vector3d c) {
        double i=a.x-p.x,j=a.y-p.y,k=a.z-p.z;
        double l=b.x-p.x,m=b.y-p.y,n=b.z-p.z;
        double r=c.x-p.x,s=c.y-p.y,t=c.z-p.z;
        return i*(m*t-n*s)-j*(l*t-n*r)+k*(l*s-m*r);
    }

    private void compression(StormFrame f,int tick) {
        var mapped=new Vector3d[lower.length()+delta[7]];
        var c=new Vector3d[8];
        double lo=1e7,hi=-1e7;
        int worst=0,negative=0,weak=0;
        for (int p=lower.nextSetBit(0);p>=0;p=lower.nextSetBit(p+1)) {
            for (int j=0;j<8;j++) {
                int k=p+delta[j];
                if (mapped[k]==null) mapped[k]=f.deform(skin(k,g+1),rest(k));
                c[j]=mapped[k];
            }
            double a=1e7,b=-1e7;
            for (int j=0;j<8;j++) {
                double d=det(c[j],c[j^1],c[j^2],c[j^4]);
                d=(Integer.bitCount(j)&1)==0?d:-d;
                a=min(a,d); b=max(b,d);
            }
            for (int j=1;j<=4;j*=2) for (int k=1;k<=4;k*=2) if (j!=k) {
                double d=det(c[0],c[j],c[j|k],c[7]);
                d=j==1&&k==2 || j==2&&k==4 || j==4&&k==1?d:-d;
                a=min(a,d); b=max(b,d);
            }
            if (a<lo) { lo=a; worst=p; }
            hi=max(hi,b);
            if (a<=0) negative++;
            if (a<.2) weak++;
        }
        var p=local(worst); var raw=rest(worst);
        System.out.printf("ROOT_TET g=%d t=%d min=%.6f max=%.6f weak=%d negative=%d local=%.2f,%.2f,%.2f source=%.0f,%.0f,%.0f%n",
                g+1,tick,lo,hi,weak,negative,p.x,p.y,p.z,raw.x,raw.y,raw.z);
        if (negative>0 || !Double.isFinite(lo+hi)) throw new AssertionError("Inverted mandible cell");
    }
    private void run() {
        var active=new Cue(Beat.BITE,834,h,6,9,2,824);
        int shut=824,open=824;
        for (int tick=825;tick<=957;tick++) {
            double a=sample(tick,active).head(h).gape();
            if (a<sample(shut,active).head(h).gape()) shut=tick;
            if (a>sample(open,active).head(h).gape()) open=tick;
        }
        var times=new LinkedHashSet<>(List.of(889,947,884,shut,open));
        for (int tick:times) {
            var f=rig.frame(sample(tick,active));
            if (tick==889 || tick==947 || tick==884) sampleAt(f,tick);
            if (f.action().head(h).gape()==0) continue; // Authored edge contacts at exact closure.
            compression(f,tick);
            clearance(f,tick);
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (int h:new int[]{0,2}) new StormJawRoot(rig,h).run();
    }
}
