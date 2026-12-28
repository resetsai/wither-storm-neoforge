package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Vector3d;

/** Reserve crossing space in the authored chart, before player-task overrides. */
final class ArmLanes {
    private ArmLanes() {}

    static void guide(ArmPath path,Vector3d[] points) {
        switch (path.group()) {
            // Steer only the excursion towards a neighbour. 6 passes below and behind
            // the west arm, so 5 leaves it room. 8 and 9 pass either side of the east arm.
            case 4 -> {
                curve(path,points,0,0,-1,.29,.72,-294,90);
                // Keep the outer half below the giant's descending sweep.
                double diagonal=Math.sqrt(.5);
                curve(path,points,-diagonal,diagonal,0,.24,.71,-204,135);
            }
            case 5 -> curve(path,points,0,0,1,.395,.805,-257,113);
            case 6 -> {
                curve(path,points,0,.36,Math.sqrt(1-.36*.36),.37,.87,-342,125);
                curve(path,points,-.28,.28,Math.sqrt(1-2*.28*.28),.39,.79,30,95);
            }
            case 7 -> {
                // Both banks matter on this central arm. Start turning away earlier
                // on the east side while retaining its socket motion.
                curve(path,points,1,0,0,.185,.60,119,124);
                curve(path,points,-1,0,0,.24,.68,182,140);
            }
            case 8 -> curve(path,points,-.80,0,.60,.38,.91,-692,105);
            case 9 -> {
                curve(path,points,0,.55,Math.sqrt(1-.55*.55),.19,.5,-205,105);
                double normal=1/Math.sqrt(1+.5*.5+.45*.45);
                curve(path,points,.5*normal,normal,.45*normal,.29,.80,-394,137);
            }
            default -> {}
        }
    }


    private static double shift(double distance,double width) {
        double u=distance+width;
        return u<=0 ? 0 : width*Math.tanh(u/width)-u;
    }

    // 'begin' and 'full' are arclength fractions. The normal is unit length, distances
    // are in model blocks. Apply the difference of the smooth offsets to the tangent,
    // leaving the dock untouched. Capping it below one segment keeps the tangent
    // nonzero even when it runs straight into the plane. Preserve the scored stretch.
    private static void curve(ArmPath p,Vector3d[] points,double nx,double ny,double nz,
                              double begin,double full,double lane,double width) {
        var anchor=points[p.root()];
        double x=anchor.x,y=anchor.y,z=anchor.z,prev=0;
        for (int i=p.root()+1;i<points.length;i++) {
            var a=points[i-1];
            var b=points[i];
            double dx=b.x-x,dy=b.y-y,dz=b.z-z;
            double w=ArmPath.smooth((p.s(i)-begin)/(full-begin));
            double offset=w*shift(b.x*nx+b.y*ny+b.z*nz-lane,width);
            boolean unchanged=offset==prev && x==a.x && y==a.y && z==a.z;
            x=b.x; y=b.y; z=b.z;
            if (unchanged) continue;
            double d=Math.sqrt(dx*dx+dy*dy+dz*dz);
            double diff=.67*d*Math.tanh((offset-prev)/(.67*d));
            prev=offset;
            b.set(dx+nx*diff,dy+ny*diff,dz+nz*diff).normalize(d).add(a);
        }
    }
}
