package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.Locale;
import org.joml.Intersectiond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Offline on the original curved SVOL. Supply --baseline to measure the old score with the same probe. */
public final class ArmChoreographyBench {
    private static final int GRID=30,N=400;
    private static final int[][][] SHELL=new int[2][N][N];
    private static int frames;
    private static boolean baseline;

    private static void check(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static int bin(double x) { return (int)Math.floor(x/GRID)+N/2; }

    private static void prepare(StormRig rig) {
        rig.design().volume().forGroup(0,(x,y,z,p,q,r,u,g)->{
            for (int j=bin(y);j<=bin(q-1);j++) for (int k=bin(z);k<=bin(r-1);k++) {
                SHELL[0][j][k]=Math.max(SHELL[0][j][k],-x);
                SHELL[1][j][k]=Math.max(SHELL[1][j][k],p);
            }
        });
    }

    private static final class Span {
        final Vector3d lo=new Vector3d(1e8),hi=new Vector3d(-1e8);
        void sample(Vector3dc v) { lo.min(v); hi.max(v); }
        String report() {
            return String.format("%.1f/%.1f/%.1f",hi.x-lo.x,hi.y-lo.y,hi.z-lo.z);
        }
    }

    private static final class Probe {
        final ArmPath p;
        final int g;
        final Vector3d[] last,velocity;
        final Vector3d a=new Vector3d(),b=new Vector3d();
        final Span mid=new Span(),tip=new Span();
        double coiling=Double.POSITIVE_INFINITY,shell=coiling,other=coiling;
        double speed,acceleration,turn,ratio,maxY;
        int otherGroup;

        Probe(ArmPath p) {
            this.p=p;
            g=p.group();
            last=p.copy();
            velocity=p.copy();
        }

        static double radius(ArmPath p,int end) { return Math.max(p.radius(end-1),p.radius(end)); }

        // Check the outermost shell box in each Y/Z bin. Overfill the test capsule to
        // cover the unsampled space between consecutive axial probes, except at the dock.
        void hull(Vector3dc u,Vector3dc v,double radius) {
            int side=g==2?-1:1;
            int steps=(int)Math.ceil(u.distance(v)/48);
            double padded=Math.hypot(radius*1.25,.5*u.distance(v)/steps);
            for (int i=0;i<=steps;i++) {
                var c=u.lerp(v,(double)i/steps,a);
                for (int y=bin(c.y-padded);y<=bin(c.y+padded);y++)
                    for (int z=bin(c.z-padded);z<=bin(c.z+padded);z++) {
                        int extent=SHELL[g-2][y][z];
                        if (extent>0) shell=Math.min(shell,side*c.x-padded-extent);
                    }
            }
        }

        void geometry(StormFrame f,int i,Vector3dc u,Vector3dc v) {
            if (p.s(i-1)>.155) hull(u,v,radius(p,i));
            for (var q:f.rig().arms()) {
                int h=q.group();
                if (q!=p && h>9) continue;
                for (int j=1;j<q.size();j++) {
                    double d=radius(p,i)+radius(q,j);
                    if (q==p && (j>=i-1 || (p.s(i-1)-q.s(j))*p.length()<d*1.25)) continue;
                    var c=f.station(h,j-1);
                    var e=f.station(h,j);
                    double range=d+(q==p?coiling:other)+p.segment(i)*1.04+q.segment(j)*1.04;
                    if (v.distanceSquared(e)>range*range) continue;
                    double gap=Math.sqrt(Intersectiond.findClosestPointsLineSegments(
                            u.x(),u.y(),u.z(),v.x(),v.y(),v.z(),c.x(),c.y(),c.z(),e.x(),e.y(),e.z(),a,b))-d;
                    if (q==p) coiling=Math.min(coiling,gap);
                    else if (gap<other) { other=gap; otherGroup=h; }
                }
            }
        }

        void sample(StormFrame f,int time,boolean inspect) {
            double at=p.station(.5);
            int k=(int)at;
            mid.sample(f.station(g,k).lerp(f.station(g,k+1),at-k,a));
            tip.sample(f.station(g,p.last()));
            for (int i=0;i<=p.root();i++)
                check(p.point(i).equals(f.station(g,i)),"Root moved");
            for (int i=p.root()+1;i<p.size();i++) {
                var u=f.station(g,i-1);
                var v=f.station(g,i);
                double l=p.segment(i);
                ratio=Math.max(ratio,Math.abs(u.distance(v)/l-1));
                var w=f.transform(a.set(v));
                maxY=Math.max(maxY,Math.abs(w.y)+p.radius(i));
                if (time>0) {
                    var delta=b.set(w).sub(last[i]);
                    speed=Math.max(speed,delta.length());
                    if (time>1) acceleration=Math.max(acceleration,delta.distance(velocity[i]));
                    velocity[i].set(delta);
                }
                last[i].set(w);
                double dot=Math.abs(f.orientation(g,i-1).dot(f.orientation(g,i)));
                double radians=2*Math.acos(Math.min(1,dot));
                turn=Math.max(turn,4*Math.tan(.25*radians)*radius(p,i)/l);
                if (inspect) geometry(f,i,u,v);
            }
        }

        void report(String mode) {
            System.out.printf("ARM_DANCE g=%d beat=%s mid=%s tip=%s speed=%.3f accel=%.3f maxAbsY=%.1f "
                    +"strain=%.3g turn=%.4f self=%.2f shell=%.1f other=%d/%.1f%n",
                    g,mode,mid.report(),tip.report(),speed,acceleration,maxY,ratio,turn,coiling,shell,otherGroup,other);
            check(coiling>0 && ratio<.041,"Self collision or length limit");
            if (baseline) return;
            check(ratio<1.e-10 && turn<.24,"Excessive neighbouring frame change");
            check(shell>0,"Possible shell intrusion");
            check(speed<(mode.equals("INTERRUPT")?115:80),"Speed regression");
            check(acceleration<(mode.equals("INTERRUPT")?15:8),"Acceleration regression");
            if (mode.equals("IDLE")) {
                check(mid.hi.z-mid.lo.z>500 && mid.hi.y-mid.lo.y>350,"Inert mid-arm");
                check(tip.hi.z-tip.lo.z>900 && tip.hi.x-tip.lo.x>650,"Inert tip");
            }
        }
    }

    private record Pair(StormRig rig,Probe west,Probe east) {
        Pair(StormRig rig) { this(rig,new Probe(rig.arm(2)),new Probe(rig.arm(3))); }
        void sample(StormScore.Pose pose,int t) {
            var f=rig.frame(pose);
            frames++;
            west.sample(f,t,t%4==0);
            east.sample(f,t,t%4==0);
        }
        void report(String name) { west.report(name); east.report(name); }
    }

    private static void partials(StormRig rig) {
        double largest=0,arc=0;
        var cue=new StormScore.Cue(StormScore.Beat.SWEEP,0,0,-12,8,2,312);
        var hit=new StormScore.Cue(StormScore.Beat.HURT,98.5,2,6,-3,2,123);
        var last=rig.frame(StormScore.sample(0,cue));
        for (int i=1;i<=240;i++) {
            var end=rig.frame(StormScore.interrupt(i,cue,hit));
            var mid=rig.frame(StormScore.interrupt(i-.5,cue,hit));
            for (int g=2;g<=3;g++) {
                var p=rig.arm(g);
                for (int n=1;n<p.size();n++) {
                    var v=mid.station(g,n);
                    double d=mid.station(g,n-1).distance(v);
                    arc=Math.max(arc,Math.abs(1-d/p.segment(n)));
                    var chord=new Vector3d(last.station(g,n)).lerp(end.station(g,n),.5);
                    largest=Math.max(largest,v.distance(chord));
                }
            }
            last=end;
        }
        check(baseline || arc<1.e-10,"Subtick arc length");
        System.out.printf("ARM_PARTIAL frames=240 deviation=%.6f strain=%.3g%n",largest,arc);
    }

    private static void score(StormRig rig) {
        var varied=new Pair(rig);
        var interruptions=new Pair(rig);
        for (var beat:StormScore.Beat.values()) {
            var pair=new Pair(rig);
            boolean idle=beat==StormScore.Beat.IDLE;
            int duration=idle?2400:StormScore.duration(beat);
            var fixed=new StormScore.Cue(beat,0,0,-12,8,2,312);
            for (int t=0;t<=duration;t++) pair.sample(StormScore.sample(t,fixed),t);
            pair.report(beat.name());
            if (idle) continue;
            for (int j=0;j<24;j++) {
                var cue=new StormScore.Cue(beat,j*137,j%2==0?0:2,-12,8,2+j%2,312+31L*j);
                for (int i=0;i<=duration;i++) varied.sample(StormScore.sample(i+cue.start(),cue),i);
                double time=cue.start()+duration*(.22+.127*(j%5));
                var hurt=new StormScore.Cue(StormScore.Beat.HURT,time,2,6,-3,2+j%2,123);
                for (int i=0;i<=36;i++) interruptions.sample(StormScore.interrupt(time+i-2,cue,hurt),i);
            }
        }
        varied.report("VARIED");
        interruptions.report("INTERRUPT");
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        baseline=args.length==1 && args[0].equals("--baseline");
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        prepare(rig);
        partials(rig);
        score(rig);
        System.out.printf("ARM_DANCE frames=%d baseline=%b%n",frames,baseline);
    }
}
