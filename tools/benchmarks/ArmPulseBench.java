package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.nio.file.Path;
import java.util.Locale;
import org.joml.Vector3d;

/** Compare scores with the exact same clock, without counting the parent body's motion. */
public final class ArmPulseBench {
    private static double maxWrist,maxError,maxSpeed,maxAccel,maxHop;
    private static int sampled;
    private static String worst;
    private static final class Trace {
        double lead,middle,tip,velocity,accel,jerk;
        // Distances are model cells. Derivatives are percent of free arm length per tick^n.
        int n;
        void end() {
            System.out.printf("root=%.2f mid=%.2f tip=%.2f vel=%.2f acc=%.3f jerk=%.3f ",lead/n,middle/n,tip/n,velocity,accel,jerk);
        }
    }

    private static Vector3d link(StormFrame f,int g,int i) {
        return new Vector3d(f.station(g,i)).sub(f.station(g,i-1));
    }

    private static void run(StormRig rig,StormScore.Beat beat,int start,boolean interrupt,Trace[] traces) {
        var cue=new StormScore.Cue(beat,start,start%3,6,9,2,start);
        int hit=StormScore.duration(beat)*2/5;
        var cut=new StormScore.Cue(StormScore.Beat.HURT,start+hit,1,0,0,3,start);
        StormFrame prev=null,prior=null,older=null;
        int end=interrupt?hit+StormScore.duration(cut.beat()):StormScore.duration(beat);
        for (int t=-1;t<=end+1;t++) {
            double clock=start+t;
            var base=rig.frame(StormScore.sample(clock,StormScore.idle()));
            var f=rig.frame(interrupt?StormScore.interrupt(clock,cue,cut):StormScore.sample(clock,cue));
            sampled++;
            for (var p:rig.arms()) {
                int g=p.group();
                int first=p.root()+1;
                Trace track=g<4?traces[g-2]:null;
                if (track!=null && !interrupt) {
                    track.n++;
                    track.lead+=Math.toDegrees(link(f,g,first).angle(link(base,g,first)));
                    track.middle+=base.station(g,(p.last()+first)/2).distance(f.station(g,(p.last()+first)/2));
                    track.tip+=base.station(g,p.last()).distance(f.station(g,p.last()));
                }
                for (int i=0;i<=p.last();i++) {
                    if (i<first) {
                        if (f.station(g,i).distanceSquared(p.point(i))>1.e-14)
                            throw new AssertionError("detached");
                        continue;
                    }
                    double strain=f.station(g,i).distance(f.station(g,i-1))/p.segment(i)-1;
                    maxError=Math.max(maxError,Math.abs(strain));
                    if (g==20 && i>first && p.s(i-1)>.65)
                        maxWrist=Math.max(maxWrist,Math.toDegrees(link(f,g,i).angle(link(f,g,i-1))));
                    if (t==0 || t==end)
                        maxHop=Math.max(maxHop,f.station(g,i).distance(base.station(g,i)));
                    if (prior==null) continue;
                    var velocity=new Vector3d(f.station(g,i)).sub(prev.station(g,i));
                    double v=velocity.length()/p.reach();
                    double a=velocity.sub(prev.station(g,i)).add(prior.station(g,i)).length()/p.reach();
                    maxSpeed=Math.max(maxSpeed,v);
                    if (a>maxAccel) {
                        worst=beat+" start="+start+" cut="+interrupt+" t="+t+" g="+g+" i="+i;
                        maxAccel=a;
                    }
                    if (track!=null) {
                        track.velocity=Math.max(track.velocity,100*v);
                        track.accel=Math.max(track.accel,100*a);
                        if (older!=null) track.jerk=Math.max(track.jerk,100*velocity.sub(prev.station(g,i))
                                .fma(2,prior.station(g,i)).sub(older.station(g,i)).length()/p.reach());
                    }
                }
            }
            older=prior; prior=prev; prev=f;
        }
    }

    private static void redirect(StormRig rig) {
        var director=new ArmDirector(rig);
        var prev=director.update(StormScore.sample(0,StormScore.idle()));
        var stroke=new double[4];
        var turn=new double[4];
        var accel=new double[4];
        var prior=prev;
        boolean[] touched=new boolean[4];
        for (int tick=1;tick<=210 && (tick==1 || director.active());tick++) {
            for (int g=2;g<=3;g++) {
                int side=g==2?-1:1;
                if (tick==1) director.set(g,new Vector3d(1600*side,-1800,800));
                if (tick==82) director.set(g,new Vector3d(2100*side,-1400,1300));
            }
            if (tick==132) director.clear();
            var now=director.update(StormScore.sample(tick,StormScore.idle()));
            for (int g=2;g<=3;g++) {
                int i=rig.arm(g).last();
                var delta=new Vector3d(now.station(g,i)).sub(prev.station(g,i));
                if (tick<=4) stroke[g]+=delta.length();
                if (tick>=82 && tick<86) turn[g]+=delta.length();
                if (tick>=82 && tick<94) accel[g]=Math.max(accel[g],delta.sub(prev.station(g,i)).add(prior.station(g,i)).length());
                if (tick>=82 && tick<132 && director.result(g).reached()) touched[g]=true;
            }
            prior=prev;
            prev=now;
        }
        for (int g=2;g<=3;g++) {
            if (!touched[g] || director.active(g) || stroke[g]>210 || turn[g]>110)
                throw new AssertionError("Abrupt or incomplete redirect for "+g);
            System.out.printf("INTENT g=%d launch4=%.2f redirect4=%.2f accel=%.3f reached=%s released=%s%n",
                    g,stroke[g],turn[g],accel[g],touched[g],!director.active(g));
        }
    }

    private static void material(StormRig rig) {
        // Real original grid witnesses on either side of the rear wrist.
        var wrist=rig.arm(20);
        for (int i=1;i<=wrist.last();i++) if (wrist.sharp(i)) {
            for (int j=i-1;j<=i;j++) for (int k=0;k<=32;k++) {
                double t=k/32.;
                var q=wrist.point(j).lerp(wrist.point(j+1),t,new Vector3d());
                if (Math.abs(wrist.station(wrist.coordinate(q.x,q.y,q.z))-j-t)>1.e-9)
                    throw new AssertionError("Elbow lost its arclength");
            }
        }
        int[][] cells={{181,608,-74},{237,636,-102},{234,633,-104},{237,645,-66},{186,613,-74}};
        // Extremal samples from the independent --material survey.
        var events=new StormScore.Beat[]{StormScore.Beat.BITE,StormScore.Beat.HURT,StormScore.Beat.HURT,
                StormScore.Beat.HURT,StormScore.Beat.PULL};
        int[] starts={15,29,29,18,36}, ages={40,40,72,16,96}, hit={17,17,17,20,5};
        double lo=1,hi=1;
        var pos=new Vector3d[8];
        for (int i=0;i<8;i++) pos[i]=new Vector3d();
        for (int tick=-events.length;tick<=3600;tick+=tick<0?1:8) {
            var action=StormScore.sample(tick,StormScore.idle());
            if (tick<0) {
                int k=-tick-1,j=starts[k];
                var cue=new StormScore.Cue(events[k],j*137,j%3,j%3==0?-12:16,-7,hit[k],251+j*59);
                action=StormScore.sample(cue.start()+ages[k],cue);
            }
            var frame=rig.frame(action);
            var range=new StormSpatialBounds(frame);
            for (int[] cell:cells) {
                int x=cell[0],y=cell[1],z=cell[2];
                if (rig.design().volume().groupAt(x,y,z)!=20) throw new AssertionError("Missing wrist cell");
                range.set(20,new Bounds(x,y,z,x+1,y+1,z+1));
                for (int i=0;i<8;i++) {
                    int u=x+(i&1),v=y+(i>>1&1),w=z+(i>>2);
                    var p=frame.deform(rig.corner(u,v,w),pos[i].set(u,v,w));
                    for (int axis=0;axis<3;axis++) if (!(p.get(axis)>=range.min.get(axis)-1.e-8
                            && p.get(axis)<=range.max.get(axis)+1.e-8))
                        throw new AssertionError("Ray bounds lost wrist material");
                    for (int bit=1;bit<=4;bit*=2) if ((i&bit)!=0) {
                        double edge=p.distance(pos[i^bit]);
                        lo=Math.min(lo,edge); hi=Math.max(hi,edge);
                    }
                }
            }
        }
        System.out.printf("MATERIAL edges=%.4f..%.4f%n",lo,hi);
        if (!(lo>.55 && hi<2.15)) throw new AssertionError("Wrist material strain");
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        material(rig);
        redirect(rig);
        if (args.length>0 && args[0].equals("--redirect")) return;
        for (var beat:StormScore.Beat.values()) {
            if (beat==StormScore.Beat.IDLE) continue;
            var traces=new Trace[] {new Trace(),new Trace()};
            for (int k=0;k<8;k++) {
                run(rig,beat,k*509,false,traces);
                run(rig,beat,k*727,true,traces);
            }
            System.out.printf("PULSE %6s W ",beat);
            for (var trace:traces) {
                if (trace.accel>.25 || trace.jerk>.09) throw new AssertionError("Hard stop "+beat);
                if (beat==StormScore.Beat.SWEEP && (trace.lead/trace.n<1 || trace.tip/trace.n<160))
                    throw new AssertionError("Shoulder not leading the sweep");
            }
            traces[0].end();
            System.out.print(" E ");
            traces[1].end();
            System.out.println();
        }
        System.out.printf("SAMPLES %d strain=%.5f wrist=%.2f velocity=%.3f accel=%.4f hop=%.4f %s%n",
                sampled,maxError,maxWrist,maxSpeed,maxAccel,maxHop,worst);
        if (!(maxError<.0400001 && maxHop<1.e-7 && maxWrist<47 && maxSpeed<.055 && maxAccel<.007)) throw new AssertionError("Arm motion regression");
    }
}
