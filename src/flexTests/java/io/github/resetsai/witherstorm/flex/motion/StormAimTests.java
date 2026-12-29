package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import java.nio.file.Path;
import java.util.Locale;
import org.joml.Intersectiond;
import org.joml.Vector2d;
import org.joml.Vector3d;

/** Offline numerical tests with the authentic bind pose, motion score and every accepted eye. */
public final class StormAimTests {
    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static Vector3d onRay(StormFrame p,int i,double d) {
        return p.eye(i).fma(d,p.forward(i));
    }

    private static void current(StormRig rig) {
        int n=0,outside=0;
        double max=0;
        for (int i=0;i<3;i++) for (int k=0;k<240;k+=3) {
            var frame=rig.frame(sample(k,new Cue(Beat.MOVE,0,i,12,-8,-1,18)));
            var h=frame.action().head(i);
            for (double range:new double[]{.02,.5,25,48*32,300*64,1_000_000}) {
                var p=onRay(frame,i,range);
                var a=StormAim.solve(frame,i,p);
                var actual=StormAim.measure(frame,i,p);
                max=Math.max(max,Math.max(Math.abs(h.yaw()-a.yaw()),Math.abs(h.pitch()-a.pitch())));
                // A wider idle turn can look beyond the range held steadily during PULL.
                // Invert every ray, but never authorize a lock outside the steering stops.
                boolean inside=Math.abs(h.yaw())<=18 && Math.abs(h.pitch())<=12;
                if (!inside) outside++;
                require(a.reachable()==inside && Math.abs(a.range()-range)<1e-8 && actual.within(1e-8)
                        && Math.abs(actual.distance()-range)<1e-8,"pivot inversion");
                n++;
            }
            require(!StormAim.solve(frame,i,frame.eye(i)).reachable(),"target in glass");
            var rear=onRay(frame,i,-400);
            require(!StormAim.solve(frame,i,rear).reachable() && !StormAim.measure(frame,i,rear).within(20),
                    "behind plane");
        }
        require(max<1e-9,"offset error "+max);
        require(outside>0 && n-outside>=1206,"missing inside/outside coverage");
        System.out.printf("CURRENT inversions=%d outside=%d maxAngle=%.4g%n",n,outside,max);
    }

    private static void sweep(StormRig rig) {
        int live=0,bright=0,plans=0;
        double miss=0,angle=0,fixed=0;
        for (int i=0;i<3;i++) for (int j=0;j<4;j++) {
            double start=1007.375+j*81;
            var old=new Cue(Beat.MOVE,start-72,i,14,-8,-1,891);
            var prior=rig.frame(sample(start,old));
            double range=new double[]{7,32*6,32*48,128*512}[j];
            var pose=rig.frame(sample(start+85,new Cue(Beat.PULL,start,i,j%2==0?11:-13,j<2?7:-9,-1,82)));
            var target=onRay(pose,i,range);
            var plan=StormAim.plan(prior,i,target,start,821+j);
            require(plan.reachable() && plan.head()==i,"failed reachable "+plan);
            plans++;
            for (int frame=0;frame<=duration(Beat.PULL)*2;frame++) {
                double t=start+.5*frame;
                var steer=StormAim.track(rig,t,plan.cue(),target);
                var action=interrupt(t,old,steer);
                var result=action.head(i);
                if (frame<=64 || frame>=294) require(steer.equals(plan.cue()),"steering leaked");
                for (int k=0;k<3;k++) if (k!=i) require(action.head(k).power()==0,"lead switched");
                if (result.charge()<.92 && result.power()==0) continue;
                var actual=rig.frame(action);
                var m=StormAim.measure(actual,i,target);
                var a=StormAim.solve(actual,i,target);
                require(m.within(1e-7) && a.reachable() && Math.abs(m.power()-result.power())<1e-10,
                        "lock failed "+plan+" frame="+frame+" "+m);
                miss=Math.max(miss,m.miss());
                angle=Math.max(angle,m.error());
                bright++;
                if (m.power()>0) {
                    var still=rig.frame(interrupt(t,old,plan.cue()));
                    var mf=StormAim.measure(still,i,target);
                    fixed=Math.max(fixed,mf.miss());
                    require(mf.miss()<=plan.maxMiss(),"invalid fixed-cue bound");
                    live++;
                }
            }
        }
        require(live==12*119 && miss<1e-7,"power or lock");
        System.out.printf("TRACK plans=%d bright=%d powering=%d miss=%.4g error=%.4g fixed=%.6f%n",
                plans,bright,live,miss,angle,fixed);
    }

    private static void selection(StormRig rig) {
        var standing=rig.frame(sample(812,idle()));
        for (int i=0;i<3;i++) {
            var pivot=rig.frame(sample(85,new Cue(Beat.PULL,0,i,0,0,-1,24)));
            var target=onRay(pivot,i,32*64.);
            var chosen=StormAim.plan(standing,-1,target,902,22);
            require(chosen.reachable() && chosen.head()==i,"automatic head choice "+chosen);
            var exact=rig.frame(sample(902+84,StormAim.track(rig,902+84,chosen.cue(),target)));
            require(StormAim.measure(exact,i,target).within(1e-7),"auto aim failed");
            System.out.printf("AUTO chosen=%d yaw=%.4f pitch=%.4f maxMiss=%.5f%n",
                    chosen.head(),chosen.cue().yaw(),chosen.cue().pitch(),chosen.maxMiss());
            var invalid=StormAim.plan(standing,i,new Vector3d(0,0,-1000),902,841);
            require(!invalid.reachable() && !invalid.reason().isBlank(),"target behind");
            require(!StormAim.plan(standing,i,pivot.eye(i),902,41).reachable(),"inside emitter envelope");
            require(!StormAim.plan(standing,i,new Vector3d(0,3000,1200),902,41).reachable(),"pitch stop");
        }
        require(!StormAim.plan(standing,3,new Vector3d(),0,1).reachable(),"missing fourth head");
        require(!StormAim.plan(standing,0,new Vector3d(Double.NaN,0,0),0,1).reachable(),"non-finite");
        var neutral=new Vector3d(26,-421,1062);
        var near=StormAim.plan(standing,1,neutral,0,9);
        require(!near.reachable(),"middle branch switch at short range");
        System.out.println("NEAR "+near.reason());
    }

    /** Test an integer world block surface. The actual eye segment must stop at a nearer wall. */
    private static void surface(StormRig rig) {
        var frame=rig.frame(sample(91,new Cue(Beat.SEARCH,0,2,12,-7,-1,13)));
        for (int divisor:new int[]{1,24,32,128}) {
            double x=(Math.floor(29./divisor)+.5)*divisor;
            double y=(Math.floor(-421./divisor)+.5)*divisor;
            double z=(Math.ceil(1051./divisor)+40)*divisor;
            var target=new Vector3d(x,y,z);
            var plan=StormAim.plan(frame,1,target,900,77);
            require(plan.reachable(),"block surface "+plan);
            double peak=0;
            for (int j=69;j<=127;j++) {
                var c=StormAim.track(rig,900+j,plan.cue(),target);
                var actual=rig.frame(sample(900+j,c));
                var f=actual.forward(1);
                var start=actual.eye(1);
                var min=new Vector3d(target).sub(.5*divisor,.5*divisor,0);
                var max=new Vector3d(min).add(divisor,divisor,divisor);
                var first=new Vector2d();
                require(Intersectiond.intersectRayAab(start,f,min,max,first),"missed target block");
                var surface=new Vector3d(start).fma(first.x,f);
                peak=Math.max(peak,surface.distance(target)/divisor);
                require(StormAim.measure(actual,1,target).power()>0,"window");
                var wall=new Vector2d();
                require(Intersectiond.intersectRayAab(start,f,min.sub(0,0,2*divisor),max.sub(0,0,2*divisor),wall)
                        && wall.x>0 && wall.y<first.x,"first obstacle must win");
            }
            require(peak<1e-8,"block surface miss");
            System.out.printf("SURFACE divisor=%d target=(%.1f,%.1f,%.1f) yaw=%.4f pitch=%.4f errorWorld=%.3g fixedWorld<=%.4f%n",
                    divisor,x/divisor,y/divisor,z/divisor,plan.cue().yaw(),plan.cue().pitch(),peak,plan.maxMiss()/divisor);
        }
    }

    private static void moving(StormRig rig) {
        double max=0;
        int n=0;
        for (int i=0;i<3;i++) {
            var ref=rig.frame(sample(91,new Cue(Beat.PULL,0,i,-8,3,-1,88)));
            var target=onRay(ref,i,2560);
            var fixed=StormAim.plan(rig.rest(),i,target,0,736);
            require(fixed.reachable(),"moving target baseline");
            for (int t=69;t<128;t++) {
                var point=new Vector3d(target).add((t-95)*4,32*Math.sin(.1*t),18*Math.cos(.17*t));
                var cue=StormAim.track(rig,t,fixed.cue(),point);
                var actual=rig.frame(sample(t,cue));
                var hit=StormAim.measure(actual,i,point);
                max=Math.max(max,hit.miss());
                require(hit.within(1e-8),"lost moving target");
                var far=new Vector3d(point).add(0,5000,0);
                var blocked=rig.frame(sample(t,StormAim.track(rig,t,cue,far)));
                require(!StormAim.measure(blocked,i,far).within(.1),"unreachable target accepted");
                n++;
            }
        }
        System.out.printf("MOVING samples=%d miss=%.4g%n",n,max);
    }

    private static void preview(StormRig rig) {
        int views=0,roots=0;
        var initial=rig.frame(sample(900,idle()));
        for (int h=0;h<3;h++) {
            var mount=rig.head(h);
            for (int n=0;n<4;n++) {
                var start=4312+n*577;
                var pull=new Cue(Beat.PULL,start,h,0,0,-1,n==3?Long.MAX_VALUE:n);
                int sign=h==1 ? ((n&1)==0?-1:1) : h-1;
                for (int k=98;k<=260;k++) {
                    var pose=sample(start+.5*k,pull);
                    var root=StormBody.steadyPull(k*.5,sign);
                    require(pose.dx()==root.dx() && pose.dy()==root.dy() && pose.dz()==root.dz()
                            && pose.yaw()==0 && pose.pitch()==0 && pose.roll()==0,
                            "A free or rotated pose entered the steady pull cache");
                    roots++;
                }
                for (var beat:Beat.values()) for (double age:new double[]{.5,23.5,49,72,94.5,130,160}) {
                    var cue=new Cue(beat,start,h,n%2==0?-16:14,7-n*4,n<2?-1:11+2*h,n*193L);
                    var pose=sample(start+age,cue);
                    var accepted=rig.frame(pose);
                    var predicted=new StormFrame.Preview(rig,pose,h);
                    require(predicted.eye().equals(accepted.eye(h)) && predicted.offset().equals(accepted.offset())
                            && predicted.forward().equals(accepted.forward(h)), "Prospective eye drift");
                    var at=mount.local(0,h==1?-100:-86,-46);
                    require(predicted.projectFace(at).equals(StormDischarge.mouth(accepted,h)),"Prospective mouth drift");
                    views++;
                }
            }
            int[] counts=new int[4];
            for (int z:new int[]{100,145,115,125,135,155,165,175,190,200,230,320,50,15,450})
                for (int y:new int[]{0,-25,-45,-60,-70,-80,-90,-100,-110,35,-160}) {
                    var target=mount.local(0,y,z).floor().add(.5,.5,.5);
                    var pull=StormAim.plan(initial,h,target,900,19);
                    var shot=StormDischarge.plan(rig,h,target,900,19);
                    int mask=0;
                    if (pull.reachable()) {
                        double d=StormAim.range(rig,pull.cue(),target);
                        var live=rig.frame(sample(994,StormAim.track(rig,994,pull.cue(),target)));
                        require(d==live.eye(h).distance(target),"Inconsistent pull reach");
                        if (d>=40 && d<=168) mask|=1;
                    }
                    if (shot!=null) {
                        require(StormDischarge.aligned(rig.frame(sample(972,shot)),shot,target),
                                "Preview admitted a misaligned discharge");
                        require(Double.isNaN(StormAim.range(rig,shot,target)),"Discharge reused as a pull");
                        mask|=2;
                    }
                    counts[mask]++;
                }
            int[][] prior={{69,40,43,13},{73,39,42,11},{68,39,44,14}};
            require(java.util.Arrays.equals(counts,prior[h]),"Changed the reach envelope of head "+h);
        }
        System.out.printf("AIM_PREVIEW heads=%d offsets=%d targets=495 shared=38%n",views,roots);
    }

    // Sample the actual release frame, including both central shoulder leads.
    // An eligible point can sit outside the search sphere after cell rounding.
    private static void coverage(StormRig rig) {
        int rays=0,probes=0;
        for (int h=0;h<3;h++) for (boolean shot:new boolean[]{false,true}) {
            var m=rig.head(h);
            var ends=shot?new double[]{160,384}:new double[]{40,168};
            for (int yaw=-18;yaw<=18;yaw++) for (int pitch=-12;pitch<=12;pitch++)
                for (long seed=8;seed<=9;seed++) {
                    var cue=new Cue(Beat.PULL,451,h,yaw,pitch,shot?11+2*h:-1,seed);
                    var pose=StormScore.sample(451+(shot?72:94),cue);
                    var view=new StormFrame.Preview(rig,pose,h);
                    var start=shot?view.projectFace(m.local(0,h==1?-100:-86,-46)):view.eye();
                    for (double d:ends) {
                        var point=new Vector3d(start).fma(d,view.forward());
                        rays++;
                        for (double r:new double[]{8,24,96}) for (int signs=0;signs<8;signs++) {
                            double a=.5+r/Math.sqrt(3);
                            var center=new Vector3d(point).add((signs&1)==0?a:-a,(signs&2)==0?a:-a,(signs&4)==0?a:-a);
                            boolean hit=shot?StormReach.mouth(rig,h,center,r):StormReach.eye(rig,h,center,r,40,168);
                            if (!hit) throw new AssertionError("Lost reachable edge "+cue+" at "+point+" r="+r);
                            probes++;
                        }
                    }
                }
        }
        require(rays==22200 && probes==532800,"Incomplete head coverage");
        System.out.printf("AIM_SPHERE rays=%d edges=%d%n",rays,probes);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        current(rig);
        sweep(rig);
        selection(rig);
        surface(rig);
        moving(rig);
        preview(rig);
        coverage(rig);
    }
}
