package io.github.resetsai.witherstorm.flex.motion;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Locale;
import org.joml.Intersectiond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Offline regression on the original curved volume, without a client or server. */
public final class ArmDirectorBench {
    private static double maxMove,maxStrain,minimum=1;
    private static int snapshots,returned,contacts,blocked,limits;

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void reject(Runnable command) {
        try {
            command.run();
            throw new AssertionError("Invalid input accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static Vector3d tip(StormFrame frame,ArmPath p) {
        return frame.transform(new Vector3d(frame.station(p.group(),p.last())));
    }

    private static double triple(Vector3dc a,Vector3dc b,Vector3dc c,Vector3dc d) {
        return new Vector3d(b).sub(a).cross(new Vector3d(c).sub(a)).dot(new Vector3d(d).sub(a));
    }

    // These two blocks have inverted under unconstrained reach on the authored volume.
    private static void witness(StormFrame frame) {
        checkCell(frame,18,-142,350,-92);
        checkCell(frame,6,-950,-712,116);
    }

    private static void checkCell(StormFrame frame,int group,int a,int b,int c) {
        var rig=frame.rig();
        check(rig.design().volume().groupAt(a,b,c)==group,"Missing original test cell");
        var v=new Vector3d[8];
        for (int i=0;i<8;i++) {
            int x=a+(i&1),y=b+(i>>1&1),z=c+(i>>2);
            v[i]=frame.deform(rig.corner(x,y,z),new Vector3d(x,y,z));
        }
        for (int i=0;i<8;i++) {
            double sign=Integer.bitCount(i)%2==0?1:-1;
            minimum=Math.min(minimum,sign*triple(v[i],v[i^1],v[i^2],v[i^4]));
        }
        int[] around={1,3,2,6,4,5,1};
        for (int i=0;i<6;i++) minimum=Math.min(minimum,triple(v[0],v[around[i]],v[around[i+1]],v[7]));
        check(minimum>0,"Inverted elbow");
    }

    private static void inspect(ArmDirector director,StormFrame before,StormFrame frame,StormScore.Pose half) {
        var rig=frame.rig();
        var plain=rig.frame(frame.action());
        var a=new Vector3dc[21][];
        var b=new Vector3dc[21][];
        for (var p:rig.arms()) {
            int g=p.group();
            a[g]=director.previous(g);
            b[g]=director.current(g);
            var outcome=director.result(g);
            if (outcome==null) {
                check(!director.controlled(g) && a[g]==null && b[g]==null,"Stale data");
                for (int i=0;i<p.size();i++) check(frame.station(g,i).equals(plain.station(g,i)),"Score overridden");
                continue;
            }
            snapshots++;
            if (outcome.reached()) contacts++;
            if (outcome.phase()==ArmReach.Phase.IDLE) returned++;
            if (outcome.phase()==ArmReach.Phase.BLOCKED) blocked++;
            if (outcome.phase()==ArmReach.Phase.LIMIT) limits++;
            boolean refused=outcome.phase()==ArmReach.Phase.LIMIT || outcome.phase()==ArmReach.Phase.BLOCKED;
            check(refused!=director.reason(g).isEmpty(),"Missing or stale explanation");
            check(outcome.tip().distance(tip(frame,p))<1.e-8,"World-space tip mismatch");
            double residual=0,motion=0;
            for (int i=0;i<p.size();i++) {
                check(a[g][i].equals(before.station(g,i)) && b[g][i].equals(frame.station(g,i)),"Unaccepted history");
                residual=Math.max(residual,b[g][i].distance(plain.station(g,i)));
                motion=Math.max(motion,a[g][i].distance(b[g][i]));
            }
            maxMove=Math.max(maxMove,motion/p.reach());
            check(Math.abs(motion-outcome.maxMove())<1.e-8 && maxMove<=.03200001,"Over-speed");
            if (director.target(g)!=null) residual=tip(frame,p).distance(director.target(g));
            check(Math.abs(residual-outcome.error())<1.e-8,"False residual");
            if (outcome.reached()) check(director.target(g)!=null && residual<=.01,"False contact");
        }
        var replay=rig.frame(frame.action(),ArmDirector.interpolate(a,b,1));
        var mid=rig.frame(half,ArmDirector.interpolate(a,b,.5));
        for (var p:rig.arms()) {
            int g=p.group();
            for (int i=0;i<p.size();i++) {
                check(replay.station(g,i).equals(frame.station(g,i)),"Replay mismatch");
                if (i<=p.root()) {
                    check(mid.station(g,i).equals(p.point(i)) && frame.station(g,i).equals(p.point(i)),"Dock moved");
                } else {
                    double current=frame.station(g,i).distance(frame.station(g,i-1));
                    double previous=before.station(g,i).distance(before.station(g,i-1));
                    double middle=mid.station(g,i).distance(mid.station(g,i-1));
                    if (a[g]!=null) check(Math.abs(middle-(current+previous)*.5)<1.e-8,"Chord shrunk");
                    maxStrain=Math.max(maxStrain,Math.abs(current/p.segment(i)-1));
                    check(maxStrain<=.0400001,"Over-strain");
                }
            }
        }
        witness(frame);
        witness(mid);
    }

    private static void still(StormRig rig) {
        var d=new ArmDirector(rig);
        var pose=StormScore.sample(0,StormScore.idle());
        var frame=d.update(pose);
        reject(()->d.set(1,new Vector3d()));
        reject(()->d.set(2,new Vector3d(Double.NaN,0,0)));
        reject(()->d.set(2,new Vector3d(Double.MAX_VALUE)));
        reject(()->ArmDirector.interpolate(null,null,Double.NaN));
        var bad=new Vector3d[21][];
        bad[2]=rig.arm(2).copy();
        bad[2][1].y+=.01;
        reject(()->rig.frame(pose,ArmDirector.interpolate(null,bad,.5)));
        for (var p:rig.arms()) {
            var target=tip(frame,p).add(.055*p.reach(),0,.025*p.reach());
            d.set(p.group(),target);
            target.zero();
        }
        int firstAll=0;
        for (int t=1;t<=90;t++) {
            if (t==61) d.clear();
            var before=frame;
            frame=d.update(pose);
            inspect(d,before,frame,pose);
            if (t==1) d.current(2)[rig.arm(2).last()].zero();
            if (t<=60 && rig.arms().stream().allMatch(p->d.result(p.group()).reached())) {
                if (firstAll==0) firstAll=t;
            }
        }
        check(firstAll!=0 && !d.active() && returned==13,"Stationary reach and return");
        System.out.printf("STATIC all=13 firstContactAll=%d returnFrames=%d%n",firstAll,returned);
    }

    private static Vector3d tangent(StormFrame frame,int g,int i) {
        return new Vector3d(frame.station(g,i)).sub(frame.station(g,i-1)).normalize();
    }

    private static void drive(StormRig rig) {
        var d=new ArmDirector(rig);
        var pose=StormScore.sample(0,StormScore.idle());
        var rest=d.update(pose);
        var east=rig.arm(3);
        var beyond=tip(rest,east).add(.12*east.reach(),0,.025*east.reach());
        double ratio=rest.toLocal(new Vector3d(beyond)).distance(east.point(east.root()))/east.reach();
        System.out.printf("EAST beyondReach=%.5f%n",ratio);
        check(ratio>1,"Overreach test requires a goal beyond available chain length");
        d.set(3,beyond);
        var frame=d.update(pose);
        check(d.result(3).phase()==ArmReach.Phase.LIMIT && d.result(3).error()>.01,"Overextended a straight arm");
        d.set(2,new Vector3d(-1600,-1800,800));
        d.set(3,new Vector3d(1600,-1800,400));
        boolean[] touched=new boolean[4];
        double[] first=new double[4],drive=new double[4];
        for (int tick=1;tick<=210 && d.active();tick++) {
            if (tick==101) d.clear();
            var before=frame;
            frame=d.update(StormScore.sample(tick,StormScore.idle()));
            inspect(d,before,frame,StormScore.sample(tick-.5,StormScore.idle()));
            for (int g=2;g<=3;g++) if (d.controlled(g) && tick<=100) {
                var p=rig.arm(g);
                int i=p.root()+1;
                double shoulder=Math.toDegrees(tangent(frame,g,i).angle(tangent(rest,g,i)));
                drive[g]=Math.max(drive[g],shoulder);
                if (tick==1) {
                    first[g]=shoulder;
                    check(shoulder>.25,"No drive immediately beyond dock");
                    check(tangent(frame,g,p.last()).distance(tangent(rest,g,p.last()))<1.e-6,"Tip turned ahead of shoulder");
                }
                touched[g]|=d.result(g).reached();
            }
        }
        check(!d.active() && touched[2] && touched[3] && drive[2]>4 && drive[3]>4,"No lower reach or return");
        System.out.printf("SHOULDER first=%.3f/%.3f swing=%.3f/%.3f%n",first[2],first[3],drive[2],drive[3]);
    }

    private static void separated(StormFrame frame,ArmPath p,ArmPath q) {
        var x=new Vector3d();
        var y=new Vector3d();
        for (int i=1;i<p.size();i++) for (int j=1;j<q.size();j++) {
            var a=frame.station(p.group(),i-1);var b=frame.station(p.group(),i);
            var u=frame.station(q.group(),j-1);var v=frame.station(q.group(),j);
            double distance=Intersectiond.findClosestPointsLineSegments(a.x(),a.y(),a.z(),b.x(),b.y(),b.z(),
                    u.x(),u.y(),u.z(),v.x(),v.y(),v.z(),x,y);
            double radius=Math.max(p.radius(i-1),p.radius(i))+Math.max(q.radius(j-1),q.radius(j));
            check(distance>radius*radius,"Overrun by neighboring arm");
        }
    }

    private static void neighbors(StormRig rig) {
        // A stopped arm used to be overrun by its unassigned neighbor on the way back.
        int[] other={0,0,0,0,7,6,5,9,9,7};
        int rejected=0;
        for (int g=4;g<=9;g++) for (int start:new int[]{40,1250,3114,4985}) {
            var d=new ArmDirector(rig);
            var frame=d.update(StormScore.sample(start,StormScore.idle()));
            var p=rig.arm(g);
            var q=rig.arm(other[g]);
            for (int t=1;t<=81;t++) {
                if (t<=74) d.set(g,frame.transform(new Vector3d(frame.station(q.group(),(q.root()+q.last())/2))));
                else if (t==75) d.set(g,new Vector3d(30000,0,0));
                else if (t==81) d.clear(g);
                var action=StormScore.sample(start+t,StormScore.idle());
                frame=d.update(action);
                separated(frame,p,q);
                if (t<=74) {
                    check(d.result(g).phase()==ArmReach.Phase.BLOCKED && d.reason(g).contains("触手"),"Neighbor target accepted");
                    rejected++;
                } else if (t<=80) check(d.result(g).phase()==ArmReach.Phase.LIMIT,"Overreach after neighbor");
            }
            check(!d.active(),"Failed neighbor release");
        }
        System.out.printf("NEIGHBOR denied=%d returned=24%n",rejected);

        // Submit one intent to both arms. Leave the point fixed after the neighbor moves.
        for (int g:new int[]{5,9}) {
            int start=g==5?3114:4985;
            var d=new ArmDirector(rig);
            var frame=d.update(StormScore.sample(start,StormScore.idle()));
            var p=rig.arm(g);
            var q=rig.arm(other[g]);
            int h=q.group();
            var point=frame.transform(new Vector3d(frame.station(h,(q.root()+q.last())/2)));
            d.set(g,point);
            d.set(h,point);
            check(d.target(g).equals(point) && d.target(h).equals(point),"Intent was partitioned");
            int resumed=0,contact=0,age=0;
            while (++age<=170 && d.active()) {
                if (age==3) d.clear(h);
                if (age==71) d.clear();
                frame=d.update(StormScore.sample(start+age,StormScore.idle()));
                separated(frame,p,q);
                if (age>=71) continue;
                var state=d.result(g);
                check(d.target(g).equals(point) && state.phase()!=ArmReach.Phase.LIMIT,"Intent lost or unreachable");
                if (age==1) check(state.phase()==ArmReach.Phase.BLOCKED,"No wait at occupied point");
                if (state.phase()==ArmReach.Phase.REACHING && resumed==0) resumed=age;
                if (state.reached() && contact==0) contact=age;
            }
            check(!d.active() && resumed>1 && (g!=5 || contact>resumed),"Failed to resume and release shared intent");
            System.out.printf("SHARED group=%d resumed=%d firstContact=%d returned=%d%n",g,resumed,contact,age-1);
        }
    }

    private static void outside(StormRig rig) {
        // A far-away command must not immobilize a passive arm when two
        // padded sections of its unmodified score happen to overlap.
        var d=new ArmDirector(rig);
        d.update(StormScore.sample(0,StormScore.idle()));
        for (var p:rig.arms()) d.set(p.group(),new Vector3d(30000,0,0));
        for (int t=1;t<=91;t++) {
            if (t==91) d.clear();
            var pose=StormScore.sample(t,StormScore.idle());
            var live=rig.frame(pose);
            var frame=d.update(pose);
            for (var p:rig.arms()) {
                int g=p.group();
                if (t<91) check(d.result(g).phase()==ArmReach.Phase.LIMIT,"Ignored reach limit");
                for (int i=0;i<p.size();i++) check(frame.station(g,i).equals(live.station(g,i)),"Disturbed passive score");
            }
        }
        check(!d.active(),"Failed release after overreach");
    }

    private static void drift(StormRig rig) {
        var d=new ArmDirector(rig);
        var p=rig.arm(2);
        var cue=new StormScore.Cue(StormScore.Beat.SWEEP,0,0,-12,-6,-1,93);
        var frame=d.update(StormScore.sample(0,cue));
        var start=tip(frame,p);
        d.set(2,start);
        int touched=0,retries=0;
        double worst=0;
        for (int t=1;t<=235;t++) {
            var pose=StormScore.sample(t,cue);
            if (t==36) d.set(2,new Vector3d(start).add(95,0,85));
            if (t==60) d.set(2,new Vector3d(1.e6));
            if (t==64) d.set(2,frame.eye(1));
            if (t==70) d.set(2,start);
            if (t==105) d.clear(2);
            if (t==109) d.set(2,new Vector3d(start).add(-34,55,0));
            if (t==124) d.clear();
            var before=frame;
            frame=d.update(pose);
            inspect(d,before,frame,StormScore.sample(t-.5,cue));
            var status=d.result(2);
            if (t>=60 && t<64) check(status.phase()==ArmReach.Phase.LIMIT,"Far goal reached");
            if (t>=64 && t<70) check(status.phase()==ArmReach.Phase.BLOCKED && d.reason(2).contains("头部"),"Head guard");
            if (t<=40) {
                worst=Math.max(worst,status.error());
                if (status.reached()) touched++;
                else retries++;
            }
        }
        check(retries>0 && touched>0 && worst>.01,"No dynamic retargeting");
        check(!d.active() && !d.controlled(2),"Tracking or release");
        System.out.printf("DRIFT tracked=%d reacquiring=%d largestError=%.5f%n",touched,retries,worst);
    }
    private static void crowded(StormRig rig) {
        var d=new ArmDirector(rig);
        int start=returned,maxReturn=0;
        for (int variant=0;variant<8;variant++) {
            var frame=d.update(StormScore.sample(0,StormScore.idle()));
            for (var p:rig.arms()) {
                double x=variant==0?.09:.18*Math.cos(variant*1.35);
                double y=variant==0?0:.18*Math.sin(variant*1.35);
                double z=variant==0?.07:.12*Math.cos(variant*1.71);
                var dir=new Vector3d(x,y,z);
                d.set(p.group(),new Vector3d(p.point(p.last())).fma(p.reach(),dir));
            }
            int time=0;
            while (d.active() && time<170) {
                if (time==64) d.clear();
                var before=frame;
                frame=d.update(StormScore.sample(time,StormScore.idle()));
                inspect(d,before,frame,StormScore.sample(Math.max(0,time-.5),StormScore.idle()));
                time++;
            }
            check(!d.active(),"Blocked on cancellation "+variant);
            maxReturn=Math.max(maxReturn,time-64);
        }
        check(returned-start==104 && limits>0 && blocked>0,"Rejection scenarios missing");
        System.out.printf("CROWD returns=%d slowest=%d blockedFrames=%d limitFrames=%d%n",returned-start,maxReturn,blocked,limits);
    }

    private static void below(StormRig rig,int startTick) {
        int hits=0,latest=0,home=0;
        int count=0;
        for (int x:new int[]{1000,1600,2150}) for (int y:new int[]{-1400,-1800,-2200})
            for (int z:new int[]{100,800,1500}) {
                if (startTick!=0 && (x==1600 || y==-1800 || z==800)) continue;
                count+=2;
                var d=new ArmDirector(rig);
                var frame=d.update(StormScore.sample(startTick,StormScore.idle()));
                d.set(2,new Vector3d(-x,y,z));
                d.set(3,new Vector3d(x,y,z-400));
                int time=0;
                boolean[] hit=new boolean[4];
                String[] why={"","","",""};
                while (time<235 && d.active()) {
                    if (++time==126) d.clear();
                    var before=frame;
                    frame=d.update(StormScore.sample(startTick+time,StormScore.idle()));
                    for (int g=2;g<=3;g++) if (d.controlled(g)) {
                        var p=rig.arm(g);
                        var r=d.result(g);
                        for (int i=0;i<p.size();i++) {
                            double travel=frame.station(g,i).distance(before.station(g,i));
                            check(travel<=.03200001*p.reach(),"Jump in lower sweep");
                        }
                        if (!d.reason(g).isEmpty()) why[g]=d.reason(g);
                        if (!hit[g] && r.reached()) {
                            check(time<126 && tip(frame,p).distance(d.target(g))<=.01,"False lower contact");
                            latest=Math.max(latest,time);
                            hit[g]=true;
                            hits++;
                        }
                    }
                }
                check(!d.active(),"Failed lower release "+x+"/"+y+"/"+z);
                home=Math.max(home,time-125);
                for (int g=2;g<=3;g++) if (!hit[g])
                    System.out.printf("UNREACHED group=%d x=%d y=%d z=%d %s%n",g,g==2?-x:x,y,g==2?z:z-400,why[g]);
            }
        System.out.printf("LOW start=%d hits=%d/%d lastContact=%d slowestReturn=%d%n",startTick,hits,count,latest,home);
        check(hits==count,"Lower reach regressed");
    }

    private static void handoff(StormRig rig) {
        double capture=0,release=0,blend=0,rotation=0;
        int worstReturn=0;
        for (int start=0;start<900;start+=23) {
            var d=new ArmDirector(rig);
            var prior=d.update(StormScore.sample(start-1,StormScore.idle()));
            var frame=d.update(StormScore.sample(start,StormScore.idle()));
            d.set(2,new Vector3d(-1600,-1800,800));
            d.set(3,new Vector3d(1600,-1800,400));
            int time=0,stop=5+start%53;
            while (time<stop+180 && d.active()) {
                if (++time==stop) d.clear();
                var next=d.update(StormScore.sample(start+time,StormScore.idle()));
                for (int g=2;g<=3;g++) if (d.controlled(g)) {
                    var p=rig.arm(g);
                    var a=d.previous(g);
                    for (int i=0;i<p.size();i++) {
                        check(a[i].equals(frame.station(g,i)),"Different takeover seed");
                        var v=new Vector3d(next.station(g,i)).sub(frame.station(g,i));
                        var previous=new Vector3d(frame.station(g,i)).sub(prior.station(g,i));
                        check(v.length()<=.03200001*p.reach(),"Handoff exceeded speed");
                        double change=v.distance(previous)/p.reach();
                        if (time==1) capture=Math.max(capture,change);
                        if (time==stop) release=Math.max(release,change);
                        if (!d.active(g)) blend=Math.max(blend,change);
                        double dot=Math.abs(next.orientation(g,i).dot(frame.orientation(g,i)));
                        rotation=Math.max(rotation,Math.toDegrees(2*Math.acos(Math.min(1,dot))));
                    }
                }
                prior=frame;
                frame=next;
            }
            check(!d.active(),"Failed recovery starting at "+start);
            worstReturn=Math.max(worstReturn,time-stop+1);
        }
        System.out.printf("HANDOFF captureAccel=%.5f releaseAccel=%.5f blendAccel=%.5f peakRotation=%.3f longest=%d%n",
                capture,release,blend,rotation,worstReturn);
        check(rotation<20 && capture<.04 && release<.018 && blend<.018,"Abrupt section turn");
    }

    private static volatile StormFrame sink;

    private static void profile(StormRig rig,int count) {
        var cpu=ManagementFactory.getThreadMXBean();
        if (!cpu.isCurrentThreadCpuTimeSupported()) return;
        var d=new ArmDirector(rig);
        var frame=d.update(StormScore.sample(0,StormScore.idle()));
        int n=0;
        for (var p:rig.arms()) if (n++<count) d.set(p.group(),tip(frame,p).add(20,0,15));
        long start=0;
        for (int t=0;t<400;t++) {
            if (t==100) start=cpu.getCurrentThreadCpuTime();
            sink=d.update(StormScore.sample(t,StormScore.idle()));
        }
        System.out.printf("CPU arms=%d us/tick=%.1f%n",count,(cpu.getCurrentThreadCpuTime()-start)/300_000.);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args.length==0?"models/storm-v1/data":args[0])));
        handoff(rig);
        still(rig);
        drive(rig);
        neighbors(rig);
        outside(rig);
        drift(rig);
        crowded(rig);
        for (int start:new int[]{0,120,250,375,500}) below(rig,start);
        System.out.printf("DIRECTOR snapshots=%d contacts=%d maxMove/length=%.7f maxStrain=%.7f minWitnessDet=%.5f%n",
                snapshots,contacts,maxMove,maxStrain,minimum);
        for (int n:new int[]{0,1,13}) profile(rig,n);
    }
}
