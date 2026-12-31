package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Random;
import org.joml.Intersectiond;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Offline SVOL deformation and penetration diagnostic. A positive sample is evidence, not clearance. */
public final class StormArmAudit {
    private static final int[] FIRST={1,3,2,6,4,5}, SECOND={3,2,6,4,5,1};
    private final StormRig rig;
    private final StormVolume volume;
    private final ArrayList<Span> spans=new ArrayList<>();
    private final ArrayList<Arm> arms=new ArrayList<>();
    private final HashSet<String> witnesses=new HashSet<>();
    private int frames;
    private long checked;
    private final Vector3d[] corners=new Vector3d[8], other=new Vector3d[8];
    private final Vector3d u=new Vector3d(),v=new Vector3d(),w=new Vector3d(),cross=new Vector3d();
    private final Vector3d point=new Vector3d(),probe=new Vector3d(),rest=new Vector3d();
    private final Quaterniond q=new Quaterniond();
    private final boolean strict;
    private String scene;
    private int time;

    private record Address(int x,int y,int z) {
        Vector3d corner(int i,Vector3d out) { return out.set(x+(i&1),y+(i>>1&1),z+(i>>2)); }
        @Override public String toString() { return x+","+y+","+z; }
    }

    private static final class Cell {
        final Address pos;
        final StormRig.Skin[] skins=new StormRig.Skin[8];

        Cell(StormRig rig,Address pos) {
            this.pos=pos;
            for (int i=0;i<8;i++) skins[i]=rig.corner(pos.x+(i&1),pos.y+(i>>1&1),pos.z+(i>>2));
        }
        void project(StormFrame f,Vector3d[] out) {
            for (int i=0;i<8;i++) f.deform(skins[i],pos.corner(i,out[i]));
        }
    }

    private final class Span {
        final Arm arm;
        final int g,k;
        final ArrayList<Cell> cells=new ArrayList<>();
        final ArrayList<Span> check=new ArrayList<>();
        final ArrayList<Address> sample=new ArrayList<>();
        int count;
        double radius;
        Vector3dc a,b;
        final double[] extreme=new double[8];
        final Address[] at=new Address[8];
        Span(Arm arm,int k) {
            this.arm=arm; this.k=k; this.g=arm.g;
            radius=Math.max(arm.path.radius(k),arm.path.radius(k+1));
        }
        void include(Address p,double radial,Vector3d relative,int keep,Random random) {
            radius=Math.max(radial,radius);
            int i=random.nextInt(++count);
            if (sample.size()<keep) sample.add(p);
            else if (i<keep) sample.set(i,p);
            for (int j=0;j<8;j++) {
                double d=((j&1)==0?relative.x:-relative.x)+((j&2)==0?relative.y:-relative.y)
                        +((j&4)==0?relative.z:-relative.z);
                if (d>extreme[j]) { extreme[j]=d; at[j]=p; }
            }
        }
        void bake() {
            for (var address:at) if (address!=null) sample.add(address);
            var seen=new HashSet<Address>();
            for (var address:sample) if (seen.add(address)) cells.add(new Cell(rig,address));
            radius+=2;
        }
    }

    private final class Arm {
        final ArmPath path;
        final int g;
        final Span[] parts;
        double minTet=1,minCorner=1,minEdge=1,maxEdge=1,maxTurn;
        long folded, cells;
        String where="rest",shortest="rest",longest="rest";

        Arm(ArmPath path,int keep) {
            this.path=path; this.g=path.group();
            parts=new Span[path.last()];
            for (int i=0;i<parts.length;i++) {
                parts[i]=new Span(this,i);
                spans.add(parts[i]);
            }
            var random=new Random(7712831+g);
            volume.forGroup(g,(x,y,z,X,Y,Z,state,group)->{
                // Opposite edges and an interior sample. Keep separate reservoirs by rest station.
                for (int j=0;j<3;j++) {
                    int i=j==2 ? -1 : (x+y+z+4*j)&7;
                    var p=new Address(i<0?random.nextInt(x,X):(i&1)==0?x:X-1,
                            i<0?random.nextInt(y,Y):(i&2)==0?y:Y-1,
                            i<0?random.nextInt(z,Z):(i&4)==0?z:Z-1);
                    // Bucket by the nearest rest chord independently of the skin binding,
                    // so revisions compare the same actual source cells.
                    int start=0;
                    double k=0, best=Double.POSITIVE_INFINITY;
                    point.set(p.x+.5,p.y+.5,p.z+.5);
                    for (int n=0;n<parts.length;n++) {
                        var base=path.point(n);
                        v.set(path.point(n+1)).sub(base);
                        double t=Math.clamp(u.set(point).sub(base).dot(v)/v.lengthSquared(),0,1);
                        double d=u.fma(-t,v).lengthSquared();
                        if (d<best) { best=d; start=n; k=n+t; }
                    }
                    var center=path.point(start).lerp(path.point(start+1),k-start,rest);
                    u.set(p.x+.5,p.y+.5,p.z+.5).sub(center);
                    parts[start].include(p,u.length(),u,keep,random);
                }
            });
            for (var s:parts) s.bake();
            dock();
        }
        private void dock() {
            int parent=g<16?0:1;
            double[] max={0,0};
            volume.forGroup(g,(x,y,z,X,Y,Z,state,group)->{
                var region=new StormVolume.Bounds(x-1,y-1,z-1,X+1,Y+1,Z+1);
                volume.forGroup(parent,region,(u,v,w,U,V,W,S,G)->{
                    for(int i=Math.max(x,u);i<=Math.min(X,U);i++) for(int j=Math.max(y,v);j<=Math.min(Y,V);j++)
                        for(int k=Math.max(z,w);k<=Math.min(Z,W);k++) {
                            max[0]=Math.max(max[0],path.coordinate(i,j,k)); max[1]++;
                        }
                });
            });
            double gap=(path.s(path.root())-max[0])*path.length();
            System.out.printf("DOCK %2d contacts=%.0f margin=%.4f%n",g,max[1],gap);
            if (!(max[1]>0 && gap>=0)) throw new AssertionError("unfixed attachment "+g);
        }
    }

    private double triple(Vector3dc x,Vector3dc y,Vector3dc z) { return x.cross(y,cross).dot(z); }

    /** Test six body-diagonal tetrahedra and the local handedness of all eight vertex edge triples. */
    private void inspect(Span s,Cell cell) {
        var a=s.arm;
        double corner=1,tet=1;
        var o=corners[0];
        for (int i=0;i<8;i++) {
            var c=corners[i];
            u.set(corners[i^1]).sub(c);
            v.set(corners[i^2]).sub(c);
            w.set(corners[i^4]).sub(c);
            double j=triple(u,v,w);
            if ((Integer.bitCount(i)&1)!=0) j=-j;
            corner=Math.min(corner,j);
            double lo=Math.min(u.lengthSquared(),Math.min(v.lengthSquared(),w.lengthSquared()));
            double hi=Math.max(u.lengthSquared(),Math.max(v.lengthSquared(),w.lengthSquared()));
            if (lo<a.minEdge) {
                a.minEdge=lo;
                a.shortest=scene+"@"+time+" span="+s.k+" xyz="+cell.pos;
            }
            if (hi>a.maxEdge) {
                a.maxEdge=hi;
                a.longest=scene+"@"+time+" span="+s.k+" xyz="+cell.pos;
            }
        }
        w.set(corners[7]).sub(o);
        for (int i=0;i<6;i++) tet=Math.min(tet,triple(u.set(corners[FIRST[i]]).sub(o),
                v.set(corners[SECOND[i]]).sub(o),w));
        if (Math.min(tet,corner)<Math.min(a.minTet,a.minCorner))
            a.where=scene+"@"+time+" span="+s.k+" xyz="+cell.pos;
        a.minCorner=Math.min(corner,a.minCorner);
        a.minTet=Math.min(tet,a.minTet);
        a.cells++;
        if (!(corner>0 && tet>0)) a.folded++;
    }

    private static double distanceSquared(Span p,Span q,Vector3d x,Vector3d y) {
        var a=p.a; var b=p.b; var c=q.a; var d=q.b;
        return Intersectiond.findClosestPointsLineSegments(a.x(),a.y(),a.z(),b.x(),b.y(),b.z(),
                c.x(),c.y(),c.z(),d.x(),d.y(),d.z(),x,y);
    }

    private void broad(StormFrame f) {
        for (var p:spans) {
            p.a=f.station(p.g,p.k); p.b=f.station(p.g,p.k+1);
            p.check.clear();
            double d=Math.abs(f.orientation(p.g,p.k).dot(f.orientation(p.g,p.k+1)));
            double slope=4*Math.tan(.5*Math.acos(Math.min(1,d)))*p.radius/p.a.distance(p.b);
            p.arm.maxTurn=Math.max(p.arm.maxTurn,slope);
        }
        for (int i=0;i<spans.size();i++) {
            var p=spans.get(i);
            for (int j=i+1;j<spans.size();j++) {
                var t=spans.get(j);
                if (p.k<p.arm.path.root() && t.k<t.arm.path.root()) continue;
                double r=p.radius+t.radius;
                if (p.g==t.g && (t.arm.path.s(t.k)-p.arm.path.s(p.k+1))*p.arm.path.length()<r) continue;
                double extent=r+1.1*(p.arm.path.segment(p.k+1)+t.arm.path.segment(t.k+1));
                if (Math.abs(t.a.x()-p.a.x())>extent || Math.abs(t.a.y()-p.a.y())>extent) continue;
                if (distanceSquared(p,t,u,v)>r*r) continue;
                p.check.add(t);
                t.check.add(p);
            }
        }
    }

    private static double distanceSquared(Span s,Vector3d center,Vector3d tmp) {
        var a=s.a; var b=s.b;
        Intersectiond.findClosestPointOnLineSegment(a.x(),a.y(),a.z(),b.x(),b.y(),b.z(),
                center.x,center.y,center.z,tmp);
        return center.distanceSquared(tmp);
    }

    /** Invert one station interval only as a search aid. No positive result without a real cell below. */
    private double inverse(StormFrame f,Span s,double t) {
        var path=s.arm.path;
        f.orientation(s.g,s.k).nlerp(f.orientation(s.g,s.k+1),t,q);
        s.a.lerp(s.b,t,probe);
        q.transformInverse(probe.negate().add(point));
        probe.add(path.point(s.k).lerp(path.point(s.k+1),t,rest));
        return path.station(path.coordinate(probe.x,probe.y,probe.z))-s.k-t;
    }

    private boolean search(StormFrame f,Span s) {
        if (distanceSquared(s,point,u)>s.radius*s.radius) return false;
        double a=0,b=1,fa=inverse(f,s,a);
        if (fa< -1e-6) return false;
        if (Math.abs(fa)<1e-7) return true;
        double fb=inverse(f,s,b);
        if (fb>1e-6) return false;
        if (Math.abs(fb)<1e-7) return true;
        for (int k=0;k<12;k++) {
            double mid=a+(b-a)*Math.clamp(fa/(fa-fb),.05,.95);
            double diff=inverse(f,s,mid);
            if (Math.abs(diff)<1.e-6) break;
            if (diff<0) { b=mid; fb=diff; }
            else { a=mid; fa=diff; }
        }
        return true;
    }

    private boolean inside(Vector3d p,Vector3d[] c) {
        var o=c[0];
        var r=new Vector3d(p).sub(o);
        w.set(c[7]).sub(o);
        for (int i=0;i<6;i++) {
            u.set(c[FIRST[i]]).sub(o); v.set(c[SECOND[i]]).sub(o);
            double det=triple(u,v,w);
            if (det<=1.e-5) continue;
            double a=triple(r,v,w)/det, b=triple(u,r,w)/det, d=triple(u,v,r)/det;
            if (a>.0001 && b>.0001 && d>.0001 && a+b+d<.9999) return true;
        }
        return false;
    }

    private String pair(int a,int b) {
        return scene+":"+Math.min(a,b)+"/"+Math.max(a,b);
    }

    private boolean confirm(StormFrame frame,int g,Cell from,int otherGroup) {
        int x=(int)Math.floor(probe.x),y=(int)Math.floor(probe.y),z=(int)Math.floor(probe.z);
        var hit=new Address(x,y,z);
        if (hit.equals(from.pos) || volume.groupAt(x,y,z)!=otherGroup) return false;
        checked++;
        for (int i=0;i<8;i++) {
            var p=hit.corner(i,other[i]);
            frame.deform(rig.corner((int)p.x,(int)p.y,(int)p.z),p);
        }
        if (!inside(point,other) || !inside(point,corners)) return false;
        if (witnesses.add(pair(g,otherGroup))) {
            System.out.printf("OVERLAP %s@%d A=%d:%s B=%d:%s intersection=(%.6f,%.6f,%.6f)%n",
                    scene,time,g,from.pos,otherGroup,hit,point.x,point.y,point.z);
        }
        return true;
    }

    private void narrow(StormFrame f,Span s,Cell cell) {
        // The sample lies strictly inside the 0/1/3/7 tetrahedron. It can only prove a
        // penetration, never that a whole span is clear.
        point.set(corners[0]).mul(.21).fma(.17,corners[1]).fma(.27,corners[3]).fma(.35,corners[7]);
        if (s.k>=s.arm.path.root()) {
            int g=volume.groupAt((int)Math.floor(point.x),(int)Math.floor(point.y),(int)Math.floor(point.z));
            if ((g==0 || g==1) && !witnesses.contains(pair(s.g,g))) {
                probe.set(point);
                confirm(f,s.g,cell,g);
            }
        }
        for (var t:s.check) {
            if (witnesses.contains(pair(s.g,t.g))) continue;
            if (search(f,t)) confirm(f,s.g,cell,t.g);
        }
    }

    private void frame(String label,int tick,StormFrame f) {
        scene=label; time=tick; frames++;
        broad(f);
        for (var span:spans) {
            if (span.k<span.arm.path.root()-1) continue;
            for (var c:span.cells) {
                c.project(f,corners);
                inspect(span,c);
                narrow(f,span,c);
            }
        }
    }

    private record Extreme(double value,String scene,int age,StormFrame frame) {}

    /** Use centerline distance and orientation as rankings. Confirm shortlisted poses on real cells. */
    private void scanLanes(boolean material) {
        // The unposed design remains at its authored stations. A task solver must see
        // exactly the same base as an observer before overriding the curve.
        var still=rig.rest();
        var action=sample(85,new Cue(Beat.PULL,0,2,16,-7,17,251));
        var base=rig.frame(action);
        rig.frame(action,(path,points)->{
            for (int i=0;i<points.length;i++) {
                if (still.station(path.group(),i).distanceSquared(path.point(i))>1.e-16)
                    throw new AssertionError("Moved rest pose "+path.group());
                if (base.station(path.group(),i).distanceSquared(points[i])>1.e-16)
                    throw new AssertionError("Late or missing steering "+path.group());
            }
        });
        var near=new Extreme[21*21];
        var turn=new Extreme[21];
        double maxLengthError=0;
        int poses=0;
        int[] hurt={16,17,18,19,20,2,3,4,5,6,7,8,9,1};
        for (var beat:Beat.values()) for (int j=0;j<(beat==Beat.IDLE?1:48);j++) {
            var cue=new Cue(beat,j*137,j%3,j%3==0?-12:16,-7,hurt[j%hurt.length],251+j*59);
            String label=beat.name()+"/"+j;
            for (int t=0;t<=(beat==Beat.IDLE?3600:duration(beat));t+=8) {
                var pose=sample(cue.start()+t,cue);
                var f=rig.frame(pose);
                poses++;
                for (var p:spans) {
                    var path=p.arm.path;
                    p.a=f.station(p.g,p.k); p.b=f.station(p.g,p.k+1);
                    double d=p.a.distance(p.b);
                    if (p.k<path.root()) {
                        if (p.b.distanceSquared(path.point(p.k+1))>1.e-16)
                            throw new AssertionError("Moved attachment "+p.g);
                        continue;
                    }
                    double mid=(path.s(p.k)+path.s(p.k+1))*.5;
                    double w=ArmPath.smooth((mid-path.s(path.root()))/(p.g>=4 && p.g<=9 ? .07 : .15));
                    double expected=path.segment(p.k+1)*(1+w*(pose.bend(p.g,mid).stretch()-1));
                    maxLengthError=Math.max(maxLengthError,Math.abs(d-expected));
                    double dot=Math.abs(f.orientation(p.g,p.k).dot(f.orientation(p.g,p.k+1)));
                    double speed=4*Math.tan(.5*Math.acos(Math.min(1,dot)))*p.radius/d;
                    if (p.g==20 || material) {
                        // This arch runs close to the back wall. Check its sampled material in
                        // every pose. The cross-arm shortlist below is separate.
                        scene=label; time=t; p.check.clear();
                        for (var c:p.cells) {
                            c.project(f,corners); inspect(p,c);
                            if (p.g==20) narrow(f,p,c);
                        }
                    }
                    if (turn[p.g]==null || speed>turn[p.g].value) turn[p.g]=new Extreme(speed,label,t,f);
                }
                for (int i=0;i<spans.size();i++) {
                    var p=spans.get(i);
                    for (int k=i+1;k<spans.size();k++) {
                        var r=spans.get(k);
                        if (r.g==p.g || p.k<p.arm.path.root() && r.k<r.arm.path.root()) continue;
                        double radius=p.radius+r.radius;
                        double bound=1.5*radius+1.1*(p.arm.path.segment(p.k+1)+r.arm.path.segment(r.k+1));
                        if (p.a.distanceSquared(r.a)>bound*bound) continue;
                        double ratio=Math.sqrt(Math.max(0,distanceSquared(p,r,u,v)))/radius;
                        int index=21*p.g+r.g;
                        if (ratio<1.5 && (near[index]==null || ratio<near[index].value))
                            near[index]=new Extreme(ratio,label,t,f);
                    }
                }
            }
        }
        System.out.printf("LANES poses=%d maxLengthError=%.3g%n",poses,maxLengthError);
        if (!(maxLengthError<1.e-8)) throw new AssertionError("Steering changed segment length");
        for (int i=0;i<near.length;i++) if (near[i]!=null) {
            var e=near[i];
            System.out.printf("NEAR %d/%d ratio=%.4f worst=%s@%d%n",i/21,i%21,e.value,e.scene,e.age);
            frame(e.scene,e.age,e.frame);
        }
        for (var e:turn) if (e!=null) frame(e.scene,e.age,e.frame);
    }


    private void run(boolean quick,boolean ik,boolean stress,boolean rejectFold) {
        for (int t=0;!stress && t<1200;t+=quick?72:22) frame("IDLE",t,rig.frame(sample(t,idle())));
        for (var beat:new Beat[]{Beat.PULL,Beat.SWEEP,Beat.BITE,Beat.HURT,Beat.GUARD,Beat.MOVE}) {
            if (stress) break;
            if (quick && beat!=Beat.PULL && beat!=Beat.SWEEP && beat!=Beat.GUARD) continue;
            for (int side:new int[]{0,2}) {
                var cue=new Cue(beat,0,side,side==0?-12:16,-7,side==0?6:17,251);
                for (int t=0;t<=duration(beat);t+=quick?17:8) frame(beat.name()+side,t,rig.frame(sample(t,cue)));
            }
        }
        if (ik) for (int variant=0;variant<(stress?8:1);variant++) {
            var reach=new ArmReach[21];
            var target=new Vector3d[21];
            for (var a:arms) {
                reach[a.g]=new ArmReach(a.path);
                double x=variant==0?.09:.18*Math.cos(variant*1.35);
                double y=variant==0?0:.18*Math.sin(variant*1.35);
                double z=variant==0?.07:.12*Math.cos(variant*1.71);
                var tip=new Vector3d(a.path.point(a.path.last()));
                target[a.g]=tip.add(x*a.path.reach(),y*a.path.reach(),z*a.path.reach());
            }
            for (int k=0;k<=105;k++) {
                final int t=k;
                var frame=rig.frame(sample(k,idle()),(path,points)->
                        reach[path.group()].tick(t<64?target[path.group()]:null,points,.019*path.reach(),ArmReach.OPEN));
                if (t%(quick?10:4)==0) frame("REACH"+variant,t,frame);
            }
        }
        long total=0,bad=0;
        for (var a:arms) {
            System.out.printf("ARM %2d tests=%d tet=%.5f corner=%.5f edge=%.4f..%.4f turn=%.3f folded=%d worst=%s%n",
                    a.g,a.cells,a.minTet,a.minCorner,Math.sqrt(a.minEdge),Math.sqrt(a.maxEdge),
                    a.maxTurn,a.folded,a.where);
            System.out.printf("EDGE %2d short=%s long=%s%n",a.g,a.shortest,a.longest);
            total+=a.cells; bad+=a.folded;
        }
        System.out.printf("RESULT poses=%d cells=%d tetrahedra=%d corners=%d folded=%d narrow=%d witnesses=%d%n",
                frames,total,6*total,8*total,bad,checked,witnesses.size());
        if ((strict || rejectFold) && bad!=0) throw new AssertionError("Material inversion");
        if (strict && !witnesses.isEmpty()) throw new AssertionError("Material overlap");
    }

    private StormArmAudit(StormRig rig,int keep,boolean strict) {
        this.rig=rig; this.volume=rig.design().volume(); this.strict=strict;
        for (int i=0;i<8;i++) { corners[i]=new Vector3d(); other[i]=new Vector3d(); }
        for (var path:rig.arms()) arms.add(new Arm(path,keep));
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        boolean quick=Arrays.asList(args).contains("--quick");
        boolean strict=Arrays.asList(args).contains("--strict");
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        boolean stress=Arrays.asList(args).contains("--stress");
        boolean enableIk=stress || Arrays.asList(args).contains("--reach");
        boolean rejectFold=Arrays.asList(args).contains("--reject-fold");
        var audit=new StormArmAudit(rig,quick?10:32,strict);
        boolean material=Arrays.asList(args).contains("--material");
        if (material || Arrays.asList(args).contains("--lanes")) audit.scanLanes(material);
        audit.run(quick,enableIk,stress,rejectFold);
    }
}
