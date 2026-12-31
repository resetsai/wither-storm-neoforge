package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Free-space carriage of the authored curves. Active between commands, including true idle. */
final class ArmRoam {
    private static final double TAU=2*Math.PI;
    private ArmRoam() {}

    static void guide(ArmPath path,Vector3d[] points,StormScore.Pose pose) {
        if (path.group()<4) giant(path,points,pose);
        else if (path.group()<10) whip(path,points,pose);
    }

    private static double wave(double time,double period,double phase) {
        return Math.sin(time*TAU/period+phase);
    }

    // The torso starts the throw, the heavy wrists carry it past the shoulder reversal.
    // Blend a few taps of the shared cue instead of snapping to a one-tick impulse.
    // Local to the resting choreography. The director can override the whole free arm.
    private record Brace(double root,double middle,double tip) {
        static Brace at(StormScore.Pose pose,int group) {
            double lag=switch(group) {
                case 2 -> 0;
                case 3 -> 3;
                default -> (group*7)%6;
            };
            // The jaw can snap shut in seven ticks. A short impulse reaches the
            // shoulder first, then the wrist. Overlapping windows leave no echo at
            // six-tick intervals. Weights integrate to one on each station.
            double root=0,middle=0,tip=0;
            // A longer, heavier arm needs a wider impulse. Tilt the same
            // parabolic window toward the shoulder or the trailing wrist.
            if (group<4) {
                int count=group==2?20:24;
                for (int i=0;i<=count;i++) {
                    double y=pose.armLoad(2*i+lag)*(i+1)*(count+1-i);
                    double tilt=(i*2.-count)*.8/count;
                    root+=y*(1-tilt);
                    middle+=y;
                    tip+=y*(1+tilt);
                }
                double sum=(count+1.)*(count+2)*(count+3)/6;
                return new Brace(root/sum,middle/sum,tip/sum);
            }
            for (int i=0;i<17;i++) {
                double y=pose.armLoad(2*i+lag);
                // Triangular filters around ticks 12, 16, 20. Normalize
                // each kernel to the same total at every station.
                root+=y*Math.max(0,7-Math.abs(i-6));
                middle+=y*Math.max(0,8-Math.abs(i-8));
                tip+=y*Math.max(0,7-Math.abs(i-10));
            }
            return new Brace(root/49,middle/64,tip/49);
        }

        double travel(double s) {
            double x=s*(.76+.24*s);
            return (1-x)*((1-x)*root+2*x*middle)+x*x*tip;
        }
    }

    // The limbs sample the same watch as the eyes, with heavier
    // shoulders behind the shorter feelers. Positive values mean
    // reach, negative values gather and stand by. No assigned target
    // is affected: this is part of the unassigned resting pose.
    private static double response(double time,int group) {
        var a=StormAttention.at(time);
        // Tick zero starts with the authored sweep, not the tail
        // of a watch which nobody saw on the negative pre-roll.
        if (a.index()<0) return 0;
        boolean west=group==2 || group>=4 && group<=6;
        boolean close=(a.side()<0)==west;
        double swing=switch (a.act()) {
            case REST -> -.86;
            case INVESTIGATE -> close ? 1 : -.28;
            case HORIZON -> close ? .45 : -.54;
            case RECHECK -> close ? .89 : .15;
            case HANDOFF -> close ? .79 : -.47;
            case SHELTER -> -.72;
        };
        return swing*a.focus()+(close ? -.51:.83)*a.reply();
    }

    private static Brace notice(double clock,int group) {
        double lead=clock-(group<4 ? 29:14+4*(group%3));
        double lag=group<4 ? 39:25;
        return new Brace(response(lead,group),response(lead-lag,group),response(lead-2*lag,group));
    }

    // Swing the proximal cross-sections first. Integrate the delayed direction field out
    // from the real socket instead of rolling the permanently upturned rest hook over.
    private static void giant(ArmPath p,Vector3d[] points,StormScore.Pose pose) {
        double clock=pose.clock();
        var brace=Brace.at(pose,p.group());
        var watch=notice(clock,p.group());
        boolean west=p.group()==2;
        double side=west ? -1:1;
        double base=p.s(p.root());
        var rest=new Vector3d();
        var axis=new Vector3d();
        var turn=new Quaterniond();
        for (int i=p.last();i>p.root();i--) {
            double s=(p.s(i)+p.s(i-1))*.5;
            double u=(s-base)/(1-base);
            double lag=(west?77:86)*u*(.87+.13*u);
            double t=clock-lag;
            double phase=TAU*(t/(west?737:863)+(west?.19:.647))
                    +.28*wave(t,west?981:1121,side*.9)+.12*wave(t,358,1.52*side);
            phase+=(west?.08:.015)*(.81+.24*wave(t,963,2.1*side)+.49*u)*Math.cos(phase)*Math.sin(phase);
            double low=Math.sin(phase), wind=Math.cos(phase);
            double sweep=wave(t,west?394:466,side*1.72);
            double tip=wave(t,west?211:268,side*.85);
            double curl=ArmPath.smooth((u-.56)/.44);
            double rise=(west?-4:-9)-25*low+3*sweep;
            double arc=15-104*low+18*wind;
            double pitch=rise+u*(.77+.23*u)*arc
                    +curl*(19*tip+22*wind+10*wave(t,331,side*1.93));
            double fan=(west?8:54)+(west?10:7)*sweep+3*wind
                    +u*((west?20:-36)+31*wave(t,548,side*1.34)+u*29*tip);
            // The shoulder lifts during anticipation. Keep steering in azimuth while
            // the distal curl finishes the previous swing instead of changing direction as one.
            double follow=brace.travel(u);
            // When the west shoulder is already lifted over the shell, keep
            // its recoil broadside. This only changes the free animation.
            if (west) follow*=1-.48*ArmPath.smooth((-low-.30)/.54);
            pitch+=(west?6.0:4.7)*follow;
            fan+=(west?7.3:5.45)*follow;
            // Take some weight out of the outward sweep, then unfurl
            // the hovering wrist. Leave the extended attack domain alone.
            double seek=watch.travel(u);
            // During an upstroke the wrists already pass over the
            // shell. Keep that part of its broadside arc unperturbed.
            seek*=west ? 1-ArmPath.smooth((-low-.20)/.49) : ArmPath.smooth((low+.14)/.60);
            pitch-=seek*(2.9+3.1*u);
            fan+=seek*(3.6+1.6*u);
            double yaw=Math.toRadians(fan), tilt=Math.toRadians(pitch);
            double breadth=Math.cos(tilt);
            axis.set(side*breadth*Math.cos(yaw),Math.sin(tilt),breadth*Math.sin(yaw));
            var step=points[i].sub(points[i-1]);
            double length=step.length();
            rest.set(p.point(i)).sub(p.point(i-1)).normalize();
            turn.rotationTo(rest,step.normalize()).normalize();
            double onset=ArmPath.smooth((u+.033)/.108);
            axis.lerp(rest,1-onset).normalize();
            turn.transform(axis,step);
            step.lerp(axis,.79).normalize(length);
        }
        accumulate(p,points);
    }

    // Six different search fans. The rear pair uncurls past horizontal instead of
    // permanently pointing at the thick roots. The front tips sample different depths.
    private static void whip(ArmPath p,Vector3d[] points,StormScore.Pose pose) {
        double clock=pose.clock();
        var brace=Brace.at(pose,p.group());
        var watch=notice(clock,p.group());
        int g=p.group();
        double bearing=switch(g) {
            case 4 -> 137;
            case 5 -> 226;
            case 7 -> 79;
            default -> 44;
        };
        double period=switch(g) {
            case 4 -> 346;
            case 5 -> 318;
            case 6 -> 384;
            case 7 -> 337;
            case 8 -> 422;
            default -> 372;
        };
        boolean folded=g==6 || g==8;
        // A leftward cast from the middle meets 4 before the tip can steer.
        // Distribute that correction from the shoulder to keep the overhang clear.
        double cross=g==7 ? ArmPath.smooth((-points[p.last()].x-58)/420.) : 0;
        var tangent=new Vector3d();
        for (int i=p.last();i>p.root();i--) {
            double s=(p.s(i)+p.s(i-1))*.5;
            double free=(s-p.s(p.root()))/(1-p.s(p.root()));
            double lead=free*(.72+.28*ArmPath.smooth(free));
            double t=clock-54*lead;
            double phase=TAU*t/period+g*2.39+.32*wave(t,531,g);
            double seek=watch.travel(free);
            double open=ArmPath.smooth((folded?.56:.5)+.485*Math.cos(phase));
            // A far feeler waits while its partner reaches. Suppress the
            // short flicks at rest; the main wave continues at the root.
            double gather=(folded?.57:.46)*seek*seek;
            open+=gather*((seek>0?.91:.17)-open);
            double arc=wave(t,period*.85,g*1.6);
            double contact=ArmPath.smooth((s-p.s(p.root())-.015)/.18);
            double fan=wave(t,period*.92,g*.8);
            double flick=wave(t,162,g*1.49)*(1-gather);
            var step=points[i].sub(points[i-1]);
            double length=step.length();
            if (folded) {
                // Both returns can point opposite the search direction. A signed
                // rotation keeps the wrist on the outboard arc through that reversal.
                boolean west=g==6;
                double sign=west ? -1:1;
                double turn=ArmPath.smooth((s-(west?.365:.29))/(west?.56:.66));
                double neutral=.46*open*contact;
                step.mul(1-neutral).fma(neutral,p.point(i)).fma(-neutral,p.point(i-1)).normalize(length);
                double curl=turn*open*((west?150:192)+13*arc+8*flick);
                double back=contact*open*((west?12:37)+11*fan+5*lead*flick);
                step.rotateZ(Math.toRadians(-sign*curl)).rotateY(Math.toRadians(sign*back));
            } else {
                double w=.54*open*contact;
                double down=g==7 ? 27:50+19*lead;
                double pitch=Math.toRadians(-down+17*arc-8*wave(t,154,g*1.29));
                double angle=Math.toRadians(bearing+21*fan+11*lead*flick);
                double c=Math.cos(pitch);
                tangent.set(Math.cos(angle)*c,Math.sin(pitch),Math.sin(angle)*c);
                double bow=w*(1-w)*1.5;
                step.mul(1-w).fma(w*length,tangent)
                        .add(bow*length*Math.cos(angle),0,bow*length*Math.sin(angle)).normalize(length);
                if (cross>0) step.rotateZ(Math.toRadians(15*cross*contact));
            }
            // A travelling elevation wave begins on the first free segment. The six
            // socket planes radiate away from the head and the central path.
            double start=ArmPath.smooth((free+.041)/.117);
            double root=start*(1-ArmPath.smooth((free-.34)/.48));
            double sway=Math.cos(phase+.09);
            double angle=20*(sway*(1-gather)+gather*seek)+4.5*fan;
            double drift=9*Math.sin(phase)+3*flick;
            double side=switch (g) {
                case 4 -> angle;
                case 5 -> drift;
                case 6 -> angle;
                case 7 -> angle;
                case 8 -> -angle;
                default -> -angle;
            };
            double depth=switch (g) {
                case 4 -> drift-3;
                case 5 -> angle+6;
                case 6 -> drift+4;
                case 7 -> drift-3;
                case 8 -> drift;
                default -> drift+2;
            };
            double carry=start*brace.travel(free);
            double counter=g<7 ? 1:-1;
            step.rotateX(Math.toRadians(root*depth+carry*(3.3-5.4*free)))
                    .rotateZ(Math.toRadians(root*side+counter*carry*(2.6-4.1*free)));
        }
        accumulate(p,points);
    }

    private static void accumulate(ArmPath p,Vector3d[] points) {
        for (int i=p.root()+1;i<points.length;i++) points[i].add(points[i-1]);
    }
}
