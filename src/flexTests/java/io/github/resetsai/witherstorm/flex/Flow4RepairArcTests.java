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

    private static void writeHeader(RegistryFriendlyByteBuf b, int kind, long rawBase, int n, int m, int u) {
        b.clear();
        b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(kind)
                .writeVarLong(rawBase).writeVarLong(2);
        b.writeVec3(CENTER);
        b.writeDouble(RADIUS);
        b.writeVarInt(n).writeVarInt(m);
        if (kind == 2) b.writeVarInt(u);
    }

    @GameTest(batch = "r33Wire", template = "joint")
    public static void orbitUnitZeroExtraOverheadVsFlow3(GameTestHelper h) {
        var b = buf(h);
        try {
            var plain = orbitUnit(1, (short) 0, null);
            var pktPlain = new FlowPacket(STAGE_ID, 1, TICK, -1, 1, CENTER, RADIUS, List.of(plain), List.of());
            FlowPacket.CODEC.encode(b, pktPlain);
            int plainLen = b.readableBytes();
            // Exact flow3 byte size: header(16+1+3+1+1+1+24+8+1+1=57) + unit(16+2+1+1+1+1=22) = 79 B
            int expectedFlow3Len = 57 + 22;
            byte flagsByte = b.getByte(57 + 16 + 2);
            h.assertTrue(plainLen == expectedFlow3Len && (flagsByte & FlowPacket.FLAG_TARGET) == 0,
                    "Expected exact flow3 length=" + expectedFlow3Len + " with FLAG_TARGET=0, got len=" + plainLen);
            var decPlain = FlowPacket.CODEC.decode(b);
            h.assertTrue(decPlain.equals(pktPlain) && b.readableBytes() == 0,
                    "Plain orbit unit must round-trip cleanly with zero trailing bytes");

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
                    new BlockPos(92, 728, 174),   // 1+1+1 +1+1+1 = 6 B
                    new BlockPos(480, 910, 520),  // 2+2+2 +1+1+1 = 9 B
                    new BlockPos(-120, 610, 340)  // 2+2+2 +1+2+1 = 10 B
            };
            Direction[] faces = {Direction.EAST, Direction.UP, Direction.NORTH};
            int[] durations = {40, 80, 140};
            int[] expectedDeltas = {6, 9, 10};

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
                int extra = b.readableBytes() - baseLen;
                var decoded = FlowPacket.CODEC.decode(b);
                h.assertTrue(extra == expectedDeltas[i],
                        "Expected exact " + expectedDeltas[i] + " B target overhead for case " + i + ", got " + extra);
                h.assertTrue(decoded.equals(tgtPkt) && b.readableBytes() == 0,
                        "Targeted flow4 unit round-trip mismatch for case " + i);
                h.assertTrue(decoded.added().getFirst().target().equals(tgt),
                        "Decoded FlowPath.Target mismatch for case " + i);
            }
            LogUtils.getLogger().info("R33_TARGET_WIRE_OK modes=3 exact=6,9,10B");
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

            // P1 regression: modified.isEmpty() with added + removed > FlowPacket.LIMIT must fall back to full snapshot
            var largeA = new ArrayList<FlowPath.Unit>(4097);
            var largeB = new ArrayList<FlowPath.Unit>(4097);
            for (int i = 0; i < 4097; i++) {
                largeA.add(orbitUnit(10_000 + i, orbVis, null));
                largeB.add(orbitUnit(20_000 + i, orbVis, null));
            }
            feed.publish(world, STAGE_ID, CENTER, RADIUS, TICK + 3, largeA, audience);
            h.assertTrue(sent.size() == 1 && replica.accept(sent.removeFirst(), TICK + 3), "LargeA baseline failed");
            int totalLargeB = 0;
            for (int page = 0; page < 5; page++) {
                long pt = TICK + 4 + page;
                feed.publish(world, STAGE_ID, CENTER, RADIUS, pt, largeB, audience);
                h.assertTrue(!sent.isEmpty(), "Expected page packet for largeB at page " + page);
                var pkt = sent.removeFirst();
                h.assertTrue(pkt.isPaged() && pkt.base() < 0 && pkt.pageCount() == 5,
                        "Expected paged full snapshot fallback when added+removed > LIMIT with modified=0");
                totalLargeB += pkt.added().size();
                h.assertTrue(replica.accept(pkt, pt), "Replica rejected largeB fallback page " + page);
                while (!sent.isEmpty()) {
                    h.assertTrue(replica.accept(sent.removeFirst(), pt), "Replica rejected trailing packet at page " + page);
                }
            }
            h.assertTrue(totalLargeB == 4097, "Expected 4097 total units across largeB pages, got " + totalLargeB);
            LogUtils.getLogger().info("R33_DELTA_256_257_LIMIT_OK");
        } finally {
            b.release();
        }
        h.succeed();
    }

    @GameTest(batch = "r33Reject", template = "joint")
    public static void failClosedDecodeRejectsTamperedPackets(GameTestHelper h) {
        var b = buf(h);
        try {
            short defVis = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STORM, 0);
            short orbVis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
            var tgt = new FlowPath.Target(new BlockPos(90, 725, 165), TICK - 5L, 40, Direction.SOUTH, FlowPath.Target.MODE_DEFLECT);
            var u1 = orbitUnit(1, defVis, tgt);

            // 1. Constructor & invariant rejections
            assertReject(h, () -> new FlowPacket(STAGE_ID, 2, TICK, 1, 2, CENTER, RADIUS, List.of(u1), List.of(), List.of(u1)), "overlap added/updated");
            assertReject(h, () -> new FlowPacket(STAGE_ID, 2, TICK, 1, 2, CENTER, RADIUS, List.of(), List.of(u1.id()), List.of(u1)), "overlap removed/updated");
            assertReject(h, () -> new FlowPacket(STAGE_ID, 2, TICK, -1, 2, CENTER, RADIUS, List.of(), List.of(), List.of(u1)), "full snapshot with updated");
            assertReject(h, () -> new FlowPath.Target(new BlockPos(90, 725, 165), TICK, 0, Direction.UP, 0), "duration=0");
            assertReject(h, () -> new FlowPath.Target(new BlockPos(90, 725, 165), TICK, FlowPath.Target.MAX_DURATION + 1, Direction.UP, 0), "duration>MAX");
            assertReject(h, () -> orbitUnit(2, orbVis, tgt), "phase-vs-target mismatch");

            // 2. Wire tampered faceMode (face=6, reserved bit 0x10) and truncated target buffer
            var validPkt = new FlowPacket(STAGE_ID, 2, TICK, 1, 2, CENTER, RADIUS, List.of(), List.of(), List.of(u1));
            FlowPacket.CODEC.encode(b, validPkt);
            int lastIdx = b.writerIndex() - 1;
            byte origFm = b.getByte(lastIdx);
            b.setByte(lastIdx, 6);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "face=6");
            b.setByte(lastIdx, 0x10);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "reserved faceMode bit");
            b.setByte(lastIdx, origFm);
            var trunc = new RegistryFriendlyByteBuf(b.slice(0, lastIdx), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
            assertReject(h, () -> FlowPacket.CODEC.decode(trunc), "truncated target buffer");

            // 3. Wire invalid kind=3, kind=2 with u=0, rawBase<0, n+m+u>LIMIT, negative count
            b.clear();
            b.writeUUID(STAGE_ID).writeVarLong(2).writeVarLong(TICK).writeByte(3);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "kind=3");
            writeHeader(b, 2, 2, 0, 0, 0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "kind=2 updated=0");
            writeHeader(b, 1, Long.MIN_VALUE, 0, 0, 0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "rawBase=Long.MIN_VALUE");
            writeHeader(b, 2, 2, 4096, 4096, 1);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "n+m+u>LIMIT");
            writeHeader(b, 1, 0, -1, 0, 0);
            assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, "negative count");

            // 4. Wire crafted unit with launchAge > tick, launchTick < born (launchAge > age), and wire duration = 0
            long[][] badWireTargets = {{TICK + 1, 40}, {301L, 40}, {5L, 0}};
            String[] badLabels = {"launchAge>tick", "launchTick<born", "wire duration=0"};
            for (int i = 0; i < badWireTargets.length; i++) {
                writeHeader(b, 1, 0, 1, 0, 0);
                b.writeUUID(u1.id()).writeVarLong(300L).writeByte(3 | FlowPacket.FLAG_VISUAL | FlowPacket.FLAG_TARGET);
                b.writeVarInt(24).writeVarInt(-10).writeVarInt(16); // zigzag block source offsets
                b.writeShort(defVis);
                b.writeVarInt(20).writeVarInt(10).writeVarInt(10); // zigzag target offsets
                b.writeVarLong(badWireTargets[i][0]).writeVarInt((int) badWireTargets[i][1]).writeByte(tgt.packFaceMode());
                assertReject(h, () -> { b.readerIndex(0); FlowPacket.CODEC.decode(b); }, badLabels[i]);
            }
            LogUtils.getLogger().info("R33_REJECT_OK cases=17");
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
        var vertAxis = new Vector3d();
        RepairArc.archAxis(0.0, 10.0, 0.0, vertAxis);
        h.assertTrue(Math.abs(vertAxis.length() - 1.0) < 1e-9 && Double.isFinite(vertAxis.x), "vertical archAxis must be unit");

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
        h.assertTrue(p0.distance(p0x, p0y, p0z) < 1e-9 && p1.distance(p1x, p1y, p1z) < 1e-9, "Endpoints must match p0/p1");
        h.assertTrue(Math.abs(pMid.distance(pMidNoArch) - archH) < 1e-9, "Arch envelope must peak at archHeight at u=0.5");

        var d0 = new Vector3d();
        var d1 = new Vector3d();
        var dMid = new Vector3d();
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.0, d0);
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 1.0, d1);
        RepairArc.evalTangent(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5, dMid);
        h.assertTrue(d0.distance(m0x, m0y, m0z) < 1e-9 && d1.distance(m1x, m1y, m1z) < 1e-9, "Endpoint tangents must match m0/m1");
        double eps = 1e-6;
        var pPlus = new Vector3d();
        var pMinus = new Vector3d();
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5 + eps, pPlus);
        RepairArc.eval(p0x, p0y, p0z, m0x, m0y, m0z, p1x, p1y, p1z, m1x, m1y, m1z, axis.x, axis.y, axis.z, archH, 0.5 - eps, pMinus);
        h.assertTrue(pPlus.sub(pMinus).mul(1.0 / (2.0 * eps)).distance(dMid) < 1e-4, "Interior derivative mismatch");

        // 0.5-block pose-normal standoff + C0 seam continuity across DEFLECT_SPLIT +- 1e-6 for all 6 faces
        var target = new BlockPos(100, 720, 180);
        var targetCenter = Vec3.atCenterOf(target);
        for (Direction face : Direction.values()) {
            var n = Vec3.atLowerCornerOf(face.getNormal());
            var stop = RepairArc.standoffPoint(target, face);
            h.assertTrue(Math.abs(stop.subtract(targetCenter).dot(n) - WoundFront.GLASS_DEFLECT_STANDOFF) < 1e-9,
                    "Standoff along " + face + " must equal 0.5");
            var atSplit = RepairArc.sample(CENTER, new Vec3(4, 0, 0), targetCenter, n, CENTER.add(20, 0, 0), true, RepairArc.DEFLECT_SPLIT);
            var before = RepairArc.sample(CENTER, new Vec3(4, 0, 0), targetCenter, n, CENTER.add(20, 0, 0), true, RepairArc.DEFLECT_SPLIT - eps);
            var after = RepairArc.sample(CENTER, new Vec3(4, 0, 0), targetCenter, n, CENTER.add(20, 0, 0), true, RepairArc.DEFLECT_SPLIT + eps);
            h.assertTrue(atSplit.distanceTo(stop) < 1e-9 && before.distanceTo(stop) < 1e-3 && after.distanceTo(stop) < 1e-3,
                    "Deflect C0 seam must meet 0.5-block standoff smoothly for " + face);
        }
        // NaN / Inf fail-closed guard in RepairArc
        var nanAxis = new Vector3d();
        RepairArc.archAxis(Double.NaN, 1.0, 0.0, nanAxis);
        var nanStop = new Vector3d();
        RepairArc.standoffPoint(Double.POSITIVE_INFINITY, 0.0, 0.0, Double.NaN, 0.0, 0.0, nanStop);
        var nanSample = RepairArc.sample(CENTER, Vec3.ZERO, targetCenter, new Vec3(0, 1, 0), CENTER, false, Double.NaN);
        h.assertTrue(Double.isFinite(nanAxis.x) && Double.isFinite(nanStop.x) && Double.isFinite(nanSample.x),
                "RepairArc must fail-closed on NaN/Inf inputs");
        LogUtils.getLogger().info("R33_ARC_C1_STANDOFF_OK faces=6");
        h.succeed();
    }

    @GameTest(batch = "r33Sparks", template = "joint")
    public static void flowSparksCapOverwriteExpiryAndReplicaTrigger(GameTestHelper h) {
        var sparks = new FlowSparks();
        sparks.emit(Float.NaN, 720.0f, 160.0f, 0, 0, 0, 8.0f, 0.08f, FlowPath.DEFLECT_SPARK_RGB);
        sparks.emit(1.0f, 720.0f, 160.0f, 0, 0, 0, Float.NaN, 0.08f, FlowPath.DEFLECT_SPARK_RGB);
        h.assertTrue(sparks.activeCount() == 0, "NaN spark params must be rejected");
        for (int i = 0; i < FlowSparks.CAPACITY; i++) {
            sparks.emit(1.0f, 720.0f, 160.0f, 0.1f, 0.2f, 0.0f, 8.0f, 0.08f, FlowPath.DEFLECT_SPARK_RGB);
        }
        sparks.emit(999.0f, 720.0f, 160.0f, 0.1f, 0.2f, 0.0f, 8.0f, 0.08f, FlowPath.DEFLECT_SPARK_RGB);
        h.assertTrue(sparks.activeCount() == FlowSparks.CAPACITY, "FlowSparks must cap strictly at 512");
        int[] visited = {0};
        boolean[] sawOverwrite = {false};
        sparks.forEachActive((x, y, z, half, rgb) -> {
            visited[0]++;
            if (x > 900.0f) sawOverwrite[0] = true;
        });
        h.assertTrue(visited[0] == FlowSparks.CAPACITY && sawOverwrite[0], "Oldest slot must be overwritten at 512 cap");
        for (int step = 0; step < 6; step++) sparks.step(2.0f);
        h.assertTrue(sparks.activeCount() == 0, "FlowSparks must expire cleanly to 0");

        // End-to-end FlowReplica: MODE_DEFLECT sparks + hit exclusion + updated preserves sparkEmitted + MODE_REPAIR arrival sparks
        var replica = new FlowReplica();
        short defVis = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STORM, 0);
        short defVis2 = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STORM, 3);
        short repVis = FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STORM, 0);
        var defTgt = new FlowPath.Target(new BlockPos(92, 726, 172), TICK, 20, Direction.UP, FlowPath.Target.MODE_DEFLECT);
        var repTgt = new FlowPath.Target(new BlockPos(96, 724, 170), TICK, 20, Direction.EAST, FlowPath.Target.MODE_REPAIR);
        var defUnit = orbitUnit(99, defVis, defTgt);
        var repUnit = orbitUnit(100, repVis, repTgt);
        h.assertTrue(replica.accept(new FlowPacket(STAGE_ID, 1, TICK, -1, 1, CENTER, RADIUS, List.of(defUnit, repUnit), List.of()), TICK),
                "Replica rejected initial targeted units");
        FlowPath.TargetProjector identity = (pos, face) -> new FlowPath.ProjectedTarget(Vec3.atCenterOf(pos), Vec3.atLowerCornerOf(face.getNormal()));
        replica.draw(TICK, 0.0, (id, pos) -> {}, identity);
        h.assertTrue(replica.sparks().activeCount() == 0, "Sparks must not fire before split/arrival");

        h.assertTrue(replica.accept(new FlowPacket(STAGE_ID, 2, TICK + 12, 1, 1, CENTER, RADIUS, List.of(), List.of()), TICK + 12),
                "Replica rejected heartbeat at deflect split");
        Vec3[] defPos = {null};
        replica.draw(TICK + 12, 1.0, (id, pos) -> { if (id.equals(defUnit.id())) defPos[0] = pos; }, identity);
        int afterDeflect = replica.sparks().activeCount();
        h.assertTrue(afterDeflect == 14, "Deflect crossing must emit 14 sparks once, got " + afterDeflect);
        // In-place updated keeping identical target must NOT re-emit sparks
        var defSameTgt = orbitUnit(99, defVis2, defTgt);
        h.assertTrue(replica.accept(new FlowPacket(STAGE_ID, 3, TICK + 13, 1, 3, CENTER, RADIUS, List.of(), List.of(), List.of(defSameTgt)), TICK + 13),
                "Replica rejected in-place visual-only updated");
        replica.draw(TICK + 13, 0.0, (id, pos) -> {}, identity);
        h.assertTrue(replica.sparks().activeCount() == afterDeflect, "Visual-only updated must preserve sparkEmitted");
        h.assertTrue(replica.hit(defPos[0].add(0, 0, -2), defPos[0].add(0, 0, 2), TICK + 12) == null,
                "PHASE_LINED_DEFLECT must be excluded from FlowReplica.hit");
        h.assertTrue(FlowPath.pick(List.of(defUnit), CENTER, RADIUS, TICK + 12,
                defPos[0].add(0, 0, -2), defPos[0].add(0, 0, 2)) == null,
                "PHASE_LINED_DEFLECT must be excluded from FlowPath.pick");

        // Advance to u >= 0.98 for MODE_REPAIR -> emits 8 arrival sparks once
        h.assertTrue(replica.accept(new FlowPacket(STAGE_ID, 4, TICK + 20, 3, 3, CENTER, RADIUS, List.of(), List.of()), TICK + 20),
                "Replica rejected repair arrival heartbeat");
        int beforeArrival = replica.sparks().activeCount();
        replica.draw(TICK + 20, 0.0, (id, pos) -> {}, identity);
        h.assertTrue(replica.sparks().activeCount() == beforeArrival + 8,
                "MODE_REPAIR arrival must emit 8 sparks once");
        LogUtils.getLogger().info("R33_SPARKS_OK cap={} deflect=14 arrival=8", FlowSparks.CAPACITY);
        h.succeed();
    }
}
