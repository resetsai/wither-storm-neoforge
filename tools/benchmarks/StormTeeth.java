package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Independent audit of every dental component and every touched unit cell, before the LOD stage. */
public final class StormTeeth {
    private static void check(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private record P(int x,int y,int z) {
        P step(int i,int sign) { return new P(x+sign*(i&1),y+sign*(i>>1&1),z+sign*(i>>2)); }
        Vector3d vector() { return new Vector3d(x,y,z); }
    }

    private record Box(int x,int y,int z,int X,int Y,int Z) {
        long volume() { return (long)(X-x)*(Y-y)*(Z-z); }
        Box common(Box b) {
            return new Box(max(x,b.x),max(y,b.y),max(z,b.z),min(X,b.X),min(Y,b.Y),min(Z,b.Z));
        }
        int rank() { return (x==X?1:0)+(y==Y?1:0)+(z==Z?1:0); }
        double gap2() {
            int dx=max(0,x-X),dy=max(0,y-Y),dz=max(0,z-Z);
            return dx*dx+dy*dy+dz*dz;
        }
        void points(Set<P> sink) {
            for (int i=x;i<=X;i++) for (int j=y;j<=Y;j++) for (int k=z;k<=Z;k++) sink.add(new P(i,j,k));
        }
    }

    private record Node(P rest,StormRig.Skin skin,Vector3d moved) {
        void deform(StormFrame frame) { frame.deform(skin,moved.set(rest.x,rest.y,rest.z)); }
    }

    // A tooth-wide box loses the diagonal clearance of the centre head during closure.
    // Split the original vertex cloud into closed, four-cell YZ slices. Boundary vertices
    // are included on BOTH sides, so each unit cube still belongs to a complete convex hull.
    private static final class Slice {
        final ArrayList<Node> nodes=new ArrayList<>();
        double x,y,z,X,Y,Z;
        void measure(Quaterniond axes,Vector3d v) {
            x=y=z=Double.POSITIVE_INFINITY;
            X=Y=Z=Double.NEGATIVE_INFINITY;
            for (var n:nodes) {
                axes.transform(v.set(n.moved));
                x=min(x,v.x); y=min(y,v.y); z=min(z,v.z);
                X=max(X,v.x); Y=max(Y,v.y); Z=max(Z,v.z);
            }
        }
        double separation2(Slice b) {
            double u=max(0,max(x,b.x)-min(X,b.X));
            double v=max(0,max(y,b.y)-min(Y,b.Y));
            double w=max(0,max(z,b.z)-min(Z,b.Z));
            return u*u+v*v+w*w;
        }
    }

    private static final class Tooth {
        final Node[] nodes;
        final boolean front;
        Slice[] slices;
        Quaterniond measuredIn;
        double x,y,z,X,Y,Z;
        final double[] low=new double[4],high=new double[4];
        Tooth(HeadData head,Set<P> points,int group) {
            nodes=new Node[points.size()];
            int k=0;
            double offset=0,depth=0;
            for (var p:points) {
                nodes[k++]=head.node(p,group);
                var local=head.mount.basis().transformInverse(p.vector().sub(head.mount.eye()));
                offset+=local.x;
                depth+=local.z;
            }
            front=depth/points.size()>-33 && (group==head.upper || abs(offset/points.size())<65);
        }
        void refine(Quaterniond axes,Vector3d v) {
            if (axes==measuredIn) return;
            if (slices==null) {
                var map=new HashMap<Integer,Slice>();
                for (var n:nodes) {
                    var p=n.rest;
                    for (int j=(p.y-1)>>2;j<=(p.y>>2);j++) for (int k=(p.z-1)>>2;k<=(p.z>>2);k++)
                        map.computeIfAbsent(j<<16 | k&65535,key->new Slice()).nodes.add(n);
                }
                slices=map.values().toArray(Slice[]::new);
            }
            for (var part:slices) part.measure(axes,v);
            measuredIn=axes;
        }

        double refineGap(Tooth other,Quaterniond axes,Vector3d v) {
            refine(axes,v);
            other.refine(axes,v);
            double best=Double.POSITIVE_INFINITY;
            for (var l:slices) for (var h:other.slices) best=min(best,l.separation2(h));
            return sqrt(best);
        }

        void measure(StormFrame frame,Quaterniond axes,Vector3d v) {
            measuredIn=null;
            x=y=z=Double.POSITIVE_INFINITY;
            X=Y=Z=Double.NEGATIVE_INFINITY;
            java.util.Arrays.fill(low,Double.POSITIVE_INFINITY);
            java.util.Arrays.fill(high,Double.NEGATIVE_INFINITY);
            for (var n:nodes) {
                n.deform(frame);
                axes.transform(v.set(n.moved));
                x=min(x,v.x); y=min(y,v.y); z=min(z,v.z);
                X=max(X,v.x); Y=max(Y,v.y); Z=max(Z,v.z);
                for (int j=0;j<4;j++) {
                    double p=v.y+v.z*(j-1.5)*.4;
                    low[j]=min(low[j],p); high[j]=max(high[j],p);
                }
            }
        }
        double separation(Tooth b) {
            double u=max(0,max(x,b.x)-min(X,b.X));
            double v=max(0,max(y,b.y)-min(Y,b.Y));
            double w=max(0,max(z,b.z)-min(Z,b.Z));
            double best=sqrt(u*u+v*v+w*w);
            for (int j=0;j<4;j++) best=max(best,(max(low[j],b.low[j])-min(high[j],b.high[j]))/hypot(1,(j-1.5)*.4));
            return best;
        }
    }

    private record Pair(P upper,P lower) {}

    private static final class HeadData {
        private final StormVolume volume;
        private final StormRig rig;
        private final StormRig.Mount mount;
        private final int index,upper,jaw,enamel,calcite;
        private final Set<P> shared=new HashSet<>(),sockets=new HashSet<>(),tips=new HashSet<>();
        private final HashMap<P,Node> lowerNodes=new HashMap<>(),upperNodes=new HashMap<>();
        private final HashMap<P,Node[]> changed=new HashMap<>(),wall=new HashMap<>();
        private final HashSet<Pair> touching=new HashSet<>();
        private final List<Tooth> a,b;
        private long faces,edgeBoxes,pointBoxes;
        private int affected,frames;
        private double minSplit=999,minTet=999,maxTet=-999,minBound=999,minSame=999,minMargin=999;

        HeadData(StormRig rig,int index) {
            this.rig=rig; this.index=index;
            volume=rig.design().volume(); mount=rig.head(index);
            upper=mount.group(); jaw=upper+1;
            enamel=volume.palette().indexOf("minecraft:sea_lantern");
            calcite=volume.palette().indexOf("minecraft:calcite");
            findSeams();
            var high=boxes(upper);
            var low=boxes(jaw);
            a=teeth(high,upper);
            b=teeth(low,jaw);
            check(a.size()==14 && b.size()==(index==1?13:15),"Dental topology");
            check(a.stream().filter(t->t.front).count()==6 && b.stream().filter(t->t.front).count()==5,"Front row");
            double exact=Double.POSITIVE_INFINITY;
            for (var u:high) for (var l:low) exact=min(exact,u.common(l).gap2());
            long blocks=high.stream().mapToLong(Box::volume).sum()+low.stream().mapToLong(Box::volume).sum();
            check(sqrt(exact)==(index==1?5:4),"Rest gap");
            rigidTeeth(upper,high);
            rigidTeeth(jaw,low);
            findAffected();
            System.out.printf("DENTAL_REST g=%d blocks=%d teeth=%d+%d gap=%.1f sharedFaces=%d sharedCorners=%d"
                            +" enamelEdges=%d enamelPoints=%d tipCorners=%d touchingCellPairs=%d affectedCells=%d affectedVertices=%d%n",
                    upper,blocks,a.size(),b.size(),sqrt(exact),faces,shared.size(),edgeBoxes,pointBoxes,tips.size(),
                    touching.size(),changed.size(),affected);
        }

        // A shared station and full weight guarantee one rotation, including
        // during interpolation. Test the volume, not just exposed face vertices.
        private void rigidTeeth(int group,List<Box> boxes) {
            var wanted=new StormRig.Skin(upper,group==upper?0:2,1);
            long count=0;
            for (var b:boxes) for (int x=b.x;x<b.X;x++) for (int y=b.y;y<b.Y;y++) for (int z=b.z;z<b.Z;z++) {
                for (int j=0;j<8;j++) {
                    var p=new P(x+(j&1),y+(j>>1&1),z+(j>>2));
                    var s=node(p,group);
                    check(wanted.equals(s.skin),"Distorted tooth");
                    count++;
                }
                for (int j=0;j<3;j++) for (int sign=-1;sign<=1;sign+=2) {
                    var c=new P(x+(j==0?sign:0),y+(j==1?sign:0),z+(j==2?sign:0));
                    if (group(c)!=group) continue;
                    for (int i=0;i<8;i++) check(wanted.equals(node(c.step(i,1),group).skin),"Distorted tooth root");
                }
            }
            System.out.printf("DENTAL_RIGID g=%d corners=%d halo=true%n",group,count);
        }

        private Node node(P p,int g) {
            return (g==upper?upperNodes:lowerNodes).computeIfAbsent(p,k->{
                int common=shared.contains(k)?upper:g;
                return new Node(k,rig.surface(g,common,k.x,k.y,k.z),new Vector3d());
            });
        }

        private void findSeams() {
            volume.forGroup(jaw,(x,y,z,X,Y,Z,state,g)->{
                var l=new Box(x,y,z,X,Y,Z);
                var halo=new StormVolume.Bounds(x-1,y-1,z-1,X+1,Y+1,Z+1);
                volume.forGroup(upper,halo,(i,j,k,I,J,K,other,h)->{
                    Box overlap=l.common(new Box(i,j,k,I,J,K));
                    int rank=overlap.rank();
                    check(rank>0 && overlap.gap2()==0,"Overlapping input");
                    overlap.points(shared);
                    if (rank==1) {
                        overlap.points(sockets);
                        faces+=(long)max(1,overlap.X-overlap.x)*max(1,overlap.Y-overlap.y)*max(1,overlap.Z-overlap.z);
                    }
                    if (state==enamel || state==calcite || other==enamel || other==calcite) {
                        check(rank>=2 && state==enamel && volume.palette().get(other).equals("minecraft:obsidian"),
                                "Dental face attached to an opposing material");
                        overlap.points(tips);
                        if (rank==2) edgeBoxes++; else pointBoxes++;
                    }
                });
            });
            check(faces==volume.groups().get(jaw).attachment().faces() && tips.size()==new int[]{28,0,19}[index],"Seam size");
            int minDistance=999;
            for (var p:sockets) for (var q:tips)
                minDistance=min(minDistance,max(max(abs(p.x-q.x),abs(p.y-q.y)),abs(p.z-q.z)));
            if (!tips.isEmpty()) {
                check(minDistance==9,"Molar stencil affects a socket");
                System.out.printf("DENTAL_SOCKET g=%d nearest=%d%n",upper,minDistance);
            }
            for (var p:shared) {
                var old=rig.bind(upper,p.x,p.y,p.z);
                var up=node(p,upper);
                var down=node(p,jaw);
                check(old.equals(rig.bind(jaw,p.x,p.y,p.z))==!tips.contains(p),"Broken or welded socket");
                check(up.skin.equals(old),"Upper surface changed");
                check(rig.surface(jaw,jaw,p.x,p.y,p.z).equals(down.skin),"Lower material split from its neighbor");
                check(up.skin.equals(down.skin)==!tips.contains(p),"Wrong split at "+p);
                if (tips.contains(p)) check(!sockets.contains(p),"Split shared face at "+p);
            }
        }

        List<Box> boxes(int g) {
            var out=new ArrayList<Box>();
            volume.forGroup(g,(x,y,z,X,Y,Z,s,q)->{
                if (s==enamel || s==calcite) out.add(new Box(x,y,z,X,Y,Z));
            });
            return out;
        }

        // Union only positive-area contacts. Edge and corner connectivity must give the same partition.
        List<Tooth> teeth(List<Box> boxes,int g) {
            int[] root=new int[boxes.size()];
            for (int i=0;i<root.length;i++) {
                root[i]=i;
                for (int j=0;j<i;j++) {
                    var q=boxes.get(i).common(boxes.get(j));
                    if (q.gap2()==0 && q.rank()==1) root[find(root,i)]=find(root,j);
                }
            }
            var components=new HashMap<Integer,Set<P>>();
            for (int i=0;i<root.length;i++) {
                for (int j=0;j<i;j++) if (find(root,i)!=find(root,j))
                    check(boxes.get(i).common(boxes.get(j)).gap2()>0,"Neighboring teeth touch");
                boxes.get(i).points(components.computeIfAbsent(find(root,i),k->new HashSet<>()));
            }
            return components.values().stream().map(s->new Tooth(this,s,g)).toList();
        }

        private static int find(int[] parent,int n) {
            while (parent[n]!=n) { parent[n]=parent[parent[n]]; n=parent[n]; }
            return n;
        }

        private Node[] cell(P p,int g) {
            Node[] c=new Node[8];
            for (int i=0;i<8;i++) c[i]=node(p.step(i,1),g);
            return c;
        }

        private int group(P p) { return volume.groupAt(p.x,p.y,p.z); }

        void findAffected() {
            var nearby=new HashSet<P>();
            for (var p:tips) {
                for (int i=0;i<8;i++) for (int j=0;j<8;j++) {
                    P u=p.step(i,-1),l=p.step(j,-1);
                    if (group(u)==upper && group(l)==jaw) touching.add(new Pair(u,l));
                }
                var halo=new StormVolume.Bounds(p.x-11,p.y-11,p.z-11,p.x+11,p.y+11,p.z+11);
                volume.forGroup(jaw,halo,(x,y,z,X,Y,Z,s,g)->new Box(x,y,z,X-1,Y-1,Z-1).points(nearby));
            }
            for (var p:nearby) {
                var c=cell(p,jaw);
                changed.put(p,c);
            }
            for (var pair:touching) {
                wall.computeIfAbsent(pair.upper,k->cell(k,upper));
                check(changed.containsKey(pair.lower),"Unmoved contact");
            }
            Set<P> measured=new HashSet<>();
            for (var nodes:changed.values()) for (var n:nodes) if (n.skin.first()==2 && measured.add(n.rest)) {
                check(!sockets.contains(n.rest),"Detached socket");
                affected++;
            }
        }
        private static double det(Vector3d p,Vector3d a,Vector3d b,Vector3d c) {
            double x=a.x-p.x,y=a.y-p.y,z=a.z-p.z;
            double u=b.x-p.x,v=b.y-p.y,w=b.z-p.z;
            double r=c.x-p.x,s=c.y-p.y,t=c.z-p.z;
            return x*(v*t-w*s)+y*(w*r-u*t)+z*(u*s-v*r);
        }

        // All six Kuhn tetrahedra and all eight one-sided corner frames.
        private void volume(Node[] c) {
            for (int i=0;i<8;i++) {
                double d=det(c[i].moved,c[i^1].moved,c[i^2].moved,c[i^4].moved);
                ratio((Integer.bitCount(i)&1)==0?d:-d);
            }
            for (int a=1;a<=4;a*=2) for (int b=1;b<=4;b*=2) if (a!=b) {
                double d=det(c[0].moved,c[a].moved,c[a|b].moved,c[7].moved);
                ratio((a==1&&b==2 || a==2&&b==4 || a==4&&b==1)?d:-d);
            }
        }

        private void ratio(double d) {
            minTet=min(minTet,d);
            maxTet=max(maxTet,d);
        }

        private double joints(StormFrame frame,double gape) {
            double split=Double.POSITIVE_INFINITY;
            for (var c:changed.values()) {
                for (var n:c) n.deform(frame);
                volume(c);
            }
            for (var c:wall.values()) for (var n:c) n.deform(frame);
            for (var p:tips) {
                var up=node(p,upper);
                var down=node(p,jaw);
                split=min(split,up.moved.distance(down.moved));
            }
            for (var pair:touching) {
                var top=wall.get(pair.upper);
                var bottom=changed.get(pair.lower);
                // The old two cells shared one edge or vertex. A positive directional
                // gap now separates their complete eight-point convex hulls.
                var n=pair.upper.vector().sub(pair.lower.vector()).normalize();
                var q=new Quaterniond().nlerp(frame.orientation(upper,1),top[0].skin.mix());
                int edge=n.x==0 ? 1 : n.y==0 ? 2 : n.z==0 ? 4 : 0;
                int anchor=(n.x<0?1:0) | (n.y<0?2:0) | (n.z<0?4:0);
                q.transform(n);
                if (edge>0) {
                    var tangent=new Vector3d(top[anchor|edge].moved).sub(top[anchor].moved).normalize();
                    n.fma(-n.dot(tangent),tangent).normalize();
                }
                double l=Double.POSITIVE_INFINITY,r=Double.NEGATIVE_INFINITY;
                for (int i=0;i<8;i++) {
                    l=min(l,n.dot(top[i].moved));
                    r=max(r,n.dot(bottom[i].moved));
                }
                if (gape>0) {
                    // A long diagonal stroke can leave the line of centres.
                    // Try the three wall normals too. Any positive projection
                    // gap separates all 64 pairs of corners and their hulls.
                    double gap=l-r;
                    for (int j=1;j<=4;j*=2) {
                        var axis=new Vector3d(top[j].moved).sub(top[0].moved).normalize();
                        double minA=Double.POSITIVE_INFINITY,maxA=Double.NEGATIVE_INFINITY;
                        double minB=Double.POSITIVE_INFINITY,maxB=Double.NEGATIVE_INFINITY;
                        for (int i=0;i<8;i++) {
                            double a=axis.dot(top[i].moved), b=axis.dot(bottom[i].moved);
                            minA=min(minA,a); maxA=max(maxA,a);
                            minB=min(minB,b); maxB=max(maxB,b);
                        }
                        gap=max(gap,max(minA-maxB,minB-maxA));
                    }
                    minMargin=min(minMargin,gap);
                }
                else check(abs(l-r)<1e-8,"Rest edge");
            }
            if (frame.action()==null) {
                for (var c:changed.values()) for (var n:c)
                    check(n.moved.distance(n.rest.vector())<1e-9,"Rest vertex changed");
            }
            if (!tips.isEmpty()) {
                if (gape>0) minSplit=min(minSplit,split/gape);
                else check(split<1e-9,"Rest split");
            }
            return tips.isEmpty()?0:split;
        }

        private void measure(StormFrame frame,boolean log) {
            var head=frame.action()==null ? null : frame.action().head(index);
            double gape=head==null ? (index==1?1:0) : head.gape();
            var axes=new Quaterniond(frame.orientation(upper,1)).mul(mount.basis()).conjugate();
            var v=new Vector3d();
            var lowerAxes=new Quaterniond(frame.orientation(upper,3)).mul(mount.basis()).conjugate();
            for (var tooth:a) tooth.measure(frame,axes,v);
            for (var tooth:b) tooth.measure(frame,axes,v);
            double bound=999,same=999,front=999;
            for (var high:a) for (var low:b) {
                double gap=high.separation(low);
                if (index==1 && gap<4) {
                    // Each set of enclosing slice boxes gives a lower bound
                    // on separation. A rotated row can project too broadly
                    // in skull axes alone. Keep both independent bounds.
                    gap=max(gap,high.refineGap(low,axes,v));
                    gap=max(gap,high.refineGap(low,lowerAxes,v));
                }
                bound=min(bound,gap);
                if (high.front && low.front) front=min(front,gap);
            }
            for (var row:List.of(a,b)) for (int i=0;i<row.size();i++) for (int j=0;j<i;j++)
                same=min(same,row.get(i).separation(row.get(j)));
            minBound=min(minBound,bound);
            minSame=min(minSame,same);
            double split=joints(frame,gape);
            if (log) System.out.printf("DENTAL_POSE g=%d pose=%s gape=%.3f interBound=%.6f frontBound=%.6f sameBound=%.6f split=%.6f%n",
                    upper,head==null?"bind":"bite",gape,bound,front,same,split);
            frames++;
        }

        void run(boolean quick) {
            measure(rig.rest(),true);
            var cue=new Cue(Beat.BITE,0,index,-11,8,-1,4123);
            for (double target:new double[]{index==1?.012:.075,.25,.5,.75,1}) {
                double start=51,end=65;
                for (int i=0;i<54;i++) {
                    double t=.5*(start+end);
                    if (sample(t,cue).head(index).gape()>target) start=t; else end=t;
                }
                var pose=sample(.5*(start+end),cue);
                check(abs(pose.head(index).gape()-target)<1e-8,"Gape schedule");
                measure(rig.frame(pose),true);
            }
            if (!quick) {
                for (int i=0;i<=duration(Beat.BITE);i++) measure(rig.frame(sample(i,cue)),false);
                for (int i=205;i<260;i++) if (i%4!=0) measure(rig.frame(sample(i*.25,cue)),false);
                for (int yaw:new int[]{-24,24}) for (int pitch:new int[]{-17,17}) {
                    var turned=new Cue(Beat.BITE,0,index,yaw,pitch,-1,4123);
                    for (int i=44;i<=79;i++) measure(rig.frame(sample(i,turned)),false);
                }
            }
            System.out.printf("DENTAL_SUM g=%d frames=%d interBound=%.6f sameBound=%.6f",upper,frames,minBound,minSame);
            if (!tips.isEmpty()) System.out.printf(" minSplitPerGape=%.6f touchingPairMargin=%.6f ratio=%.6f..%.6f",
                    minSplit,minMargin,minTet,maxTet);
            System.out.println();
            check(minBound>3 && minSame>.99,"Dental clearance");
            if (!tips.isEmpty()) {
                check(minSplit>2.65 && minMargin>.02,"Insufficient molar separation");
                check(minTet>.35 && maxTet<1.7,"Unstable local deformation");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        StormJawSection.audit(rig);
        for (int i=0;i<3;i++) new HeadData(rig,i).run(args.length>1);
    }
}
