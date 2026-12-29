package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.motion.StormSpatial.Hit;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial.Result;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial.Status;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Point;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import org.joml.Vector3d;

/** Independent reference probes against real, unmerged SVOL cells. No game runtime. */
public final class StormSpatialAudit {
    private final StormRig rig;
    private final StormVolume volume;
    private int vertices,seams,faces,checks;
    private final Random random=new Random(846921L);

    private StormSpatialAudit(Path data) throws Exception {
        rig=new StormRig(StormDesign.from(data));
        volume=rig.design().volume();
    }

    private static void require(boolean test,String detail) {
        if (!test) throw new AssertionError(detail);
    }

    private Hit solid(Result r,String reason) {
        checks++;
        var h=r.hit();
        require(!r.clear() && r.status()==Status.HIT && h!=null,reason+" got "+r);
        require(h.group()==volume.groupAt(h.x(),h.y(),h.z())
                && h.state()==volume.stateAt(h.x(),h.y(),h.z()) && h.state()>0
                && Double.isFinite(h.distance()) && h.point().isFinite() && h.normal().isFinite(),reason);
        return h;
    }

    private void air(Result r,String reason) {
        checks++;
        require(r.clear() && r.status()==Status.MISS && r.hit()==null,reason+" got "+r);
    }

    private void unknown(Result r) {
        checks++;
        require(!r.clear() && r.status()==Status.UNKNOWN && r.hit()==null,"Did not fail closed");
    }

    private StormRig.Skin skin(int g,int x,int y,int z) {
        int owner=g;
        for (int i=0;i<8;i++)
            owner=StormRig.common(owner,volume.groupAt(x-(i&1),y-(i>>1&1),z-(i>>2)));
        return rig.surface(g,owner,x,y,z);
    }

    private Vector3d corner(StormFrame f,int g,Point cell,int i) {
        int x=cell.x()+(i&1),y=cell.y()+(i>>1&1),z=cell.z()+(i>>2);
        return f.project(skin(g,x,y,z),new Vector3d(x,y,z));
    }

    private void bounds(StormFrame[] frames,boolean quick) {
        int[] index={0};
        var poses=Arrays.stream(frames).map(StormSpatialBounds::new).toList();
        var reach=Arrays.stream(frames).map(StormFootprint::new).toList();
        volume.forEach((x,y,z,X,Y,Z,s,g)->{
            if (++index[0]%(quick?991:127)!=0) return;
            int frame=random.nextInt(frames.length);
            int i=random.nextInt(x,X+1),j=random.nextInt(y,Y+1),k=random.nextInt(z,Z+1);
            var position=frames[frame].deform(skin(g,i,j,k),new Vector3d(i,j,k));
            var at=frames[frame].project(skin(g,i,j,k),new Vector3d(i,j,k));
            require(reach.get(frame).near(at.x,at.y,at.z,0),"Coarse screen dropped a corner of "+g);
            var bounds=poses.get(frame);
            for (int d:new int[]{0,2,24,192}) {
                int a=Math.min(i,X-1),b=Math.min(j,Y-1),c=Math.min(k,Z-1);
                var tile=new Bounds(a-d,b-d,c-d,a+1+d,b+1+d,c+1+d);
                bounds.set(g,tile);
                if (g>=2 && bounds.mixed(g,tile)) bounds.includeSeams(g,tile);
                for (int axis=0;axis<3;axis++)
                    require(position.get(axis)>=bounds.min.get(axis)-1.e-8
                            && position.get(axis)<=bounds.max.get(axis)+1.e-8,"Missed corner g="+g+" at "+tile);
                vertices++;
            }
        });
    }

    private record Surface(Point cell,int axis,int sign) {}

    private Surface surface(int g) {
        if (g==0) return new Surface(volume.groups().get(g).undersideTip(),1,-1);
        if (g==1) return new Surface(new Point(8,386,0),0,1);
        var p=volume.groups().get(g).path().getLast();
        for (int i=0;i<6;i++) {
            int axis=(g+i/2)%3,sign=((g+i)&1)==0?1:-1;
            int[] coord={p.x(),p.y(),p.z()};
            while (volume.groupAt(coord[0],coord[1],coord[2])==g) coord[axis]+=sign;
            if (volume.stateAt(coord[0],coord[1],coord[2])!=0) continue;
            coord[axis]-=sign;
            return new Surface(new Point(coord[0],coord[1],coord[2]),axis,sign);
        }
        throw new AssertionError("No exposed face for "+g);
    }

    private record Probe(Vector3d point,Vector3d normal,String label) {}

    private Probe face(StormFrame f,int g,int index) {
        var face=surface(g);
        var p=face.cell;
        int axis=face.axis,sign=face.sign,u=(axis+(sign>0?1:2))%3,v=3-u-axis;
        int i=sign>0?1<<axis:0,j=i|1<<u,k=i|1<<v;
        var a=corner(f,g,p,i);
        var b=corner(f,g,p,(index&1)==0?j:j|k);
        var c=corner(f,g,p,(index&1)==0?j|k:k);
        var normal=new Vector3d(b).sub(a).cross(new Vector3d(c).sub(a)).normalize();
        var point=new Vector3d(a).mul(.2).fma(.3,b).fma(.5,c);
        var outside=new Vector3d(point).fma(.05,normal);
        var inside=new Vector3d(point).fma(-.05,normal);
        String label="frame="+index+" g="+g+" face="+face;
        var hit=solid(StormSpatial.ray(f,outside,inside),label);
        require(hit.group()==g && hit.x()==p.x() && hit.y()==p.y() && hit.z()==p.z()
                        && hit.axis()==axis && hit.sign()==sign && !hit.inside()
                        && Math.abs(hit.distance()-.05)<1.e-7 && hit.point().distance(point)<1.e-7
                        && hit.normal().dot(normal)>.99999999,label+" got "+hit);
        air(StormSpatial.ray(f,outside,new Vector3d(point).fma(.01,normal)),label);
        var center=new Vector3d(point).fma(.01,normal);
        var touch=solid(StormSpatial.box(f,new Vector3d(center).sub(.011,.011,.011),
                new Vector3d(center).add(.011,.011,.011)),label);
        require(!touch.inside() && touch.group()==g && touch.axis()==axis && touch.sign()==sign,label);
        air(StormSpatial.box(f,new Vector3d(outside).sub(.01,.01,.01),
                new Vector3d(outside).add(.01,.01,.01)),label);
        var inner=solid(StormSpatial.box(f,new Vector3d(inside).sub(.001,.001,.001),
                new Vector3d(inside).add(.001,.001,.001)),label);
        require(inner.inside() && inner.axis()==-1 && inner.sign()==0 && inner.distance()==0,label);
        faces++;
        return new Probe(point,normal,label);
    }

    private void seam(StormFrame frame,int g) {
        var p=volume.groups().get(g).attachment().member();
        var diagonal=corner(frame,g,p,0).lerp(corner(frame,g,p,7),.5);
        var hit=solid(StormSpatial.ray(frame,diagonal,diagonal),"attachment g="+g);
        require(hit.inside() && hit.distance()==0 && hit.group()==g,"weld "+hit);
        seams++;
    }

    private void cavity(StormFrame f) {
        var a=f.transform(new Vector3d(-40,386.5,.5));
        var b=f.transform(new Vector3d(40,386.5,.5));
        var h=solid(StormSpatial.ray(f,a,b),"left of core");
        var r=solid(StormSpatial.ray(f,b,a),"right of core");
        require(h.x()==-9 && r.x()==8 && h.sign()==-1 && r.sign()==1
                && Math.abs(h.distance()-31)<1.e-7 && Math.abs(r.distance()-31)<1.e-7,"core interval");
        air(StormSpatial.ray(f,f.transform(new Vector3d(-20,405,.5)),
                f.transform(new Vector3d(20,405,.5))),"clear over real core");
        var hole=f.transform(new Vector3d(0,405,.5));
        air(StormSpatial.box(f,new Vector3d(hole).sub(.5,.5,.5),new Vector3d(hole).add(.5,.5,.5)),"hole");
        var above=f.transform(new Vector3d(0,396.25,.5));
        solid(StormSpatial.box(f,new Vector3d(above).sub(.5,.5,.5),new Vector3d(above).add(.5,.5,.5)),"straddle");
    }

    private void molar(int jaw,int x,int y,int z) {
        var cue=new StormScore.Cue(StormScore.Beat.PULL,0,(jaw-11)/2,0,0,-1,124);
        var f=rig.frame(StormScore.sample(74,cue));
        var lower=f.project(skin(jaw,x,y,z),new Vector3d(x,y,z));
        var upper=f.project(rig.corner(x,y,z),new Vector3d(x,y,z));
        var gap=lower.lerp(upper,.5,new Vector3d());
        require(lower.distance(upper)>2.5,"side molar was not articulated");
        air(StormSpatial.box(f,new Vector3d(gap).sub(.01,.01,.01),
                new Vector3d(gap).add(.01,.01,.01)),"open side jaw");
        var tooth=solid(StormSpatial.ray(f,gap,lower),"lower tooth");
        var cheek=solid(StormSpatial.ray(f,gap,upper),"upper cheek");
        // Even a short ray used to exhaust 512 candidates on the east
        // molar. Require the exact same witnesses with headroom left.
        var down=solid(StormSpatial.query(f,gap,lower,false,4096,384),"bounded tooth");
        var up=solid(StormSpatial.query(f,gap,upper,false,4096,384),"bounded cheek");
        require(tooth.equals(down) && cheek.equals(up),"budget changed endpoint");
        require(tooth.group()==jaw && cheek.group()==jaw-1 && tooth.point().distance(lower)<1.e-7
                && cheek.point().distance(upper)<1.e-7,"owner-specific contact");
    }

    private void boundaries() {
        var f=rig.rest();
        var p=new Vector3d(-10,396,.5);
        var h=solid(StormSpatial.ray(f,p,new Vector3d(-8,396,.5)),"coplanar edge");
        require(Math.abs(h.distance()-1)<1.e-7,"edge "+h);
        solid(StormSpatial.ray(f,p,new Vector3d(-9,396,0)),"endpoint corner");
        air(StormSpatial.ray(f,new Vector3d(-10,396.0001,.5),new Vector3d(-8,396.0001,.5)),"almost touching");
        unknown(StormSpatial.ray(f,p,new Vector3d(p).add(0,257,0)));
        unknown(StormSpatial.ray(f,new Vector3d(Double.NaN,0,0),p));
        unknown(StormSpatial.box(f,p,new Vector3d(p).sub(0,1,0)));
        unknown(StormSpatial.box(f,p,new Vector3d(p).add(0,0,65)));
        unknown(StormSpatial.ray(null,p,p));
        // A genuine occupied cell behind a deliberately exhausted budget.
        var core=new Vector3d(0,387,.5);
        unknown(StormSpatial.query(f,p,core,false,1,1));
        unknown(StormSpatial.query(f,p,core,false,1000,0));
        unknown(StormSpatial.query(f,core,core,true,1000,0));
    }

    // Unposed differential oracle. An axis-parallel ray and integer-free endpoints
    // allow exact independent enumeration of every touched source voxel.
    private void reference(boolean quick) {
        var f=rig.rest();
        for (int i=0;i<(quick?63:420);i++) {
            var p=surface(i%21).cell;
            var a=new Vector3d(p.x()+random.nextDouble(-4,4),p.y()+random.nextDouble(-4,4),
                    p.z()+random.nextDouble(-4,4));
            int axis=random.nextInt(3),dir=random.nextBoolean()?1:-1;
            int size=(i&1)==0?6:192;
            a.setComponent(axis,a.get(axis)-size*dir*.5);
            var b=new Vector3d(a).setComponent(axis,a.get(axis)+size*dir);
            var result=StormSpatial.ray(f,a,b);
            var low=new Vector3d(a).min(b);
            var high=new Vector3d(low).add(i%3==0?32:1,i%3==0?32:1,i%3==0?32:1);
            var clip=new Bounds((int)Math.floor(low.x),(int)Math.floor(low.y),(int)Math.floor(low.z),
                    (int)Math.ceil(high.x),(int)Math.ceil(high.y),(int)Math.ceil(high.z));
            boolean[] occupied={false};
            volume.forEach(clip,(x,y,z,X,Y,Z,s,g)->occupied[0]=true);
            var witness=StormSpatial.box(f,low,high);
            if (occupied[0]) solid(witness,"reference box "+i);
            else air(witness,"reference box "+i);
            int[] x={(int)Math.floor(a.x),(int)Math.floor(a.y),(int)Math.floor(a.z)};
            int j=0;
            while (j<=size && volume.stateAt(x[0],x[1],x[2])==0) {
                x[axis]+=dir;
                j++;
            }
            if (j>size) air(result,"reference "+i);
            else {
                var hit=solid(result,"reference "+i);
                double distance=j==0?0:Math.abs(x[axis]+(dir<0?1:0)-a.get(axis));
                require(hit.x()==x[0] && hit.y()==x[1] && hit.z()==x[2]
                        && Math.abs(hit.distance()-distance)<1.e-7,"reference "+i+" got "+hit);
            }
        }
    }

    private StormFrame pose(int i) {
        var beat=StormScore.Beat.values()[i%8];
        double tick=i*193.37;
        var cue=new StormScore.Cue(beat,tick-74,i%3,18,-11,2+i%19,65+i);
        var pose=StormScore.sample(tick,cue);
        if (i%6!=3) return rig.frame(pose);
        // Accepted player-directed poses can override the default motion.
        return rig.frame(pose,(arm,points)->{
            if (arm.group()!=2) return;
            var pivot=points[arm.root()];
            for (int j=arm.root()+1;j<points.length;j++)
                points[j].sub(pivot).rotateY(.02).add(pivot);
        });
    }

    // The middle attachment need not be monotone in depth or height.
    // Probe every lattice extremum and the intervening half-cell samples.
    private void centralBounds() {
        var random=new Random(133512L);
        var h=rig.head(1);
        var pose=rig.frame(StormScore.sample(65,new StormScore.Cue(StormScore.Beat.BITE,0,1,-11,8,-1,4123)));
        var field=rig.design().centralJaw;
        var bounds=new StormSpatialBounds(pose);
        var range=new double[2];
        int samples=0,interior=0;
        var v=new Vector3d();
        for (int n=0;n<512;n++) {
            int y0=random.nextInt(-224,-54), z0=random.nextInt(-196,-88);
            int y1=y0+random.nextInt(1,34), z1=z0+random.nextInt(1,34);
            int x=(int)h.eye().x(),y=(int)h.eye().y(),z=(int)h.eye().z();
            bounds.set(13,new Bounds(x-1,y+y0,z+z0,x+1,y+y1,z+z1));
            field.range(z0,z1,y0,y1,range);
            double lo=1,hi=0;
            for (int r:new int[]{y0,y1}) for (int k:new int[]{z0,z1}) {
                double w=field.mix(k,r);
                lo=Math.min(lo,w);
                hi=Math.max(hi,w);
            }
            boolean missed=false;
            for (double r=y0;r<=y1;r+=.5) for (double k=z0;k<=z1;k+=.5) {
                double w=field.mix(k,r);
                if (w<lo-1.e-10 || w>hi+1.e-10) missed=true;
                require(w>=range[0]-1.e-10 && w<=range[1]+1.e-10,"Missed central skin extremum");
                v.set(x+(samples%2==0?1:-1),y+r,z+k);
                pose.deform(rig.bind(13,v.x,v.y,v.z),v);
                for (int i=0;i<3;i++)
                    require(v.get(i)>=bounds.min.get(i)-1.e-8 && v.get(i)<=bounds.max.get(i)+1.e-8,
                            "Jaw outside spatial envelope");
                samples++;
            }
            if (missed) interior++;
        }
        require(interior>0,"No interior extrema covered");
        System.out.printf("SPATIAL_JAW tiles=512 interior=%d samples=%d%n",interior,samples);
    }

    private void run(boolean quick) {
        centralBounds();
        boundaries();
        molar(11,-344,-307,762);
        molar(15,358,-358,779);
        reference(quick);
        int count=quick?4:24;
        var frames=new StormFrame[count];
        Arrays.setAll(frames,this::pose);
        bounds(frames,quick);
        long[][] times=new long[4][21*count];
        double excursion=0;
        for (int i=-2;i<count;i++) {
            var f=frames[Math.floorMod(i,count)];
            if (i>=0) cavity(f);
            for (int g=0;g<21;g++) {
                if (i>=0 && g>0) seam(f,g);
                var probe=face(f,g,i);
                var p=probe.point;
                var n=probe.normal;
                if (g==2 || g==3) {
                    var path=rig.arm(g);
                    excursion=Math.max(excursion,f.station(g,path.last()).distance(path.point(path.last())));
                }
                for (int k=0;k<4;k++) {
                    int scale=k<2?1:32;
                    var a=new Vector3d(p).fma(6*scale-.02,n);
                    var b=new Vector3d(p).fma(-.02,n);
                    var low=new Vector3d(b).sub(.5*scale,.5*scale,.5*scale);
                    var high=new Vector3d(b).add(.5*scale,.5*scale,.5*scale);
                    long start=System.nanoTime();
                    var result=(k&1)==0?StormSpatial.ray(f,a,b):StormSpatial.box(f,low,high);
                    long elapsed=System.nanoTime()-start;
                    if (i>=0) times[k][21*i+g]=elapsed;
                    var hit=solid(result,probe.label+" benchmark "+k);
                    require((k&1)==1 || hit.distance()<=6*scale-.019,"behind first surface");
                }
            }
        }
        var reach=new StormFootprint(frames[0]);
        long[] samples=new long[count*3];
        int rejected=0;
        for (int i=0;i<samples.length;i++) {
            var f=frames[i%count];
            long start=System.nanoTime();
            reach.update(f);
            for (int j=0;j<1024;j++) if (!reach.near(5400+j,55,j-512,8)) rejected++;
            samples[i]=System.nanoTime()-start;
        }
        Arrays.sort(samples);
        System.out.printf(Locale.ROOT,"SPATIAL envelope=%d frames=%d farReject=%d/%d updateAnd1k_p50_us=%.1f p95_us=%.1f%n",
                reach.regions(),samples.length,rejected,samples.length*1024,
                samples[samples.length/2]/1.e3,samples[samples.length*95/100]/1.e3);
        require(excursion>1000,"missing large gestures");
        System.out.printf(Locale.ROOT,"SPATIAL frames=%d groups=21 giant_displacement=%.2f vertices=%d seams=%d faces=%d checks=%d%n",
                count,excursion,vertices,seams,faces,checks);
        for (int k=0;k<4;k++) {
            long[] t=times[k];
            Arrays.sort(t);
            System.out.printf(Locale.ROOT,"SPATIAL %s divisor=%d n=%d p50_us=%.1f p95_us=%.1f p99_us=%.1f max_us=%.1f%n",
                    k%2==0?"ray":"box",k<2?1:32,t.length,t[t.length/2]/1.e3,
                    t[t.length*95/100]/1.e3,t[t.length*99/100]/1.e3,t[t.length-1]/1.e3);
        }
    }

    public static void main(String[] args) throws Exception {
        new StormSpatialAudit(Path.of(args[0])).run(args.length>1 && args[1].equals("--quick"));
    }
}
