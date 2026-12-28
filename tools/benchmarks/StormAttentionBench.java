package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import org.joml.Vector3d;

/** Long idle probe. Local speed avoids counting a floating torso as limb movement. */
public final class StormAttentionBench {
    private static final int TICKS=20*60*10;

    private StormAttentionBench() {}

    private static void verify(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
    }

    private static void schedule() {
        var all=StormAttention.Act.values();
        int mask=0,count=0;
        var last=StormAttention.at(StormAttention.start(-600)-.125);
        for (long i=-600;i<6000;i++) {
            double from=StormAttention.start(i), to=StormAttention.start(i+1);
            var a=StormAttention.at(from);
            var z=StormAttention.at(to-1.e-6);
            verify(a.index()==i && z.index()==i && a.act()==z.act(),"index "+i);
            verify(to-from>=265 && to-from<=477,"duration "+i);
            verify(a.focus()==0 && a.reply()==0 && z.focus()==0 && z.reply()==0,"boundary "+i);
            verify(last.act()!=a.act(),"repeated act "+i);
            mask|=1<<a.act().ordinal();
            if (++count%all.length==0) {
                verify(mask==(1<<all.length)-1,"incomplete bag "+i);
                mask=0;
            }
            last=a;
        }
        System.out.println("ATTENTION segments="+count+" adjacentRepeats=0 brokenBags=0");
    }

    private static final class Track {
        final String id;
        final double[] speeds=new double[TICKS];
        final Vector3d previous=new Vector3d(), velocity=new Vector3d(), acceleration=new Vector3d();
        final double[] acts=new double[StormAttention.Act.values().length];
        final int[] counts=new int[acts.length];
        double maxA,maxJ,total;
        Track(String id) { this.id=id; }

        void collect(int tick,Vector3d v,int act) {
            var d=new Vector3d(v).sub(previous);
            var a=new Vector3d(d).sub(velocity);
            double j=a.distance(acceleration);
            previous.set(v);
            velocity.set(d);
            acceleration.set(a);
            if (tick<=0) return;
            maxJ=Math.max(maxJ,j);
            maxA=Math.max(maxA,a.length());
            double s=d.length();
            speeds[tick-1]=s;
            total+=s;
            acts[act]+=s;
            counts[act]++;
        }

        void report() {
            int longest=0,current=0,quiet=0;
            double mean=total/TICKS;
            for (double s:speeds) {
                if (s<=mean*.40) {
                    longest=Math.max(longest,++current);
                    quiet++;
                } else current=0;
            }
            Arrays.sort(speeds);
            double max=speeds[TICKS-1];
            verify(Double.isFinite(maxJ+maxA+mean) && mean>0 && max<mean*12,"spike or freeze "+id);
            System.out.printf("LOCAL %s mean=%.3f p95=%.3f max=%.3f acc=%.3f jerk=%.3f quiet=%.2f%% longest=%.2fs",
                    id,mean,speeds[TICKS*95/100],max,maxA,maxJ,100.*quiet/TICKS,longest/20.);
            for (var act:StormAttention.Act.values()) {
                int i=act.ordinal();
                verify(counts[i]!=0,act.name());
                System.out.printf(" %s=%.3f",act,acts[i]/counts[i]);
            }
            System.out.println();
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        schedule();
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var tracks=new ArrayList<Track>();
        tracks.add(new Track("base"));
        for (int h=0;h<3;h++) tracks.add(new Track("H"+h));
        for (var a:rig.arms()) tracks.add(new Track("A"+a.group()));
        for (int t=-2;t<=TICKS;t++) {
            var act=StormAttention.at(t);
            var pose=StormScore.sample(t,StormScore.idle());
            int kind=act.act().ordinal();
            var frame=rig.frame(pose);
            tracks.get(0).collect(t,new Vector3d(frame.offset()),kind);
            for (int h=0;h<3;h++) {
                var head=pose.head(h);
                tracks.get(h+1).collect(t,new Vector3d(head.yaw(),head.pitch(),head.roll()),kind);
            }
            // Sample cold random access after a future and an earlier sample.
            StormFrame again=null;
            if (t%47==0) {
                rig.frame(StormScore.sample(t+1942,StormScore.idle()));
                rig.frame(StormScore.sample(t-356,StormScore.idle()));
                again=rig.frame(StormScore.sample(t,StormScore.idle()));
                for (int h=0;h<3;h++) verify(again.action().head(h).equals(pose.head(h)),"head seek "+t);
                verify(again.offset().equals(frame.offset()),"root seek "+t);
            }
            int j=4;
            for (var a:rig.arms()) {
                tracks.get(j++).collect(t,new Vector3d(frame.station(a.group(),a.last())),kind);
                if (again!=null) for (int k=0;k<a.size();k++)
                    verify(again.station(a.group(),k).equals(frame.station(a.group(),k)),"arm seek "+t);
            }
        }
        for (var tr:tracks) tr.report();
    }
}
