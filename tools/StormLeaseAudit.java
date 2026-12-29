package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.Locale;
import org.joml.Vector3d;

/** Recompute the LIVE idle lease test from a recorded point, never from a rendered frame. */
public final class StormLeaseAudit {
    private static Vector3d read(String[] args,int start) {
        return new Vector3d(Double.parseDouble(args[start]),Double.parseDouble(args[start+1]),
                Double.parseDouble(args[start+2]));
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        int now=Integer.parseInt(args[1]);
        var origin=read(args,2);
        var site=read(args,5).add(.5,.5,.5);
        var binding=rig.bind(2,site.x,site.y,site.z);
        var player=read(args,8);
        var next=read(args,11);
        for (int t=now-1;t<=now;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var p=frame.project(binding,new Vector3d(site)).add(origin);
            var d=p.distance(player);
            System.out.printf(Locale.ROOT,"t%d center=(%.6f,%.6f,%.6f) actor=%.6f nextPacket=%.6f%n",
                    t,p.x,p.y,p.z,d,p.distance(next));
            if (t<now ? !(d<=24) : !(d>24 && p.distance(next)<24))
                throw new AssertionError("Expected a range exit followed by a later near position");
        }
    }
}
