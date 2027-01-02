package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Headless, stateless-per-unit 4-tick tentacle wake repulsion kernel backed by a 16-tick ring buffer.
 * Zero per-unit GC allocation on hot path; never throws on null or non-finite inputs.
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

    /**
     * Authoritative {@code flowTick -> serverTime} anchor for non-liveUpdates wake sampling.
     * Eliminates client packet-arrival jitter by never deriving poseTick from local arrival deltas.
     */
    static final class PoseClock {
        private UUID anchorStructure;
        private Object anchorToken;
        private long anchorFlowTick = Long.MIN_VALUE;
        private long anchorServerTime = Long.MIN_VALUE;

        void clear() {
            anchorStructure = null;
            anchorToken = null;
            anchorFlowTick = Long.MIN_VALUE;
            anchorServerTime = Long.MIN_VALUE;
        }

        long resolve(UUID structureId, Object packetToken, StormPacket.Mode mode,
                     boolean liveUpdates, long serverTime, long flowTick) {
            if (mode == StormPacket.Mode.BIND) return 0L;
            if (liveUpdates) return serverTime;
            if (structureId == null || !structureId.equals(anchorStructure)
                    || anchorToken != packetToken || anchorFlowTick == Long.MIN_VALUE) {
                anchorStructure = structureId;
                anchorToken = packetToken;
                anchorFlowTick = flowTick;
                anchorServerTime = serverTime;
            }
            return Math.max(0L, anchorServerTime + (flowTick - anchorFlowTick));
        }
    }

    private final TentacleCapsules[] slots = new TentacleCapsules[HISTORY];
    private final long[] slotTicks = new long[HISTORY];
    private final double[] armMinGap = new double[MAX_GROUP_ID];
    private final double[] armHitDx = new double[MAX_GROUP_ID];
    private final double[] armHitDy = new double[MAX_GROUP_ID];
    private final double[] armHitDz = new double[MAX_GROUP_ID];
    private final double[] armHitDist = new double[MAX_GROUP_ID];
    private final int[] armHitIds = new int[MAX_GROUP_ID];
    private final int[] winGroupSlot = new int[MAX_GROUP_ID];
    private final double[] winLoX = new double[MAX_GROUP_ID];
    private final double[] winHiX = new double[MAX_GROUP_ID];
    private final double[] winLoY = new double[MAX_GROUP_ID];
    private final double[] winHiY = new double[MAX_GROUP_ID];
    private final double[] winLoZ = new double[MAX_GROUP_ID];
    private final double[] winHiZ = new double[MAX_GROUP_ID];
    private long cachedWinTick = Long.MIN_VALUE;
    private int winBoxCount;
    private boolean winDirty = true;
    private double outX, outY, outZ;
    private long latestTick = Long.MIN_VALUE;
    private int lastCapsuleCount;
    private int displacedUnits;

    TentacleWake() {
        for (int i = 0; i < HISTORY; i++) slots[i] = new TentacleCapsules();
        Arrays.fill(slotTicks, Long.MIN_VALUE);
    }

    void reset() {
        for (int i = 0; i < HISTORY; i++) slots[i].clear();
        Arrays.fill(slotTicks, Long.MIN_VALUE);
        latestTick = Long.MIN_VALUE;
        lastCapsuleCount = 0;
        displacedUnits = 0;
        cachedWinTick = Long.MIN_VALUE;
        winBoxCount = 0;
        winDirty = true;
    }

    long latestTick() { return latestTick; }
    int lastCapsuleCount() { return lastCapsuleCount; }
    int displacedUnits() { return displacedUnits; }
    void resetDisplacedCount() { displacedUnits = 0; }
    double outX() { return outX; }
    double outY() { return outY; }
    double outZ() { return outZ; }

    /** Samples an accepted {@link StormFrame} directly into the ring buffer slot for {@code tick}. */
    int record(long tick, StormFrame frame, BlockPos origin, int divisor, Vec3 center, double ringRadius) {
        return record(tick, frame, origin, divisor, center, ringRadius, 0);
    }

    int record(long tick, StormFrame frame, BlockPos origin, int divisor, Vec3 center, double ringRadius,
               int controlledMask) {
        if (tick < 0 || (latestTick != Long.MIN_VALUE && tick <= latestTick - HISTORY)) return 0;
        int idx = (int) (tick & MASK);
        int count = slots[idx].sample(frame, origin, divisor, center, ringRadius, tick, controlledMask);
        slotTicks[idx] = tick;
        if (tick > latestTick) latestTick = tick;
        lastCapsuleCount = count;
        winDirty = true;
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
        lastCapsuleCount = slots[idx].count();
        winDirty = true;
    }

    private void refreshWindowBoxes(long sampleTick) {
        cachedWinTick = sampleTick;
        winDirty = false;
        int count = 0;
        int seenMask = 0;
        for (int age = 0; age < WAKE_WINDOW; age++) {
            long t = sampleTick - age;
            if (t < 0) break;
            TentacleCapsules snap = snapshotAt(t);
            if (snap == null || snap.count() == 0) continue;
            int n = snap.count();
            for (int i = 0; i < n; i++) {
                int g = snap.group[i];
                if (g < 0 || g >= MAX_GROUP_ID) g = 0;
                int bit = 1 << g;
                double lx = snap.loX[i] - WAKE_MARGIN;
                double hx = snap.hiX[i] + WAKE_MARGIN;
                double ly = snap.loY[i] - WAKE_MARGIN;
                double hy = snap.hiY[i] + WAKE_MARGIN;
                double lz = snap.loZ[i] - WAKE_MARGIN;
                double hz = snap.hiZ[i] + WAKE_MARGIN;
                if ((seenMask & bit) == 0) {
                    seenMask |= bit;
                    int b = count++;
                    winGroupSlot[g] = b;
                    winLoX[b] = lx; winHiX[b] = hx;
                    winLoY[b] = ly; winHiY[b] = hy;
                    winLoZ[b] = lz; winHiZ[b] = hz;
                } else {
                    int b = winGroupSlot[g];
                    if (lx < winLoX[b]) winLoX[b] = lx;
                    if (hx > winHiX[b]) winHiX[b] = hx;
                    if (ly < winLoY[b]) winLoY[b] = ly;
                    if (hy > winHiY[b]) winHiY[b] = hy;
                    if (lz < winLoZ[b]) winLoZ[b] = lz;
                    if (hz > winHiZ[b]) winHiZ[b] = hz;
                }
            }
        }
        winBoxCount = count;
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
     * Evaluates bounded wake displacement into {@link #outX()}/{@link #outY()}/{@link #outZ()} with zero allocation.
     * Current-tick ({@code age == 0}) contacts always win immediately; historical ({@code age > 0})
     * offsets cannot reduce clearance against {@code snapshotAt(sampleTick)}. Never throws.
     */
    boolean displaceInto(double px, double py, double pz,
                         double cx, double cy, double cz,
                         long sampleTick) {
        outX = 0.0; outY = 0.0; outZ = 0.0;
        if (sampleTick < 0 || latestTick == Long.MIN_VALUE
                || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)
                || !Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)) {
            return false;
        }
        if (winDirty || cachedWinTick != sampleTick) {
            refreshWindowBoxes(sampleTick);
        }
        if (winBoxCount == 0) return false;
        boolean inWindow = false;
        for (int b = 0; b < winBoxCount; b++) {
            if (px >= winLoX[b] && px <= winHiX[b]
                    && py >= winLoY[b] && py <= winHiY[b]
                    && pz >= winLoZ[b] && pz <= winHiZ[b]) {
                inWindow = true;
                break;
            }
        }
        if (!inWindow) return false;
        double pxLo = px - WAKE_MARGIN, pxHi = px + WAKE_MARGIN;
        double pyLo = py - WAKE_MARGIN, pyHi = py + WAKE_MARGIN;
        double pzLo = pz - WAKE_MARGIN, pzHi = pz + WAKE_MARGIN;
        double maxSq = MAX_DISPLACEMENT * MAX_DISPLACEMENT;

        TentacleCapsules snap0 = snapshotAt(sampleTick);
        boolean hasSnap0 = snap0 != null && snap0.count() > 0;
        boolean hasRadial = false;
        double rx = 0.0, rz = 0.0, rLen = 0.0, tx = 0.0, tz = 0.0;

        boolean snap0Checked = false;
        double gap0 = Double.POSITIVE_INFINITY;
        double n0x = 0.0, n0y = 0.0, n0z = 0.0;

        double bestX = 0.0, bestY = 0.0, bestZ = 0.0;
        double bestMagSq = 0.0;

        for (int age = 0; age < WAKE_WINDOW; age++) {
            long t = sampleTick - age;
            if (t < 0) break;
            TentacleCapsules snap = (age == 0) ? snap0 : snapshotAt(t);
            if (snap == null || snap.count() == 0 || snap.outsideBounds(px, py, pz, WAKE_MARGIN)) continue;
            double weight = decayWeight(age);
            if (weight <= 0.0) continue;

            // Track the closest capsule per distinct arm group to prevent segment-joint double-push
            // while allowing overlapping distinct arms (e.g. G02 + G03) to both contribute.
            int n = snap.count();
            int hitArms = 0;
            int hitMask = 0;
            for (int i = 0; i < n; i++) {
                if (pxHi < snap.loX[i] || pxLo > snap.hiX[i]
                        || pyHi < snap.loY[i] || pyLo > snap.hiY[i]
                        || pzHi < snap.loZ[i] || pzLo > snap.hiZ[i]) {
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

            if (!hasRadial) {
                hasRadial = true;
                rx = px - cx; rz = pz - cz;
                rLen = Math.sqrt(rx * rx + rz * rz);
                if (rLen > 1e-6) {
                    tx = -rz / rLen;
                    tz = rx / rLen;
                }
            }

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

                // Clamp initial penetration push BEFORE applying temporal decay so deep penetrations decay strictly monotonically.
                double mag0 = minGap < 0.0
                        ? Math.min(MAX_DISPLACEMENT, -minGap + PUSH_OUTWARD)
                        : PUSH_OUTWARD * falloffC1(minGap / WAKE_MARGIN);
                if (mag0 <= 1e-9) continue;

                double ax = nx * mag0;
                double ay = ny * mag0;
                double az = nz * mag0;
                // Orthogonalized tangent assist uses only remaining magnitude budget so normal clearance is never reduced.
                double remSq = maxSq - mag0 * mag0;
                if (rLen > 1e-6 && remSq > 1e-12) {
                    double tDotN = tx * nx + tz * nz;
                    double ptx = tx - tDotN * nx;
                    double pty = -tDotN * ny;
                    double ptz = tz - tDotN * nz;
                    double ptLen = Math.sqrt(ptx * ptx + pty * pty + ptz * ptz);
                    if (ptLen > 1e-6) {
                        double tanMag = Math.min(mag0 * TANGENT_ASSIST, Math.sqrt(remSq));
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
            }
            ox *= weight; oy *= weight; oz *= weight;
            mSq = ox * ox + oy * oy + oz * oz;
            if (mSq <= 1e-12) continue;

            // Current-tick (age == 0) active contact always wins immediately over historical wake.
            if (age == 0) {
                if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) return false;
                outX = ox; outY = oy; outZ = oz;
                displacedUnits++;
                return true;
            }

            // Historical (age > 0) offsets must never reduce clearance against current-tick (snap0) capsules.
            if (hasSnap0 && !snap0.outsideBounds(px, py, pz, MAX_DISPLACEMENT)) {
                if (!snap0Checked) {
                    snap0Checked = true;
                    int n0 = snap0.count();
                    for (int i = 0; i < n0; i++) {
                        double x0 = snap0.ax[i], y0 = snap0.ay[i], z0 = snap0.az[i];
                        double vx = snap0.bx[i] - x0, vy = snap0.by[i] - y0, vz = snap0.bz[i] - z0;
                        double lenSq = vx * vx + vy * vy + vz * vz;
                        double u = lenSq > 1e-12
                                ? Math.clamp(((px - x0) * vx + (py - y0) * vy + (pz - z0) * vz) / lenSq, 0.0, 1.0)
                                : 0.0;
                        double dx = px - (x0 + vx * u);
                        double dy = py - (y0 + vy * u);
                        double dz = pz - (z0 + vz * u);
                        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        double g = dist - snap0.radius[i];
                        if (g < gap0) {
                            gap0 = g;
                            if (dist > 1e-6) {
                                double inv = 1.0 / dist;
                                n0x = dx * inv; n0y = dy * inv; n0z = dz * inv;
                            } else {
                                n0x = 0.0; n0y = 0.0; n0z = 0.0;
                            }
                        }
                    }
                }
                if (Double.isFinite(gap0)) {
                    double dot = ox * n0x + oy * n0y + oz * n0z;
                    if (dot < 0.0) {
                        ox -= dot * n0x; oy -= dot * n0y; oz -= dot * n0z;
                        mSq = ox * ox + oy * oy + oz * oz;
                        if (mSq <= 1e-12) continue;
                    }
                    double reqGap = gap0 >= 0.0 ? gap0 : Math.min(gap0, 0.0);
                    if (snap0.minSurfaceGap(px + ox, py + oy, pz + oz) < reqGap - 1e-9) {
                        continue;
                    }
                }
            }

            if (mSq > bestMagSq) {
                bestMagSq = mSq;
                bestX = ox; bestY = oy; bestZ = oz;
            }
        }

        if (bestMagSq <= 1e-12 || !Double.isFinite(bestX) || !Double.isFinite(bestY) || !Double.isFinite(bestZ)) {
            return false;
        }
        outX = bestX; outY = bestY; outZ = bestZ;
        displacedUnits++;
        return true;
    }

    /** Evaluates bounded wake displacement into {@code out3[0..2]}. Never throws. */
    boolean displace(double px, double py, double pz,
                     double cx, double cy, double cz,
                     long sampleTick, double[] out3) {
        if (out3 == null || out3.length < 3) return false;
        if (!displaceInto(px, py, pz, cx, cy, cz, sampleTick)) {
            out3[0] = 0.0; out3[1] = 0.0; out3[2] = 0.0;
            return false;
        }
        out3[0] = outX; out3[1] = outY; out3[2] = outZ;
        return true;
    }

    /** Zero-allocation fast-path wrapper: returns {@code pos} unchanged when outside all active wake bounds. */
    Vec3 displace(Vec3 pos, Vec3 center, long sampleTick) {
        if (pos == null || center == null) return pos;
        if (!displaceInto(pos.x, pos.y, pos.z, center.x, center.y, center.z, sampleTick)) return pos;
        return pos.add(outX, outY, outZ);
    }

    double minGapAt(double px, double py, double pz, long tick) {
        var snap = snapshotAt(tick);
        return snap == null ? Double.POSITIVE_INFINITY : snap.minSurfaceGap(px, py, pz);
    }
}
