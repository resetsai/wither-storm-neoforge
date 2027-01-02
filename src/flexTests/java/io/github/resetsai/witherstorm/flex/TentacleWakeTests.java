package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.ArmDirector;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.slf4j.Logger;

/**
 * R4-1 Tentacle Wake GameTests:
 * 1. Broad-phase 13-arm culling, outer-arm capsule sampling, scale invariance, and null/NaN safety.
 * 2. Bounded 2-3 block repulsion, zero hard-clip, monotonic 4-tick settle, and zero-alloc fast path.
 * 3. Strict phase isolation (PHASE_ORBIT only; exact zero on REPAIR_DIRECT/RECALL/LINED_DEFLECT/OVERCAP_SHRED/ascent).
 * 4. Server-client bit-identical parity via FlowReplica + StormShadow double-draw safety (non-vacuous displaced hits).
 * 5. Multi-arm overlap accumulation, current-tick clearance priority (#3), deep penetration decay (#7), 16-tick wraparound.
 * 6. FlowReplica authoritative-tick capture on skipped frames (#1), PoseClock non-jitter anchor (#2), null-pose invalidation (#6).
 * 7. StormPaths float-quantization round-trip parity (#5) and real FlowPath.position 0-extra-byte allocation parity (#4).
 * 8. RingKnockdown integration under active wake + strict 8,192-unit <=0.50ms/tick server & 0-alloc perf budget (#8).
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TentacleWakeTests {
    private static final Logger LOG = LogUtils.getLogger();

    private TentacleWakeTests() {}

    private static com.sun.management.ThreadMXBean threadAllocBean() {
        var bean = ManagementFactory.getThreadMXBean();
        if (bean instanceof com.sun.management.ThreadMXBean sun && sun.isThreadAllocatedMemorySupported()) {
            if (!sun.isThreadAllocatedMemoryEnabled()) sun.setThreadAllocatedMemoryEnabled(true);
            return sun;
        }
        return null;
    }

    private static long measureAllocBytes(com.sun.management.ThreadMXBean bean, Runnable work) {
        long before = bean.getCurrentThreadAllocatedBytes();
        work.run();
        return bean.getCurrentThreadAllocatedBytes() - before;
    }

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

        int innerMask = ~((1 << 2) | (1 << 3));
        TentacleCapsules caps = new TentacleCapsules();
        int restCount = caps.sample(rig.rest(), origin, 1, center, rFull, 10L);
        helper.assertTrue(restCount <= 16 && (caps.armMask() & innerMask) == 0,
                "Rest pose must cull all inner arms and emit <=16 outer capsules, got count=" + restCount + " mask=" + caps.armMask());
        int farCount = caps.sample(rig.rest(), origin, 1, center, rFull * 2.0, 10L);
        helper.assertTrue(farCount == 0 && caps.armsIntersecting() == 0,
                "Expected 0 intersecting capsules when all arms stay inside 0.90*R, got " + farCount);

        helper.assertTrue(caps.sample(null, origin, 1, center, rFull, 11L) == 0, "Null frame must return 0");
        helper.assertTrue(caps.sample(rig.rest(), origin, 0, center, rFull, 12L) == 0, "Zero divisor must return 0");
        helper.assertTrue(caps.sample(rig.rest(), origin, 1, center, Double.NaN, 13L) == 0, "NaN radius must return 0");
        helper.assertTrue(caps.outsideBounds(Double.NaN, 0, 0, 2.5), "NaN coord must be rejected by outsideBounds");

        StormFrame active = findIntersectingArmFrame(rig, origin, 1, center, rFull);
        helper.assertTrue(active != null, "Expected at least one authored StormScore beat to intersect 0.90*R");
        int nFull = caps.sample(active, origin, 1, center, rFull, 20L);
        helper.assertTrue(nFull >= 1 && nFull <= 16,
                "Expected 1..16 outer-arm capsules at 1:1, got " + nFull);
        helper.assertTrue((caps.armMask() & innerMask) == 0,
                "Inner arms should be culled by 0.90*R broad phase, mask=" + Integer.toBinaryString(caps.armMask()));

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
        helper.assertTrue(d[0] > d[1] && d[1] > d[2] && d[2] > d[3] && d[3] > 0.0 && d[4] == 0.0,
                String.format(Locale.ROOT, "Expected strict 4-tick monotonic decay, got %.4f -> %.4f -> %.4f -> %.4f -> %.4f",
                        d[0], d[1], d[2], d[3], d[4]));

        Vec3 farPos = basePos.add(50.0, 0.0, 50.0);
        helper.assertTrue(wake.displace(farPos, center, tick) == farPos,
                "Far point must return identical Vec3 reference with zero allocation");
        Vec3 nanPos = new Vec3(Double.NaN, 0.0, 0.0);
        helper.assertTrue(wake.displace(nanPos, center, tick) == nanPos,
                "NaN Vec3 must return identical reference without throwing");

        Vec3 insidePos = capCenter.add(0.0, capR - 0.6, 0.0);
        Vec3 pushed = wake.displace(insidePos, center, tick);
        helper.assertTrue(pushed.distanceTo(insidePos) <= TentacleWake.MAX_DISPLACEMENT + 1e-6,
                "Penetration push must stay <= MAX_DISPLACEMENT");
        helper.assertTrue(snap.minSurfaceGap(pushed.x, pushed.y, pushed.z) >= 2.4 - 1e-6,
                "Normal-preserving tangent clamp must keep full 3.0 normal push (gap >= 2.4), got "
                        + snap.minSurfaceGap(pushed.x, pushed.y, pushed.z));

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

        Vec3 orbitWithWake = FlowPath.position(orbit, center, radius, tick, null, wake);
        helper.assertTrue(orbitWithWake.distanceTo(baseOrbit) > 0.5,
                "PHASE_ORBIT unit must be displaced by intersecting wake");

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

        // Finding #6: Passing null wakePose on the SAME serial MUST invalidate cached displaced endpoints
        // and produce exact zero residual offset vs wake==null!
        Map<UUID, Vec3> nullPass = new HashMap<>();
        int drawnNull = replica.draw(1000L, 1.0, (id, pos) -> nullPass.put(id, pos), null, null);
        helper.assertTrue(drawnNull == units.size(), "Null wakePose draw must succeed cleanly");
        for (var u : units) {
            Vec3 base = FlowPath.position(u, center, radius, tick, null, null);
            helper.assertTrue(base.equals(nullPass.get(u.id())),
                    "Finding #6: null wakePose on same serial must clear displaced cache for " + u.id());
        }
        // Next tick with null wakePose MUST also stay exact zero residual offset.
        FlowPacket pktNext = new FlowPacket(stageId, 2L, tick + 1L, 1L, 1L, center, radius, List.of(), List.of());
        helper.assertTrue(replica.accept(pktNext, 1001L), "Accept next tick");
        Map<UUID, Vec3> nextNullPass = new HashMap<>();
        replica.draw(1001L, 1.0, (id, pos) -> nextNullPass.put(id, pos), null, null);
        for (var u : units) {
            Vec3 baseNext = FlowPath.position(u, center, radius, tick + 1L, null, null);
            helper.assertTrue(baseNext.equals(nextNullPass.get(u.id())),
                    "Finding #6: null wakePose on next tick must not consume stale wake snapshots");
        }
        LOG.info("R4_1_PARITY capsules={} displacedUnits={}/{}", capCount, displacedCount, units.size());
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeClearanceAndDeepPenetrationDecay(GameTestHelper helper) {
        Vec3 center = Vec3.ZERO;
        Vec3 p = new Vec3(100.0, 0.0, 0.0);

        // Finding #3a: t-1 Z-axis capsule at x=110, t capsule at x=88.75, r=10, p=(100,0,0) (gap0=+1.25).
        TentacleCapsules prev = new TentacleCapsules();
        prev.addSynthetic(2, 110.0, 0.0, -20.0, 110.0, 0.0, 20.0, 10.0, 10L);
        TentacleCapsules curr = new TentacleCapsules();
        curr.addSynthetic(2, 88.75, 0.0, -20.0, 88.75, 0.0, 20.0, 10.0, 11L);
        TentacleWake w3 = new TentacleWake();
        w3.record(10L, prev);
        w3.record(11L, curr);
        Vec3 out = w3.displace(p, center, 11L);
        double gap = curr.minSurfaceGap(out.x, out.y, out.z);
        helper.assertTrue(gap >= 1.25 - 1e-6,
                "Finding #3a: current-tick contact must win; minSurfaceGap must be >= 1.25, got " + gap);

        // Finding #3b: snap0 outside WAKE_MARGIN (x=87.4, gap0=+2.60) while t-1 pushes -X -> must project out inward push.
        TentacleCapsules currFar = new TentacleCapsules();
        currFar.addSynthetic(2, 87.4, 0.0, -20.0, 87.4, 0.0, 20.0, 10.0, 11L);
        TentacleWake w3b = new TentacleWake();
        w3b.record(10L, prev);
        w3b.record(11L, currFar);
        Vec3 outFar = w3b.displace(p, center, 11L);
        double gapFar = currFar.minSurfaceGap(outFar.x, outFar.y, outFar.z);
        helper.assertTrue(gapFar >= 2.60 - 1e-6,
                "Finding #3b: historical offset must not reduce snap0 clearance below 2.60, got " + gapFar);

        // Finding #7: r=50, 4 blocks from axis, 1 snapshot -> strictly monotonic 3.0 -> 1.6875 -> 0.75 -> 0.1875 -> 0.0.
        TentacleCapsules deep = new TentacleCapsules();
        deep.addSynthetic(3, 100.0, 0.0, -20.0, 100.0, 0.0, 20.0, 50.0, 10L);
        TentacleWake w7 = new TentacleWake();
        w7.record(10L, deep);
        Vec3 pDeep = new Vec3(104.0, 0.0, 0.0);
        double[] expected = {3.0, 1.6875, 0.75, 0.1875, 0.0};
        for (int age = 0; age < expected.length; age++) {
            double actual = w7.displace(pDeep, center, 10L + age).distanceTo(pDeep);
            helper.assertTrue(Math.abs(actual - expected[age]) <= 1e-6,
                    "Finding #7 age=" + age + ": expected " + expected[age] + ", got " + actual);
        }
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeMultiArmOverlapAndRingWraparound(GameTestHelper helper) {
        Vec3 center = new Vec3(0.0, 660.0, 0.0);
        Vec3 pos = new Vec3(100.0, 660.0, 0.0);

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

        TentacleWake ring = new TentacleWake();
        ring.record(10L, singleArm);
        helper.assertTrue(ring.snapshotAt(10L) != null, "Tick 10 must be present");
        ring.record(26L, dualArm);
        helper.assertTrue(ring.snapshotAt(10L) == null && ring.snapshotAt(26L) != null,
                "Tick 26 must wrap and replace tick 10 cleanly");
        helper.assertTrue(ring.capsuleCountAt(26L) == 2, "Tick 26 must retain 2 capsules");
        ring.record(10L, singleArm);
        helper.assertTrue(ring.snapshotAt(26L) != null && ring.capsuleCountAt(26L) == 2,
                "Stale tick 10 must not clobber live tick 26 slot");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeReplicaSkippedDrawAndClockParity(GameTestHelper helper) {
        StormRig rig = StormAssets.load().join();
        BlockPos probeOrigin = new BlockPos(80, 660, 160);
        Vec3 center = Vec3.atLowerCornerOf(probeOrigin);
        double radius = 100.0;
        UUID stageId = UUID.randomUUID();
        StormFrame hitFrame = findIntersectingArmFrame(rig, probeOrigin, 30, center, radius);
        helper.assertTrue(hitFrame != null, "Expected intersecting frame");

        TentacleCapsules probe = new TentacleCapsules();
        int probeCount = probe.sample(hitFrame, probeOrigin, 30, center, radius, 0L);
        int lastIdx = probeCount - 1;
        Vec3 capOff = new Vec3(
                0.5 * (probe.ax[lastIdx] + probe.bx[lastIdx]) - probeOrigin.getX(),
                0.5 * (probe.ay[lastIdx] + probe.by[lastIdx]) - probeOrigin.getY(),
                0.5 * (probe.az[lastIdx] + probe.bz[lastIdx]) - probeOrigin.getZ());

        UUID uid = new UUID(0x52340004L, 0x10000001L);
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        FlowPath.Unit unit = new FlowPath.Unit(uid, 0L, center.add(12.0, -8.0, 4.0), null, null, vis, null);
        long t0 = FlowPath.ingress(unit, center, radius) + 200L;
        Vec3 pAtT0 = FlowPath.position(unit, center, radius, t0, null, null);
        BlockPos hitOrigin = BlockPos.containing(pAtT0.subtract(capOff));
        BlockPos farOrigin = hitOrigin.offset(0, 500, 0); // No contact on t0+1

        TentacleWake.Pose poseHit = new TentacleWake.Pose(hitFrame, hitOrigin, 30);
        TentacleWake.Pose poseMiss = new TentacleWake.Pose(hitFrame, farOrigin, 30);
        FlowReplica.WakePoseLookup lookup = (id, ft) -> ft == t0 ? poseHit : poseMiss;

        // Finding #1: Control draws on t0 AND t0+1; Skipped accepts t0 & t0+1 without drawing t0!
        FlowReplica control = new FlowReplica();
        FlowReplica skipped = new FlowReplica();
        FlowPacket pkt0 = new FlowPacket(stageId, 1L, t0, -1L, 1L, center, radius, List.of(unit), List.of());
        FlowPacket pkt1 = new FlowPacket(stageId, 2L, t0 + 1L, 1L, 1L, center, radius, List.of(), List.of());

        helper.assertTrue(control.accept(pkt0, 100L, lookup), "control accept t0");
        control.draw(100L, 1.0, (id, p) -> {}, null, poseHit);
        helper.assertTrue(control.accept(pkt1, 101L, lookup), "control accept t0+1");
        Vec3[] ctrlPos = new Vec3[1];
        control.draw(101L, 1.0, (id, p) -> ctrlPos[0] = p, null, poseMiss);

        helper.assertTrue(skipped.accept(pkt0, 100L, lookup), "skipped accept t0");
        // Intentionally skip draw() on t0!
        helper.assertTrue(skipped.accept(pkt1, 101L, lookup), "skipped accept t0+1");
        Vec3[] skipPos = new Vec3[1];
        skipped.draw(101L, 1.0, (id, p) -> skipPos[0] = p, null, poseMiss);

        Vec3 baseT1 = FlowPath.position(unit, center, radius, t0 + 1L, null, null);
        helper.assertTrue(ctrlPos[0].distanceTo(baseT1) > 0.25,
                "Control must experience decaying wake from t0 on t0+1");
        helper.assertTrue(skipPos[0].distanceTo(ctrlPos[0]) <= 1e-6,
                "Finding #1: Skipping draw on t0 must preserve exact t0 wake decay on t0+1, diff="
                        + skipPos[0].distanceTo(ctrlPos[0]));

        // Finding #2: PoseClock advances deterministically on flowTick even when packets arrive on the SAME client tick.
        TentacleWake.PoseClock clock = new TentacleWake.PoseClock();
        Object pktTokenA = new Object();
        Object pktTokenB = new Object();
        long pt0 = clock.resolve(stageId, pktTokenA, StormPacket.Mode.LIVE, false, 1000L, 500L);
        long pt1 = clock.resolve(stageId, pktTokenA, StormPacket.Mode.LIVE, false, 1000L, 501L);
        long pt2 = clock.resolve(stageId, pktTokenA, StormPacket.Mode.LIVE, false, 1000L, 502L);
        helper.assertTrue(pt0 == 1000L && pt1 == 1001L && pt2 == 1002L,
                "Finding #2: non-liveUpdates PoseClock must advance with flowTick regardless of arrival jitter");
        // Refresh with new StormPacket re-anchors cleanly; BIND returns 0; liveUpdates returns serverTime.
        long ptRefresh = clock.resolve(stageId, pktTokenB, StormPacket.Mode.LIVE, false, 1040L, 540L);
        helper.assertTrue(ptRefresh == 1040L, "New StormPacket must re-anchor PoseClock");
        helper.assertTrue(clock.resolve(stageId, pktTokenB, StormPacket.Mode.BIND, false, 1040L, 541L) == 0L,
                "BIND mode must resolve to 0");
        helper.assertTrue(clock.resolve(stageId, pktTokenB, StormPacket.Mode.LIVE, true, 1045L, 545L) == 1045L,
                "liveUpdates must resolve directly to serverTime");

        // Continuous partial=0.5 interpolation, 2-tick gap retention, >=4 tick jump reset, and forget().
        FlowReplica replica = new FlowReplica();
        helper.assertTrue(replica.accept(pkt0, 100L, lookup), "Accept t0");
        Vec3[] p0 = new Vec3[1];
        replica.draw(100L, 1.0, (id, p) -> p0[0] = p, null, poseHit);
        helper.assertTrue(replica.accept(pkt1, 101L, lookup), "Accept t0+1");
        Vec3[] pMid = new Vec3[1], p1 = new Vec3[1];
        replica.draw(101L, 0.5, (id, p) -> pMid[0] = p, null, poseMiss);
        replica.draw(101L, 1.0, (id, p) -> p1[0] = p, null, poseMiss);
        helper.assertTrue(pMid[0].distanceTo(p0[0].lerp(p1[0], 0.5)) < 1e-6,
                "Continuous partial=0.5 must equal lerp(from, to, 0.5)");

        helper.assertTrue(replica.accept(new FlowPacket(stageId, 3L, t0 + 3L, -1L, 3L, center, radius, List.of(unit), List.of()), 103L),
                "Accept t0+3 after 2-tick gap");
        helper.assertTrue(replica.wake().snapshotAt(t0 + 1L) != null,
                "1-3 tick packet gap must retain recent wake ring-buffer slot");

        helper.assertTrue(replica.accept(new FlowPacket(stageId, 4L, t0 + 8L, -1L, 4L, center, radius, List.of(unit), List.of()), 108L),
                "Accept t0+8 after 5-tick jump");
        helper.assertTrue(replica.wake().snapshotAt(t0 + 3L) == null && replica.wake().latestTick() == Long.MIN_VALUE,
                "Gap >= WAKE_WINDOW (4 ticks) must reset wake buffer");

        replica.draw(108L, 1.0, (id, p) -> {}, null, poseHit);
        helper.assertTrue(replica.wake().snapshotAt(t0 + 8L) != null, "Wake recorded at t0+8");
        replica.accept(FlowPacket.hide(stageId, 5L, t0 + 9L), 109L);
        helper.assertTrue(replica.wake().latestTick() == Long.MIN_VALUE, "Null-center forget must reset wake");
        helper.succeed();
    }

    @GameTest(template = "joint", batch = "r41Wake", timeoutTicks = 200)
    public static void tentacleWakeQuantizationAndFlowPathAllocParity(GameTestHelper helper) {
        // Finding #5: Controlled-arm server quantization vs client float-wire StormPaths round-trip parity (<= 1e-6).
        StormRig rig = StormAssets.load().join();
        var armG3 = rig.arm(3);
        int root = armG3.root();
        int last = armG3.last();
        Vector3dc[][] rawPaths = new Vector3dc[21][];
        Vector3dc[][] wirePaths = new Vector3dc[21][];
        rawPaths[3] = new Vector3dc[last + 1];
        wirePaths[3] = new Vector3dc[last + 1];
        for (int i = 0; i <= last; i++) {
            var base = armG3.point(i);
            // Perturb controlled stations by a tiny sub-ULP-exceeding offset that preserves ArmDirector.validate (±4%)
            // while forcing genuine double -> float32 quantization loss matching StormPaths.java:51-65.
            double x = i > root ? base.x() + 0.00013 : base.x();
            double y = i > root ? base.y() + 0.00017 : base.y();
            double z = i > root ? base.z() - 0.00011 : base.z();
            rawPaths[3][i] = new Vector3d(x, y, z);
            // Simulate StormPaths.java:51-65 float wire encode/decode (writeFloat -> readFloat)
            wirePaths[3][i] = i > root
                    ? new Vector3d((float) x, (float) y, (float) z)
                    : new Vector3d(base.x(), base.y(), base.z());
        }
        helper.assertTrue(rawPaths[3][last].x() != wirePaths[3][last].x(),
                "Test setup must trigger genuine double->float quantization difference");
        var cue = new StormScore.Cue(StormScore.Beat.IDLE, 0, 1, 0, 0, -1, 0L);
        StormFrame serverFrame = rig.frame(StormScore.sample(0, cue), ArmDirector.interpolate(rawPaths, rawPaths, 1.0));
        StormFrame clientFrame = rig.frame(StormScore.sample(0, cue), ArmDirector.interpolate(wirePaths, wirePaths, 1.0));

        BlockPos origin = BlockPos.ZERO;
        Vec3 center = Vec3.ZERO;
        double radius = 3000.0;
        TentacleWake serverWake = new TentacleWake();
        TentacleWake clientWake = new TentacleWake();
        int sc = serverWake.record(10L, serverFrame, origin, 1, center, radius, 1 << 3);
        int cc = clientWake.record(10L, clientFrame, origin, 1, center, radius, 0);
        helper.assertTrue(sc > 0 && sc == cc, "Quantized server and wire-decoded client must emit identical capsule counts");

        var sSnap = serverWake.snapshotAt(10L);
        Vec3 probePt = new Vec3(sSnap.bx[sc - 1] + sSnap.radius[sc - 1] + 1.25, sSnap.by[sc - 1], sSnap.bz[sc - 1]);
        Vec3 sOut = serverWake.displace(probePt, center, 10L);
        Vec3 cOut = clientWake.displace(probePt, center, 10L);
        helper.assertTrue(sOut.distanceTo(probePt) > 0.5, "Probe point must be displaced by controlled arm");
        helper.assertTrue(sOut.distanceTo(cOut) <= 1e-6,
                "Finding #5: Server quantized wake must match float-wire client wake within 1e-6, diff=" + sOut.distanceTo(cOut));

        // Finding #4: Real FlowPath.position allocation-bytes parity (hit & far == 0 extra bytes vs wake==null).
        var allocBean = threadAllocBean();
        helper.assertTrue(allocBean != null, "JDK 21 ThreadMXBean allocation tracking must be supported");
        Vec3 ringCenter = new Vec3(80.0, 660.0, 160.0);
        double ringR = 100.0;
        FlowPath.Unit unit = orbitUnit(new UUID(0x52340008L, 0x10000001L), ringCenter, ringR, FlowPath.PHASE_ORBIT, null);
        long tick = FlowPath.ingress(unit, ringCenter, ringR) + 200L;
        Vec3 basePos = FlowPath.position(unit, ringCenter, ringR, tick, null, null);

        TentacleCapsules hitSnap = new TentacleCapsules();
        hitSnap.addSynthetic(3, basePos.x - 10.0, basePos.y - 3.4, basePos.z,
                basePos.x + 10.0, basePos.y - 3.4, basePos.z, 3.0, tick);
        TentacleWake hitWake = new TentacleWake();
        hitWake.record(tick, hitSnap);

        TentacleCapsules farSnap = new TentacleCapsules();
        farSnap.addSynthetic(3, basePos.x + 500.0, basePos.y, basePos.z,
                basePos.x + 520.0, basePos.y, basePos.z, 3.0, tick);
        TentacleWake farWake = new TentacleWake();
        farWake.record(tick, farSnap);

        double sink = 0.0;
        for (int w = 0; w < 2000; w++) {
            sink += FlowPath.position(unit, ringCenter, ringR, tick, null, null).x;
            sink += FlowPath.position(unit, ringCenter, ringR, tick, null, hitWake).x;
            sink += FlowPath.position(unit, ringCenter, ringR, tick, null, farWake).x;
        }
        helper.assertTrue(Double.isFinite(sink), "Warmup sink must be finite");

        final int iters = 1024;
        long withoutWake = measureAllocBytes(allocBean, () -> {
            for (int i = 0; i < iters; i++) FlowPath.position(unit, ringCenter, ringR, tick, null, null);
        });
        long withHit = measureAllocBytes(allocBean, () -> {
            for (int i = 0; i < iters; i++) FlowPath.position(unit, ringCenter, ringR, tick, null, hitWake);
        });
        long withFar = measureAllocBytes(allocBean, () -> {
            for (int i = 0; i < iters; i++) FlowPath.position(unit, ringCenter, ringR, tick, null, farWake);
        });
        LOG.info("R4_1_ALLOC_PARITY without={} withHit={} withFar={}", withoutWake, withHit, withFar);
        helper.assertTrue(withHit - withoutWake <= 0L,
                "Finding #4: FlowPath.position with hitting wake must add 0 extra bytes, delta=" + (withHit - withoutWake));
        helper.assertTrue(withFar - withoutWake <= 0L,
                "Finding #4: FlowPath.position with far wake must add 0 extra bytes, delta=" + (withFar - withoutWake));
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
        // Warmup 100 full 8,192-unit ticks for C2 stabilization.
        for (int w = 0; w < 100; w++) {
            for (int i = 0; i < n; i++) wake.displaceInto(px[i], py[i], pz[i], center.x, center.y, center.z, 103L);
        }
        double[] tickMs = new double[50];
        int hits = 0;
        for (int iter = 0; iter < 50; iter++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                if (wake.displaceInto(px[i], py[i], pz[i], center.x, center.y, center.z, 103L)) hits++;
            }
            tickMs[iter] = (System.nanoTime() - t0) / 1_000_000.0;
        }
        Arrays.sort(tickMs);
        double medianMs = 0.5 * (tickMs[24] + tickMs[25]);
        double trimmedSum = 0.0;
        for (int i = 5; i < 45; i++) trimmedSum += tickMs[i];
        double trimmedMeanMs = trimmedSum / 40.0;

        var allocBean = threadAllocBean();
        helper.assertTrue(allocBean != null, "JDK 21 ThreadMXBean allocated-memory reporting must be supported");
        long kernelAlloc = measureAllocBytes(allocBean, () -> {
            for (int i = 0; i < n; i++) wake.displaceInto(px[i], py[i], pz[i], center.x, center.y, center.z, 103L);
        });

        LOG.info("R4_1_PERF_8192 medianMs={} trimmedMeanMs={} kernelAllocBytes={} hitsPerTick={}",
                String.format(Locale.ROOT, "%.3f", medianMs),
                String.format(Locale.ROOT, "%.3f", trimmedMeanMs),
                kernelAlloc, hits / 50);
        helper.assertTrue(hits > 0, "Perf test must exercise >0 actual capsule wake hits");
        helper.assertTrue(medianMs < 0.50,
                "Finding #8: Server 8192-unit wake kernel median exceeded 0.50 ms/tick budget: " + medianMs + " ms");
        helper.assertTrue(trimmedMeanMs < 0.50,
                "Finding #8: Server 8192-unit wake kernel trimmed mean exceeded 0.50 ms/tick budget: " + trimmedMeanMs + " ms");
        helper.assertTrue(kernelAlloc == 0L,
                "Finding #8: Raw wake kernel must allocate 0 bytes across 8192 units, got " + kernelAlloc);
        helper.succeed();
    }
}
