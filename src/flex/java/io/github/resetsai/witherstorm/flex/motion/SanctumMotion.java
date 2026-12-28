package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.motion.StormScore.Beat;
import org.joml.Vector3d;

/** Animate the five attached guard arms inside the original chamber. */
final class SanctumMotion {
    private SanctumMotion() {}

    // Catmull-Rom angles in degrees, relative to each authored XY tangent at 1/6, ...,
    // 6/6 of the free arclength. The socket is fixed. Unwrapped angles are deliberate.
    private record Stroke(double a,double b,double c,double d,double e,double f) {
        double knot(int i) {
            return switch (i) {
                case 1 -> a;
                case 2 -> b;
                case 3 -> c;
                case 4 -> d;
                case 5 -> e;
                // Lead from the very first free segment. The socket itself remains fixed.
                default -> i<=0 ? Math.clamp(.34*a,-5.5,5.5) : f;
            };
        }

        double value(double s) {
            double q=s*6;
            int i=(int)q;
            double t=q-i;
            double x=knot(i-1),y=knot(i),z=knot(i+1),w=knot(i+2);
            return y+.5*t*(z-x+t*(2*x-5*y+4*z-w+t*(3*y-3*z+w-x)));
        }
    }

    private record Track(int period,double shift,double lane,double sway,
                         Stroke high,Stroke reach,Stroke down,Stroke fold) {}

    // Period (ticks), launch phase (cycles), target depth and swing in original blocks.
    // The rear arm goes around the core in a longer arc, turning back under its elbow.
    private static final Track[] TRACK={
        new Track(269,.11,184,48,
                new Stroke(-16,-39,-53,-44,-28,-29),
                new Stroke(14,29,21,9,16,35),
                new Stroke(4,17,25,36,55,67),
                new Stroke(-7,-3,10,37,77,105)),
        new Track(307,.57,89,46,
                new Stroke(-9,-20,-28,-32,-26,-13),
                new Stroke(33,48,31,9,16,41),
                new Stroke(22,39,35,27,42,85),
                new Stroke(15,18,13,28,68,113)),
        new Track(233,.83,10,42,
                new Stroke(-19,-42,-58,-51,-37,-20),
                new Stroke(16,23,14,10,21,43),
                new Stroke(-11,-7,4,30,57,79),
                new Stroke(-13,-16,-2,31,73,109)),
        new Track(251,.31,-63,39,
                new Stroke(-20,-40,-56,-46,-26,-15),
                new Stroke(20,25,19,12,17,42),
                new Stroke(-9,-6,7,30,61,88),
                new Stroke(-13,-18,-3,31,76,112)),
        new Track(393,.67,-187,36,
                new Stroke(17,4,-33,-86,-102,-87),
                new Stroke(-23,-68,-118,-161,-146,-81),
                new Stroke(-29,-80,-137,-178,-160,-103),
                new Stroke(0,-37,-94,-149,-153,-127))
    };

    static void guide(ArmPath p,Vector3d[] next,StormScore.Pose action) {
        int g=p.group();
        Track tr=TRACK[g-16];
        double tick=action.clock();
        double pulse=Math.sin(tick*(Math.PI*2/293)+.7)+.17*Math.sin(tick*(Math.PI*2/181)-g*.41);
        double aim=tr.lane+tr.sway*pulse;
        double r=p.s(p.root());
        // Solve for a depth slope integrated over the actual, nonuniform segment lengths.
        // Start at the first free tangent and fan the tips out in Z. All five sway together
        // in depth while their folds move independently in their own crossing lanes.
        double lift=.031*pulse;
        double start=next[p.root()].z;
        double total=0;
        for (int i=p.root()+1;i<p.size();i++) {
            double u=(.5*(p.s(i-1)+p.s(i))-r)/(1-r);
            double w=ArmPath.smooth(u/.38);
            start+=(1-w)*(p.point(i).z()-p.point(i-1).z()+lift*p.segment(i));
            total+=w*shape(g,u)*p.segment(i);
        }
        double slope=(aim-start)/total;
        int side=g%2==0?1:-1;
        double guard=action.sanctum(g,Beat.GUARD);
        double attack=action.sanctum(g,Beat.BITE)+.79*action.sanctum(g,Beat.SWEEP);
        // Uneven stroke durations, with continuous rate at the boundaries.
        // Delay the far guards until the watchers on the chosen side have moved.
        double course=tick/tr.period+tr.shift;
        long cycle=(long)Math.floor(course);
        // Start with an unopposed extension before taking up duties.
        // Clocks seeking directly into a later act need no warm-up.
        double free=ArmPath.smooth((Math.abs(tick)/tr.period-1)/.75);
        double initial=.035*Math.sin(tick*(2*Math.PI/431)+g);
        double drift=(1-free)*initial+free*.18*(mix(StormRhythm.noise(41*cycle+3*g),
                StormRhythm.noise(41*(cycle+1)+3*g),course-cycle)-.5);
        var intent=StormAttention.at(tick-21-5*(g-16));
        double focus=free*intent.focus(), reply=free*intent.reply();
        boolean near=side==intent.side();
        for (int i=p.root()+1;i<p.size();i++) {
            double u=(.5*(p.s(i-1)+p.s(i))-r)/(1-r);
            double w=ArmPath.smooth(u/.38);
            double phase=course-.056*u*(.55+.45*u)+drift;
            phase-=Math.floor(phase);
            double a=tr.high.value(u), b=tr.reach.value(u), c=tr.down.value(u), d=tr.fold.value(u);
            double amount=phase<.26 ? mix(a,b,phase/.26)
                    :phase<.45 ? mix(b,c,(phase-.26)/.19)
                    :phase<.68 ? mix(c,d,(phase-.45)/.23)
                    :mix(d,a,(phase-.68)/.32);
            // Use convex combinations of the existing safe guard postures.
            // Early watchers open a lane. The other side holds or curls in.
            double direction=switch (intent.act()) {
                case REST -> .65*c+.35*d;
                case INVESTIGATE -> near ? b : .53*c+.47*d;
                case HORIZON -> near ? a : .55*b+.45*c;
                case RECHECK -> near ? .62*b+.38*c : d;
                case HANDOFF -> near ? b : c;
                case SHELTER -> g==20 ? c : d;
            };
            double participation=switch (intent.act()) {
                case REST -> .92;
                case SHELTER -> g==20 ? .62 : .87;
                default -> near ? .72 : .34;
            };
            amount+=participation*focus*(direction-amount);
            amount+=reply*(near ? .41*(c-amount) : .59*(b-amount));
            amount+=guard*(d-amount)+attack*(c-amount);
            double length=p.segment(i);
            var step=next[i].set(p.point(i)).sub(p.point(i-1));
            double dz=(1-w)*(step.z+lift*length)+w*shape(g,u)*slope*length;
            // Spend only the remaining length in XY. A straight translation of the
            // tip or a second stretch after steering would tear the authored chart.
            step.z=0;
            step.rotateZ(Math.toRadians(-side*amount)).normalize(Math.sqrt(length*length-dz*dz));
            step.z=dz;
            step.add(next[i-1]);
        }
        if (g==20) roundWrist(p,next);
    }

    // Round only the moving wrist. Turn equal amounts on either side of
    // a sharp elbow. XY rotations preserve the length and depth of every link.
    private static void roundWrist(ArmPath p,Vector3d[] next) {
        int start=p.root()+1;
        for (int i=p.last();i>=start;i--) next[i].sub(next[i-1]);
        for (int i=start+1;i<=p.last();i++) {
            if (p.s(i-1)<.65) continue;
            var a=next[i-1];
            var b=next[i];
            double turn=Math.atan2(a.x*b.y-a.y*b.x,a.x*b.x+a.y*b.y);
            double sharp=Math.max(0,Math.abs(turn)-Math.toRadians(35));
            double w=Math.tanh(sharp/Math.toRadians(23));
            double correction=Math.copySign(Math.toRadians(17)*w*w,turn);
            a.rotateZ(correction);
            b.rotateZ(-correction);
        }
        for (int i=start;i<=p.last();i++) next[i].add(next[i-1]);
    }

    private static double shape(int g,double u) {
        double f=switch(g) {
            case 16 -> .94;
            case 18 -> .68;
            case 19 -> .52;
            default -> 0;
        };
        return 1-f*ArmPath.smooth((u-.35)/.48);
    }

    private static double mix(double a,double b,double f) { return a+(b-a)*ArmPath.smooth(f); }
}
