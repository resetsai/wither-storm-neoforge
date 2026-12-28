package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * One continuous piecewise-affine volume. Each integer cross section is planar, so all of its
 * vertices can be shared implicitly as center + up*y + side*z. No block type enters this map.
 */
final class Lattice {
    private static final double EPS = 1e-8;
    private static final double MIN_SQUARED = .8 * .8, MAX_SQUARED = 1.2 * 1.2;
    private final int first;
    private final Vec3[] center, up, side;
    private final double y0, z0;
    private boolean safe = true;
    private double minDet = Double.POSITIVE_INFINITY;

    static Lattice workshop(PoseSample pose) {
        return new Lattice(pose, 12, .5, 3, Workshop.MIN, Workshop.MAX);
    }

    static Lattice accept(Lattice previous, Lattice proposed) {
        if (proposed.safe) return proposed;
        if (previous != null && previous.safe) return previous;
        throw new IllegalStateException("缺少安全的初始姿势");
    }

    Lattice(PoseSample pose, int length, double y0, double z0, BlockPos low, BlockPos high) {
        this.y0 = y0;
        this.z0 = z0;
        first = low.getX() - 1;
        int n = high.getX() - first + 3; // one column of padding for model overhang
        center = new Vec3[n];
        up = new Vec3[n];
        side = new Vec3[n];
        Vec3[] steps = new Vec3[n-1];
        Quaterniond previous = null;
        for (int i = 0; i < n; i++) {
            double u = (i + first) * 2.0 / length;
            Quaterniond q = u < 1 ? new Quaterniond(pose.base()).slerp(pose.middle(), u)
                    : new Quaterniond(pose.middle()).slerp(pose.end(), u-1);
            up[i] = axis(q, 0, 1, 0);
            side[i] = axis(q, 0, 0, 1);
            if (previous != null) {
                // Integrate the rotating tangent over one interval, including its axial component.
                var arc = new Quaterniond(previous).conjugate().mul(q).normalize();
                if (arc.w < 0) arc.mul(-1);
                double half = Math.acos(Math.clamp(arc.w, -1.0, 1.0));
                double sinc = half < 1e-7 ? 1 : Math.sin(half)/half;
                Vec3 velocity = axis(new Quaterniond(previous).slerp(q, .5), 1, 0, 0);
                if (sinc < 1) {
                    var normal = axis(previous, arc.x, arc.y, arc.z).normalize();
                    velocity = velocity.scale(sinc).add(normal.scale(velocity.dot(normal) * (1-sinc)));
                }
                steps[i-1] = velocity.scale(pose.stretch());
            }
            previous = q;
        }
        center[-first] = pose.start();
        for (int i = -first; i < n-1; i++) center[i+1] = center[i].add(steps[i]);
        for (int i = -first; i > 0; i--) center[i-1] = center[i].subtract(steps[i-1]);
        checkVolume(low, high, pose.base());
    }

    private static Vec3 axis(Quaterniondc q, double x, double y, double z) {
        Vector3d v = q.transform(new Vector3d(x,y,z));
        return new Vec3(v.x,v.y,v.z);
    }

    boolean safe() { return safe; }
    double minDet() { return minDet; }

    /** Test every distinct Jacobian of the six tetrahedra, including those in empty cells. */
    private void checkVolume(BlockPos low, BlockPos high, Quaterniondc reference) {
        var ex = axis(reference, 1, 0, 0);
        var ey = axis(reference, 0, 1, 0);
        var ez = axis(reference, 0, 0, 1);
        for (int i = low.getX()-first; i <= high.getX()-first; i++) {
            var du = up[i+1].subtract(up[i]);
            var dv = side[i+1].subtract(side[i]);
            var dc = center[i+1].subtract(center[i]);
            // If y precedes x in the permutation, dF/dy uses the left plane and dF/dx crosses at y+1.
            for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
                Vec3 dy = up[i+1-a], dz = side[i+1-b];
                var cross = dy.cross(dz);
                double yz = dy.dot(dz);
                for (int y = low.getY(); y <= high.getY(); y++) {
                    var row = dc.add(du.scale(y+a-y0));
                    for (int z = low.getZ(); z <= high.getZ(); z++) {
                        var dx = row.add(dv.scale(z+b-z0));
                        double det = dx.dot(cross);
                        minDet = Math.min(minDet, det);
                        double xx = dx.lengthSqr(), xy = dx.dot(dy), xz = dx.dot(dz);
                        // Sylvester's criterion on J^T J - m^2 I and M^2 I - J^T J.
                        // Strict bounds leave a margin at the exact limit.
                        safe &= det > 0
                                && positive(xx-MIN_SQUARED, 1-MIN_SQUARED, 1-MIN_SQUARED, xy, xz, yz)
                                && positive(MAX_SQUARED-xx, MAX_SQUARED-1, MAX_SQUARED-1, -xy,-xz,-yz)
                                // Strong monotonicity in a common frame implies injectivity on a convex box.
                                && positive(ex.dot(dx), ey.dot(dy), ez.dot(dz), (ex.dot(dy)+ey.dot(dx))*.5,
                                        (ex.dot(dz)+ez.dot(dx))*.5, (ey.dot(dz)+ez.dot(dy))*.5);
                    }
                }
            }
        }
    }

    private static boolean positive(double x, double y, double z, double xy, double xz, double yz) {
        return x > 0 && x*y > xy*xy && x*y*z + 2*xy*xz*yz - x*yz*yz - y*xz*xz - z*xy*xy > 1e-12;
    }

    Vec3 project(Vec3 p) { return project(p.x,p.y,p.z); }

    /**
     * Freudenthal interpolation along the ordered path 000 -> ... -> 111. The order of y and z
     * relative to each other is immaterial on a planar cross section. The two min terms select
     * the lengths assigned to its right edge. Exact integers evaluate only the shared vertex.
     */
    Vec3 project(double x, double y, double z) {
        int ix = Mth.floor(x), iy = Mth.floor(y), iz = Mth.floor(z), i = ix-first;
        double f = x-ix;
        if (f == 0) return vertex(i,y,z);
        var c = center[i].lerp(center[i+1],f);
        double uy = (iy-y0)*f + Math.min(f, y-iy);
        double vz = (iz-z0)*f + Math.min(f, z-iz);
        return c.add(up[i].scale(y-y0-uy)).add(up[i+1].scale(uy))
                .add(side[i].scale(z-z0-vz)).add(side[i+1].scale(vz));
    }

    private Vec3 vertex(int i, double y, double z) {
        return center[i].add(up[i].scale(y-y0)).add(side[i].scale(z-z0));
    }

    /** Exact inverse in a broad-phase candidate. Shared faces agree by construction. */
    Vec3 inverseInCell(Vec3 point, BlockPos pos) {
        int i = pos.getX()-first;
        var origin = vertex(i,pos.getY(),pos.getZ());
        var delta = point.subtract(origin);
        for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
            Vec3 dy = up[i+1-a], dz = side[i+1-b];
            Vec3 dx = vertex(i+1, pos.getY()+a, pos.getZ()+b).subtract(vertex(i,pos.getY()+a,pos.getZ()+b));
            Vec3 normal = dy.cross(dz);
            double det = dx.dot(normal);
            if (det <= EPS) continue;
            double x = delta.dot(normal)/det;
            double y = delta.dot(dz.cross(dx))/det;
            double z = delta.dot(dx.cross(dy))/det;
            if (x < -EPS || x > 1+EPS || y < -EPS || y > 1+EPS || z < -EPS || z > 1+EPS
                    || (a == 0 ? y-x : x-y) > EPS || (b == 0 ? z-x : x-z) > EPS) continue;
            return Vec3.atLowerCornerOf(pos).add(x,y,z);
        }
        return null;
    }
}
