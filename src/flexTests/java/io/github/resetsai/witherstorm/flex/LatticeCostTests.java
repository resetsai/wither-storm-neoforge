package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.Random;
import java.util.function.DoubleSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Compare the production certificate with the original exhaustive calculation on identical doubles. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LatticeCostTests {
    private static volatile double sink;

    private static PoseSample pose(Vec3 origin, Quaterniond base, Quaterniond half, Quaterniond tip, double scale) {
        return new PoseSample(origin, base, half, tip, scale);
    }

    private static Lattice straight(double angle, double scale) {
        var q = new Quaterniond().rotationY(Math.toRadians(angle));
        return Lattice.workshop(pose(Vec3.ZERO, q, q, q, scale), true);
    }

    private static PoseSample randomPose(Random r, Vec3 origin, double amplitude, double stretch) {
        var base = new Quaterniond().rotationYXZ(r.nextDouble(-.5,.5), r.nextDouble(-.1,.1), r.nextDouble(-.1,.1));
        var half = new Quaterniond(base).rotateXYZ(r.nextGaussian()*.35*amplitude, r.nextGaussian()*amplitude,
                r.nextGaussian()*.35*amplitude);
        var end = new Quaterniond(half).rotateXYZ(r.nextGaussian()*.35*amplitude, r.nextGaussian()*amplitude,
                r.nextGaussian()*.35*amplitude);
        return pose(origin, base, half, end, stretch);
    }

    @GameTest(template = "grid", timeoutTicks = 80)
    public static void verifySectionBounds(GameTestHelper h) {
        var rest = straight(0, 1);
        var turned = straight(80, 1);
        // Rigid endpoints alone do not control the interpolated volume: cos(40 degrees) < .8.
        var mid = rest.between(turned, .5);
        h.assertTrue(rest.safe() && turned.safe() && !rest.safeTo(turned) &&
                mid.project(1,0,0).distanceTo(mid.project(0,0,0)) < .8, "unsafe temporal shortcut");
        for (double s : new double[]{.79999, .80001, 1.19999, 1.20001}) {
            var a = straight(0, s);
            var b = straight(.001, s);
            boolean valid = s > .8 && s < 1.2;
            h.assertTrue(a.safe() == valid && a.safeTo(b) == valid, "strain boundary changed at " + s);
        }

        var random = new Random(0x5E_C710AL);
        int valid = 0, accepted = 0, rejected = 0;
        double maxDetError = 0;
        int n = 240;
        for (int i = 0; i < n; i++) {
            boolean arm = (i & 1) == 1;
            var origin = switch (i % 3) {
                case 0 -> Vec3.ZERO;
                case 1 -> new Vec3(29_998_123, -62, -29_998_123);
                default -> new Vec3(-16_777_201, 188, 16_777_201);
            };
            double stretch = i % 4 == 1 ? random.nextDouble(.72, 1.28) : 1;
            double amplitude = i % 7 == 1 ? 1.25 : arm ? .20 : .06;
            var p = randomPose(random, origin, amplitude, stretch);
            var q = randomPose(random, origin, amplitude, stretch);
            if ((i & 2) != 0) q = p.interpolate(q, .01);
            var a = Lattice.workshop(p, arm);
            var b = Lattice.workshop(q, arm);
            var oldA = new Exhaustive(a, p, arm);
            var oldB = new Exhaustive(b, q, arm);
            h.assertTrue(oldA.safe == a.safe() && oldB.safe == b.safe(), "volume mismatch " + i);
            maxDetError = Math.max(maxDetError, Math.max(Math.abs(oldA.minDet - a.minDet()),
                    Math.abs(oldB.minDet - b.minDet())));
            for (int order = 0; order < 2; order++) {
                boolean actual = order == 0 ? a.safeTo(b) : b.safeTo(a);
                boolean expected = order == 0 ? oldA.safeTo(oldB) : oldB.safeTo(oldA);
                h.assertTrue(actual == expected, "transition mismatch " + i + " order " + order);
                if (a.safe() && b.safe()) {
                    if (actual) accepted++; else rejected++;
                }
            }
            valid += (a.safe() ? 1 : 0) + (b.safe() ? 1 : 0);
        }
        h.assertTrue(valid > 0 && valid < 2*n && accepted > 0 && rejected > 0 && maxDetError < 1e-12,
                "reference lacks coverage or determinant changed");
        LogUtils.getLogger().info("FLEX_SECTION poses={} safe={} transitions={} safePairsAccepted={} "
                + "safePairsRejected={} maxDetError={} rigid80=refused", 2*n, valid, 2*n, accepted, rejected, maxDetError);
        benchmark(h);
        h.succeed();
    }

    // One timing observation covers a batch. Do not make wall-clock time a GameTest assertion.
    private static long median(DoubleSupplier operation) {
        int calls = 16;
        long[] times = new long[9];
        for (int i = -4; i < times.length; i++) {
            double sum = 0;
            long start = System.nanoTime();
            for (int j = 0; j < calls; j++) sum += operation.getAsDouble();
            if (i >= 0) times[i] = (System.nanoTime() - start) / calls;
            sink = sum;
        }
        Arrays.sort(times);
        return times[times.length/2];
    }

    private static void benchmark(GameTestHelper h) {
        var start = new Vec3(18_234_567, 90, -15_432_100);
        var base = new Quaterniond();
        var p = pose(start, base, new Quaterniond().rotationY(.30), new Quaterniond().rotationY(.60), 1);
        var q = pose(start, base, new Quaterniond().rotationY(.302), new Quaterniond().rotationY(.604), 1);
        var a = Lattice.workshop(p, true);
        var b = Lattice.workshop(q, true);
        var oldA = new Exhaustive(a, p, true);
        var oldB = new Exhaustive(b, q, true);
        h.assertTrue(a.safeTo(b) && oldA.safeTo(oldB), "benchmark rejected");
        long oldVolume = median(() -> { oldA.recheck(); return oldA.safe ? oldA.minDet : 0; });
        long build = median(() -> { var map = Lattice.workshop(p, true); return map.safe() ? map.minDet() : 0; });
        long oldTransition = median(() -> oldA.safeTo(oldB) ? 1 : 0);
        long transition = median(() -> a.safeTo(b) ? 1 : 0);
        LogUtils.getLogger().info("FLEX_SECTION_COST arm=true batches=9 calls=16 unit=ns oldVolume={} "
                + "buildIncludingVolume={} oldSafeTo={} safeTo={}", oldVolume, build, oldTransition, transition);
    }

    /** Frozen pre-optimization loops. Borrow only shared section data, never production decisions. */
    private static final class Exhaustive {
        private static final double MIN_SQUARED = .8 * .8, MAX_SQUARED = 1.2 * 1.2;
        private final Vec3[] center, up, side;
        private final BlockPos low = Workshop.MIN, high;
        private final int first = low.getX() - 1;
        private final double y0 = .5, z0 = 3;
        private final Quaterniondc reference;
        private boolean safe;
        private double minDet;

        Exhaustive(Lattice map, PoseSample pose, boolean arm) {
            center = data(map, "center");
            up = data(map, "up");
            side = data(map, "side");
            high = Workshop.max(arm);
            reference = pose.middle();
            recheck();
        }

        private static Vec3[] data(Lattice map, String field) {
            try {
                var f = Lattice.class.getDeclaredField(field);
                f.setAccessible(true);
                return (Vec3[]) f.get(map);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        void recheck() {
            safe = true;
            minDet = Double.POSITIVE_INFINITY;
            checkVolume(low, high, reference);
        }

        boolean safeTo(Exhaustive other) {
            if (!safe || !other.safe || !low.equals(other.low) || !high.equals(other.high)
                    || y0 != other.y0 || z0 != other.z0) return false;
            if (this == other) return true;
            var ex = axis(reference,1,0,0);
            var ey = axis(reference,0,1,0);
            var ez = axis(reference,0,0,1);
            for (int i = low.getX()-first; i <= high.getX()-first; i++) {
                for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
                    var ay = up[i+1-a];
                    var az = side[i+1-b];
                    var by = other.up[i+1-a];
                    var bz = other.side[i+1-b];
                    double yy = ay.dot(by)-MIN_SQUARED, zz = az.dot(bz)-MIN_SQUARED;
                    double yz = .5*(ay.dot(bz)+az.dot(by));
                    for (int y = low.getY(); y <= high.getY(); y++) for (int z = low.getZ(); z <= high.getZ(); z++) {
                        Vec3 ax = vertex(i+1,y+a,z+b).subtract(vertex(i,y+a,z+b));
                        Vec3 bx = other.vertex(i+1,y+a,z+b).subtract(other.vertex(i,y+a,z+b));
                        if (!positive(ax.dot(bx)-MIN_SQUARED,yy,zz,
                                (ax.dot(by)+ay.dot(bx))*.5,(ax.dot(bz)+az.dot(bx))*.5,yz)
                                || !positive(ex.dot(bx),ey.dot(by),ez.dot(bz),(ex.dot(by)+ey.dot(bx))*.5,
                                (ex.dot(bz)+ez.dot(bx))*.5,(ey.dot(bz)+ez.dot(by))*.5)) return false;
                    }
                }
            }
            return true;
        }

        private static Vec3 axis(Quaterniondc q, double x, double y, double z) {
            Vector3d v = q.transform(new Vector3d(x,y,z));
            return new Vec3(v.x,v.y,v.z);
        }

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

        private Vec3 vertex(int i, double y, double z) {
            return center[i].add(up[i].scale(y-y0)).add(side[i].scale(z-z0));
        }

    }
}
