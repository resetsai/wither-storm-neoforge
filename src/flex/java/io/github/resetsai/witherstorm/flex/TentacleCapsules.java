package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.ArmPath;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * Headless, zero-allocation SoA capsule snapshot of the 13 storm tentacles in Overworld coordinates.
 * Broad-phase culls arms whose outer reach stays inside {@link #MIN_RADIUS_RATIO} of the ring shell.
 */
final class TentacleCapsules {
    static final int MAX_ARMS = 13;
    static final int MAX_SEGMENTS_PER_ARM = 8;
    static final int MAX_CAPSULES = MAX_ARMS * MAX_SEGMENTS_PER_ARM;
    static final double MIN_RADIUS_RATIO = 0.90;
    static final double CORNER_PROXY = 1.58;
    static final double SMALL_ARM_PROXY = 2.0;

    final int[] group = new int[MAX_CAPSULES];
    final double[] ax = new double[MAX_CAPSULES], ay = new double[MAX_CAPSULES], az = new double[MAX_CAPSULES];
    final double[] bx = new double[MAX_CAPSULES], by = new double[MAX_CAPSULES], bz = new double[MAX_CAPSULES];
    final double[] radius = new double[MAX_CAPSULES];
    final double[] loX = new double[MAX_CAPSULES], loY = new double[MAX_CAPSULES], loZ = new double[MAX_CAPSULES];
    final double[] hiX = new double[MAX_CAPSULES], hiY = new double[MAX_CAPSULES], hiZ = new double[MAX_CAPSULES];

    private final Vector3d scratchA = new Vector3d();
    private final Vector3d scratchB = new Vector3d();

    private double boundLoX, boundLoY, boundLoZ;
    private double boundHiX, boundHiY, boundHiZ;
    private int count;
    private int armsIntersecting;
    private int armMask;
    private long sampleTick = Long.MIN_VALUE;

    void clear() {
        count = 0;
        armsIntersecting = 0;
        armMask = 0;
        sampleTick = Long.MIN_VALUE;
        boundLoX = boundLoY = boundLoZ = Double.POSITIVE_INFINITY;
        boundHiX = boundHiY = boundHiZ = Double.NEGATIVE_INFINITY;
    }

    int count() { return count; }
    int armsIntersecting() { return armsIntersecting; }
    int armMask() { return armMask; }
    long sampleTick() { return sampleTick; }

    void copyTo(TentacleCapsules dst) {
        if (dst == null || dst == this) return;
        int n = this.count;
        dst.count = n;
        dst.armsIntersecting = this.armsIntersecting;
        dst.armMask = this.armMask;
        dst.sampleTick = this.sampleTick;
        dst.boundLoX = this.boundLoX; dst.boundLoY = this.boundLoY; dst.boundLoZ = this.boundLoZ;
        dst.boundHiX = this.boundHiX; dst.boundHiY = this.boundHiY; dst.boundHiZ = this.boundHiZ;
        if (n > 0) {
            System.arraycopy(group, 0, dst.group, 0, n);
            System.arraycopy(ax, 0, dst.ax, 0, n);
            System.arraycopy(ay, 0, dst.ay, 0, n);
            System.arraycopy(az, 0, dst.az, 0, n);
            System.arraycopy(bx, 0, dst.bx, 0, n);
            System.arraycopy(by, 0, dst.by, 0, n);
            System.arraycopy(bz, 0, dst.bz, 0, n);
            System.arraycopy(radius, 0, dst.radius, 0, n);
            System.arraycopy(loX, 0, dst.loX, 0, n);
            System.arraycopy(loY, 0, dst.loY, 0, n);
            System.arraycopy(loZ, 0, dst.loZ, 0, n);
            System.arraycopy(hiX, 0, dst.hiX, 0, n);
            System.arraycopy(hiY, 0, dst.hiY, 0, n);
            System.arraycopy(hiZ, 0, dst.hiZ, 0, n);
        }
    }

    boolean outsideBounds(double px, double py, double pz, double pad) {
        return count == 0
                || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz) || !Double.isFinite(pad)
                || px < boundLoX - pad || px > boundHiX + pad
                || py < boundLoY - pad || py > boundHiY + pad
                || pz < boundLoZ - pad || pz > boundHiZ + pad;
    }

    /** Samples all 13 tentacles from an accepted {@link StormFrame} into this reusable buffer. Never throws. */
    int sample(StormFrame frame, BlockPos origin, int divisor, Vec3 ringCenter, double ringRadius, long tick) {
        return sample(frame, origin, divisor, ringCenter, ringRadius, tick, 0);
    }

    int sample(StormFrame frame, BlockPos origin, int divisor, Vec3 ringCenter, double ringRadius, long tick,
               int controlledMask) {
        if (origin == null || ringCenter == null) {
            clear();
            this.sampleTick = tick;
            return 0;
        }
        return sample(frame, origin.getX(), origin.getY(), origin.getZ(), divisor,
                ringCenter.x, ringCenter.y, ringCenter.z, ringRadius, tick, controlledMask);
    }

    int sample(StormFrame frame, double ox, double oy, double oz, double divisor,
               double cx, double cy, double cz, double ringRadius, long tick) {
        return sample(frame, ox, oy, oz, divisor, cx, cy, cz, ringRadius, tick, 0);
    }

    int sample(StormFrame frame, double ox, double oy, double oz, double divisor,
               double cx, double cy, double cz, double ringRadius, long tick, int controlledMask) {
        clear();
        this.sampleTick = tick;
        if (frame == null || !(divisor > 0.0) || !Double.isFinite(divisor)
                || !(ringRadius > 0.0) || !Double.isFinite(ringRadius)
                || !Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)
                || !Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)) {
            return 0;
        }
        var rig = frame.rig();
        if (rig == null) return 0;
        double invDiv = 1.0 / divisor;
        double minReach = MIN_RADIUS_RATIO * ringRadius;
        double minReachSq = minReach * minReach;

        for (ArmPath arm : rig.arms()) {
            int g = arm.group();
            if (!TendrilCut.group(g)) continue;
            int root = arm.root();
            int last = arm.last();
            int span = last - root;
            if (span <= 0) continue;
            double proxy = (g < 16 ? CORNER_PROXY : SMALL_ARM_PROXY) * invDiv;
            boolean quantize = (controlledMask & (1 << g)) != 0;

            // Broad-phase arm cull: skip arms that stay well inside the ring shell.
            boolean reachesRing = false;
            for (int i = root; i <= last; i++) {
                var st = frame.station(g, i);
                double sx = st.x(), sy = st.y(), sz = st.z();
                if (quantize && i > root) { sx = (float) sx; sy = (float) sy; sz = (float) sz; }
                frame.transform(scratchA.set(sx, sy, sz));
                double wx = ox + scratchA.x * invDiv;
                double wz = oz + scratchA.z * invDiv;
                double dx = wx - cx;
                double dz = wz - cz;
                double rWorld = arm.radius(i) * proxy;
                double reach = Math.sqrt(dx * dx + dz * dz) + rWorld;
                if (reach * reach >= minReachSq) {
                    reachesRing = true;
                    break;
                }
            }
            if (!reachesRing) continue;

            int segments = Math.min(MAX_SEGMENTS_PER_ARM, span);
            boolean addedAny = false;
            for (int k = 0; k < segments && count < MAX_CAPSULES; k++) {
                int s0 = root + (k * span) / segments;
                int s1 = root + ((k + 1) * span) / segments;
                if (s1 <= s0) continue;
                var st0 = frame.station(g, s0);
                var st1 = frame.station(g, s1);
                double s0x = st0.x(), s0y = st0.y(), s0z = st0.z();
                double s1x = st1.x(), s1y = st1.y(), s1z = st1.z();
                if (quantize && s0 > root) { s0x = (float) s0x; s0y = (float) s0y; s0z = (float) s0z; }
                if (quantize && s1 > root) { s1x = (float) s1x; s1y = (float) s1y; s1z = (float) s1z; }
                frame.transform(scratchA.set(s0x, s0y, s0z));
                frame.transform(scratchB.set(s1x, s1y, s1z));
                double x0 = ox + scratchA.x * invDiv;
                double y0 = oy + scratchA.y * invDiv;
                double z0 = oz + scratchA.z * invDiv;
                double x1 = ox + scratchB.x * invDiv;
                double y1 = oy + scratchB.y * invDiv;
                double z1 = oz + scratchB.z * invDiv;
                double maxR = 0.0;
                for (int j = s0; j <= s1; j++) {
                    double rj = arm.radius(j);
                    if (rj > maxR) maxR = rj;
                }
                double rWorld = maxR * proxy;
                if (emit(g, x0, y0, z0, x1, y1, z1, rWorld)) addedAny = true;
            }
            if (addedAny) {
                armsIntersecting++;
                armMask |= (1 << g);
            }
        }
        return count;
    }

    /** Appends a single synthetic capsule for deterministic headless testing. */
    boolean addSynthetic(int groupId, double x0, double y0, double z0,
                         double x1, double y1, double z1, double rWorld, long tick) {
        if (count == 0) this.sampleTick = tick;
        if (!emit(groupId, x0, y0, z0, x1, y1, z1, rWorld)) return false;
        if ((armMask & (1 << groupId)) == 0) {
            armMask |= (1 << groupId);
            armsIntersecting++;
        }
        return true;
    }

    private boolean emit(int g, double x0, double y0, double z0,
                         double x1, double y1, double z1, double rWorld) {
        if (count >= MAX_CAPSULES || !(rWorld > 0.0) || !Double.isFinite(rWorld)
                || !Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0)
                || !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            return false;
        }
        int idx = count++;
        group[idx] = g;
        ax[idx] = x0; ay[idx] = y0; az[idx] = z0;
        bx[idx] = x1; by[idx] = y1; bz[idx] = z1;
        radius[idx] = rWorld;
        double lx = Math.min(x0, x1) - rWorld, hx = Math.max(x0, x1) + rWorld;
        double ly = Math.min(y0, y1) - rWorld, hy = Math.max(y0, y1) + rWorld;
        double lz = Math.min(z0, z1) - rWorld, hz = Math.max(z0, z1) + rWorld;
        loX[idx] = lx; loY[idx] = ly; loZ[idx] = lz;
        hiX[idx] = hx; hiY[idx] = hy; hiZ[idx] = hz;
        if (lx < boundLoX) boundLoX = lx;
        if (ly < boundLoY) boundLoY = ly;
        if (lz < boundLoZ) boundLoZ = lz;
        if (hx > boundHiX) boundHiX = hx;
        if (hy > boundHiY) boundHiY = hy;
        if (hz > boundHiZ) boundHiZ = hz;
        return true;
    }

    /** Minimum signed distance from {@code (px, py, pz)} to any capsule surface ({@code < 0} means inside). */
    double minSurfaceGap(double px, double py, double pz) {
        if (count == 0 || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)) {
            return Double.POSITIVE_INFINITY;
        }
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double x0 = ax[i], y0 = ay[i], z0 = az[i];
            double vx = bx[i] - x0, vy = by[i] - y0, vz = bz[i] - z0;
            double lenSq = vx * vx + vy * vy + vz * vz;
            double t = lenSq > 1e-12
                    ? Math.clamp(((px - x0) * vx + (py - y0) * vy + (pz - z0) * vz) / lenSq, 0.0, 1.0)
                    : 0.0;
            double dx = px - (x0 + vx * t);
            double dy = py - (y0 + vy * t);
            double dz = pz - (z0 + vz * t);
            double gap = Math.sqrt(dx * dx + dy * dy + dz * dz) - radius[i];
            if (gap < best) best = gap;
        }
        return best;
    }

    boolean intersectsAny(double px, double py, double pz, double pad) {
        if (outsideBounds(px, py, pz, pad)) return false;
        return minSurfaceGap(px, py, pz) <= pad;
    }
}
