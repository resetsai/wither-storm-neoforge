package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Free-space carriage of the authored curves. Active between commands, including true idle. */
final class ArmRoam {
    private static final double TAU=2*Math.PI;
    private ArmRoam() {}

    static void guide(ArmPath path,Vector3d[] points,StormScore.Pose pose) {
        if (path.group()<4) giant(path,points,pose.clock());
        else if (path.group()<10) whip(path,points,pose.clock());
    }

    private static double wave(double time,double period,double phase) {
        return Math.sin(time*TAU/period+phase);
    }

    // Swing the proximal cross-sections first. Integrate the delayed direction field out
    // from the real socket instead of rolling the permanently upturned rest hook over.
    private static void giant(ArmPath p,Vector3d[] points,double clock) {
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
    private static void whip(ArmPath p,Vector3d[] points,double clock) {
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
            double open=ArmPath.smooth((folded?.56:.5)+.485*Math.cos(phase));
            double arc=wave(t,period*.85,g*1.6);
            double contact=ArmPath.smooth((s-p.s(p.root())-.045)/.32);
            double fan=wave(t,period*.92,g*.8);
            double flick=wave(t,162,g*1.49);
            var step=points[i].sub(points[i-1]);
            double length=step.length();
            if (folded) {
                // Both returns can point opposite the search direction. A signed
                // rotation keeps the wrist on the outboard arc through that reversal.
                boolean west=g==6;
                double sign=west ? -1:1;
                double turn=ArmPath.smooth((s-(west?.365:.29))/(west?.56:.66));
                double neutral=.67*open*contact;
                step.mul(1-neutral).fma(neutral,p.point(i)).fma(-neutral,p.point(i-1)).normalize(length);
                double curl=turn*open*((west?150:192)+13*arc+8*flick);
                double back=contact*open*((west?12:37)+11*fan+5*lead*flick);
                step.rotateZ(Math.toRadians(-sign*curl)).rotateY(Math.toRadians(sign*back));
            } else {
                double w=.83*open*contact;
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
            double root=start*(1-ArmPath.smooth((free-.22)/.43));
            double sway=Math.cos(phase+.09);
            double angle=15*sway+3*fan;
            double drift=6*Math.sin(phase)+2*flick;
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
            step.rotateX(Math.toRadians(root*depth)).rotateZ(Math.toRadians(root*side));
        }
        accumulate(p,points);
    }

    private static void accumulate(ArmPath p,Vector3d[] points) {
        for (int i=p.root()+1;i<points.length;i++) points[i].add(points[i-1]);
    }
}
