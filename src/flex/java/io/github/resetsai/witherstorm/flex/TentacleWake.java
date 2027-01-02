package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Headless, stateless-per-unit 4-tick tentacle wake repulsion kernel backed by a 16-tick ring buffer.
 * Zero per-unit GC allocation on non-displaced units; never throws on null or non-finite inputs.
 */
final class TentacleWake {
    static final int HISTORY = 16;
    private static final int MASK = HISTORY - 1;
    private static final int MAX_GROUP_ID = 24;
    static final int WAKE_WINDOW = 4;
    static final double WAKE_MARGIN = 2.5;
    static final double PUSH_OUTWARD = 2.5;
    static final double MAX_DISPLACEMENT = 3.0;
    static final double TANGENT_ASSIST = 0.35;

    /** Shared headless pose snapshot passed from StormView to FlowReplica without client-only imports. */
    record Pose(StormFrame frame, BlockPos origin, int divisor) {}

    private final TentacleCapsules[] slots = new TentacleCapsules[HISTORY];
    private final long[] slotTicks = new long[HISTORY];
    private final double[] outScratch = new double[3];
    private final double[] armMinGap = new double[MAX_GROUP_ID];
    private final double[] armHitDx = new double[MAX_GROUP_ID];
    private final double[] armHitDy = new double[MAX_GROUP_ID];
    private final double[] armHitDz = new double[MAX_GROUP_ID];
    private final double[] armHitDist = new double[MAX_GROUP_ID];
    private final int[] armHitIds = new int[MAX_GROUP_ID];
    private long latestTick = Long.MIN_VALUE;

    TentacleWake() {
        for (int i = 0; i < HISTORY; i++) slots[i] = new TentacleCapsules();
        Arrays.fill(slotTicks, Long.MIN_VALUE);
    }

    void reset() {
        for (int i = 0; i < HISTORY; i++) slots[i].clear();
        Arrays.fill(slotTicks, Long.MIN_VALUE);
        latestTick = Long.MIN_VALUE;
    }

    long latestTick() { return latestTick; }

    /** Samples an accepted {@link StormFrame} directly into the ring buffer slot for {@code tick}. */
    int record(long tick, StormFrame frame, BlockPos origin, int divisor, Vec3 center, double ringRadius) {
        if (tick < 0 || (latestTick != Long.MIN_VALUE && tick <= latestTick - HISTORY)) return 0;
        int idx = (int) (tick & MASK);
        int count = slots[idx].sample(frame, origin, divisor, center, ringRadius, tick);
        slotTicks[idx] = tick;
        if (tick > latestTick) latestTick = tick;
        return count;
    }

    /** Copies a pre-built capsule snapshot into the ring buffer slot for {@code tick} (testing/replay). */
    void record(long tick, TentacleCapsules snapshot) {
        if (tick < 0 || (latestTick != Long.MIN_VALUE && tick <= latestTick - HISTORY)) return;
        int idx = (int) (tick & MASK);
        if (snapshot == null) slots[idx].clear();
        else snapshot.copyTo(slots[idx]);
        slotTicks[idx] = tick;
        if (tick > latestTick) latestTick = tick;
    }

    TentacleCapsules snapshotAt(long tick) {
        if (tick < 0) return null;
        int idx = (int) (tick & MASK);
        return slotTicks[idx] == tick ? slots[idx] : null;
    }

    int capsuleCountAt(long tick) {
        var snap = snapshotAt(tick);
        return snap == null ? 0 : snap.count();
    }

    int armMaskAt(long tick) {
        var snap = snapshotAt(tick);
        return snap == null ? 0 : snap.armMask();
    }

    /** Quadratic 4-tick temporal wake decay: 1.0 -> 0.5625 -> 0.25 -> 0.0625 -> 0.0. */
    static double decayWeight(int age) {
        if (age < 0 || age >= WAKE_WINDOW) return 0.0;
        double f = 1.0 - (double) age / WAKE_WINDOW;
        return f * f;
    }

    /** C1 Hermite radial falloff on {@code s in [0, 1]}: 1 at capsule skin, 0 at {@link #WAKE_MARGIN}. */
    static double falloffC1(double s) {
        if (s <= 0.0) return 1.0;
        if (s >= 1.0) return 0.0;
        double u = 1.0 - s;
        return u * u * (1.0 + 2.0 * s);
    }

    /**
     * Evaluates bounded wake displacement into {@code out3[0..2]}.
     * Returns {@code true} iff a non-zero finite displacement was produced. Never throws.
     */
    boolean displace(double px, double py, double pz,
                     double cx, double cy, double cz,
                     long sampleTick, double[] out3) {
        if (out3 == null || out3.length < 3) return false;
        out3[0] = 0.0; out3[1] = 0.0; out3[2] = 0.0;
        if (sampleTick < 0 || latestTick == Long.MIN_VALUE
                || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)
                || !Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)) {
            return false;
        }
        double bestX = 0.0, bestY = 0.0, bestZ = 0.0;
        double bestMagSq = 0.0;
        double rx = px - cx, rz = pz - cz;
        double rLen = Math.hypot(rx, rz);
        double tx = rLen > 1e-6 ? -rz / rLen : 0.0;
        double tz = rLen > 1e-6 ? rx / rLen : 0.0;
        double maxSq = MAX_DISPLACEMENT * MAX_DISPLACEMENT;

        for (int age = 0; age < WAKE_WINDOW; age++) {
            long t = sampleTick - age;
            if (t < 0) break;
            TentacleCapsules snap = snapshotAt(t);
            if (snap == null || snap.count() == 0 || snap.outsideBounds(px, py, pz, WAKE_MARGIN)) continue;
            double weight = decayWeight(age);
            if (weight <= 0.0) continue;

            // Track the closest capsule per distinct arm group to prevent segment-joint double-push
            // while allowing overlapping distinct arms (e.g. G02 + G03) to both contribute.
            int n = snap.count();
            int hitArms = 0;
            int hitMask = 0;
            for (int i = 0; i < n; i++) {
                if (px < snap.loX[i] - WAKE_MARGIN || px > snap.hiX[i] + WAKE_MARGIN
                        || py < snap.loY[i] - WAKE_MARGIN || py > snap.hiY[i] + WAKE_MARGIN
                        || pz < snap.loZ[i] - WAKE_MARGIN || pz > snap.hiZ[i] + WAKE_MARGIN) {
                    continue;
                }
                double x0 = snap.ax[i], y0 = snap.ay[i], z0 = snap.az[i];
                double vx = snap.bx[i] - x0, vy = snap.by[i] - y0, vz = snap.bz[i] - z0;
                double lenSq = vx * vx + vy * vy + vz * vz;
                double u = lenSq > 1e-12
                        ? Math.clamp(((px - x0) * vx + (py - y0) * vy + (pz - z0) * vz) / lenSq, 0.0, 1.0)
                        : 0.0;
                double dx = px - (x0 + vx * u);
                double dy = py - (y0 + vy * u);
                double dz = pz - (z0 + vz * u);
                double distSq = dx * dx + dy * dy + dz * dz;
                double r = snap.radius[i];
                double influence = r + WAKE_MARGIN;
                if (distSq >= influence * influence) continue;
                double dist = Math.sqrt(distSq);
                double gap = dist - r;
                if (gap >= WAKE_MARGIN) continue;

                int g = snap.group[i];
                if (g < 0 || g >= MAX_GROUP_ID) g = 0;
                int bit = 1 << g;
                if ((hitMask & bit) == 0) {
                    hitMask |= bit;
                    armHitIds[hitArms++] = g;
                    armMinGap[g] = gap;
                    armHitDx[g] = dx; armHitDy[g] = dy; armHitDz[g] = dz;
                    armHitDist[g] = dist;
                } else if (gap < armMinGap[g]) {
                    armMinGap[g] = gap;
                    armHitDx[g] = dx; armHitDy[g] = dy; armHitDz[g] = dz;
                    armHitDist[g] = dist;
                }
            }
            if (hitArms == 0) continue;

            double ox = 0.0, oy = 0.0, oz = 0.0;
            for (int k = 0; k < hitArms; k++) {
                int g = armHitIds[k];
                double minGap = armMinGap[g];
                double hitDist = armHitDist[g];
                double nx, ny, nz;
                if (hitDist > 1e-6) {
                    double inv = 1.0 / hitDist;
                    nx = armHitDx[g] * inv; ny = armHitDy[g] * inv; nz = armHitDz[g] * inv;
                } else if (rLen > 1e-6) {
                    nx = rx / rLen; ny = 0.0; nz = rz / rLen;
                } else {
                    nx = 0.0; ny = 1.0; nz = 0.0;
                }

                double mag = minGap < 0.0
                        ? Math.min(MAX_DISPLACEMENT, (-minGap + PUSH_OUTWARD) * weight)
                        : PUSH_OUTWARD * falloffC1(minGap / WAKE_MARGIN) * weight;
                if (mag <= 1e-9) continue;

                double ax = nx * mag;
                double ay = ny * mag;
                double az = nz * mag;
                // Orthogonalized tangent assist uses only remaining magnitude budget so normal clearance is never reduced.
                double remSq = maxSq - mag * mag;
                if (rLen > 1e-6 && remSq > 1e-12) {
                    double tDotN = tx * nx + tz * nz;
                    double ptx = tx - tDotN * nx;
                    double pty = -tDotN * ny;
                    double ptz = tz - tDotN * nz;
                    double ptLen = Math.sqrt(ptx * ptx + pty * pty + ptz * ptz);
                    if (ptLen > 1e-6) {
                        double tanMag = Math.min(mag * TANGENT_ASSIST, Math.sqrt(remSq));
                        double invPt = tanMag / ptLen;
                        ax += ptx * invPt;
                        ay += pty * invPt;
                        az += ptz * invPt;
                    }
                }
                ox += ax; oy += ay; oz += az;
            }

            double mSq = ox * ox + oy * oy + oz * oz;
            if (mSq > maxSq) {
                double s = MAX_DISPLACEMENT / Math.sqrt(mSq);
                ox *= s; oy *= s; oz *= s;
                mSq = maxSq;
            }
            if (mSq > bestMagSq) {
                bestMagSq = mSq;
                bestX = ox; bestY = oy; bestZ = oz;
            }
        }

        if (bestMagSq <= 1e-12 || !Double.isFinite(bestX) || !Double.isFinite(bestY) || !Double.isFinite(bestZ)) {
            return false;
        }
        out3[0] = bestX; out3[1] = bestY; out3[2] = bestZ;
        return true;
    }

    /** Zero-allocation fast-path wrapper: returns {@code pos} unchanged when outside all active wake bounds. */
    Vec3 displace(Vec3 pos, Vec3 center, long sampleTick) {
        if (pos == null || center == null || sampleTick < 0 || latestTick == Long.MIN_VALUE
                || !Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)
                || !Double.isFinite(center.x) || !Double.isFinite(center.y) || !Double.isFinite(center.z)) {
            return pos;
        }
        boolean maybeNear = false;
        for (int age = 0; age < WAKE_WINDOW; age++) {
            long t = sampleTick - age;
            if (t < 0) break;
            TentacleCapsules snap = snapshotAt(t);
            if (snap != null && !snap.outsideBounds(pos.x, pos.y, pos.z, WAKE_MARGIN)) {
                maybeNear = true;
                break;
            }
        }
        if (!maybeNear) return pos;
        if (!displace(pos.x, pos.y, pos.z, center.x, center.y, center.z, sampleTick, outScratch)) return pos;
        return pos.add(outScratch[0], outScratch[1], outScratch[2]);
    }

    double minGapAt(double px, double py, double pz, long tick) {
        var snap = snapshotAt(tick);
        return snap == null ? Double.POSITIVE_INFINITY : snap.minSurfaceGap(px, py, pz);
    }
}
