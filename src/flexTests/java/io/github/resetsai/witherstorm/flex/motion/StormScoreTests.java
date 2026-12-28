package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.DoubleFunction;

/** Standalone JDK 21 regression test. Optional path input comes from check_storm_score.py. */
public final class StormScoreTests {
    private static final int[] GROUP={2,3,4,5,6,7,8,9,16,17,18,19,20};
    private static final int[] HIT={2,8,10,13,15,16,20,1,-1};
    private static final double[] maxima=new double[12];
    private static final double[] derivative=new double[12];
    private static final double[] acceleration=new double[12];

    private StormScoreTests() {}

    private static void watch() {
        for (int i=0;i<3;i++) {
            double lo=180,hi=-180,min=1,max=0,pitch=0,speed=0,acc=0;
            double prior=0, lowPitch=90,highPitch=-90,lowRoll=90,highRoll=-90;
            int down=0, open=0;
            Head old=null;
            for (int t=0;t<24000;t++) {
                Head h=sample(t,idle()).head(i);
                lo=Math.min(lo,h.yaw()); hi=Math.max(hi,h.yaw());
                min=Math.min(min,h.gape()); max=Math.max(max,h.gape());
                lowPitch=Math.min(lowPitch,h.pitch()); highPitch=Math.max(highPitch,h.pitch());
                lowRoll=Math.min(lowRoll,h.roll()); highRoll=Math.max(highRoll,h.roll());
                pitch+=h.pitch();
                if (h.pitch()<-5) down++;
                if (h.gape()>.36) open++;
                require(h.charge()>.064 && h.power()==0,"idle eye");
                if (old!=null) {
                    double step=h.yaw()-old.yaw();
                    speed=Math.max(speed,Math.abs(step));
                    if (t>1) acc=Math.max(acc,Math.abs(step-prior));
                    prior=step;
                }
                old=h;
            }
            System.out.printf("WATCH head=%d yaw=%.2f..%.2f pitch=%.3f jaw=%.3f..%.3f low=%d open=%d yawSpeed=%.3f yawAccel=%.3f%n",
                    i,lo,hi,pitch/24000,min,max,down,open,speed,acc);
            System.out.printf("ORBIT head=%d pitch=%.2f..%.2f roll=%.2f..%.2f%n",i,lowPitch,highPitch,lowRoll,highRoll);
            require(hi-lo>31 && hi-lo<=39 && highPitch-lowPitch>16 && highPitch-lowPitch<24
                    && highRoll-lowRoll>13 && highRoll-lowRoll<=17.4
                    && down>500 && open>700 && speed<.95 && acc<.12,"idle silhouette");
            var shot=new Cue(Beat.PULL,0,i,18,-12,-1,15);
            var hurt=new Cue(Beat.HURT,84,i,0,0,i*2+10,9);
            for (int t=84;t<=130;t++) {
                var response=interrupt(t,shot,hurt);
                for (int j=0;j<3;j++) {
                    var eye=response.head(j);
                    require(eye.power()==0,"hurt replayed payment");
                    if (t>=98) require((eye.charge()==0)==(i==j),"wrong eye on injury");
                }
            }
        }
    }

    private static void rhythmLag() {
        for (var beat:Beat.values()) for (int lag:new int[]{0,6,13,20,28}) {
            if (beat==Beat.IDLE) continue;
            var cue=new Cue(beat,63.125,2,8,2,14,0);
            for (double t:new double[]{cue.start(),cue.start()+duration(beat)}) {
                double d=.0001;
                for (double s:new double[]{t-d,t,t+d}) {
                    var r=sample(s,cue).rhythm(lag);
                    var ambient=sample(s,idle()).rhythm(lag);
                    require(r.glance()==ambient.glance() && r.nod()==ambient.nod(),"gaze reset");
                    require(r.notice()+r.wind()+r.strike()+r.settle()<1e-10,"rhythm seam");
                }
            }
        }
        var cue=new Cue(Beat.PULL,0,1,18,12,-1,88);
        require(sample(77,cue).rhythm().strike()==1 && sample(77,cue).rhythm(20).strike()<.11,
                "missing follow-through");
    }

    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static double[] channels(Pose p) {
        double[] x=new double[6+3*6+GROUP.length*4];
        int n=0;
        x[n++]=p.dx(); x[n++]=p.dy(); x[n++]=p.dz();
        x[n++]=p.yaw(); x[n++]=p.pitch(); x[n++]=p.roll();
        for (int i=0;i<3;i++) {
            var h=p.head(i);
            x[n++]=h.yaw(); x[n++]=h.pitch(); x[n++]=h.roll();
            x[n++]=h.gape(); x[n++]=h.charge(); x[n++]=h.power();
        }
        for (int g:GROUP) {
            var b=p.bend(g,.93);
            x[n++]=b.yaw(); x[n++]=b.pitch(); x[n++]=b.roll(); x[n++]=b.stretch();
        }
        return x;
    }

    private static double jump(Pose a,Pose b) {
        var x=channels(a);
        var y=channels(b);
        double max=0;
        for (int i=0;i<x.length;i++) if (i>=24 || i!=11 && i!=17 && i!=23)
            max=Math.max(max,Math.abs(x[i]-y[i]));
        return max;
    }

    private static double seam(double t,DoubleFunction<Pose> from,DoubleFunction<Pose> to) {
        double h=.001;
        require(jump(from.apply(t),to.apply(t))<1e-10,"position seam");
        var prev=channels(from.apply(t-h));
        var curr=channels(to.apply(t));
        var next=channels(to.apply(t+h));
        double max=0;
        for (int i=0;i<prev.length;i++) if (i!=11 && i!=17 && i!=23)
            max=Math.max(max,Math.abs((prev[i]+next[i]-2*curr[i])/h));
        require(max<.006,"velocity seam "+max);
        return max;
    }

    private static void inspect(Pose p,double[] old,double[] older) {
        var x=channels(p);
        for (int i=0;i<x.length;i++) {
            int k=i<6 ? (i<3?0:1) : i<24 ? 2+(i-6)%6 : 8+(i-24)%4;
            double m=x[i];
            require(Double.isFinite(m),"non-finite motion");
            maxima[k]=Math.max(maxima[k],Math.abs(k==11 ? m-1 : m));
            if (old!=null) derivative[k]=Math.max(derivative[k],Math.abs(m-old[i]));
            if (older!=null) acceleration[k]=Math.max(acceleration[k],Math.abs(m-2*old[i]+older[i]));
        }
        // The large cruising pass travels 191 blocks on top of up to 25 blocks of breathing.
        require(maxima[0]<217 && maxima[1]<8.5 && maxima[2]<=21 && maxima[3]<=17 && maxima[4]<=8.7,
                "body or neck limit");
        for (int i=0;i<3;i++) {
            var h=p.head(i);
            require(h.gape()>=0 && h.gape()<=1 && h.charge()>=0 && h.charge()<=1
                    && h.power()>=0 && h.power()<=1,"invalid jaw or energy");
        }
        for (int g:GROUP) {
            require(p.bend(g,0).equals(new Bend(0,0,0,1)),"detached root");
            for (int j=1;j<=10;j++) {
                var b=p.bend(g,j*.1);
                require(Math.abs(b.yaw())<=30 && Math.abs(b.pitch())<=30 && Math.abs(b.roll())<=34
                        && b.stretch()>=.96 && b.stretch()<=1.04,"bend limits");
            }
        }
    }

    private static void bounds() {
        double maxSeam=0, aimError=0;
        int n=0, stable=0;
        for (var beat:Beat.values()) for (int j=0;j<HIT.length;j++) {
            var cue=new Cue(beat,273.875,j%3,j%2==0?18:-18,j%4==0?-12:12,HIT[j],j*771L);
            double[] prev=null,older=null;
            int windows=0;
            boolean live=false;
            for (int i=-1;i<=duration(beat)+1;i++) {
                var p=sample(cue.start()+i,cue);
                var lead=p.head(cue.lead());
                if (lead.power()>0 && !live) windows++;
                live=lead.power()>0;
                for (int k=0;k<3;k++) if (k!=cue.lead()) require(p.head(k).power()==0,"secondary power");
                if (beat==Beat.PULL && lead.charge()>=.92) {
                    double error=Math.max(Math.abs(lead.yaw()-cue.yaw()),Math.abs(lead.pitch()-cue.pitch()));
                    aimError=Math.max(aimError,Math.max(error,Math.abs(p.yaw())+Math.abs(p.pitch())+Math.abs(p.roll())));
                    stable++;
                }
                inspect(p,prev,older);
                older=prev; prev=channels(p);
                n++;
            }
            boolean attack=beat==Beat.PULL || beat==Beat.SWEEP || beat==Beat.BITE;
            require(windows==(attack?1:0),"power window "+beat);
            for (int t:new int[]{0,duration(beat)}) {
                double k=cue.start()+t;
                require(jump(sample(k,cue),sample(k,idle()))==0,"boundary");
                maxSeam=Math.max(maxSeam,seam(k,u->sample(u,cue),u->sample(u,cue)));
            }
        }
        require(aimError<1e-9 && stable>620,"high energy drift "+aimError);
        System.out.printf("BOUNDS n=%d seam=%.8f PULL_stable=%d aimError=%.9f%n",n,maxSeam,stable,aimError);
        System.out.printf("PEAKS abs=%s%nSPEED abs=%s%nACCEL abs=%s%n",format(maxima),format(derivative),format(acceleration));
    }

    private static String format(double[] a) {
        return Arrays.toString(Arrays.stream(a).map(v->Math.round(v*100000)/100000.).toArray());
    }

    private static void lock() {
        double maxDrift=0, maxAngle=0;
        int n=0;
        for (int i=0;i<3;i++) {
            var cue=new Cue(Beat.PULL,0,i,10,-7,-1,392);
            var ref=sample(84,cue);
            for (int j=0;j<duration(Beat.PULL)*8;j++) {
                var p=sample(j/8.,cue);
                var h=p.head(i);
                if (h.charge()<.92) continue;
                require(Math.abs(h.yaw()-cue.yaw())<1e-10 && Math.abs(h.pitch()-cue.pitch())<1e-10
                        && Math.abs(h.roll()-ref.head(i).roll())<1e-10
                        && p.yaw()==0 && p.pitch()==0 && p.roll()==0,"unstable optical axis");
                var shift=new V(p.dx()-ref.dx(),p.dy()-ref.dy(),p.dz()-ref.dz());
                maxDrift=Math.max(maxDrift,shift.length()/24);
                maxAngle=Math.max(maxAngle,Math.toDegrees(Math.asin(maxDrift/24)));
                n++;
            }
        }
        require(maxAngle<.5 && n>1600,"unsteady bright interval");
        System.out.printf("LOCK samples=%d sourceShift24=%.6f coneAt24=%.5f%n",n,maxDrift,maxAngle);
    }

    private static void interrupts() {
        double max=0,step=0;
        int count=0;
        for (var beat:Beat.values()) for (int victim:HIT) for (double age:new double[]{.18,.37,.53,.78}) {
            var previous=new Cue(beat,0,1,-18,12,-1,129);
            double t=age*duration(beat);
            var next=new Cue(Beat.HURT,t,2,6,-3,victim,24);
            DoubleFunction<Pose> switcher=u->interrupt(u,previous,next);
            max=Math.max(max,seam(t,u->sample(u,previous),switcher));
            max=Math.max(max,seam(t+32,switcher,u->sample(u,next)));
            Pose old=switcher.apply(t);
            for (int i=0;i<=32;i++) {
                var p=switcher.apply(t+i);
                step=Math.max(step,jump(old,p));
                for (int h=0;h<3;h++) require(p.head(h).power()==0,"residual power after interruption");
                old=p;
            }
            count++;
        }
        System.out.printf("INTERRUPT cases=%d seam=%.8f maximumChannelStep=%.4f%n",count,max,step);
    }

    private static double arrival(int group,double s,Cue cue) {
        for (int i=0;i<1000;i++) {
            double t=i*.1;
            var a=sample(t,cue).bend(group,s);
            var b=sample(t,idle()).bend(group,s);
            if (Math.abs(a.yaw()-b.yaw())+Math.abs(a.pitch()-b.pitch())+Math.abs(a.roll()-b.roll())>.025) return t;
        }
        throw new AssertionError("no response");
    }

    private static double maxCorrelation(double[][] yaw) {
        double max=0;
        for (int i=0;i<yaw.length;i++) {
            double mean=Arrays.stream(yaw[i]).average().orElseThrow(),sq=0;
            for (int j=0;j<2400;j++) { yaw[i][j]-=mean; sq+=yaw[i][j]*yaw[i][j]; }
            require(sq>2400,"inactive channel");
            for (int j=0;j<2400;j++) yaw[i][j]/=Math.sqrt(sq);
            for (int k=0;k<i;k++) {
                double c=0;
                for (int j=0;j<2400;j++) c+=yaw[i][j]*yaw[k][j];
                max=Math.max(max,Math.abs(c));
            }
        }
        return max;
    }

    private static void independent() {
        var yaw=new double[GROUP.length][2400];
        var gaze=new double[3][2400];
        double up=0,down=0;
        for (int t=0;t<2400;t++) {
            var p=sample(t,idle());
            up=Math.max(up,p.dy()); down=Math.min(down,p.dy());
            for (int i=0;i<GROUP.length;i++) yaw[i][t]=p.bend(GROUP[i],1).yaw();
            for (int i=0;i<3;i++) gaze[i][t]=p.head(i).yaw();
        }
        double max=maxCorrelation(yaw), eyes=maxCorrelation(gaze);
        require(eyes<.4 && up-down>40,"lost gaze independence or idle heave");
        System.out.printf("IDLE maxHeadYawCorrelation=%.4f verticalRange=%.3f%n",eyes,up-down);
        var cue=new Cue(Beat.PULL,0,0,0,0,-1,182);
        double[] lag=new double[13];
        for (int i=0;i<13;i++) {
            int g=GROUP[i];
            lag[i]=arrival(g,1,cue)-arrival(g,.34,cue);
            require(lag[i]>3,"missing lead/lag");
        }
        var hit=new Cue(Beat.HURT,0,1,0,0,2,98);
        double reverse=arrival(2,1,hit)-arrival(2,.34,hit);
        require(reverse< -3 && max<.4,"idle lockstep or missing inward shock");
        System.out.printf("IDLE ticks=2400 maxTipYawCorrelation=%.4f lag=%s hurtLag=%.2f%n",max,format(lag),reverse);
    }

    // Reference integration along the supplied rest path. These envelopes do not certify voxel
    // clearance, collision or a server tick. The production binder has the last word.
    private record V(double x,double y,double z) {
        V plus(V v) { return new V(x+v.x,y+v.y,z+v.z); }
        V minus(V v) { return new V(x-v.x,y-v.y,z-v.z); }
        V times(double n) { return new V(n*x,n*y,n*z); }
        double length() { return Math.sqrt(x*x+y*y+z*z); }
        V turn(double yaw,double pitch,double roll) {
            double a=Math.toRadians(yaw), b=Math.toRadians(-pitch), c=Math.toRadians(roll);
            double u=x*Math.cos(c)-y*Math.sin(c), v=x*Math.sin(c)+y*Math.cos(c);
            double m=v*Math.cos(b)-z*Math.sin(b), n=v*Math.sin(b)+z*Math.cos(b);
            return new V(u*Math.cos(a)+n*Math.sin(a),m,-u*Math.sin(a)+n*Math.cos(a));
        }
    }

    private record Branch(int group,V root,V[] segments,double[] distances) {
        V tip(Pose p) {
            var v=root;
            for (int i=0;i<segments.length;i++) {
                var bend=p.bend(group,distances[i]);
                v=v.plus(segments[i].turn(bend.yaw(),bend.pitch(),bend.roll()).times(bend.stretch()));
            }
            return v;
        }
        static Branch read(String line) {
            var d=Arrays.stream(line.split(" ")).mapToInt(Integer::parseInt).toArray();
            require(d.length>=7 && d.length%3==1,"invalid centreline");
            var root=new V(d[1],d[2],d[3]);
            var steps=new V[(d.length-4)/3*3];
            var distances=new double[steps.length];
            double length=0;
            int k=0;
            for (int i=4;i<d.length;i+=3) {
                var segment=new V(d[i]-d[i-3],d[i+1]-d[i-2],d[i+2]-d[i-1]).times(1./3);
                double l=segment.length();
                for (int j=0;j<3;j++) {
                    steps[k]=segment;
                    distances[k++]=length+l*.5;
                    length+=l;
                }
            }
            for (int i=0;i<k;i++) distances[i]/=length;
            return new Branch(d[0],root,steps,distances);
        }
    }

    private static void measure(String name,ArrayList<Branch> branches,DoubleFunction<Pose> motion,int ticks) {
        double maxSpeed=0,maxAcceleration=0,minPath=Double.POSITIVE_INFINITY;
        double[] paths=new double[21], tipSpeed=new double[21];
        double[] ranges=new double[21], maxDisplacement=new double[21];
        var prev=new V[21];
        var local=new V[21];
        var velocity=new V[21];
        var base=new V[21];
        for (int t=0;t<=ticks;t++) {
            var p=motion.apply(t);
            for (var branch:branches) {
                int g=branch.group;
                V v=branch.tip(p);
                V tip=v.turn(p.yaw(),p.pitch(),p.roll()).plus(new V(p.dx(),p.dy(),p.dz()));
                if (g>=16) minPath=Math.min(minPath,v.minus(new V(0,387,0)).length());
                if (prev[g]!=null) {
                    var delta=tip.minus(prev[g]);
                    if (velocity[g]!=null) maxAcceleration=Math.max(maxAcceleration,delta.minus(velocity[g]).length()/24);
                    velocity[g]=delta;
                    paths[g]+=v.minus(local[g]).length()/24;
                    ranges[g]=Math.max(ranges[g],v.minus(base[g]).length()/24);
                    maxDisplacement[g]=Math.max(maxDisplacement[g],delta.length()/24);
                    tipSpeed[g]=Math.max(tipSpeed[g],v.minus(local[g]).length()/24);
                    maxSpeed=Math.max(maxSpeed,delta.length()/24);
                } else base[g]=v;
                local[g]=v;
                prev[g]=tip;
            }
        }
        double outer=0,belly=0,inner=0;
        for (int g:GROUP) {
            if (g<=3) outer=Math.max(outer,maxDisplacement[g]);
            else if (g<=9) belly=Math.max(belly,maxDisplacement[g]);
            else inner=Math.max(inner,maxDisplacement[g]);
            if (name.equals("IDLE")) {
                require(paths[g]>1 && ranges[g]>.12,"inactive tip "+g);
                System.out.printf("TIP g=%d localTravel=%.3f localExcursion=%.3f localPeakSpeed=%.4f%n",
                        g,paths[g],ranges[g],tipSpeed[g]);
            }
        }
        require(Double.isFinite(maxSpeed) && Double.isFinite(maxAcceleration),"invalid tip motion");
        System.out.printf("PATH action=%s ticks=%d speed24=%.4f speed32=%.4f accel24=%.4f outer=%.4f belly=%.4f inside=%.4f nearestInnerTip=%.1f%n",
                name,ticks,maxSpeed,.75*maxSpeed,maxAcceleration,outer,belly,inner,minPath);
    }

    private static void model() throws Exception {
        var branches=new ArrayList<Branch>();
        try (var r=new BufferedReader(new InputStreamReader(System.in))) {
            for (String line;(line=r.readLine())!=null;) {
                var b=Branch.read(line);
                if (Arrays.binarySearch(GROUP,b.group)>=0) branches.add(b);
            }
        }
        require(branches.size()==13,"missing paths");
        for (var beat:Beat.values()) {
            var cue=new Cue(beat,0,1,-12,8,2,312);
            measure(beat.name(),branches,t->sample(t,cue),beat==Beat.IDLE?2400:duration(beat));
        }
        var previous=new Cue(Beat.PULL,0,1,-12,8,-1,312);
        var hit=new Cue(Beat.HURT,96,0,0,0,2,333);
        measure("PULL_TO_HURT",branches,t->interrupt(88+t,previous,hit),128);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        bounds();
        independent();
        watch();
        rhythmLag();
        lock();
        interrupts();
        if (args.length==1 && args[0].equals("--paths")) model();
    }
}
