package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Vector3d;

/** Reserve crossing space in the authored chart, before player-task overrides. */
final class ArmLanes {
    private static final double INVERSE_ROOT_FIVE=1/Math.sqrt(5);

    private ArmLanes() {}

    static void guide(ArmPath path,Vector3d[] points) {
        switch (path.group()) {
            // Steer only the excursion towards a neighbour. 6 passes below and behind
            // the west arm, so 5 leaves it room. 8 and 9 pass either side of the east arm.
            case 5 -> curve(path,points,0,0,1,.46,.88,-106,92,true);
            case 6 -> curve(path,points,0,.28,.96,.40,.90,-222,89,true);
            case 8 -> curve(path,points,-.80,0,.60,.38,.91,-692,105,true);
            case 9 -> curve(path,points,0,2*INVERSE_ROOT_FIVE,INVERSE_ROOT_FIVE,.25,.69,-531,100,true);
            // The four inward strokes cross in XY. Leave room in Z for the scales,
            // with a softer restoring slope than the one-sided limits outside.
            case 16 -> curve(path,points,0,0,1,.20,.78,148,19,false);
            case 17 -> curve(path,points,0,0,1,.26,.78,58,14,false);
            case 18 -> curve(path,points,0,0,1,.22,.73,-22,14,false);
            case 19 -> curve(path,points,0,0,1,.20,.70,-104,11,false);
            case 20 -> rise(path,points);
            default -> {}
        }
    }

    // Lean the rising arch behind 19, then in from the back wall. Rotate the free
    // tangents together so that the original curl and impact recoil can travel up it.
    private static void rise(ArmPath p,Vector3d[] points) {
        for (int i=p.last();i>p.root();i--) {
            double mid=(p.s(i)+p.s(i-1))*.5;
            double t=ArmPath.smooth((mid-.068)/.122);
            points[i].sub(points[i-1]).rotateX(-.30*t).rotateZ(.220*t);
        }
        for (int i=p.root()+1;i<points.length;i++) points[i].add(points[i-1]);
    }

    private static double shift(double distance,double width,boolean oneSide) {
        if (oneSide) {
            double u=distance+width;
            return u<=0 ? 0 : width*Math.tanh(u/width)-u;
        }
        return width*Math.tanh(.37*distance/width)-distance;
    }

    // 'begin' and 'full' are arclength fractions. The normal is unit length, distances
    // are in model blocks. Apply the difference of the smooth offsets to the tangent,
    // leaving the dock untouched. Capping it below one segment keeps the tangent
    // nonzero even when it runs straight into the plane. Preserve the scored stretch.
    private static void curve(ArmPath p,Vector3d[] points,double nx,double ny,double nz,
                              double begin,double full,double lane,double width,boolean upper) {
        var anchor=points[p.root()];
        double x=anchor.x,y=anchor.y,z=anchor.z,prev=0;
        for (int i=p.root()+1;i<points.length;i++) {
            var a=points[i-1];
            var b=points[i];
            double dx=b.x-x,dy=b.y-y,dz=b.z-z;
            double w=ArmPath.smooth((p.s(i)-begin)/(full-begin));
            double offset=w*shift(b.x*nx+b.y*ny+b.z*nz-lane,width,upper);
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
