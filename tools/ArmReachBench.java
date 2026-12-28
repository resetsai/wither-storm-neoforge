package io.github.resetsai.witherstorm.flex.motion;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import org.joml.Intersectiond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Offline numerical tests of the supplied SVOL, the real motion score and all 13 independent arms. */
public final class ArmReachBench {
    private static double worstError,worstStep,worstArc,worstRest,minRatio=1,maxRatio=1,minSeparation=1.e6;
    private static int checked;
    private static final Vector3d a=new Vector3d(),b=new Vector3d();

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Vector3d target(ArmPath p,double fraction,double degrees,double azimuth) {
        var root=p.point(p.root());
        var v=new Vector3d(root).sub(p.point(p.root()-1)).normalize();
        var axis=new Vector3d(0,0,1).cross(v).normalize().rotateAxis(azimuth,v.x,v.y,v.z);
        return v.rotateAxis(Math.toRadians(degrees),axis.x,axis.y,axis.z).mul(fraction*p.reach()).add(root);
    }

    private static double radius(ArmPath p,int i) { return Math.max(p.radius(i-1),p.radius(i)); }

    private static void separation(ArmPath p,Vector3d[] pose) {
        for (int i=p.root()+1;i<p.size();i++) for (int j=1;j<i-1;j++) {
            double along=(p.s(i-1)-p.s(j))*p.length(),d=radius(p,i)+radius(p,j);
            var u=pose[i-1];var v=pose[i];var w=pose[j-1];var z=pose[j];
            double length=Math.sqrt(Intersectiond.findClosestPointsLineSegments(u.x,u.y,u.z,v.x,v.y,v.z,
                    w.x,w.y,w.z,z.x,z.y,z.z,a,b));
            check(length>.199999*along || length>=d-1.e-7,"Centreline crossing");
            if (along>=1.25*d) minSeparation=Math.min(minSeparation,length/d);
        }
    }

    private static final class Run {
        final ArmPath p;
        final ArmReach arm;
        final Vector3d[] prev,mid,replay;
        final double speed;
        ArmReach.Result state;

        Run(ArmPath path) {
            p=path;
            arm=new ArmReach(p);
            prev=p.copy();
            mid=p.copy();
            replay=p.copy();
            speed=.019*p.reach();
        }

        void step(Vector3dc target) { step(target,p.copy(),ArmReach.OPEN); }

        void step(Vector3dc target,Vector3d[] incoming,ArmReach.Clearance guard) {
            if (state==null) for (int i=0;i<prev.length;i++) prev[i].set(incoming[i]);
            state=arm.tick(target,incoming,speed,guard);
            arm.apply(replay);
            double distance=0;
            ArmReach.interpolate(p,prev,incoming,.5,mid);
            for (int i=0;i<p.size();i++) {
                check(replay[i].equals(incoming[i]) && incoming[i].isFinite(),"Replay");
                if (i<=p.root()) check(incoming[i].equals(p.point(i)) && mid[i].equals(p.point(i)),"Dock");
                distance=Math.max(distance,incoming[i].distance(prev[i]));
                if (i==0) continue;
                double before=prev[i].distance(prev[i-1]),after=incoming[i].distance(incoming[i-1]);
                double ratio=after/p.segment(i);
                minRatio=Math.min(minRatio,ratio);
                maxRatio=Math.max(maxRatio,ratio);
                if (target!=null && Math.abs(before-p.segment(i))<1.e-7)
                    worstRest=Math.max(worstRest,Math.abs(after-p.segment(i)));
                worstArc=Math.max(worstArc,Math.abs(mid[i].distance(mid[i-1])-(before+after)*.5));
            }
            if ((checked++%9)==0) {
                separation(p,incoming);
                separation(p,mid);
            }
            worstStep=Math.max(worstStep,distance/speed);
            check(Math.abs(distance-state.maxMove())<1.e-7 && distance<=speed+1.e-7,"Speed");
            check(state.tip().equals(incoming[p.last()]),"Tip");
            if (target!=null) {
                check(Math.abs(state.tip().distance(target)-state.error())<1.e-7,"Error");
                if (state.reached()) worstError=Math.max(worstError,state.error());
            }
            for (int i=0;i<p.size();i++) prev[i].set(incoming[i]);
        }
    }

    private static void staticTargets(StormRig rig) {
        int hits=0,latest=0,latestHome=0;
        for (var p:rig.arms()) {
            int longest=0;
            for (double angle:new double[]{0,45,90,120,165}) {
                for (double fraction:new double[]{.25,.55,.80,.95,1}) {
                    if (angle>0 && fraction==1 || angle>90 && fraction>.8 || angle>120 && fraction!=.55) continue;
                    var r=new Run(p);
                    var t=target(p,fraction,angle,p.group()*1.34+.3);
                    int k=0;
                    do r.step(t); while (++k<400 && !r.state.reached());
                    check(r.state.reached(),"Unreached "+p.id()+" "+angle+" / "+fraction+" "+r.state);
                    hits++;
                    longest=Math.max(longest,k);
                    for (int i=0;i<3;i++) {
                        r.step(t);
                        check(r.state.reached() && r.state.maxMove()==0,"Contact drift");
                    }
                    k=0;
                    do r.step(null); while (++k<320 && r.state.phase()!=ArmReach.Phase.IDLE);
                    check(r.state.phase()==ArmReach.Phase.IDLE && r.state.error()==0,"Incomplete recovery");
                    latestHome=Math.max(latestHome,k);
                }
            }
            latest=Math.max(latest,longest);
            System.out.printf("ARM_PATH group=%2d stations=%2d dock=%d reach=%.2f longest=%d%n",
                    p.group(),p.size(),p.root(),p.reach(),longest);
        }
        check(hits==221 && worstError<=.01 && worstRest<1.e-6,"Static sweep");
        System.out.printf("ARM_STATIC reached=%d recovered=%d latest=%d latestHome=%d error=%.6f restError=%.3g%n",
                hits,hits,latest,latestHome,worstError,worstRest);
    }

    private static void idle(StormRig rig) {
        int n=0;
        for (var beat:StormScore.Beat.values()) {
            var controllers=new ArmReach[21];
            for (var p:rig.arms()) controllers[p.group()]=new ArmReach(p);
            var cue=new StormScore.Cue(beat,1,1,12,-4,3,436);
            for (int tick=0;tick<260;tick++) {
                rig.frame(StormScore.sample(tick,cue),(p,points)->{
                    var state=controllers[p.group()].tick(null,points,p.reach()*.019,ArmReach.OPEN);
                    check(state.phase()==ArmReach.Phase.IDLE && state.error()==0,"Base changed");
                });
                n+=rig.arms().size();
            }
        }
        System.out.printf("ARM_IDLE unchanged=%d%n",n);
    }

    private static void movingScore(StormRig rig) {
        var runs=new Run[21];
        var first=new Vector3d[21];
        var second=new Vector3d[21];
        var velocity=new Vector3d[21];
        for (var p:rig.arms()) {
            int g=p.group();
            runs[g]=new Run(p);
            first[g]=target(p,.8,105,g*1.34+.3);
            second[g]=target(p,.91,58,g*1.34+.3+Math.PI);
            velocity[g]=new Vector3d();
        }
        var cue=new StormScore.Cue(StormScore.Beat.SWEEP,178,1,16,-7,3,436);
        StormFrame last=null;
        double turn=0,accel=0;
        int contacts=0,home=0;
        for (int tick=0;tick<=490;tick++) {
            int time=tick;
            var action=StormScore.sample(time,cue);
            var baseline=rig.frame(action);
            var frame=rig.frame(action,(p,points)->{
                int g=p.group();
                int age=time-25-g;
                runs[g].step(age<0 || age>=206 ? null : age<40 ? first[g] : second[g],points,ArmReach.OPEN);
            });
            for (var p:rig.arms()) {
                int g=p.group();
                var r=runs[g];
                var tip=frame.station(g,p.last());
                if (tick==229+g) {
                    check(r.state.reached() && tip.distance(second[g])<=.01,"Retarget "+g+" "+r.state);
                    contacts++;
                }
                if (tick==490) {
                    check(r.state.phase()==ArmReach.Phase.IDLE,"Live recovery "+g);
                    home++;
                }
                if (last!=null) {
                    var v=new Vector3d(tip).sub(last.station(g,p.last())).div(r.speed);
                    if (tick>=65+g && tick<82+g) accel=Math.max(accel,v.distance(velocity[g]));
                    velocity[g].set(v);
                }
                for (int i=0;i<p.size();i++) {
                    if (tick==490 || tick<25+g)
                        check(frame.station(g,i).equals(baseline.station(g,i)),"Lost authored motion");
                    var q=frame.orientation(g,i);
                    check(Math.abs(q.lengthSquared()-1)<1.e-8,"Frame normalization");
                    if (last!=null) {
                        double dot=Math.abs(q.dot(last.orientation(g,i)));
                        turn=Math.max(turn,Math.toDegrees(2*Math.acos(Math.min(1,dot))));
                    }
                }
            }
            last=frame;
        }
        System.out.printf("ARM_LIVE retargeted=%d recovered=%d peakTurnDegrees=%.3f peakReversalAccel=%.4f%n",
                contacts,home,turn,accel);
        check(contacts==13 && home==13 && turn<45 && accel<.65,"Turn continuity");
    }

    private static void sweep(StormRig rig) {
        double largest=0,radii=0;
        int samples=0;
        for (var p:rig.arms()) {
            var r=new Run(p);
            for (int k=0;k<470;k++) {
                double azimuth=p.group()*.71+.63*Math.cos(.013*Math.max(0,k-160));
                r.step(target(p,.70,68,azimuth));
                if (k==160) check(r.state.reached(),"Unready sweep");
                if (k<=160) continue;
                samples++;
                largest=Math.max(largest,r.state.error());
                radii=Math.max(radii,r.state.error()/p.radius(p.last()));
            }
        }
        check(radii<1,"Continuous sweep left tip volume");
        System.out.printf("ARM_SWEEP samples=%d peakError=%.6f peakTipRadii=%.6f%n",samples,largest,radii);
    }

    private static void adversarial(StormRig rig) {
        int axial=0,misses=0;
        for (var p:rig.arms()) {
            var r=new Run(p);
            var extended=p.copy();
            var axis=new Vector3d(p.point(p.root())).sub(p.point(p.root()-1)).normalize();
            for (int i=p.root()+1;i<p.size();i++)
                extended[i].set(extended[i-1]).fma(p.segment(i),axis);
            r.step(null,extended,ArmReach.OPEN);
            var t=target(p,.55,0,0);
            for (int i=0;i<180&&!r.state.reached();i++) r.step(t);
            check(r.state.reached(),"Straight singularity "+p.id());
            axial++;
            r.step(p.point(p.root()));
            check(!r.state.inRange() && !r.state.reached(),"Dock target accepted");
            var miss=target(p,1.3,15,.47);
            for (int j=0;j<90;j++) {
                r.step(miss);
                check(!r.state.inRange() && !r.state.reached(),"False extension");
            }
            check(r.state.phase()==ArmReach.Phase.LIMIT,"Missing limit");
            for (int j=0;j<240 && r.state.phase()!=ArmReach.Phase.IDLE;j++) r.step(null);
            check(r.state.phase()==ArmReach.Phase.IDLE,"Miss failed to retract");
            misses++;
        }
        System.out.printf("ARM_LIMIT straight=%d misses=%d%n",axial,misses);
    }

    private static void obstacle(StormRig rig) {
        var p=rig.arm(2);
        var r=new Run(p);
        var t=target(p,.93,0,0);
        var normal=new Vector3d(t).sub(p.point(p.root())).normalize();
        double boundary=p.point(p.root()).dot(normal)+.78*p.reach();
        ArmReach.Clearance wall=(i,oldA,oldB,newA,newB,radius)->{
            check(oldA.equals(r.prev[i-1]) && oldB.equals(r.prev[i]),"Sweep from speculative pose");
            check(radius>=radius(p,i),"Thin clearance");
            return Math.max(Math.max(oldA.dot(normal),oldB.dot(normal)),
                    Math.max(newA.dot(normal),newB.dot(normal)))+radius<=boundary;
        };
        int locked=0;
        for (int k=0;k<165;k++) {
            r.step(t,p.copy(),wall);
            for (int i=p.root()+1;i<p.size();i++)
                check(Math.max(r.mid[i].dot(normal),r.mid[i-1].dot(normal))+radius(p,i)<=boundary+1.e-7,"Wall crossed");
            if (r.state.phase()==ArmReach.Phase.BLOCKED) {
                check(r.state.maxMove()==0 && !r.state.reached(),"Rejected pose leaked");
                locked++;
            }
        }
        check(locked>30 && r.state.inRange() && !r.state.reached(),"Blockage");
        for (int k=0;k<200 && !r.state.reached();k++) r.step(t);
        check(r.state.reached(),"Failed to resume");
        r.step(t,p.copy(),(i,u,v,w,z,radius)->false);
        check(r.state.phase()==ArmReach.Phase.BLOCKED,"Changed obstacle at contact");
        System.out.printf("ARM_WALL blocked=%d resumed=true%n",locked);
    }

    private static void profile(StormRig rig) {
        var bean=ManagementFactory.getThreadMXBean();
        if (!bean.isCurrentThreadCpuTimeSupported() || !bean.isThreadCpuTimeEnabled()) return;
        var runs=rig.arms().stream().map(Run::new).toList();
        var samples=new long[480];
        for (int k=-240;k<samples.length;k++) {
            long start=bean.getCurrentThreadCpuTime();
            for (var r:runs) {
                var t=target(r.p,.73,78,k*.025+r.p.group());
                r.arm.tick(t,r.p.copy(),r.speed,ArmReach.OPEN);
            }
            if (k>=0) samples[k]=bean.getCurrentThreadCpuTime()-start;
        }
        Arrays.sort(samples);
        System.out.printf("ARM_CPU arms=13 samples=%d p50Ms=%.4f p95Ms=%.4f%n",
                samples.length,samples[240]/1.e6,samples[456]/1.e6);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        idle(rig);
        staticTargets(rig);
        movingScore(rig);
        sweep(rig);
        adversarial(rig);
        obstacle(rig);
        check(minRatio>=.96-1.e-8 && maxRatio<=1.04+1.e-8 && minSeparation>=1-1.e-7 && worstArc<1.e-7,
                "Geometry envelope");
        System.out.printf("ARM_CHECK steps=%d stepRatio=%.8f strain=%.8f..%.8f arcError=%.3g separation=%.6f%n",
                checked,worstStep,minRatio,maxRatio,worstArc,minSeparation);
        profile(rig);
    }
}
