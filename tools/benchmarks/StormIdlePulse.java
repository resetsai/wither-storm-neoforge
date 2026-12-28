package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import org.joml.Vector3d;

/** Local-space timing diagnostics. Every point in a track is measured in authored blocks. */
public final class StormIdlePulse {
    private static final int HZ=5, SAMPLES=HZ*360, MAX_LAG=120*HZ, STEP=20/HZ;
    private static final int[] SECONDS={4,8,12};
    private static final double COS=.95, ERROR=.25;
    private static final class PathData {
        final double[][] points;
        final double[] power=new double[SAMPLES+1],dp=new double[SAMPLES+1],dv=new double[SAMPLES+1];
        double variance;
        PathData(int count) { points=new double[SAMPLES+1][3*count]; }
        void set(int t,int j,Vector3d v) {
            points[t][j*3]=v.x;
            points[t][j*3+1]=v.y;
            points[t][j*3+2]=v.z;
        }
        void prepare() {
            for (int j=0;j<points[0].length;j++) {
                double avg=0;
                for (int t=1;t<=SAMPLES;t++) avg+=points[t][j];
                avg/=SAMPLES;
                for (int t=1;t<=SAMPLES;t++) {
                    double p=points[t][j]-avg,v=points[t][j]-points[t-1][j];
                    variance+=p*p;
                    power[t]+=v*v;
                }
            }
            variance/=SAMPLES;
            for (int t=1;t<=SAMPLES;t++) power[t]+=power[t-1];
            if (!(variance>0 && power[SAMPLES]>0)) throw new IllegalStateException("Static or invalid track");
        }
        void offset(int lag) {
            for (int t=1;t<=SAMPLES-lag;t++) {
                double p=0,v=0;
                for (int j=0;j<points[t].length;j++) {
                    double a=points[t][j],b=points[t+lag][j],d=a-b;
                    p+=d*d;
                    v+=(a-points[t-1][j])*(b-points[t+lag-1][j]);
                }
                dp[t]=dp[t-1]+p;
                dv[t]=dv[t-1]+v;
            }
        }
        double score(int i,int duration,int lag) {
            double e=(power[i+duration]-power[i])+(power[i+lag+duration]-power[i+lag]);
            return e<=1.e-10?-1:2*(dv[i+duration]-dv[i])/e;
        }
        double error(int i,int duration) {
            return Math.sqrt(Math.max(0,dp[i+duration]-dp[i])/(duration*variance));
        }
    }

    private static final class Match {
        final boolean[] active,hit,global,keep;
        final int length;
        double best=-1,matchedError,matchedGlobal;
        int offset,start;
        Match(PathData path,int length) {
            this.length=length;
            active=new boolean[SAMPLES-length+1];
            hit=new boolean[active.length];
            global=new boolean[active.length];
            keep=new boolean[active.length];
            double cutoff=.25*length*path.power[SAMPLES]/SAMPLES;
            for (int i=0;i<active.length;i++) active[i]=path.power[i+length]-path.power[i]>=cutoff;
        }
        void observe(PathData local,PathData world,int lag) {
            if (lag<length) return; // Windows may touch but must not overlap.
            for (int i=0;i+lag<active.length;i++) {
                if (active[i]!=active[i+lag]) continue;
                double s=local.score(i,length,lag);
                double g=world.score(i,length,lag);
                if (active[i] && s>best) {
                    offset=lag;start=i;best=s;
                    matchedError=local.error(i,length);
                    matchedGlobal=g;
                }
                boolean repeat=s>=COS && local.error(i,length)<=ERROR;
                boolean apparent=g>=COS && world.error(i,length)<=ERROR;
                if (repeat) hit[i]=hit[i+lag]=true;
                if (apparent) global[i]=global[i+lag]=true;
                if (repeat && apparent) keep[i]=keep[i+lag]=true;
            }
        }
        void log(String id) {
            int a=0,q=0,m=0,r=0,w=0,lost=0;
            for (int i=0;i<active.length;i++) {
                if (active[i]) {
                    a++;
                    if (hit[i]) m++;
                    if (global[i]) w++;
                    if (hit[i] && !keep[i]) lost++;
                } else {
                    q++;
                    if (hit[i]) r++;
                }
            }
            System.out.printf("PULSE id=%s sec=%d active=%d/%d quiet=%d/%d worldActive=%d hidden=%d best=%.4f start=%.1f lag=%.1f localRms=%.3f worldScore=%.4f%n",
                    id,length/HZ,m,a,r,q,w,lost,best,start/(double)HZ,offset/(double)HZ,matchedError,matchedGlobal);
        }
    }
    private static final class Track {
        final String id;
        final PathData local,world;
        final int index;
        Vector3d tooth;
        Track(String id,int index,int count) {
            this.id=id;this.index=index;
            local=new PathData(count);world=new PathData(count);
        }
        void record(int t,int j,StormFrame f,Vector3d v) {
            local.set(t,j,v);
            world.set(t,j,f.transform(v));
        }
        void capture(StormFrame f,int t) {
            var rig=f.rig();
            if (index<0) {
                for (int j=0;j<3;j++) {
                    var v=f.transform(new Vector3d(j==1?700:0,0,j==2?700:0));
                    local.set(t,j,v);world.set(t,j,v);
                }
            } else if (index>=10 && index<16) {
                int h=(index-10)/2;
                if (tooth==null) {
                    var aim=rig.head(h).local(0,-120,0);
                    rig.design().volume().forGroup(index+1,(x,y,z,X,Y,Z,s,q)->{
                        if (s==17) {
                            var v=new Vector3d((x+X)*.5,(y+Y)*.5,(z+Z)*.5);
                            if (tooth==null || v.distanceSquared(aim)<tooth.distanceSquared(aim)) tooth=v;
                        }
                    });
                }
                var e=f.eye(h);
                var a=new Vector3d(e).fma(110,f.forward(h));
                var k=rig.bind(index+1,tooth.x,tooth.y,tooth.z);
                record(t,0,f,f.toLocal(e));
                record(t,1,f,f.toLocal(a));
                record(t,2,f,f.deform(k,new Vector3d(tooth)));
            } else {
                var arm=rig.arm(index);
                int middle=(arm.root()+arm.last()+1)/2;
                record(t,0,f,new Vector3d(f.station(index,middle)));
                record(t,1,f,new Vector3d(f.station(index,arm.last())));
            }
        }
        void analyse() {
            local.prepare();world.prepare();
            var matches=Arrays.stream(SECONDS).mapToObj(s->new Match(local,s*HZ)).toList();
            double peak=-1,global=0,error=0;
            int at=0;
            for (int lag=4*HZ;lag<=MAX_LAG;lag++) {
                local.offset(lag);world.offset(lag);
                double correlation=local.score(0,SAMPLES-lag,lag);
                if (correlation>peak) {
                    peak=correlation; at=lag;
                    global=world.score(0,SAMPLES-lag,lag);
                    error=local.error(0,SAMPLES-lag);
                }
                for (var m:matches) m.observe(local,world,lag);
            }
            System.out.printf("RHYTHM id=%s lag=%.1f local=%.4f world=%.4f poseError=%.3f rmsBlocks=%.2f%n",
                    id,at/(double)HZ,peak,global,error,Math.sqrt(local.variance/(local.points[0].length/3)));
            for (var m:matches) m.log(id);
        }
    }

    /** Every 10 s the local circle repeats exactly. A linear translation hides
     * those matches at a 50 s lag. Half-cycle reversal must never count. */
    private static void controls() {
        var local=new PathData(1);
        var world=new PathData(1);
        for (int i=0;i<=SAMPLES;i++) {
            double phase=2*Math.PI*i/(10*HZ);
            var p=new Vector3d(Math.cos(phase),Math.sin(phase),0);
            local.set(i,0,p);
            world.set(i,0,p.add(0,0,i));
        }
        local.prepare(); world.prepare();
        for (int lag:new int[]{50*HZ,55*HZ}) {
            local.offset(lag); world.offset(lag);
            for (int sec:SECONDS) {
                var m=new Match(local,sec*HZ);
                m.observe(local,world,lag);
                for (int t=0;t<m.active.length;t++)
                    if (!m.active[t] || m.hit[t]!=(lag==50*HZ) || m.global[t] || m.keep[t])
                        throw new AssertionError("Control mismatch "+lag+"/"+sec+"/"+t);
            }
        }
        System.out.println("PULSE_CONTROL circle=repeat reversed=reject drift=hidden");
    }

    public static void main(String[] args) throws Exception {
        controls();
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var tracks=new ArrayList<Track>();
        tracks.add(new Track("base",-1,3));
        for (int h=0;h<3;h++) tracks.add(new Track("H"+h,10+2*h,3));
        for (var arm:rig.arms()) tracks.add(new Track("A"+arm.group(),arm.group(),2));
        for (int t=0;t<=SAMPLES;t++) {
            var f=rig.frame(StormScore.sample(t*STEP,StormScore.idle()));
            for (var tr:tracks) tr.capture(f,t);
        }
        for (var tr:tracks) tr.analyse();
    }

    private StormIdlePulse() {}
}
