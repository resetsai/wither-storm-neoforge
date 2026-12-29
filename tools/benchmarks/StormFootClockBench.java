package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;
import org.joml.Vector3d;

/** Measure a fixed material corner, independent of where the renderer puts the camera. */
public final class StormFootClockBench {
    private static final int X=-949, Y=-334, Z=245;

    private static Vector3d corner(StormRig rig,double clock) {
        var frame=rig.frame(StormScore.sample(clock,StormScore.idle()));
        var skin=rig.surface(2,2,X,Y+1,Z);
        return frame.project(skin,new Vector3d(X,Y+1,Z));
    }

    private static String stats(ArrayList<Double> values) {
        values.sort(null);
        int n=values.size();
        return String.format(Locale.ROOT,"p50=%.6f p95=%.6f max=%.6f",
                values.get((n-1)/2),values.get((int)Math.ceil(n*.95)-1),values.getLast());
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        if (rig.design().volume().groupAt(X,Y,Z)!=2) throw new IllegalStateException("Wrong material");
        String log=Files.readString(Path.of(args[1]));
        int start=log.indexOf("FOOT_BEGIN t=");
        int end=log.indexOf("trace off",start);
        if (start<0 || end<0 || !log.contains("FOOT_CAMERA actual=THIRD_PERSON_BACK")
                || log.indexOf("FOOT_BEGIN t=",start+1)>=0 || !log.contains("mark=-949, -334, 245"))
            throw new IllegalArgumentException("One third-person arm run required");
        var rows=Pattern.compile("STORM_FOOT_FRAME left=(-?\\d+) right=(\\d+) delta=(\\S+) nominal=(\\S+) shown=(\\S+)")
                .matcher(log.substring(start,end));
        var prior=new ArrayList<Double>();
        var now=new ArrayList<Double>();
        int fallback=0;
        while (rows.find()) {
            int a=Integer.parseInt(rows.group(1)), b=Integer.parseInt(rows.group(2));
            double u=Double.parseDouble(rows.group(3)), old=Double.parseDouble(rows.group(4));
            double shown=Double.parseDouble(rows.group(5));
            if (Double.isNaN(shown)) { fallback++; continue; }
            if (!(a>=0 && a<=b && b-a<=6 && u>=0 && u<=1 && Double.isFinite(old)
                    && Math.abs(shown-(a+(b-a)*u))<=1e-8))
                throw new IllegalArgumentException("Invalid interpolation: "+rows.group());
            var linear=corner(rig,a).lerp(corner(rig,b),u);
            prior.add(linear.distance(corner(rig,old)));
            now.add(linear.distance(corner(rig,shown)));
        }
        if (now.size()<3) throw new IllegalStateException("Too few paired frames");
        System.out.println("paired="+now.size()+" fallbackSamples="+fallback);
        System.out.println("nominal "+stats(prior));
        System.out.println("paired  "+stats(now));
    }
}
