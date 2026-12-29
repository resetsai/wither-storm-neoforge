package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.*;
import org.joml.Vector3d;

/** Measure each connected tooth in the user's SVOL, independently of screen-space detail. */
public final class StormDentalGrid {
    private int changed;
    private final StormRig rig;
    private final StormVolume volume;
    private final StormRig.Mount head;
    private final int g,h;
    private record P(int x,int y,int z) {
        P step(int i,int d) { return new P(x+d*(i&1),y+d*(i>>1&1),z+d*(i>>2&1)); }
        Vector3d vector() { return new Vector3d(x,y,z); }
    }

    private static boolean white(int s) { return s==6 || s==17; }
    private Vector3d local(P p) { return head.basis().transformInverse(p.vector().sub(head.eye())); }
    private record Cell(int s,int g) {}
    private final Map<P,Cell> cache=new HashMap<>();
    private Cell cell(P p) {
        return cache.computeIfAbsent(p,k->new Cell(volume.stateAt(k.x,k.y,k.z),volume.groupAt(k.x,k.y,k.z)));
    }
    private final class Extent {
        final Vector3d lo=new Vector3d(1e7),hi=new Vector3d(-1e7);
        final Set<P> points=new HashSet<>();
        final Set<P> cells=new HashSet<>();
        int count;
        void vertex(P p) {
            if (points.add(p)) {
                var a=local(p);
                lo.min(a);
                hi.max(a);
            }
        }
        void all(P p) {
            if (cells.add(p)) for (int j=0;j<8;j++) vertex(p.step(j,1));
        }
        void log(String label) {
            System.out.printf("DENTAL_CONTACT group=%d %s faces=%d cells=%d points=%d x=[%.3f,%.3f] y=[%.3f,%.3f] z=[%.3f,%.3f]%n",
                    g,label,count,cells.size(),points.size(),lo.x,hi.x,lo.y,hi.y,lo.z,hi.z);
        }
    }
    private final Map<P,StormRig.Skin> skin=new HashMap<>();
    private final Set<P> whiteCells=new LinkedHashSet<>();
    private final List<Set<P>> teeth=new ArrayList<>();
    private StormDentalGrid(StormRig rig,int g) {
        this.rig=rig; this.g=g; h=(g-10)/2; head=rig.head(h); volume=rig.design().volume();
        volume.forGroup(g,(x,y,z,X,Y,Z,s,q)->{
            if (!white(s)) return;
            for (int i=x;i<X;i++) for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) whiteCells.add(new P(i,j,k));
        });
        var remaining=new LinkedHashSet<>(whiteCells);
        while (!remaining.isEmpty()) {
            var tooth=new LinkedHashSet<P>();
            var queue=new ArrayDeque<P>();
            queue.add(remaining.getFirst());
            while (!queue.isEmpty()) {
                var p=queue.removeFirst();
                if (!remaining.remove(p)) continue;
                tooth.add(p);
                for (int i=1;i<=4;i*=2) {
                    queue.add(p.step(i,1)); queue.add(p.step(i,-1));
                }
            }
            teeth.add(tooth);
        }
        teeth.sort(Comparator.comparingDouble(t->t.stream().mapToDouble(p->local(p).z).average().orElseThrow()));
        var all=new Extent();
        var faces=new TreeMap<Integer,Extent>();
        var mates=new TreeMap<Integer,Extent>();
        var touching=new TreeMap<Integer,Extent>();
        for (var p:whiteCells) {
            all.all(p);
            for (int i=1;i<=4;i*=2) for (int d=-1;d<=1;d+=2) {
                var q=p.step(i,d);
                var b=cell(q);
                if (b.g<0 || white(b.s) && b.g==g) continue;
                var area=faces.computeIfAbsent(b.g*256+b.s,key->new Extent());
                area.count++;
                mates.computeIfAbsent(b.g*256+b.s,key->new Extent()).all(q);
                for (int j=0;j<8;j++) if (((j&i)>0)==(d>0)) area.vertex(p.step(j,1));
            }
        }
        for (var v:all.points) {
            int c=g;
            for (int j=0;j<8;j++) {
                var b=cell(v.step(j,-1));
                if (b.g>=0 && b.g!=g)
                    touching.computeIfAbsent(b.g*256+b.s,key->new Extent()).vertex(v);
                c=StormRig.common(c,b.g);
            }
            skin.put(v,rig.surface(g,c,v.x,v.y,v.z));
        }
        if (teeth.size()!=(g==13 ? 13 : 14+(g&1)) || faces.keySet().stream().anyMatch(k->k>>8!=g))
            throw new AssertionError("Unexpected tooth count or cross-group tooth surface");
        all.log("white="+teeth.size());
        for (int k:faces.keySet()) {
            String tag="groupMaterial="+(k>>8)+","+(k&255);
            faces.get(k).log("common "+tag);
            mates.get(k).log("neighbor "+tag);
        }
        for (int k:touching.keySet()) touching.get(k).log("vertex groupMaterial="+(k>>8)+","+(k&255));
    }
    private void measure(StormFrame f,int tick) {
        var full=new StormRig.Skin(g&~1,(g&1)==0?0:2,1);
        var moved=new HashMap<P,Vector3d>();
        var bias=new HashMap<P,Double>();
        for (var entry:skin.entrySet()) {
            var p=entry.getKey();
            var v=f.deform(entry.getValue(),p.vector());
            moved.put(p,v);
            bias.put(p,v.distance(f.deform(full,p.vector())));
        }
        int index=0,distorted=0,off=0;
        double minLen=1e7,maxLen=-1e7,peak=0,worst=0;
        var a=new Vector3d();
        var b=new Vector3d();
        var v=new Vector3d[8];
        for (var tooth:teeth) {
            double lo=1e7,hi=-1e7,cos=0,error=0,z=0;
            int shifted=0,warped=0;
            P witness=null;
            for (var p:tooth) {
                z+=local(p).z;
                double change=0;
                for (int i=0;i<8;i++) {
                    var q=p.step(i,1);
                    v[i]=moved.get(q);
                    change=max(change,bias.get(q));
                }
                if (change>1e-8) shifted++;
                error=max(error,change);
                double l=1.e7,L=0,r=0;
                for (int i=0;i<8;i++) for (int j=1;j<=4;j*=2) {
                    v[i^j].sub(v[i],a);
                    l=min(l,a.length()); L=max(L,a.length());
                    for (int k=j<<1;k<=4;k*=2)
                        r=max(r,abs(a.angleCos(v[i^k].sub(v[i],b))));
                }
                if (!Double.isFinite(l+L+r+change)) throw new AssertionError("Non-finite dental geometry");
                if (l<1-1.e-8 || L>1+1.e-8 || r>1.e-8) warped++;
                if (witness==null || r>cos) witness=p;
                lo=min(lo,l); hi=max(hi,L); cos=max(cos,r);
            }
            distorted+=warped;
            off+=shifted;
            minLen=min(minLen,lo); maxLen=max(maxLen,hi); peak=max(peak,cos); worst=max(worst,error);
            System.out.printf("DENTAL_CELL g=%d t=%d tooth=%d z=%.2f bad=%d/%d shifted=%d length=%.6f..%.6f angle=%.4f delta=%.6f witness=%d,%d,%d%n",
                    g,tick,++index,z/tooth.size(),warped,tooth.size(),shifted,lo,hi,
                    toDegrees(asin(min(1,cos))),error,witness.x,witness.y,witness.z);
        }
        changed+=distorted+off;
        System.out.printf("DENTAL_GRID g=%d t=%d gape=%.5f bad=%d/%d shifted=%d length=%.6f..%.6f angle=%.4f delta=%.6f%n",
                g,tick,f.action()==null?0:f.action().head(h).gape(),distorted,whiteCells.size(),off,minLen,maxLen,
                toDegrees(asin(min(1,peak))),worst);
    }

    private void run() {
        var active=new Cue(Beat.BITE,834,h,6,9,2,824);
        for (int tick:new int[]{889,947,884,899}) measure(rig.frame(sample(tick,active)),tick);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        boolean rigid=true;
        for (int g:new int[]{10,11,12,13,14,15}) {
            var audit=new StormDentalGrid(rig,g);
            audit.run();
            rigid&=audit.changed==0;
        }
        if (!rigid && !Arrays.asList(args).contains("--baseline"))
            throw new AssertionError("Tooth geometry drifted from its own rigid jaw");
    }
}
