package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Measure idle work space in body coordinates, including motion of the middle of the free arc. */
public final class StormRoamBench {
    private static final int TICKS=7200;
    private static final int STRIDE=5;
    private static final int WINDOW=720;

    private static final class Track {
        final ArmPath p;
        final Vector3d[] tips=new Vector3d[TICKS/STRIDE], shoulder=new Vector3d[tips.length],
                socket=new Vector3d[tips.length];
        final Vector3d lo=new Vector3d(Double.POSITIVE_INFINITY), hi=new Vector3d(Double.NEGATIVE_INFINITY);
        final Vector3d mlo=new Vector3d(lo), mhi=new Vector3d(hi);
        final Vector3d last=new Vector3d(),velocity=new Vector3d(),work=new Vector3d();
        int high,low,middle,peakTick;
        double speed,acceleration;
        Track(ArmPath p) { this.p=p; }

        void sample(StormFrame f,int t) {
            int g=p.group();
            Vector3dc a=f.station(g,p.last());
            lo.min(a);
            hi.max(a);
            if (t%STRIDE==0) {
                int i=t/STRIDE;
                tips[i]=new Vector3d(a);
                double u=p.station(p.s(p.root())+.1*(1-p.s(p.root())));
                shoulder[i]=f.station(g,(int)u).lerp(f.station(g,(int)u+1),u-(int)u,new Vector3d());
                socket[i]=new Vector3d(f.station(g,p.root()+1))
                        .sub(p.point(p.root())).normalize();
            }
            double j=p.station(.5+.5*p.s(p.root()));
            Vector3d b=f.station(g,(int)j).lerp(f.station(g,(int)j+1),j-(int)j,work);
            mlo.min(b);
            mhi.max(b);
            double h=a.y()-p.point(p.root()).y();
            if (h>800) high++;
            if (h< -800) low++;
            if (Math.abs(h)<250) middle++;
            if (t>0) {
                var d=work.set(a).sub(last);
                speed=Math.max(speed,d.length());
                if (t>1 && d.distance(velocity)>acceleration) {
                    acceleration=d.distance(velocity);
                    peakTick=t;
                }
                velocity.set(d);
            }
            last.set(a);
            for (int i=0;i<=p.root();i++) check(f.station(g,i).equals(p.point(i)),"Anchor moved");
        }

        // Farthest pair of observed positions, never the diagonal of an unvisited bounding box.
        double diameter(Vector3d[] points,int start,int count) {
            double square=0;
            for (int i=start;i<start+count;i++)
                for (int j=start;j<i;j++) square=Math.max(square,points[i].distanceSquared(points[j]));
            return Math.sqrt(square);
        }

        void report() {
            Vector3d range=hi.sub(lo,new Vector3d());
            Vector3d mrange=mhi.sub(mlo,new Vector3d());
            double d=diameter(tips,0,tips.length), min=d, free=p.reach();
            for (int t=0;t+WINDOW<=TICKS;t+=WINDOW/4)
                min=Math.min(min,diameter(tips,t/STRIDE,WINDOW/STRIDE));
            System.out.printf("ROAM g=%02d free=%.1f tip=%.1f/%.1f/%.1f y=%.1f..%.1f mid=%.1f/%.1f/%.1f "
                    +"diameter=%.1f ratio=%.3f min36s=%.3f speed=%.2f accel=%.2f@%d",
                    p.group(),free,range.x,range.y,range.z,lo.y,hi.y,mrange.x,mrange.y,mrange.z,d,
                    d/free,min/free,speed,acceleration,peakTick);
            if (p.group()<4) System.out.printf(" above/level/below=%.1f/%.1f/%.1f",
                    100.*high/TICKS,100.*middle/TICKS,100.*low/TICKS);
            double shoulderSpan=diameter(shoulder,0,shoulder.length);
            double shoulderRatio=shoulderSpan/(.1*free);
            double pivotArc=diameter(socket,0,socket.length);
            double angle=2*Math.toDegrees(Math.asin(Math.min(1,.5*pivotArc)));
            System.out.printf(" rootArc=%.2f shoulder=%.2f relative=%.3f%n",angle,shoulderSpan,shoulderRatio);
            boolean giant=p.group()<4;
            boolean internal=p.group()>=16;
            // Each arm has to pass on its own. A few spectacular excursions cannot mask
            // permanently pinned shoulders, flat pendulum arcs or extended static holds.
            check(angle>(giant?16:internal?10:13),"First free segment pinned");
            check(shoulderRatio>(giant?.65:internal?.21:.32),"No proximal swing");
            check(d/free>(giant?1.30:.63) && min/free>(giant?1.05:.36),"Small or intermittent reach");
            check(Math.min(range.x,Math.min(range.y,range.z))>free*(internal?.13:.20),"Flat tip path");
            check(mrange.length()>free*.18,"Immobile midsection");
            check(speed<free*.04 && acceleration<free*.003,"Whiplash");
            if (giant) {
                check(low>TICKS/4 && high>TICKS/4 && middle>TICKS/50,"One-sided elevation");
                check(lo.y< -2400 && hi.y>1150,"Cannot reach below the body and lift again");
            }
        }

        void check(boolean ok,String message) {
            if (!ok) throw new AssertionError(p.id()+" "+message);
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        var tracks=new ArrayList<Track>();
        for (var p:rig.arms()) tracks.add(new Track(p));
        if (tracks.size()!=13) throw new AssertionError("Missing groups");
        for (int i=0;i<TICKS;i++) {
            var f=rig.frame(StormScore.sample(i,StormScore.idle()));
            for (var track:tracks) track.sample(f,i);
        }
        for (var track:tracks) track.report();
    }
}
