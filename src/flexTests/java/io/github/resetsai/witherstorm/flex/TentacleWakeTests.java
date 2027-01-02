package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

/**
 * R4-1 Tentacle Wake GameTests:
 * 1. Broad-phase 13-arm culling, outer-arm capsule sampling, scale invariance, and null/NaN safety.
 * 2. Bounded 2-3 block repulsion, zero hard-clip, monotonic 4-tick settle, and zero-alloc fast path.
 * 3. Strict phase isolation (PHASE_ORBIT only; exact zero on REPAIR_DIRECT/RECALL/LINED_DEFLECT/OVERCAP_SHRED/ascent).
 * 4. Server-client bit-identical parity via FlowReplica + StormShadow double-draw safety (non-vacuous displaced hits).
 * 5. Multi-arm overlap accumulation, normal-preserving tangent clamp, 16-tick wraparound, and stale-tick rejection.
 * 6. FlowReplica multi-tick wake interpolation, 1-3 tick gap retention, >=4 tick jump reset, and mid-tick pose update.
 * 7. RingKnockdown integration under active wake (displaced drop pos, bounded cold-tick velocity, clean teardown).
 * 8. 8,192-unit wake hot-path latency & non-zero hit-rate sanity check.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TentacleWakeTests {
    private static final Logger LOG = LogUtils.getLogger();

    private TentacleWakeTests() {}

    private static StormFrame findIntersectingArmFrame(StormRig rig, BlockPos origin, int divisor, Vec3 center, double radius) {
        TentacleCapsules probe = new TentacleCapsules();
        for (StormScore.Beat beat : StormScore.Beat.values()) {
            if (beat == StormScore.Beat.IDLE) continue;
            var cue = new StormScore.Cue(beat, 0, 1, 15, -10, -1, 42L);
            int dur = Math.max(40, StormScore.duration(beat));
            for (int t = 0; t <= dur; t += 4) {
                StormFrame frame = rig.frame(StormScore.sample(t, cue));
                if (probe.sample(frame, origin, divisor, center, radius, t) > 0) {
                    return frame;
                }
            }
        }
        return null;
    }

    private static FlowPath.Unit orbitUnit(UUID id, Vec3 center, double radius, int phase, FlowPath.Target target) {
        short visual = FlowPath.packVisual(phase, FlowPath.PALETTE_STONE, 0);
        Vec3 source = center.add(12.0, -8.0, 4.0);
        return new FlowPath.Unit(id, 0L, source, center, null, visual, target);
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleCapsulesBroadPhaseAndScale(GameTestHelper helper) {
        StormRig rig = StormAssets.load().join();
        BlockPos origin = new BlockPos(80, 660, 160);
        Vec3 center = Vec3.atLowerCornerOf(origin);
        double rFull = 3000.0;

        // 1. Rest pose culls all inner arms (G04..G09, G16..G20); at 2x radius even outer G02/G03 are culled.
        int innerMask = ~((1 << 2) | (1 << 3));
        TentacleCapsules caps = new TentacleCapsules();
        int restCount = caps.sample(rig.rest(), origin, 1, center, rFull, 10L);
        helper.assertTrue(restCount <= 16 && (caps.armMask() & innerMask) == 0,
                "Rest pose must cull all inner arms and emit <=16 outer capsules, got count=" + restCount + " mask=" + caps.armMask());
        int farCount = caps.sample(rig.rest(), origin, 1, center, rFull * 2.0, 10L);
        helper.assertTrue(farCount == 0 && caps.armsIntersecting() == 0,
                "Expected 0 intersecting capsules when all arms stay inside 0.90*R, got " + farCount);

        // 2. Null / NaN inputs never throw and clear state cleanly.
        helper.assertTrue(caps.sample(null, origin, 1, center, rFull, 11L) == 0, "Null frame must return 0");
        helper.assertTrue(caps.sample(rig.rest(), origin, 0, center, rFull, 12L) == 0, "Zero divisor must return 0");
        helper.assertTrue(caps.sample(rig.rest(), origin, 1, center, Double.NaN, 13L) == 0, "NaN radius must return 0");
        helper.assertTrue(caps.outsideBounds(Double.NaN, 0, 0, 2.5), "NaN coord must be rejected by outsideBounds");

        // 3. Real active beat pose MUST intersect outer arm(s) (G02/G03) and cull inner arms (no vacuous fallback).
        StormFrame active = findIntersectingArmFrame(rig, origin, 1, center, rFull);
        helper.assertTrue(active != null, "Expected at least one authored StormScore beat to intersect 0.90*R");
        int nFull = caps.sample(active, origin, 1, center, rFull, 20L);
        helper.assertTrue(nFull >= 1 && nFull <= 16,
                "Expected 1..16 outer-arm capsules at 1:1, got " + nFull);
        helper.assertTrue((caps.armMask() & innerMask) == 0,
                "Inner arms should be culled by 0.90*R broad phase, mask=" + Integer.toBinaryString(caps.armMask()));

        // Scale invariance: divisor=30 with R=3000/30=100 yields the exact same arm mask and capsule count.
        TentacleCapsules scaled = new TentacleCapsules();
        int nScaled = scaled.sample(active, origin, 30, center, rFull / 30.0, 20L);
        helper.assertTrue(nScaled == nFull && scaled.armMask() == caps.armMask(),
                "Scale invariance failed: 1:1=" + nFull + " vs 1:30=" + nScaled);
        LOG.info("R4_1_CAPSULES activeCount={} armMask={} scaledCount={}", nFull, caps.armMask(), nScaled);
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeRepulsionAndMonotonicDecay(GameTestHelper helper) {
        Vec3 center = new Vec3(80.0, 660.0, 160.0);
        double radius = 100.0;
        UUID id = new UUID(0x52340001L, 0x10000001L);
        FlowPath.Unit unit = orbitUnit(id, center, radius, FlowPath.PHASE_ORBIT, null);
        long tick = FlowPath.ingress(unit, center, radius) + 200L;

        Vec3 basePos = FlowPath.position(unit, center, radius, tick);
        TentacleCapsules snap = new TentacleCapsules();
        double capR = 3.0;
        Vec3 capCenter = basePos.add(0.0, -(capR + 0.4), 0.0);
        snap.addSynthetic(3, capCenter.x - 10.0, capCenter.y, capCenter.z,
                capCenter.x + 10.0, capCenter.y, capCenter.z, capR, tick);

        TentacleWake wake = new TentacleWake();
        wake.record(tick, snap);

        // 1. Displaced at tick+0: strictly positive, bounded <= MAX_DISPLACEMENT (3.0), zero hard-clip.
        double[] d = new double[5];
        for (int age = 0; age < 5; age++) {
            Vec3 p = wake.displace(basePos, center, tick + age);
            d[age] = p.distanceTo(basePos);
            if (age == 0) {
                helper.assertTrue(d[0] > 0.25 && d[0] <= TentacleWake.MAX_DISPLACEMENT + 1e-6,
                        "Expected bounded displacement in (0.25, 3.0], got " + d[0]);
                double gapAfter = snap.minSurfaceGap(p.x, p.y, p.z);
                helper.assertTrue(gapAfter >= 0.0, "Expected zero hard-clip after displacement, gap=" + gapAfter);
            }
        }
        // 2. Strictly monotonic 4-tick decay to exact zero at age == 4.
        helper.assertTrue(d[0] > d[1] && d[1] > d[2] && d[2] > d[3] && d[3] > 0.0 && d[4] == 0.0,
                String.format("Expected strict 4-tick monotonic decay, got %.4f -> %.4f -> %.4f -> %.4f -> %.4f",
                        d[0], d[1], d[2], d[3], d[4]));

        // 3. Far point and NaN point return the exact same Vec3 instance (zero allocation fast path).
        Vec3 farPos = basePos.add(50.0, 0.0, 50.0);
        helper.assertTrue(wake.displace(farPos, center, tick) == farPos,
                "Far point must return identical Vec3 reference with zero allocation");
        Vec3 nanPos = new Vec3(Double.NaN, 0.0, 0.0);
        helper.assertTrue(wake.displace(nanPos, center, tick) == nanPos,
                "NaN Vec3 must return identical reference without throwing");

        // 4. Penetrating unit (0.6 blocks inside capsule skin) is pushed outside the capsule surface.
        Vec3 insidePos = capCenter.add(0.0, capR - 0.6, 0.0);
        Vec3 pushed = wake.displace(insidePos, center, tick);
        helper.assertTrue(pushed.distanceTo(insidePos) <= TentacleWake.MAX_DISPLACEMENT + 1e-6,
                "Penetration push must stay <= MAX_DISPLACEMENT");
        helper.assertTrue(snap.minSurfaceGap(pushed.x, pushed.y, pushed.z) >= 2.4 - 1e-6,
                "Normal-preserving tangent clamp must keep full 3.0 normal push (gap >= 2.4), got "
                        + snap.minSurfaceGap(pushed.x, pushed.y, pushed.z));

        // 5. Non-finite / negative tick safety (never throws).
        double[] scratch = new double[3];
        helper.assertTrue(!wake.displace(Double.NaN, 0, 0, 0, 0, 0, tick, scratch), "NaN must return false");
        helper.assertTrue(!wake.displace(basePos.x, basePos.y, basePos.z, center.x, center.y, center.z, -5L, scratch),
                "Negative tick must return false");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakePhaseIsolation(GameTestHelper helper) {
        Vec3 center = new Vec3(80.0, 660.0, 160.0);
        double radius = 100.0;
        UUID id = new UUID(0x52340002L, 0x10000002L);

        FlowPath.Unit orbit = orbitUnit(id, center, radius, FlowPath.PHASE_ORBIT, null);
        long tick = FlowPath.ingress(orbit, center, radius) + 200L;
        Vec3 baseOrbit = FlowPath.position(orbit, center, radius, tick);

        TentacleCapsules snap = new TentacleCapsules();
        snap.addSynthetic(2, baseOrbit.x - 8.0, baseOrbit.y - 3.2, baseOrbit.z,
                baseOrbit.x + 8.0, baseOrbit.y - 3.2, baseOrbit.z, 3.0, tick);
        TentacleWake wake = new TentacleWake();
        wake.record(tick, snap);

        // PHASE_ORBIT IS displaced.
        Vec3 orbitWithWake = FlowPath.position(orbit, center, radius, tick, null, wake);
        helper.assertTrue(orbitWithWake.distanceTo(baseOrbit) > 0.5,
                "PHASE_ORBIT unit must be displaced by intersecting wake");

        // All non-orbit phases MUST have exact zero displacement.
        int[] isolatedPhases = {
                FlowPath.PHASE_REPAIR_DIRECT,
                FlowPath.PHASE_REPAIR_RECALL,
                FlowPath.PHASE_LINED_DEFLECT,
                FlowPath.PHASE_OVERCAP_SHRED
        };
        for (int phase : isolatedPhases) {
            FlowPath.Unit u = orbitUnit(id, center, radius, phase, null);
            Vec3 withoutWake = FlowPath.position(u, center, radius, tick, null, null);
            Vec3 withWake = FlowPath.position(u, center, radius, tick, null, wake);
            helper.assertTrue(withoutWake.equals(withWake),
                    "Phase " + phase + " must have exact zero wake displacement");
        }

        // Targeted repair & deflect units MUST have exact zero wake displacement.
        FlowPath.Target deflectTarget = new FlowPath.Target(BlockPos.containing(center.add(5, 0, 5)), tick - 10L, 60,
                Direction.SOUTH, FlowPath.Target.MODE_DEFLECT);
        FlowPath.Unit targetedDeflect = orbitUnit(id, center, radius, FlowPath.PHASE_LINED_DEFLECT, deflectTarget);
        helper.assertTrue(FlowPath.position(targetedDeflect, center, radius, tick, null, null)
                .equals(FlowPath.position(targetedDeflect, center, radius, tick, null, wake)),
                "Targeted MODE_DEFLECT unit must have exact zero wake displacement");
        FlowPath.Target repairTarget = new FlowPath.Target(BlockPos.containing(center.add(5, 0, 5)), tick - 10L, 60,
                Direction.SOUTH, FlowPath.Target.MODE_REPAIR);
        FlowPath.Unit targetedRepair = orbitUnit(id, center, radius, FlowPath.PHASE_REPAIR_DIRECT, repairTarget);
        helper.assertTrue(FlowPath.position(targetedRepair, center, radius, tick, null, null)
                .equals(FlowPath.position(targetedRepair, center, radius, tick, null, wake)),
                "Targeted MODE_REPAIR unit must have exact zero wake displacement");

        // Pre-ingress ascent (age < enter) MUST have exact zero wake displacement.
        long ascentTick = 20L;
        Vec3 ascentPos = FlowPath.position(orbit, center, radius, ascentTick);
        TentacleCapsules ascentSnap = new TentacleCapsules();
        ascentSnap.addSynthetic(2, ascentPos.x - 5, ascentPos.y - 2.0, ascentPos.z,
                ascentPos.x + 5, ascentPos.y - 2.0, ascentPos.z, 2.0, ascentTick);
        wake.record(ascentTick, ascentSnap);
        Vec3 ascentWithWake = FlowPath.position(orbit, center, radius, ascentTick, null, wake);
        helper.assertTrue(ascentPos.equals(ascentWithWake), "Pre-ingress ascent must have exact zero wake displacement");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeServerClientParityAndShadowSafety(GameTestHelper helper) {
        StormRig rig = StormAssets.load().join();
        BlockPos probeOrigin = new BlockPos(80, 660, 160);
        Vec3 center = Vec3.atLowerCornerOf(probeOrigin);
        double radius = 100.0;
        UUID stageId = UUID.randomUUID();
        StormFrame frame = findIntersectingArmFrame(rig, probeOrigin, 30, center, radius);
        helper.assertTrue(frame != null, "Expected real intersecting StormFrame at 1:30 scale");

        // Sample real outer-arm capsule offset from this StormFrame and align storm origin so the real capsule
        // intersects orbiting units directly, exercising non-zero server-client parity without vacuous zeros.
        TentacleCapsules probe = new TentacleCapsules();
        int probeCount = probe.sample(frame, probeOrigin, 30, center, radius, 0L);
        helper.assertTrue(probeCount > 0, "Probe must emit >0 capsules");
        int lastIdx = probeCount - 1;
        Vec3 capOff = new Vec3(
                0.5 * (probe.ax[lastIdx] + probe.bx[lastIdx]) - probeOrigin.getX(),
                0.5 * (probe.ay[lastIdx] + probe.by[lastIdx]) - probeOrigin.getY(),
                0.5 * (probe.az[lastIdx] + probe.bz[lastIdx]) - probeOrigin.getZ());

        List<FlowPath.Unit> units = new ArrayList<>(64);
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        for (int i = 0; i < 64; i++) {
            UUID id = new UUID(0x52340003L + i * 0x9E3779B97F4A7C15L, i * 0xBF58476D1CE4E5B9L + 1L);
            units.add(new FlowPath.Unit(id, 0L, center.add(12.0, -8.0, 4.0), null, null, vis, null));
        }
        long tick = FlowPath.ingress(units.getFirst(), center, radius) + 200L;
        Vec3 targetUnitPos = FlowPath.position(units.getFirst(), center, radius, tick, null, null);
        BlockPos origin = BlockPos.containing(targetUnitPos.subtract(capOff));

        // Server-side wake evaluation.
        TentacleWake serverWake = new TentacleWake();
        int capCount = serverWake.record(tick, frame, origin, 30, center, radius);
        helper.assertTrue(capCount > 0, "Server wake must record >0 real capsules, got " + capCount);
        Map<UUID, Vec3> serverPos = new HashMap<>();
        int displacedCount = 0;
        for (var u : units) {
            Vec3 base = FlowPath.position(u, center, radius, tick, null, null);
            Vec3 waked = FlowPath.position(u, center, radius, tick, null, serverWake);
            if (!base.equals(waked)) displacedCount++;
            serverPos.put(u.id(), waked);
        }
        helper.assertTrue(displacedCount > 0,
                "Parity test must exercise >=1 genuinely displaced unit under real arm capsules, got 0");

        // Client-side FlowReplica evaluation (simulating renderShadow + render double draw).
        FlowReplica replica = new FlowReplica();
        FlowPacket pkt = new FlowPacket(stageId, 1L, tick, -1L, 1L, center, radius, units, List.of());
        helper.assertTrue(replica.accept(pkt, 1000L), "FlowReplica must accept snapshot");

        TentacleWake.Pose wakePose = new TentacleWake.Pose(frame, origin, 30);
        Map<UUID, Vec3> shadowPass = new HashMap<>();
        Map<UUID, Vec3> mainPass = new HashMap<>();
        int drawnShadow = replica.draw(1000L, 1.0, (id, pos) -> shadowPass.put(id, pos), null, wakePose);
        int drawnMain = replica.draw(1000L, 1.0, (id, pos) -> mainPass.put(id, pos), null, wakePose);
        helper.assertTrue(drawnShadow == units.size() && drawnMain == units.size(),
                "Expected all units drawn in shadow and main passes");

        for (var u : units) {
            Vec3 sp = serverPos.get(u.id());
            Vec3 cpShadow = shadowPass.get(u.id());
            Vec3 cpMain = mainPass.get(u.id());
            helper.assertTrue(sp.equals(cpShadow) && sp.equals(cpMain),
                    "Server-client wake parity mismatch for " + u.id());
        }

        // Null wakePose must never throw (StormShadow safety).
        int drawnNull = replica.draw(1000L, 1.0, (id, pos) -> {}, null, null);
        helper.assertTrue(drawnNull == units.size(), "Null wakePose draw must succeed cleanly");
        LOG.info("R4_1_PARITY capsules={} displacedUnits={}/{}", capCount, displacedCount, units.size());
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeMultiArmOverlapAndRingWraparound(GameTestHelper helper) {
        Vec3 center = new Vec3(0.0, 660.0, 0.0);
        Vec3 pos = new Vec3(100.0, 660.0, 0.0);

        // 1. Two overlapping distinct arms (G02 from -Y, G03 from -X) both contribute to displacement.
        TentacleCapsules singleArm = new TentacleCapsules();
        singleArm.addSynthetic(2, pos.x, pos.y - 3.6, pos.z - 5.0, pos.x, pos.y - 3.6, pos.z + 5.0, 2.0, 10L);
        TentacleWake singleWake = new TentacleWake();
        singleWake.record(10L, singleArm);
        Vec3 dispSingle = singleWake.displace(pos, center, 10L);

        TentacleCapsules dualArm = new TentacleCapsules();
        dualArm.addSynthetic(2, pos.x, pos.y - 3.6, pos.z - 5.0, pos.x, pos.y - 3.6, pos.z + 5.0, 2.0, 10L);
        dualArm.addSynthetic(3, pos.x - 3.6, pos.y, pos.z - 5.0, pos.x - 3.6, pos.y, pos.z + 5.0, 2.0, 10L);
        TentacleWake dualWake = new TentacleWake();
        dualWake.record(10L, dualArm);
        Vec3 dispDual = dualWake.displace(pos, center, 10L);

        helper.assertTrue(dispDual.x - pos.x > dispSingle.x - pos.x + 0.25,
                "Second distinct arm (G03) must contribute +X push alongside G02");
        helper.assertTrue(dispDual.distanceTo(pos) <= TentacleWake.MAX_DISPLACEMENT + 1e-6,
                "Multi-arm combined push must remain <= MAX_DISPLACEMENT");

        // 2. 16-tick ring buffer wraparound and stale out-of-order tick rejection.
        TentacleWake ring = new TentacleWake();
        ring.record(10L, singleArm);
        helper.assertTrue(ring.snapshotAt(10L) != null, "Tick 10 must be present");
        ring.record(26L, dualArm); // 26 & 15 == 10 & 15
        helper.assertTrue(ring.snapshotAt(10L) == null && ring.snapshotAt(26L) != null,
                "Tick 26 must wrap and replace tick 10 cleanly");
        helper.assertTrue(ring.capsuleCountAt(26L) == 2, "Tick 26 must retain 2 capsules");
        // Attempt stale out-of-order write for tick 10 (<= latestTick - HISTORY) must be ignored.
        ring.record(10L, singleArm);
        helper.assertTrue(ring.snapshotAt(26L) != null && ring.capsuleCountAt(26L) == 2,
                "Stale tick 10 must not clobber live tick 26 slot");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeReplicaInterpolationAndGapHandling(GameTestHelper helper) {
        StormRig rig = StormAssets.load().join();
        BlockPos origin = new BlockPos(80, 660, 160);
        Vec3 center = Vec3.atLowerCornerOf(origin);
        double radius = 100.0;
        UUID stageId = UUID.randomUUID();
        StormFrame frame = findIntersectingArmFrame(rig, origin, 30, center, radius);
        helper.assertTrue(frame != null, "Expected intersecting frame");

        UUID uid = new UUID(0x52340004L, 0x10000001L);
        FlowPath.Unit unit = orbitUnit(uid, center, radius, FlowPath.PHASE_ORBIT, null);
        long t0 = FlowPath.ingress(unit, center, radius) + 200L;
        FlowReplica replica = new FlowReplica();
        TentacleWake.Pose pose = new TentacleWake.Pose(frame, origin, 30);

        // Continuous ticks t0 -> t0+1: partial=0.5 must interpolate cleanly between t0 and t0+1.
        helper.assertTrue(replica.accept(new FlowPacket(stageId, 1L, t0, -1L, 1L, center, radius, List.of(unit), List.of()), 100L),
                "Accept t0");
        Vec3[] p0 = new Vec3[1];
        replica.draw(100L, 1.0, (id, p) -> p0[0] = p, null, pose);

        helper.assertTrue(replica.accept(new FlowPacket(stageId, 2L, t0 + 1L, 1L, 1L, center, radius, List.of(), List.of()), 101L),
                "Accept t0+1");
        Vec3[] pMid = new Vec3[1], p1 = new Vec3[1];
        replica.draw(101L, 0.5, (id, p) -> pMid[0] = p, null, pose);
        replica.draw(101L, 1.0, (id, p) -> p1[0] = p, null, pose);
        Vec3 expectedMid = p0[0].lerp(p1[0], 0.5);
        helper.assertTrue(pMid[0].distanceTo(expectedMid) < 1e-6,
                "Continuous partial=0.5 must equal lerp(from, to, 0.5)");

        // 2-tick dropped-packet gap (t0+1 -> t0+3): wake history from t0+1 MUST be retained (not wiped).
        helper.assertTrue(replica.accept(new FlowPacket(stageId, 3L, t0 + 3L, -1L, 3L, center, radius, List.of(unit), List.of()), 103L),
                "Accept t0+3 after 2-tick gap");
        helper.assertTrue(replica.wake().snapshotAt(t0 + 1L) != null,
                "1-3 tick packet gap must retain recent wake ring-buffer slot for smooth decay");

        // Mid-tick pose update on the same latest.serial must re-record wake cleanly.
        TentacleWake.Pose restPose = new TentacleWake.Pose(rig.rest(), origin, 30);
        replica.draw(103L, 1.0, (id, p) -> {}, null, pose);
        int beforeMask = replica.wake().armMaskAt(t0 + 3L);
        replica.draw(103L, 1.0, (id, p) -> {}, null, restPose);
        helper.assertTrue(replica.wake().snapshotAt(t0 + 3L) != null && beforeMask >= 0,
                "Mid-tick pose update must succeed cleanly");

        // >= 4 tick jump (t0+3 -> t0+8): wake MUST reset.
        helper.assertTrue(replica.accept(new FlowPacket(stageId, 4L, t0 + 8L, -1L, 4L, center, radius, List.of(unit), List.of()), 108L),
                "Accept t0+8 after 5-tick jump");
        helper.assertTrue(replica.wake().snapshotAt(t0 + 3L) == null && replica.wake().latestTick() == Long.MIN_VALUE,
                "Gap >= WAKE_WINDOW (4 ticks) must reset wake buffer");

        // Null-center forget must clear wake cleanly.
        replica.draw(108L, 1.0, (id, p) -> {}, null, pose);
        helper.assertTrue(replica.wake().snapshotAt(t0 + 8L) != null, "Wake recorded at t0+8");
        replica.accept(FlowPacket.hide(stageId, 5L, t0 + 9L), 109L);
        helper.assertTrue(replica.wake().latestTick() == Long.MIN_VALUE, "Null-center forget must reset wake");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 120)
    public static void tentacleWakeRingKnockdownIntegration(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(0, 8, 0));
        Vec3 center = Vec3.atCenterOf(anchor);
        double radius = 16.0;
        UUID stageId = UUID.randomUUID();
        UUID uid = new UUID(0x52340005L, 0x10000001L);

        var file = new StageSupplyFile(level, stageId);
        var ids = new StageSupplyIds(stageId);
        ids.add(file, uid);
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var unit = new FlowPath.Unit(uid, 0L, center.add(2.0, 0.0, 0.0), center, null, vis, null);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        flights.put(uid, new StageSupply.Flight(unit, anchor, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, false));
        long startClock = FlowPath.ingress(unit, center, radius) + 120L;
        file.commit(StageSupplyRecord.save(stageId, startClock, 0L, 8, ids, new StormReserve(), new CarryRack(), flights));

        var supply = new StageSupply(stageId);
        supply.load(level);
        supply.tick(level, center, radius);
        long clock = supply.time();
        Vec3 lagged = supply.laggedCenter(FlowPath.lagTicks(uid));
        Vec3 basePos = FlowPath.position(unit, lagged, radius, clock, null, null);

        TentacleCapsules snap = new TentacleCapsules();
        snap.addSynthetic(3, basePos.x - 4.0, basePos.y - 3.2, basePos.z,
                basePos.x + 4.0, basePos.y - 3.2, basePos.z, 3.0, clock);
        TentacleWake wake = new TentacleWake();
        wake.record(clock, snap);
        Vec3 wakedPos = FlowPath.position(unit, lagged, radius, clock, null, wake);
        helper.assertTrue(wakedPos.distanceTo(basePos) > 1.0, "Expected strong wake displacement before knockdown");

        List<ChunkPos> forced = new ArrayList<>();
        BlockPos dropBp = BlockPos.containing(wakedPos);
        int cx = dropBp.getX() >> 4, cz = dropBp.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }
        helper.onEachTick(() -> {
            if (!level.isPositionEntityTicking(dropBp)) return;
            try {
                // Blast at un-waked basePos with small radius 0.6 must MISS; blast at wakedPos must HIT.
                var miss = RingKnockdown.knockdownExplosion(supply, level, basePos, 0.6,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, wake);
                helper.assertTrue(miss.isEmpty(), "Blast at un-waked basePos must miss displaced unit");

                var hit = RingKnockdown.knockdownExplosion(supply, level, wakedPos, 0.8,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, wake);
                helper.assertTrue(hit.size() == 1, "Blast at wakedPos must hit displaced unit, got " + hit.size());
                helper.assertTrue(hit.getFirst().position().distanceTo(wakedPos) < 1e-4,
                        "Knocked entity must spawn at wakedPos");
                helper.assertTrue(hit.getFirst().tangentialVelocity().length() <= 1.5 + 1e-6,
                        "Cold-tick knockdown velocity must stay bounded without artificial recoil");
                helper.assertTrue(supply.flightsMap().isEmpty() && supply.placed() == 1L,
                        "Conservation check: flight removed and placed incremented");
                helper.succeed();
            } finally {
                for (Entity e : level.getEntitiesOfClass(Entity.class, AABB.ofSize(wakedPos, 4.0, 4.0, 4.0),
                        ent -> ent.getPersistentData().getLong(StageSupply.KNOCKDOWN_PROTECT_TAG) > 0)) {
                    e.discard();
                }
                for (ChunkPos cp : forced) level.setChunkForced(cp.x, cp.z, false);
            }
        });
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeZeroGcPerfBudget(GameTestHelper helper) {
        Vec3 center = new Vec3(80.0, 660.0, 160.0);
        double radius = 3000.0;
        int n = 8192;
        double[] px = new double[n], py = new double[n], pz = new double[n];
        for (int i = 0; i < n; i++) {
            double ang = (i * 2.399963229728653) % (Math.PI * 2.0);
            double r = radius * (1.02 + 0.08 * (i % 5));
            px[i] = center.x + Math.cos(ang) * r;
            py[i] = center.y + ((i % 7) - 3) * 18.0;
            pz[i] = center.z + Math.sin(ang) * r;
        }
        TentacleWake wake = new TentacleWake();
        for (long t = 100; t < 104; t++) {
            TentacleCapsules snap = new TentacleCapsules();
            for (int k = 0; k < 8; k++) {
                double r0 = 2600.0 + k * 180.0;
                snap.addSynthetic(2, center.x + r0, center.y, center.z,
                        center.x + r0 + 180.0, center.y + 10.0, center.z + 20.0, 14.0, t);
                snap.addSynthetic(3, center.x - r0, center.y, center.z,
                        center.x - r0 - 180.0, center.y - 10.0, center.z - 20.0, 14.0, t);
            }
            wake.record(t, snap);
        }
        double[] out = new double[3];
        for (int w = 0; w < 20; w++) {
            for (int i = 0; i < n; i++) wake.displace(px[i], py[i], pz[i], center.x, center.y, center.z, 103L, out);
        }
        long startNs = System.nanoTime();
        int hits = 0;
        for (int iter = 0; iter < 50; iter++) {
            for (int i = 0; i < n; i++) {
                if (wake.displace(px[i], py[i], pz[i], center.x, center.y, center.z, 103L, out)) hits++;
            }
        }
        double avgMs = (System.nanoTime() - startNs) / 50.0 / 1_000_000.0;
        LOG.info("R4_1_PERF_8192 avgMs={} hitsPerTick={}", String.format(java.util.Locale.ROOT, "%.3f", avgMs), hits / 50);
        helper.assertTrue(hits > 0, "Perf test must exercise >0 actual capsule wake hits");
        helper.assertTrue(avgMs < 5.0, "8192-unit wake kernel too slow: " + avgMs + " ms/tick");
        helper.succeed();
    }
}
