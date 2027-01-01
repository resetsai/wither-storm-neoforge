package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Vector3d;

/** Dedicated GameTests for R3-3: flow4 wire protocol, in-place updated deltas, RepairArc C1/standoff, and FlowSparks. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class Flow4RepairArcTests {
    private static final UUID STAGE_ID = UUID.fromString("44444444-3333-4444-8888-000000000333");
    private static final Vec3 CENTER = new Vec3(80.0, 720.0, 160.0);
    private static final double RADIUS = 180.0;
    private static final long TICK = 40_000L;

    private Flow4RepairArcTests() {}

    private static RegistryFriendlyByteBuf buf(GameTestHelper h) {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
    }

    private static FlowPath.Unit orbitUnit(int idx, short visual, FlowPath.Target target) {
        var id = new UUID(0x464C4F5734000000L ^ idx, 0x1000000000000000L | idx);
        var src = new Vec3(CENTER.x + 12.5 + (idx % 16), CENTER.y - 4.5, CENTER.z + 8.5 + (idx / 16));
        return new FlowPath.Unit(id, TICK - 300L, src, CENTER, null, visual, target);
    }

    private static void assertReject(GameTestHelper h, Runnable action, String label) {
        try {
            action.run();
        } catch (DecoderException | IllegalArgumentException expected) {
            return;
        }
        h.fail("Expected rejection for: " + label);
    }

    @GameTest(batch = "r33Wire", template = "joint")
    public static void orbitUnitZeroExtraOverheadVsFlow3(GameTestHelper h) {
        var b = buf(h);
        try {
            var plain = orbitUnit(1, (short) 0, null);
            var pktPlain = new FlowPacket(STAGE_ID, 1, TICK, -1, 1, CENTER, RADIUS, List.of(plain), List.of());
            FlowPacket.CODEC.encode(b, pktPlain);
            int plainLen = b.readableBytes();
            var decPlain = FlowPacket.CODEC.decode(b);
            h.assertTrue(decPlain.equals(pktPlain) && b.readableBytes() == 0,
                    "Plain orbit unit must round-trip cleanly with zero trailing bytes");

            // Visual metadata (!= 0) must still add strictly +2 B, and orbit target == null adds +0 B.
            short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 4);
            var withVis = orbitUnit(1, vis, null);
            var pktVis = new FlowPacket(STAGE_ID, 1, TICK, -1, 1, CENTER, RADIUS, List.of(withVis), List.of());
            b.clear();
            FlowPacket.CODEC.encode(b, pktVis);
            int visLen = b.readableBytes();
            var decVis = FlowPacket.CODEC.decode(b);
            h.assertTrue(visLen == plainLen + 2 && decVis.equals(pktVis) && b.readableBytes() == 0,
                    "Orbit unit with visual must add exactly +2 B and 0 B target overhead");
            LogUtils.getLogger().info("R33_ORBIT_WIRE_OK plain={} vis={} delta={}", plainLen, visLen, visLen - plainLen);
        } finally {
            b.release();
        }
        h.succeed();
    }

    @GameTest(batch = "r33Wire", template = "joint")
    public static void targetPayloadSizeAndRoundTripByMode(GameTestHelper h) {
        var b = buf(h);
        try {
            int[] phases = {FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PHASE_REPAIR_RECALL, FlowPath.PHASE_LINED_DEFLECT};
            int[] modes = {FlowPath.Target.MODE_REPAIR, FlowPath.Target.MODE_REPAIR, FlowPath.Target.MODE_DEFLECT};
            BlockPos[] targets = {
                    new BlockPos(92, 728, 174),   // small offset <= 63 -> 6 B
                    new BlockPos(480, 910, 520),  // 1:1 storm offset 64..8191 -> 9 B
                    new BlockPos(-120, 610, 340)  // 1:1 storm offset + deflect -> 9 B
            };
            Direction[] faces = {Direction.EAST, Direction.UP, Direction.NORTH};
            int[] durations = {40, 80, 140}; // 140 exercises 2-byte VarInt -> 10 B

            for (int i = 0; i < phases.length; i++) {
                short vis = FlowPath.packVisual(phases[i], FlowPath.PALETTE_STORM, 0);
                var baseUnit = orbitUnit(10 + i, vis, null);
                var basePkt = new FlowPacket(STAGE_ID, 2 + i, TICK, -1, 2 + i, CENTER, RADIUS, List.of(baseUnit), List.of());
                b.clear();
                FlowPacket.CODEC.encode(b, basePkt);
                int baseLen = b.readableBytes();

                var tgt = new FlowPath.Target(targets[i], TICK - 12L, durations[i], faces[i], modes[i]);
                var tgtUnit = orbitUnit(10 + i, vis, tgt);
                var tgtPkt = new FlowPacket(STAGE_ID, 2 + i, TICK, -1, 2 + i, CENTER, RADIUS, List.of(tgtUnit), List.of());
                b.clear();
                FlowPacket.CODEC.encode(b, tgtPkt);
                int tgtLen = b.readableBytes();
                int extra = tgtLen - baseLen;
                var decoded = FlowPacket.CODEC.decode(b);
                h.assertTrue(extra >= 6 && extra <= 10,
                        "Expected 6-10 B target overhead for case " + i + ", got " + extra);
                h.assertTrue(decoded.equals(tgtPkt) && b.readableBytes() == 0,
                        "Targeted flow4 unit round-trip mismatch for case " + i);
                h.assertTrue(decoded.added().getFirst().target().equals(tgt),
                        "Decoded FlowPath.Target mismatch for case " + i);
            }
            LogUtils.getLogger().info("R33_TARGET_WIRE_OK modes=3 overhead=6..10B");
        } finally {
            b.release();
        }
        h.succeed();
    }

    @GameTest(batch = "r33Delta", template = "joint")
    public static void inPlaceUpdatedReplacesTwoStepDeltaAndBoundary256Vs257(GameTestHelper h) {
        var world = h.getLevel();
        var viewer = PlayerFixture.make(world, "R33Delta");
        viewer.setPos(CENTER);
        var audience = List.of(viewer);
        var sent = new ArrayList<FlowPacket>();
        var replica = new FlowReplica();
        var b = buf(h);
        try {
            var feed = new FlowBroadcast((p, pkt) -> {
                b.clear();
                FlowPacket.CODEC.encode(b, pkt);
                var decoded = FlowPacket.CODEC.decode(b);
                h.assertTrue(b.readableBytes() == 0, "Unconsumed bytes in flow4 broadcast");
                sent.add(decoded);
            });
            var roster = new ArrayList<FlowPath.Unit>(600);
            short orbVis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
            for (int i = 0; i < 600; i++) roster.add(orbitUnit(i, orbVis, null));
            feed.publish(world, STAGE_ID, CENTER, RADIUS, TICK, roster, audience);
            h.assertTrue(sent.size() == 1 && replica.accept(sent.removeFirst(), TICK), "Baseline 600 rejected");

            // Exact threshold 256 -> single-packet in-place updated delta
            short repVis = FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STORM, 0);
            var tgt = new FlowPath.Target(new BlockPos(96, 730, 170), TICK + 1, 40, Direction.UP, FlowPath.Target.MODE_REPAIR);
            var at256 = new ArrayList<FlowPath.Unit>(roster);
            for (int i = 0; i < 256; i++) at256.set(i, orbitUnit(i, repVis, tgt));
            feed.publish(world, STAGE_ID, CENTER, RADIUS, TICK + 1, at256, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() >= 0 && sent.getFirst().updated().size() == 256
                    && sent.getFirst().added().isEmpty() && sent.getFirst().removed().isEmpty(),
                    "Expected 1 flow4 delta packet with updated=256");
            h.assertTrue(replica.accept(sent.removeFirst(), TICK + 1), "Replica rejected updated=256 delta");

            // 257 (> DELTA_REPLACE_THRESHOLD) -> full snapshot fallback
            var at257 = new ArrayList<FlowPath.Unit>(at256);
            for (int i = 256; i < 513; i++) at257.set(i, orbitUnit(i, repVis, tgt));
            feed.publish(world, STAGE_ID, CENTER, RADIUS, TICK + 2, at257, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 600
                    && sent.getFirst().updated().isEmpty(),
                    "Expected full snapshot fallback at modified=257");
            h.assertTrue(replica.accept(sent.removeFirst(), TICK + 2), "Replica rejected fallback snapshot");
            LogUtils.getLogger().info("R33_DELTA_256_257_OK");
        } finally {
            b.release();
        }
        h.succeed();
    }

    @GameTest(batch = "r33Reject", template = "joint")
    public static void failClosedDecodeRejectsTamperedPackets(GameTestHelper h) {
        var b = buf(h);
        try {
            short vis = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STORM, 0);
            var u1 = orbitUnit(1, vis, new FlowPath.Target(
                    new BlockPos(90, 725, 165), TICK - 5L, 40, Direction.SOUTH, FlowPath.Target.MODE_DEFLECT));

            // 1. Overlapping UUID across added & updated rejected in constructor
            assertReject(h, () -> new FlowPacket(STAGE_ID, 2, TICK, 1, 2, CENTER, RADIUS,
                    List.of(u1), List.of(), List.of(u1)), "overlap added/updated");
            // 2. Full snapshot with non-empty updated rejected
            assertReject(h, () -> new FlowPacket(STAGE_ID, 2, TICK, -1, 2, CENTER, RADIUS,
                    List.of(), List.of(), List.of(u1)), "full snapshot with updated");
            // 3. Invalid target duration <= 0 and > MAX_DURATION
            assertReject(h, () -> new FlowPath.Target(new BlockPos(90, 725, 165), TICK, 0, Direction.UP, 0),
                    "duration=0");
            assertReject(h, () -> new FlowPath.Target(new BlockPos(90, 725, 165), TICK, FlowPath.Target.MAX_DURATION + 1,
                    Direction.UP, 0), "duration>MAX");

            // 4. Tampered faceMode (invalid face=6 and reserved high bit 0x10)
            var validPkt = new FlowPacket(STAGE_ID, 2, TICK, 1, 2, CENTER, RADIUS, List.of(), List.of(), List.of(u1));
            FlowPacket.CODEC.encode(b, validPkt);
            int lastIdx = b.writerIndex() - 1;
            byte origFm = b.getByte(lastIdx);
            b.setByte(lastIdx, 6);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "face=6");
            b.setByte(lastIdx, 0x10);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "reserved faceMode bit");
            b.setByte(lastIdx, origFm);

            // 5. Invalid kind byte (kind=3) and kind=2 with updatedCount=0
            b.clear();
            b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(3);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "kind=3");

            b.clear();
            b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(2)
                    .writeVarLong(2).writeVarLong(2);
            b.writeVec3(CENTER);
            b.writeDouble(RADIUS)
                    .writeVarInt(0).writeVarInt(0).writeVarInt(0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "kind=2 updated=0");

            // 6. Negative count & > LIMIT count
            b.clear();
            b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(1)
                    .writeVarLong(0).writeVarLong(2);
            b.writeVec3(CENTER);
            b.writeDouble(RADIUS)
                    .writeVarInt(FlowPacket.LIMIT + 1).writeVarInt(0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "count>LIMIT");

            b.clear();
            b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(1)
                    .writeVarLong(0).writeVarLong(2);
            b.writeVec3(CENTER);
            b.writeDouble(RADIUS)
                    .writeVarInt(-1).writeVarInt(0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "negative count");

            LogUtils.getLogger().info("R33_REJECT_OK cases=8");
        } finally {
            b.release();
        }
        h.succeed();
    }

    @GameTest(batch = "r33Arc", template = "joint")
    public static void repairArcContinuityApexAndStandoff(GameTestHelper h) {
        var axis = new Vector3d();
        RepairArc.archAxis(40.0, 10.0, 0.0, axis);
        h.assertTrue(Math.abs(axis.length() - 1.0) < 1e-9 && axis.y >= 0.0, "archAxis must be unit & upward-biased");

        double p0x = 10, p0y = 20, p0z = 30, m0x = 12, m0y = -4, m0z = 8;
        double p1x = 50, p1y = 30, p1z = 30, m1x = -6, m1y = 2, m1z = -4;
        double archH = 12.0;

        var p0 = new Vector3d();
        var p1 = new Vector3d();
        var pMid = new Vector3d();
        var pMidNoArch = new Vector3d();
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.0, p0);
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 1.0, p1);
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5, pMid);
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, 0.0, 0.5, pMidNoArch);

        h.assertTrue(p0.distance(p0x, p0y, p0z) < 1e-9 && p1.distance(p1x, p1y, p1z) < 1e-9,
                "RepairArc endpoints must match p0 and p1");
        h.assertTrue(Math.abs(pMid.distance(pMidNoArch) - archH) < 1e-9,
                "Arch envelope 16*u^2*(1-u)^2 must peak at exact archHeight at u=0.5");

        // C1 derivative continuity at u=0, u=0.5, u=1 via analytic vs central finite difference
        var d0 = new Vector3d();
        var d1 = new Vector3d();
        var dMid = new Vector3d();
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.0, d0);
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 1.0, d1);
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5, dMid);
        h.assertTrue(d0.distance(m0x, m0y, m0z) < 1e-9 && d1.distance(m1x, m1y, m1z) < 1e-9,
                "RepairArc endpoint derivatives must preserve C1 tangents m0/m1");
        double eps = 1e-6;
        var pPlus = new Vector3d();
        var pMinus = new Vector3d();
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5 + eps, pPlus);
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5 - eps, pMinus);
        var fd = pPlus.sub(pMinus).mul(1.0 / (2.0 * eps));
        h.assertTrue(fd.distance(dMid) < 1e-4, "Interior derivative mismatch: fd=" + fd + " analytic=" + dMid);

        // 0.5-block pose-normal standoff across all 6 cardinal directions
        var target = new BlockPos(100, 720, 180);
        var targetCenter = Vec3.atCenterOf(target);
        for (Direction face : Direction.values()) {
            var n = Vec3.atLowerCornerOf(face.getNormal());
            var stop = RepairArc.standoffPoint(target, face);
            double dot = stop.subtract(targetCenter).dot(n);
            h.assertTrue(Math.abs(dot - WoundFront.GLASS_DEFLECT_STANDOFF) < 1e-9,
                    "Standoff along " + face + " must equal 0.5, got " + dot);
            var atSplit = RepairArc.sample(CENTER, new Vec3(4, 0, 0), targetCenter, n, CENTER.add(20, 0, 0),
                    true, RepairArc.DEFLECT_SPLIT);
            h.assertTrue(atSplit.distanceTo(stop) < 1e-9,
                    "Deflect arc must meet 0.5-block standoff exactly at DEFLECT_SPLIT for " + face);
        }
        LogUtils.getLogger().info("R33_ARC_C1_STANDOFF_OK faces=6");
        h.succeed();
    }

    @GameTest(batch = "r33Sparks", template = "joint")
    public static void flowSparksCapOverwriteExpiryAndReplicaTrigger(GameTestHelper h) {
        var sparks = new FlowSparks();
        for (int i = 0; i < 600; i++) {
            sparks.emit(i, 720.0f, 160.0f, 0.1f, 0.2f, 0.0f, 8.0f, 0.08f, FlowPath.DEFLECT_SPARK_RGB);
        }
        h.assertTrue(sparks.activeCount() == FlowSparks.CAPACITY,
                "FlowSparks must cap strictly at 512 slots, got " + sparks.activeCount());
        int[] visited = {0};
        sparks.forEachActive((x, y, z, half, rgb) -> visited[0]++);
        h.assertTrue(visited[0] == FlowSparks.CAPACITY, "forEachActive must visit all 512 live slots");

        // Advance past 8-tick lifetime -> all sparks expire cleanly
        for (int step = 0; step < 6; step++) sparks.step(2.0f);
        h.assertTrue(sparks.activeCount() == 0, "FlowSparks must expire cleanly to 0, got " + sparks.activeCount());

        // End-to-end FlowReplica edge-triggered emission on PHASE_LINED_DEFLECT crossing DEFLECT_SPLIT + hit exclusion
        var replica = new FlowReplica();
        short defVis = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STORM, 0);
        var tgt = new FlowPath.Target(new BlockPos(92, 726, 172), TICK, 20, Direction.UP, FlowPath.Target.MODE_DEFLECT);
        var defUnit = orbitUnit(99, defVis, tgt);
        var p0 = new FlowPacket(STAGE_ID, 1, TICK, -1, 1, CENTER, RADIUS, List.of(defUnit), List.of());
        h.assertTrue(replica.accept(p0, TICK), "Replica rejected deflect unit");
        replica.draw(TICK, 0.0, (id, pos) -> {});
        h.assertTrue(replica.sparks().activeCount() == 0, "Sparks must not fire before DEFLECT_SPLIT");

        var pHit = new FlowPacket(STAGE_ID, 2, TICK + 12, 1, 1, CENTER, RADIUS, List.of(), List.of());
        h.assertTrue(replica.accept(pHit, TICK + 12), "Replica rejected heartbeat at deflect split");
        Vec3[] shown = {null};
        replica.draw(TICK + 12, 1.0, (id, pos) -> shown[0] = pos);
        int afterFirst = replica.sparks().activeCount();
        h.assertTrue(afterFirst == 14, "Deflect crossing must emit 14 sparks once, got " + afterFirst);
        // Re-drawing at same tick must NOT double-emit sparks
        replica.draw(TICK + 12, 1.0, (id, pos) -> {});
        h.assertTrue(replica.sparks().activeCount() == afterFirst, "Repeated render frame must not double-emit sparks");
        // PHASE_LINED_DEFLECT must be excluded from FlowReplica.hit
        var hit = replica.hit(shown[0].add(0, 0, -2), shown[0].add(0, 0, 2), TICK + 12);
        h.assertTrue(hit == null, "PHASE_LINED_DEFLECT must be excluded from FlowReplica.hit");

        LogUtils.getLogger().info("R33_SPARKS_OK cap={} emitted={}", FlowSparks.CAPACITY, afterFirst);
        h.succeed();
    }
}
