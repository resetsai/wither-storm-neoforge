package io.github.resetsai.witherstorm.flex.motion;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Recompile this same source against both snapshots. Plan only, no sight, packets or world tick. */
public final class StormPlanningBench {
    private static final int[] DEPTH={100,145,115,125,135,155,165,175,190,200,230,320,50,15,450};
    private static final int[] HEIGHT={0,-25,-45,-60,-70,-80,-90,-100,-110,35,-160};
    private static final int N=3*DEPTH.length*HEIGHT.length;
    private static final int WARMUP=6,ROUNDS=9;

    private static long digest(long hash,StormScore.Cue cue) {
        if (cue==null) return hash*31+1;
        hash=hash*31+cue.seed();
        hash=hash*31+cue.lead();
        hash=hash*31+cue.affected();
        hash=hash*31+Double.doubleToLongBits(cue.yaw());
        return hash*31+Double.doubleToLongBits(cue.pitch());
    }

    private static long run(StormFrame initial,boolean fire,int n) {
        long hash=5;
        int i=N*n;
        for (int h=0;h<3;h++) for (int z:DEPTH) for (int y:HEIGHT) {
            long t=900+37L*i,seed=i*50009876543L+5;
            double x=switch (n%3) {
                case 0 -> 0;
                case 1 -> (i%8+1)*13.;
                default -> -21.45*(i%10);
            };
            var p=initial.rig().head(h).local(x,y,z).floor().add(.5,.5,.5);
            if (fire) hash=digest(hash,StormDischarge.plan(initial.rig(),h,p,t,seed));
            else {
                var aim=StormAim.plan(initial,h,p,t,seed);
                hash=digest(hash,aim.cue());
                hash=hash*31+aim.reason().hashCode();
                hash=hash*31+Double.doubleToLongBits(aim.maxMiss());
            }
            i++;
        }
        return hash;
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var current=rig.frame(StormScore.sample(900,StormScore.idle()));
        var stats=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if (!stats.isCurrentThreadCpuTimeSupported() || !stats.isThreadAllocatedMemorySupported())
            throw new IllegalStateException("Thread CPU and allocation measurements required");
        stats.setThreadCpuTimeEnabled(true);
        stats.setThreadAllocatedMemoryEnabled(true);
        for (boolean fire:new boolean[]{false,true}) {
            long[] cpu=new long[ROUNDS],alloc=new long[ROUNDS];
            long sum=0;
            for (int k=0;k<WARMUP+ROUNDS;k++) {
                long time=stats.getCurrentThreadCpuTime(),bytes=stats.getCurrentThreadAllocatedBytes();
                sum=sum*31+run(current,fire,k);
                if (k>=WARMUP) {
                    cpu[k-WARMUP]=(stats.getCurrentThreadCpuTime()-time)/N;
                    alloc[k-WARMUP]=(stats.getCurrentThreadAllocatedBytes()-bytes)/N;
                }
            }
            Arrays.sort(cpu);
            Arrays.sort(alloc);
            System.out.printf(Locale.ROOT,"PLAN mode=%s samples=%d hash=%016x ns=%d bytes=%d%n",
                    fire?"SHOT":"PULL",(WARMUP+ROUNDS)*N,sum,cpu[ROUNDS/2],alloc[ROUNDS/2]);
        }
    }
}
