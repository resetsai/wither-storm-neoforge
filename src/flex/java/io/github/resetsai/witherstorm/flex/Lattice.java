package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * The base span of one piecewise-affine volume. Each integer cross section here is planar. Its
 * vertices can be shared implicitly as center + up*y + side*z. No block type enters this map.
 */
sealed class Lattice permits BodyLattice {
    private static final double EPS = 1e-8;
    private static final double MIN_SQUARED = .8 * .8, MAX_SQUARED = 1.2 * 1.2;
    // Applied only to the sufficient corner certificate. Marginal cases use the original full scan.
    private static final double GUARD = .001;
    private final int first;
    private final Vec3[] center, up, side;
    private final BlockPos low, high;
    private final Quaterniondc reference;
    private final double y0, z0;
    private final boolean bounded;
    private boolean safe = true;
    private double minDet = Double.POSITIVE_INFINITY;

    static Lattice workshop(PoseSample pose) {
        return workshop(pose,false);
    }

    static Lattice workshop(PoseSample pose,boolean arm) {
        return new Lattice(pose, arm ? 44 : 12, .5, 3, Workshop.MIN, Workshop.max(arm));
    }

    static Lattice accept(Lattice previous, Lattice proposed) {
        if (proposed.safe()) return proposed;
        if (previous != null && previous.safe()) return previous;
        throw new IllegalStateException("缺少安全的初始姿势");
    }

    Lattice(PoseSample pose, int length, double y0, double z0, BlockPos low, BlockPos high) {
        this(pose,length,y0,z0,low,high,0,0,pose.stretch());
    }

    /** Parameter zero and the fixed cross-section can be different integer X planes. */
    Lattice(PoseSample pose, int length, double y0, double z0, BlockPos low, BlockPos high,
            int zeroX, int anchorX, double leftScale) {
        this.low = low.immutable();
        this.high = high.immutable();
        reference = pose.middle();
        this.y0 = y0;
        this.z0 = z0;
        first = low.getX() - 1;
        int n = high.getX() - first + 3; // one column of padding for model overhang
        int anchor = anchorX-first;
        if (length <= 0 || anchor < 0 || anchor >= n || !Double.isFinite(leftScale) || leftScale <= 0)
            throw new IllegalArgumentException("Invalid lattice axis");
        center = new Vec3[n];
        up = new Vec3[n];
        side = new Vec3[n];
        Vec3[] steps = new Vec3[n-1];
        Quaterniond previous = null;
        for (int i = 0; i < n; i++) {
            Quaterniond q = pose.sample((i+first-zeroX)/(double)length);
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
                steps[i-1] = velocity.scale(i <= anchor ? leftScale : pose.stretch());
            }
            previous = q;
        }
        center[anchor] = pose.start();
        for (int i = anchor; i < n-1; i++) center[i+1] = center[i].add(steps[i]);
        for (int i = anchor; i > 0; i--) center[i-1] = center[i].subtract(steps[i-1]);
        bounded = boundedCoordinates();
        if (!bounded || !checkVolume(true)) {
            minDet = Double.POSITIVE_INFINITY;
            safe = checkVolume(false);
        }
    }

    /** Interpolate the actual shared vertices. This is the path checked by safeTo and SweepGuard. */
    Lattice(Lattice a, Lattice b, double t) {
        first = a.first;
        low = a.low;
        high = a.high;
        reference = a.reference;
        y0 = a.y0;
        z0 = a.z0;
        bounded = false; // Interpolated maps are used for collision, not as certified endpoints.
        center = new Vec3[a.center.length];
        up = new Vec3[a.up.length];
        side = new Vec3[a.side.length];
        for (int i = 0; i < center.length; i++) {
            center[i] = a.center[i].lerp(b.center[i],t);
            up[i] = a.up[i].lerp(b.up[i],t);
            side[i] = a.side[i].lerp(b.side[i],t);
        }
    }

    Lattice between(Lattice other, double t) {
        if (getClass() != other.getClass()) throw new IllegalArgumentException("Incompatible lattice charts");
        if (t <= 0) return this;
        if (t >= 1 || this == other) return other;
        return new Lattice(this,other,t);
    }

    boolean withinStep(Lattice other, double limit) {
        if (getClass() != other.getClass()) return false;
        // On each integer X plane displacement is affine. The norm is largest at a corner.
        for (int i = low.getX()-first; i <= high.getX()+1-first; i++) {
            for (int y : new int[]{low.getY(),high.getY()+1}) for (int z : new int[]{low.getZ(),high.getZ()+1}) {
                if (vertex(i,y,z).distanceToSqr(other.vertex(i,y,z)) > limit*limit) return false;
            }
        }
        return true;
    }

    /** For J(t)=(1-t)A+tB, the three Bernstein coefficients of J^T J must all exceed .8^2 I.
     * The endpoint coefficients and upper norm bound were already tested. Certify the mixed one.
     * Positive symmetric parts in one common frame also remain positive by convexity. */
    boolean safeTo(Lattice other) {
        if (getClass() != other.getClass() || !safe || !other.safe || !low.equals(other.low) || !high.equals(other.high)
                || y0 != other.y0 || z0 != other.z0) return false;
        if (this == other) return true;
        return (bounded && other.bounded && transition(other,true)) || transition(other,false);
    }

    private boolean transition(Lattice other, boolean corners) {
        int sy = corners ? Math.max(1,high.getY()-low.getY()) : 1;
        int sz = corners ? Math.max(1,high.getZ()-low.getZ()) : 1;
        double guard = corners ? GUARD : 0;
        var ex = axis(reference,1,0,0);
        var ey = axis(reference,0,1,0);
        var ez = axis(reference,0,0,1);
        for (int i = low.getX()-first; i <= high.getX()-first; i++) {
            // Mixed Gram xx loses at most (Var(ax)+Var(bx))/2 by Cauchy-Schwarz.
            double loss = corners ? .5*(variance(i)+other.variance(i)) : 0;
            for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
                var ay = up[i+1-a];
                var az = side[i+1-b];
                var by = other.up[i+1-a];
                var bz = other.side[i+1-b];
                double yy = ay.dot(by)-MIN_SQUARED, zz = az.dot(bz)-MIN_SQUARED;
                double yz = .5*(ay.dot(bz)+az.dot(by));
                for (int y = low.getY(); y <= high.getY(); y += sy) for (int z = low.getZ(); z <= high.getZ(); z += sz) {
                    Vec3 ax = vertex(i+1,y+a,z+b).subtract(vertex(i,y+a,z+b));
                    Vec3 bx = other.vertex(i+1,y+a,z+b).subtract(other.vertex(i,y+a,z+b));
                    if (!positive(ax.dot(bx)-MIN_SQUARED-loss,yy,zz,
                            (ax.dot(by)+ay.dot(bx))*.5,(ax.dot(bz)+az.dot(bx))*.5,yz,guard)
                            || !positive(ex.dot(bx),ey.dot(by),ez.dot(bz),(ex.dot(by)+ey.dot(bx))*.5,
                            (ex.dot(bz)+ez.dot(bx))*.5,(ey.dot(bz)+ez.dot(by))*.5,guard)) return false;
                }
            }
        }
        return true;
    }

    static Vec3 axis(Quaterniondc q, double x, double y, double z) {
        Vector3d v = q.transform(new Vector3d(x,y,z));
        return new Vec3(v.x,v.y,v.z);
    }

    boolean safe() { return safe; }
    double minDet() { return minDet; }

    private boolean boundedCoordinates() {
        if (!(Math.abs(y0) <= 128 && Math.abs(z0) <= 128 && low.getY() >= -128 && low.getZ() >= -128
                && high.getY() <= 128 && high.getZ() <= 128)) return false;
        for (int i = 0; i < center.length; i++) {
            if (!(center[i].lengthSqr() <= 1e16 && up[i].lengthSqr() <= 4 && side[i].lengthSqr() <= 4))
                return false;
        }
        return true;
    }

    /**
     * For fixed X and permutation, only dx varies: dc + (y+a-y0)du + (z+b-z0)dv.
     * Use independent endpoint weights with means y and z. Averaging the four corner
     * Gram matrices adds Var(dx) only to xx. Bound each scalar variance by range²/4.
     * See docs/flex-lattice-cost.md for the mixed term, roundoff and fallback.
     */
    private double variance(int i) {
        double y = high.getY()-low.getY(), z = high.getZ()-low.getZ();
        return .25*(y*y*up[i+1].distanceToSqr(up[i]) + z*z*side[i+1].distanceToSqr(side[i]));
    }

    /** Certify every tetrahedron including empty cells. Determinant and common frame are affine. */
    private boolean checkVolume(boolean corners) {
        int sy = corners ? Math.max(1,high.getY()-low.getY()) : 1;
        int sz = corners ? Math.max(1,high.getZ()-low.getZ()) : 1;
        double guard = corners ? GUARD : 0;
        boolean valid = true;
        var ex = axis(reference, 1, 0, 0);
        var ey = axis(reference, 0, 1, 0);
        var ez = axis(reference, 0, 0, 1);
        for (int i = low.getX()-first; i <= high.getX()-first; i++) {
            var du = up[i+1].subtract(up[i]);
            var dv = side[i+1].subtract(side[i]);
            var dc = center[i+1].subtract(center[i]);
            double loss = corners ? variance(i) : 0;
            // If y precedes x in the permutation, dF/dy uses the left plane and dF/dx crosses at y+1.
            for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
                Vec3 dy = up[i+1-a], dz = side[i+1-b];
                var cross = dy.cross(dz);
                double yz = dy.dot(dz);
                for (int y = low.getY(); y <= high.getY(); y += sy) {
                    var row = dc.add(du.scale(y+a-y0));
                    for (int z = low.getZ(); z <= high.getZ(); z += sz) {
                        var dx = row.add(dv.scale(z+b-z0));
                        double det = dx.dot(cross);
                        minDet = Math.min(minDet, det);
                        double xx = dx.lengthSqr(), xy = dx.dot(dy), xz = dx.dot(dz);
                        // Sylvester's criterion on J^T J - m^2 I and M^2 I - J^T J.
                        // Strict bounds leave a margin at the exact limit.
                        valid &= det > guard
                                && positive(xx-MIN_SQUARED-loss, 1-MIN_SQUARED, 1-MIN_SQUARED, xy, xz, yz,guard)
                                && positive(MAX_SQUARED-xx, MAX_SQUARED-1, MAX_SQUARED-1, -xy,-xz,-yz,guard)
                                // Strong monotonicity in a common frame implies injectivity on a convex box.
                                && positive(ex.dot(dx), ey.dot(dy), ez.dot(dz), (ex.dot(dy)+ey.dot(dx))*.5,
                                        (ex.dot(dz)+ez.dot(dx))*.5, (ey.dot(dz)+ez.dot(dy))*.5,guard);
                        if (corners && !valid) return false;
                    }
                }
            }
        }
        return valid;
    }

    static boolean positive(double x, double y, double z, double xy, double xz, double yz, double guard) {
        x -= guard;
        y -= guard;
        z -= guard;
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
