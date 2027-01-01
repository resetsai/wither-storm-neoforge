package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Matrix4f;

/**
 * M6.2 Multi-beam concurrent draft & true 1:1 overlap tests:
 * 1) 3-beam protocol serialization, primary beam determinism, extraCues/switchTick & malformed rejection;
 * 2) StormLightShape lead first-packet tick-68 interpolation boundary (no boost=1 spike);
 * 3) Multi-beam overlap force superposition bounded by single-tick MAX_DELTA cap;
 * 4) Multi-beam StormEscape per-head attribution and no false escape while pulled by another beam;
 * 5) Cross-head draft rejected while terrain beam is armed, preserving full terrain harvest;
 * 6) Live 3-head concurrent draft with independent fixed targets, unreachable secondary rejection,
 *    same-tick paired delta assertions, and pre-forced chunk preservation;
 * 7) Per-head revocation & smooth primary promotion (zero 8-block teleport) keeping both survivors pulling;
 * 8) True 1:1 physical cone overlap: one single entity UUID pulled by both Head 0 and Head 1 on the same tick.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormMultiBeamDraftTests {

    private static boolean rejected(Runnable call) {
        try {
            call.run();
            return false;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return true;
        }
    }

    @GameTest(template = "joint")
    public static void multiBeamPacketCodecAndValidation(GameTestHelper h) {
        var level = h.getLevel();
        var id = UUID.randomUUID();
        var origin = new BlockPos(100, 120, 200);
        var cue = new StormScore.Cue(StormScore.Beat.PULL, 40, 1, 0, 0, -1, 7L);
        var extra0 = new StormScore.Cue(StormScore.Beat.PULL, 40, 0, 12.5, -6.0, -1, 8L);
        var extra2 = new StormScore.Cue(StormScore.Beat.PULL, 42, 2, -10.0, 4.5, -1, 9L);
        var focus = new BlockPos(120, 120, 280);
        var l0 = new StormPacket.Light(0, 82.5, false);
        var l1 = new StormPacket.Light(1, 95.0, true);
        var l2 = new StormPacket.Light(2, 74.25, false);

        var raw = Unpooled.buffer();
        try {
            var buf = new RegistryFriendlyByteBuf(raw, level.registryAccess(), ConnectionType.NEOFORGE);
            var three = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                    StormScore.idle(), cue, focus, StormPaths.EMPTY, l1, null,
                    List.of(l0, l1, l2), List.of(extra0, extra2), 95L);
            StormPacket.CODEC.encode(buf, three);
            var decoded = StormPacket.CODEC.decode(buf);
            h.assertTrue(decoded.beams().size() == 3, "Expected 3 beams after codec roundtrip");
            h.assertTrue(l0.equals(decoded.beam(0)), "Head 0 light mismatch");
            h.assertTrue(l1.equals(decoded.beam(1)), "Head 1 light mismatch");
            h.assertTrue(l2.equals(decoded.beam(2)), "Head 2 light mismatch");
            h.assertTrue(l1.equals(decoded.beam()) && decoded.beam().equals(three.beam()),
                    "Lead-present beam() must stay identical after roundtrip");
            h.assertTrue(decoded.extraCues().equals(List.of(extra0, extra2)),
                    "extraCues must roundtrip cleanly");
            h.assertTrue(decoded.switchTick() == 95L, "switchTick must roundtrip cleanly");
            h.assertTrue(decoded.liveUpdates(), "3-beam packet must require liveUpdates");

            // Lead-absent beam list: beam() must deterministically select first entry before & after roundtrip
            raw.clear();
            var leadAbsent = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                    StormScore.idle(), cue, focus, StormPaths.EMPTY, l2, null, List.of(l2, l0));
            StormPacket.CODEC.encode(buf, leadAbsent);
            var leadAbsentDecoded = StormPacket.CODEC.decode(buf);
            h.assertTrue(l2.equals(leadAbsent.beam()) && l2.equals(leadAbsentDecoded.beam()),
                    "Lead-absent beam() must deterministically preserve first entry across roundtrip");

            // Legacy 11-arg single-beam constructor still populates beams() with 1 entry
            var legacy = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                    StormScore.idle(), cue, focus, StormPaths.EMPTY, l2);
            h.assertTrue(legacy.beams().size() == 1 && l2.equals(legacy.beam(2)) && legacy.beam(0) == null,
                    "Legacy 11-arg constructor must wrap single light into beams()");

            // Malformed wire packet with beam count > 3 must be rejected cleanly
            var emptyBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            try {
                var zero = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                        StormScore.idle(), cue, focus, StormPaths.EMPTY, null, null, List.of());
                StormPacket.CODEC.encode(emptyBuf, zero);
                // Tail layout: beamCount(1B) + pressureFlag(1B) + extraCount(1B) + switchTick(1B for 0L)
                int beamCountIdx = emptyBuf.writerIndex() - 4;
                emptyBuf.setByte(beamCountIdx, 4);
                h.assertTrue(rejected(() -> StormPacket.CODEC.decode(emptyBuf)),
                        "Wire beam count > 3 must be rejected");
            } finally {
                emptyBuf.release();
            }

            // Malformed wire packet with extraCount > 2 must be rejected cleanly
            var extraBadBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            try {
                var zero = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                        StormScore.idle(), cue, focus, StormPaths.EMPTY, null, null, List.of());
                StormPacket.CODEC.encode(extraBadBuf, zero);
                int extraCountIdx = extraBadBuf.writerIndex() - 2;
                extraBadBuf.setByte(extraCountIdx, 3);
                h.assertTrue(rejected(() -> StormPacket.CODEC.decode(extraBadBuf)),
                        "Wire extraCue count > 2 must be rejected");
            } finally {
                extraBadBuf.release();
            }
        } finally {
            raw.release();
        }

        // Conflicting explicit primary beam must be rejected (P2 #5)
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l0, l1, l2))),
                "Explicit non-lead beam conflicting with cue.lead() must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l2, l0))),
                "Explicit non-first beam when lead absent must be rejected");

        // Duplicate head, >3 beams, duplicate/lead extraCues, and STOP/BIND with live data must be rejected
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l0, new StormPacket.Light(0, 60, false)))),
                "Duplicate head in beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l0, l1, l2, new StormPacket.Light(0, 50, false)))),
                "More than 3 beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, null, null, List.of(), List.of(cue), 0L)),
                "extraCues containing primary cue.lead() must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, null, null, List.of(), List.of(extra0, extra0), 0L)),
                "Duplicate head in extraCues must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.BIND, 3L,
                StormScore.idle(), StormScore.idle(), null, StormPaths.EMPTY, null, null, List.of(l0))),
                "Non-LIVE BIND mode with beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.STOP, 3L,
                StormScore.idle(), StormScore.idle(), null, StormPaths.EMPTY, null, null, List.of(), List.of(extra0), 0L)),
                "Non-LIVE STOP mode with extraCues must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.STOP, 3L,
                StormScore.idle(), StormScore.idle(), null, StormPaths.EMPTY, null, null, List.of(), List.of(), 10L)),
                "Non-LIVE STOP mode with switchTick > 0 must be rejected");
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void lightShapeLeadFirstPacketInterpolationBoundary(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var id = UUID.randomUUID();
        var origin = new BlockPos(0, 200, 0);
        var cue = new StormScore.Cue(StormScore.Beat.PULL, 0, 1, 0, 0, -1, 1L);
        double len = 120.0;
        var pkt = new StormPacket(id, 69L, origin, 1, StormPacket.Mode.LIVE, 1L,
                StormScore.idle(), cue, null, StormPaths.EMPTY, null, null,
                List.of(new StormPacket.Light(1, len, false)));

        // partial = 0.0 -> samples tick 68 (charge > 0, power == 0.0): boost MUST be 0 (no 1.0 spike)
        var f0 = pkt.render(rig, 0, 0.0);
        var v0 = StormLightShape.sample(f0, 1, len, false, 1, new Matrix4f(), 0, 0, 0, true);
        h.assertTrue(v0 != null, "Lead light at tick 68 must be non-null");
        h.assertTrue(v0.boost() == 0.0f, "Lead head at tick 68 (charge>0, power==0) must have boost==0, got " + v0.boost());
        double expectedSpread0 = len * (0.112 + 0.024 * v0.power());
        h.assertTrue(Math.abs(v0.spread() - expectedSpread0) < 1.e-4,
                "Lead head spread at partial=0 must not include +0.014*length spike");

        // partial = 1e-3 -> tiny positive power, monotonically >= 0
        var fTiny = pkt.render(rig, 0, 1.0e-3);
        var vTiny = StormLightShape.sample(fTiny, 1, len, false, 1, new Matrix4f(), 0, 0, 0, true);
        h.assertTrue(vTiny != null && vTiny.boost() >= v0.boost() && vTiny.boost() < 0.05f,
                "Tiny partial must remain monotonically bounded near 0, got " + (vTiny == null ? "null" : vTiny.boost()));

        // partial = 1.0 -> samples tick 69 (power ~ 0.01605), strictly > vTiny.boost()
        var f1 = pkt.render(rig, 0, 1.0);
        var v1 = StormLightShape.sample(f1, 1, len, false, 1, new Matrix4f(), 0, 0, 0, true);
        h.assertTrue(v1 != null && v1.boost() > vTiny.boost() && v1.boost() < 0.05f,
                "partial=1.0 boost must increase smoothly above tiny partial");

        // Zero-charge head (closure pose has charge==0, power==0) with surge==true still gets fallback boost==1.0
        var zeroChargeFrame = rig.frame(StormScore.closure(69.0, 0, 0.0));
        var vFallback = StormLightShape.sample(zeroChargeFrame, 0, len, false, 1, new Matrix4f(), 0, 0, 0, true);
        h.assertTrue(vFallback != null && vFallback.boost() == 1.0f,
                "Secondary head fallback (charge<=0, surge=true) must retain boost==1.0");
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void overlapSuperpositionBoundedAtCap(GameTestHelper h) {
        var axisA = new Vec3(0.25, 0, 1).normalize();
        var axisB = new Vec3(-0.25, 0, 1).normalize();
        var axisC = new Vec3(0, -0.2, 1).normalize();
        var radialMid = new Vec3(5.0, 0, 0);
        var radialCore = Vec3.ZERO;

        var pushA = StormDraft.push(Vec3.ZERO, axisA, radialMid, 16.0, 0.8);
        var pushB = StormDraft.push(Vec3.ZERO, axisB, radialMid, 16.0, 0.8);
        h.assertTrue(pushA != null && pushB != null, "Expected valid per-beam pushes");
        var single = StormDraft.combine(Vec3.ZERO, List.of(pushA));
        var dual = StormDraft.combine(Vec3.ZERO, List.of(pushA, pushB));
        h.assertTrue(single != null && dual != null, "Expected valid combined velocities");
        h.assertTrue(dual.length() > single.length() + 1.e-4,
                "Dual overlapping beams must superpose stronger than one beam when below cap");
        h.assertTrue(dual.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Dual overlapping velocity delta must stay within MAX_DELTA");

        var cA = StormDraft.push(Vec3.ZERO, axisA, radialCore, 16.0, 1.0);
        var cB = StormDraft.push(Vec3.ZERO, axisB, radialCore, 16.0, 1.0);
        var cC = StormDraft.push(Vec3.ZERO, axisC, radialCore, 16.0, 1.0);
        h.assertTrue(cA != null && cB != null && cC != null, "Expected valid core pushes");
        var triple = StormDraft.combine(Vec3.ZERO, List.of(cA, cB, cC));
        h.assertTrue(triple != null && triple.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Triple core overlap must be clamped at single-tick MAX_DELTA (0.56)");

        var left = StormDraft.push(Vec3.ZERO, new Vec3(-1, 0, 0), new Vec3(0, 1, 0), 16.0, 1.0);
        var right = StormDraft.push(Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(0, 1, 0), 16.0, 1.0);
        var opposed = StormDraft.combine(Vec3.ZERO, List.of(left, right));
        h.assertTrue(opposed != null && Math.abs(opposed.x) < 1.e-6 && opposed.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Opposing overlapping beam pulls must cancel symmetrically along X");

        var v = Vec3.ZERO;
        for (int i = 0; i < 40; i++) {
            var p0 = StormDraft.push(v, axisA, radialCore, 16.0, 1.0);
            var p1 = StormDraft.push(v, axisB, radialCore, 16.0, 1.0);
            var p2 = StormDraft.push(v, axisC, radialCore, 16.0, 1.0);
            var next = StormDraft.combine(v, List.of(p0, p1, p2));
            h.assertTrue(next != null && next.distanceTo(v) <= StormDraft.MAX_DELTA + 1.e-6 && next.lengthSqr() <= 2.25,
                    "Repeated triple-beam ticks must remain bounded and finite");
            v = next;
        }
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void multiBeamEscapeAttributionAndNoFalseEscape(GameTestHelper h) {
        var axis0 = new Vec3(0, 0, 1);
        var axis1 = new Vec3(0.2, 0, 1).normalize();
        var axis2 = new Vec3(-0.2, 0, 1).normalize();

        // Case 1: Entity pulled by head 0 & head 1 on ticks 10 & 11, leaves head 0 on tick 12
        // while STILL pulled by head 1 on tick 12 -> must NOT credit escape.
        // Displacement per tick is 1.2 <= 1.5; r/16 = 11.0/16 (0.688) -> 12.2/16 (0.763, >=MIN_FORCE) -> 13.4/16 (0.838, <MIN_FORCE)
        var exitPos = new Vec3(13.4, 0, 0);
        var hist = new StormEscape.History();
        var c0a = new StormEscape.Contact(new Vec3(11.0, 0, 0), axis0, new Vec3(11.0, 0, 0), 16.0, 1.0, new Vec3(-0.1, 0, 0));
        var c0b = new StormEscape.Contact(new Vec3(12.2, 0, 0), axis0, new Vec3(12.2, 0, 0), 16.0, 1.0, new Vec3(-0.1, 0, 0));
        var rad1 = new Vec3(1, 0, -0.2).normalize(); // perpendicular to axis1 = (0.2, 0, 1).normalize()
        var c1a = new StormEscape.Contact(new Vec3(11.0, 0, 0), axis1, rad1.scale(4.0), 16.0, 1.0, rad1.scale(-0.1));
        var c1b = new StormEscape.Contact(new Vec3(12.2, 0, 0), axis1, rad1.scale(4.5), 16.0, 1.0, rad1.scale(-0.1));
        var c1c = new StormEscape.Contact(exitPos, axis1, rad1.scale(5.0), 16.0, 1.0, rad1.scale(-0.1));

        hist.touch(10, 1L, 0, c0a);
        hist.touch(10, 2L, 1, c1a);
        hist.touch(11, 1L, 0, c0b);
        hist.touch(11, 2L, 1, c1b);
        hist.touch(12, 2L, 1, c1c);
        h.assertTrue(!hist.candidate(12, 1L, 0, exitPos),
                "Leaving head 0 while still actively pulled by head 1 must NOT be an escape candidate");
        h.assertTrue(!hist.release(12, 1L, 0, exitPos),
                "Leaving head 0 while still actively pulled by head 1 must NOT grant escape");
        h.assertTrue(hist.bonus(12) == 0.0, "No escape bonus should be granted while captured by another beam");

        // Case 2: True clean escape from head 0 (not pulled by any beam on tick 22) MUST credit escape
        // and clear all head tracks so head 1 cannot double-credit on the same tick.
        var hist2 = new StormEscape.History();
        hist2.touch(20, 10L, 0, c0a);
        hist2.touch(20, 11L, 1, c0a);
        hist2.touch(21, 10L, 0, c0b);
        hist2.touch(21, 11L, 1, c0b);
        h.assertTrue(hist2.candidate(22, 10L, 0, exitPos),
                "Clean outward exit with no overlapping pull must be an escape candidate");
        h.assertTrue(hist2.release(22, 10L, 0, exitPos),
                "Clean outward exit must credit escape");
        h.assertTrue(hist2.bonus(22) > 0.2, "Expected positive escape bonus immediately after clean exit");
        h.assertTrue(!hist2.release(22, 11L, 1, exitPos),
                "Secondary overlapping head track must be cleared after escape credit");

        // Case 3: Wrong head attribution cannot spoof head 0's escape trajectory
        var hist3 = new StormEscape.History();
        hist3.touch(30, 20L, 0, c0a);
        hist3.touch(31, 20L, 0, c0b);
        h.assertTrue(!hist3.candidate(32, 20L, 2, exitPos),
                "Head 2 must not claim escape from head 0's contact history");
        h.assertTrue(hist3.candidate(32, 20L, 0, exitPos),
                "Head 0 must still recognize its own outward escape");

        // Case 4: StormEscape book API with real entity verifies per-head backtrack and leave
        var level = h.getLevel();
        var pig = EntityType.PIG.create(level);
        h.assertTrue(pig != null, "Failed to create pig");
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.setPos(h.absoluteVec(new Vec3(1, 2, 1)));
        h.assertTrue(level.addFreshEntity(pig), "Failed to add pig");
        try {
            var book = new StormEscape();
            var rad2 = new Vec3(1, 0, 0.2).normalize(); // perpendicular to axis2 = (-0.2, 0, 1).normalize()
            var p2a = rad2.scale(11.0);
            var p2b = rad2.scale(12.2);
            var p2Exit = rad2.scale(13.4);
            var c2a = new StormEscape.Contact(p2a, axis2, p2a, 16.0, 1.0, rad2.scale(-0.1));
            var c2b = new StormEscape.Contact(p2b, axis2, p2b, 16.0, 1.0, rad2.scale(-0.1));
            book.touch(pig, 40, 30L, 2, c2a);
            book.touch(pig, 41, 30L, 2, c2b);
            h.assertTrue(book.backtrack(pig, 42, 30L, 0, p2Exit) == null,
                    "Wrong head must return null backtrack");
            h.assertTrue(book.backtrack(pig, 42, 30L, 2, p2Exit) != null,
                    "Matching head 2 must return valid backtrack vector");
            book.leave(pig, 42, 30L, p2Exit, 2);
            h.assertTrue(book.bonus(pig, 42) > 0.2, "book.leave on matching head 2 must grant escape bonus");
            h.assertTrue(book.backtrack(pig, 42, 30L, 2, p2Exit) == null,
                    "Backtrack must clear after escape credit");
        } finally {
            pig.discard();
        }
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 260, batch = "multiBeamTerrainMutex")
    public static void crossHeadDraftRejectedWhileTerrainBeamArmed(GameTestHelper h) {
        new TerrainMutexRun(h).start();
    }

    @GameTest(template = "joint", timeoutTicks = 260, batch = "multiBeamDraft")
    public static void threeHeadsConcurrentLiveDraft(GameTestHelper h) {
        new LiveThreeBeamRun(h, false).start();
    }

    @GameTest(template = "joint", timeoutTicks = 260, batch = "multiBeamRevoke")
    public static void perHeadRevocationPromotesPrimaryAndKeepsSurvivors(GameTestHelper h) {
        new LiveThreeBeamRun(h, true).start();
    }

    @GameTest(template = "joint", timeoutTicks = 260, batch = "multiBeamOverlap")
    public static void realOverlapSameUuidSameTick(GameTestHelper h) {
        new RealOverlapRun(h).start();
    }

    private static final BlockPos ORIGIN = new BlockPos(62000, 500, -960);

    private static int executeCmd(ServerLevel level, ServerPlayer actor, String command) throws CommandSyntaxException {
        var source = actor.createCommandSourceStack().withPermission(2).withSuppressedOutput();
        return level.getServer().getCommands().getDispatcher().execute(command, source);
    }

    private static StormStage newLiveStage(ServerLevel level) {
        var tag = new CompoundTag();
        var id = UUID.randomUUID();
        tag.putInt("Format", 1);
        tag.putUUID("Id", id);
        tag.putLong("Origin", ORIGIN.asLong());
        tag.putString("Mode", "LIVE");
        tag.putInt("Divisor", 1);
        tag.putLong("Epoch", 1);
        tag.put("Targeting", new StormPolicy(id, null).save());
        return StormStage.FACTORY.deserializer().apply(tag, level.registryAccess());
    }

    private static void forceCorridor(ServerLevel level, List<ChunkPos> ownedForced, Vec3 from, Vec3 to, int steps) {
        for (int i = 0; i <= steps; i++) {
            double u = i / (double) steps;
            var p = i == steps ? to : from.lerp(to, u);
            int cx = BlockPos.containing(p).getX() >> 4;
            int cz = BlockPos.containing(p).getZ() >> 4;
            int pad = i == steps ? 3 : 1;
            for (int dx = -pad; dx <= pad; dx++) {
                for (int dz = -pad; dz <= pad; dz++) {
                    var cp = new ChunkPos(cx + dx, cz + dz);
                    if (!ownedForced.contains(cp) && level.setChunkForced(cp.x, cp.z, true)) {
                        ownedForced.add(cp);
                    }
                    level.getChunk(cp.x, cp.z);
                }
            }
        }
    }

    private static boolean neighborhoodReady(ServerLevel level, BlockPos center) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (!TendrilTrace.loaded(level, center.offset(dx * 16, 0, dz * 16))) return false;
            }
        }
        return true;
    }

    private static boolean deltaTowardEye(Pig pig, Vec3 eye, Vec3 beforeVel, double minDot) {
        var delta = pig.getDeltaMovement().subtract(beforeVel);
        var toEye = eye.subtract(pig.position());
        if (toEye.lengthSqr() < 1.e-6) return false;
        return delta.dot(toEye.normalize()) > minDot;
    }

    /** Regression test for P1 #3: armed terrain harvest on head 1 rejects cross-head draft and completes harvest. */
    private static final class TerrainMutexRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final ArrayList<ChunkPos> forced = new ArrayList<>();
        private BlockPos strikePos, draftPos;
        private ServerPlayer op1, op0;
        private StormStage stage;
        private StormScore.Cue armedCue;
        private BlockPos armedFocus;
        private long startTick;
        private boolean issued, checkedReject, cleaned;
        private double peakPower;
        private int chunkWaitTicks;

        TerrainMutexRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
        }

        void start() {
            try {
                var rig = StormAssets.load().join();
                var preview = rig.frame(StormScore.sample(94, new StormScore.Cue(StormScore.Beat.PULL, 0, 1, 0, 0, -1, 0L)));
                var e1 = preview.eye(1);
                var f1 = preview.forward(1);
                var eye1 = Vec3.atLowerCornerOf(ORIGIN).add(e1.x, e1.y, e1.z);
                var strikeVec = eye1.add(f1.x * 84.0 - 20.0, f1.y * 84.0, f1.z * 84.0);
                strikePos = BlockPos.containing(strikeVec);
                var e0 = preview.eye(0);
                var f0 = preview.forward(0);
                var eye0 = Vec3.atLowerCornerOf(ORIGIN).add(e0.x, e0.y, e0.z);
                var draftVec = eye0.add(f0.x * 84.0, f0.y * 84.0, f0.z * 84.0);
                draftPos = BlockPos.containing(draftVec);
                forceCorridor(level, forced, eye1, Vec3.atCenterOf(strikePos), 10);
                forceCorridor(level, forced, eye0, Vec3.atCenterOf(draftPos), 10);
                h.runAfterDelay(2, this::waitChunks);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void waitChunks() {
            if (cleaned) return;
            boolean pending = false;
            try {
                if (neighborhoodReady(level, strikePos) && neighborhoodReady(level, draftPos)) {
                    pending = true;
                    step();
                    return;
                }
                chunkWaitTicks += 2;
                if (chunkWaitTicks >= 100) {
                    h.fail("Timed out waiting for terrain mutex chunks strikePos=" + strikePos + " draftPos=" + draftPos);
                    return;
                }
                pending = true;
                h.runAfterDelay(2, this::waitChunks);
            } finally {
                if (!pending) cleanup();
            }
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            try {
                if (stage != null) stage.work().beam.resetAll();
            } catch (Throwable ignored) {}
            try {
                if (strikePos != null && level.hasChunkAt(strikePos))
                    level.setBlock(strikePos, Blocks.AIR.defaultBlockState(), 3);
            } catch (Throwable ignored) {}
            try {
                if (op1 != null) level.removePlayerImmediately(op1, Entity.RemovalReason.DISCARDED);
            } catch (Throwable ignored) {}
            try {
                if (op0 != null) level.removePlayerImmediately(op0, Entity.RemovalReason.DISCARDED);
            } catch (Throwable ignored) {}
            for (var c : forced) {
                try { level.setChunkForced(c.x, c.z, false); } catch (Throwable ignored) {}
            }
            forced.clear();
        }

        private void step() {
            if (cleaned) return;
            var data = level.getDataStorage();
            var prev = data.get(StormStage.FACTORY, StormStage.FILE);
            boolean pending = false;
            try {
                if (!issued) {
                    issued = true;
                    op1 = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "MutexOp1")) {
                        @Override protected int getPermissionLevel() { return 2; }
                    };
                    op1.setGameMode(GameType.CREATIVE);
                    op1.setPos(Vec3.atCenterOf(strikePos).add(0, 3, 0));
                    level.addNewPlayer(op1);
                    stage = newLiveStage(level);
                    stage.work = new StormWork(stage.packet(level.getGameTime()).id(),
                            (w, key) -> key.equals(op1.getUUID()) ? op1 : w.getServer().getPlayerList().getPlayer(key));
                    data.set(StormStage.FILE, stage);
                    startTick = level.getGameTime();
                    StormStage.update(level);
                    level.setBlock(strikePos, Blocks.STONE.defaultBlockState(), 3);
                    op0 = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "MutexOp0")) {
                        @Override protected int getPermissionLevel() { return 2; }
                    };
                    op0.setGameMode(GameType.CREATIVE);
                    op0.setPos(Vec3.atCenterOf(draftPos).add(0, 3, 0));
                    level.addNewPlayer(op0);
                    // Arm head 1 with a real PULL cue + StormBeam terrain harvest slot (durable() is blocked by GameTest world.noSave).
                    h.assertTrue(executeCmd(level, op1, "flex storm pull 1 0 0") == 1,
                            "Failed to start PULL cue on head 1");
                    stage.focus = strikePos.immutable();
                    var p0 = stage.packet(startTick);
                    armedCue = p0.cue();
                    armedFocus = p0.focus();
                    stage.work().beam.arm(op1, strikePos, armedCue);
                    h.assertTrue(stage.work().beam.armed(1), "Head 1 terrain beam must be armed");
                } else {
                    data.set(StormStage.FILE, stage);
                    StormStage.update(level);
                }

                long now = level.getGameTime();
                long age = now - startTick;
                if (age >= StormScore.INTERRUPT_TICKS && !checkedReject) {
                    checkedReject = true;
                    // Both explicit head 0 and auto head -1 draft MUST be rejected while head 1 terrain is armed
                    h.assertTrue(executeCmd(level, op0, "flex storm draft 0 "
                            + draftPos.getX() + " " + draftPos.getY() + " " + draftPos.getZ()) == 0,
                            "Cross-head explicit draft must be rejected while terrain beam is armed");
                    h.assertTrue(executeCmd(level, op0, "flex storm draft -1 "
                            + draftPos.getX() + " " + draftPos.getY() + " " + draftPos.getZ()) == 0,
                            "Auto-head draft must be rejected while terrain beam is armed");
                    var pNow = stage.packet(now);
                    h.assertTrue(armedCue.equals(pNow.cue()) && java.util.Objects.equals(armedFocus, pNow.focus()),
                            "Rejected draft must not clobber armed terrain cue/focus");
                }

                var frame = stage.packet(now).sample(StormAssets.load().join(), now);
                peakPower = Math.max(peakPower, frame.head(1).power());

                if (checkedReject && peakPower >= 0.999) {
                    h.assertTrue(stage.work().beam.armed(1) || level.getBlockState(strikePos).isAir(),
                            "Armed terrain beam on head 1 must remain intact or complete harvest");
                    h.succeed();
                    return;
                }
                if (age >= 132) {
                    h.fail("Expected terrain strike to retain peakPower=1.0; peakPower="
                            + peakPower + " armed1=" + stage.work().beam.armed(1));
                    return;
                }
                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail(e.getMessage());
            } finally {
                data.set(StormStage.FILE, prev);
                if (!pending) cleanup();
            }
        }
    }

    /** Live 3-head concurrent draft + revocation/promotion continuity + pre-forced chunk preservation test. */
    private static final class LiveThreeBeamRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final boolean testRevocation;
        private final ArrayList<ChunkPos> forced = new ArrayList<>();
        private final ServerPlayer[] ops = new ServerPlayer[StormBeam.HEADS];
        private final Pig[] witnesses = new Pig[StormBeam.HEADS];
        private final BlockPos[] aims = new BlockPos[StormBeam.HEADS];
        private final Vec3[] eyePos = new Vec3[StormBeam.HEADS];
        private ChunkPos preForcedChunk;
        private boolean preForcedOwned;
        private Pig protectedPig;
        private StormStage stage;
        private long startTick;
        private boolean issued, sawAllThreeSameTick, revokedPrimary, checkedSmoothPromotion, sawPromotedSurvivors, released, cleaned;
        private long releaseTick;
        private int chunkWaitTicks;

        LiveThreeBeamRun(GameTestHelper h, boolean testRevocation) {
            this.h = h;
            this.level = h.getLevel();
            this.testRevocation = testRevocation;
        }

        void start() {
            try {
                var rig = StormAssets.load().join();
                var previewCue = new StormScore.Cue(StormScore.Beat.PULL, 0, 1, 0, 0, -1, 0L);
                var pullPreview = rig.frame(StormScore.sample(94, previewCue));
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    var e = pullPreview.eye(head);
                    var f = pullPreview.forward(head);
                    eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x, e.y, e.z);
                    double lateralX = head == 1 ? -20.0 : (head == 0 ? 12.0 : -12.0);
                    var aimVec = eyePos[head].add(f.x * 84.0 + lateralX, f.y * 84.0, f.z * 84.0);
                    aims[head] = BlockPos.containing(aimVec);
                }
                // P2 #7 regression: pre-force a corridor chunk before forceCorridor runs; cleanup must NOT unforce it.
                preForcedChunk = new ChunkPos(aims[1]);
                preForcedOwned = level.setChunkForced(preForcedChunk.x, preForcedChunk.z, true);
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    forceCorridor(level, forced, eyePos[head], Vec3.atCenterOf(aims[head]), 10);
                }
                h.runAfterDelay(2, this::waitChunks);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void waitChunks() {
            if (cleaned) return;
            boolean pending = false;
            try {
                boolean ready = true;
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    if (!neighborhoodReady(level, aims[head])) { ready = false; break; }
                }
                if (ready) {
                    pending = true;
                    step();
                    return;
                }
                chunkWaitTicks += 2;
                if (chunkWaitTicks >= 100) {
                    h.fail("Timed out waiting for multi-beam aim chunks to reach ENTITY_TICKING");
                    return;
                }
                pending = true;
                h.runAfterDelay(2, this::waitChunks);
            } finally {
                if (!pending) cleanup();
            }
        }

        private void begin() throws CommandSyntaxException {
            var data = level.getDataStorage();
            stage = newLiveStage(level);
            data.set(StormStage.FILE, stage);

            startTick = level.getGameTime();
            StormStage.update(level);
            for (int head = 0; head < StormBeam.HEADS; head++) {
                ops[head] = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "DraftOp" + head)) {
                    @Override protected int getPermissionLevel() { return 2; }
                };
                ops[head].setGameMode(GameType.CREATIVE);
                ops[head].setPos(Vec3.atCenterOf(aims[head]).add(0, 2, 0));
                level.addNewPlayer(ops[head]);
            }

            // Authorize primary head 1 first, then authorize fixed independent targets for heads 0 and 2.
            var a1 = aims[1];
            h.assertTrue(executeCmd(level, ops[1], "flex storm draft 1 " + a1.getX() + " " + a1.getY() + " " + a1.getZ()) == 1,
                    "Failed to authorize primary draft for head 1");

            // P1 #2 regression: an unreachable secondary target (behind head 0) must be cleanly rejected at grant time
            var unreachable = BlockPos.containing(eyePos[0].add(0, 0, -60));
            ops[0].setPos(Vec3.atCenterOf(unreachable).add(0, 2, 0));
            h.assertTrue(executeCmd(level, ops[0], "flex storm draft 0 "
                    + unreachable.getX() + " " + unreachable.getY() + " " + unreachable.getZ()) == 0,
                    "Unreachable secondary target must be rejected at grant time");
            ops[0].setPos(Vec3.atCenterOf(aims[0]).add(0, 2, 0));

            for (int head = 0; head < StormBeam.HEADS; head++) {
                if (head != 1) {
                    var ah = aims[head];
                    h.assertTrue(executeCmd(level, ops[head], "flex storm draft " + head + " "
                            + ah.getX() + " " + ah.getY() + " " + ah.getZ()) == 1,
                            "Failed to authorize concurrent draft for head " + head);
                }
            }

            // Refresh actual eye positions from the active 3-head shared frame
            var rig = StormAssets.load().join();
            var activeFrame = rig.frame(stage.packet(startTick).sample(rig, startTick + 94));
            for (int head = 0; head < StormBeam.HEADS; head++) {
                var e = activeFrame.eye(head);
                eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x, e.y, e.z);
                var pig = EntityType.PIG.create(level);
                pig.setNoAi(true);
                pig.setNoGravity(true);
                pig.setPos(Vec3.atCenterOf(aims[head]));
                h.assertTrue(level.addFreshEntity(pig), "Failed to spawn witness pig " + head);
                witnesses[head] = pig;
            }

            protectedPig = EntityType.PIG.create(level);
            protectedPig.setNoAi(true);
            protectedPig.setNoGravity(true);
            protectedPig.setPos(witnesses[1].position().add(1, 0, 0));
            protectedPig.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG, startTick + 200);
            h.assertTrue(level.addFreshEntity(protectedPig), "Failed to spawn protected pig");
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            try { if (protectedPig != null) protectedPig.discard(); } catch (Throwable ignored) {}
            for (int i = 0; i < StormBeam.HEADS; i++) {
                try { if (witnesses[i] != null) witnesses[i].discard(); } catch (Throwable ignored) {}
                try { if (ops[i] != null) level.removePlayerImmediately(ops[i], Entity.RemovalReason.DISCARDED); } catch (Throwable ignored) {}
            }
            for (var c : forced) {
                try { level.setChunkForced(c.x, c.z, false); } catch (Throwable ignored) {}
            }
            forced.clear();
            // P2 #7: Verify pre-forced chunk remained forced after our cleanup, then release our test's own ticket.
            if (preForcedChunk != null) {
                boolean stillForced = level.getForcedChunks().contains(preForcedChunk.toLong());
                if (preForcedOwned) {
                    try { level.setChunkForced(preForcedChunk.x, preForcedChunk.z, false); } catch (Throwable ignored) {}
                }
                h.assertTrue(stillForced, "cleanup() must NOT unforce pre-existing force-loaded chunks");
            }
        }

        private void step() {
            if (cleaned) return;
            var data = level.getDataStorage();
            var prev = data.get(StormStage.FACTORY, StormStage.FILE);
            boolean pending = false;
            try {
                Vec3[] beforeVel = new Vec3[StormBeam.HEADS];
                var rig = StormAssets.load().join();
                StormScore.Pose poseBeforeUpdate = null;
                if (!issued) {
                    issued = true;
                    begin();
                    for (int head = 0; head < StormBeam.HEADS; head++) beforeVel[head] = Vec3.ZERO;
                } else {
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        beforeVel[head] = witnesses[head] != null ? witnesses[head].getDeltaMovement() : Vec3.ZERO;
                    }
                    poseBeforeUpdate = stage.packet(level.getGameTime()).sample(rig, level.getGameTime());
                    data.set(StormStage.FILE, stage);
                    StormStage.update(level);
                }
                long now = level.getGameTime();
                long age = now - startTick;
                h.assertTrue(protectedPig.getDeltaMovement().lengthSqr() < 1.e-6,
                        "Anti-re-suction protected entity must not be pulled");

                if (released) {
                    if (now - releaseTick >= 2) {
                        var after = stage.display(level, now);
                        h.assertTrue(after.beams().isEmpty(), "All beams must be cleared after release");
                        cleanup();
                        h.succeed();
                        return;
                    }
                    pending = true;
                    h.runAfterDelay(1, this::step);
                    return;
                }

                if (age >= 74 && age <= 116) {
                    var pkt = stage.display(level, now);
                    if (!revokedPrimary) {
                        // Same-tick paired check: 3-beam packet AND same-tick velocity delta on all 3 witnesses
                        boolean allThreePktNow = pkt.beams().size() == StormBeam.HEADS
                                && pkt.beam(0) != null && pkt.beam(1) != null && pkt.beam(2) != null;
                        boolean allThreeDeltaNow = true;
                        for (int head = 0; head < StormBeam.HEADS; head++) {
                            if (!deltaTowardEye(witnesses[head], eyePos[head], beforeVel[head], 0.005)) {
                                allThreeDeltaNow = false;
                                break;
                            }
                        }
                        if (allThreePktNow && allThreeDeltaNow) {
                            sawAllThreeSameTick = true;
                            if (!testRevocation) {
                                h.assertTrue(executeCmd(level, ops[1], "flex storm release") == 1,
                                        "Failed to release concurrent drafts");
                                released = true;
                                releaseTick = now;
                                pending = true;
                                h.runAfterDelay(1, this::step);
                                return;
                            }
                            // Revoke primary head (head 1) by moving op[1] > 96 blocks away
                            ops[1].setPos(Vec3.atCenterOf(aims[1]).add(160, 0, 0));
                            revokedPrimary = true;
                        }
                    } else {
                        var pktNow = stage.packet(now);
                        int promotedLead = pktNow.cue().lead();
                        var poseAfter = pktNow.sample(rig, now);
                        // P2 #4 continuity: no 8-block root teleport on revocation/promotion tick
                        if (poseBeforeUpdate != null && pktNow.switchTick() == now) {
                            double dxJump = Math.abs(poseAfter.dx() - poseBeforeUpdate.dx());
                            double yaw0Jump = Math.abs(poseAfter.head(0).yaw() - poseBeforeUpdate.head(0).yaw());
                            h.assertTrue(dxJump < 0.5 && yaw0Jump < 2.0,
                                    "Primary promotion must transition smoothly without teleport; dxJump="
                                            + dxJump + " yaw0Jump=" + yaw0Jump);
                            checkedSmoothPromotion = true;
                        }
                        boolean head1Stopped = witnesses[1].getDeltaMovement().subtract(beforeVel[1]).lengthSqr() < 1.e-6;
                        // Both surviving heads (0 and 2) must stay live in packet AND impart same-tick pull delta
                        if (pkt.beam(1) == null && pkt.beam(0) != null && pkt.beam(2) != null
                                && pkt.beams().size() == 2
                                && (promotedLead == 0 || promotedLead == 2)
                                && deltaTowardEye(witnesses[0], eyePos[0], beforeVel[0], 0.005)
                                && deltaTowardEye(witnesses[2], eyePos[2], beforeVel[2], 0.005)
                                && head1Stopped) {
                            h.assertTrue(checkedSmoothPromotion,
                                    "Must observe smooth switchTick promotion continuity before succeeding");
                            sawPromotedSurvivors = true;
                            h.assertTrue(executeCmd(level, ops[0], "flex storm release") == 1,
                                    "Failed to release surviving drafts");
                            released = true;
                            releaseTick = now;
                            pending = true;
                            h.runAfterDelay(1, this::step);
                            return;
                        }
                    }
                }

                if (age >= 120) {
                    h.fail("Timed out waiting for multi-beam live assertions; sawThree=" + sawAllThreeSameTick
                            + " revoked=" + revokedPrimary + " promoted=" + sawPromotedSurvivors);
                    return;
                }
                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail(e.getMessage());
            } finally {
                data.set(StormStage.FILE, prev);
                if (!pending) cleanup();
            }
        }
    }

    /**
     * P0-Blocker End-to-End Proof:
     * Head 0 and Head 1 both authorized via real `flex storm draft` commands converging at s=500;
     * ONE single Pig UUID placed in the physical overlap midpoint receives verified live contributions
     * from BOTH heads on the exact same tick, matching StormDraft.combine(before, [push0, push1]).
     */
    private static final class RealOverlapRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final ArrayList<ChunkPos> forced = new ArrayList<>();
        private BlockPos aim0, aim1, midBlock;
        private Vec3 midPos;
        private ServerPlayer op;
        private Pig sharedPig;
        private StormStage stage;
        private long startTick;
        private boolean issued, cleaned;
        private int chunkWaitTicks;

        RealOverlapRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
        }

        void start() {
            try {
                var rig = StormAssets.load().join();
                // Sample body with head 1 leading (yaw=-17.5, pitch=+11.5) and head 0 independent (yaw=+17.5, pitch=-11.5)
                var c1 = new StormScore.Cue(StormScore.Beat.PULL, 0, 1, -17.5, 11.5, -1, 1L);
                var c0 = new StormScore.Cue(StormScore.Beat.PULL, 0, 0, 17.5, -11.5, -1, 2L);
                var f = rig.frame(StormScore.sample(94, c1, List.of(c0)));
                var originVec = Vec3.atLowerCornerOf(ORIGIN);
                var e0 = originVec.add(f.eye(0).x, f.eye(0).y, f.eye(0).z);
                var d0 = new Vec3(f.forward(0).x, f.forward(0).y, f.forward(0).z).normalize();
                var e1 = originVec.add(f.eye(1).x, f.eye(1).y, f.eye(1).z);
                var d1 = new Vec3(f.forward(1).x, f.forward(1).y, f.forward(1).z).normalize();
                var q0 = e0.add(d0.scale(500.0));
                var q1 = e1.add(d1.scale(500.0));
                midPos = q0.add(q1).scale(0.5);
                aim0 = BlockPos.containing(q0);
                aim1 = BlockPos.containing(q1);
                midBlock = BlockPos.containing(midPos);

                // Force-load target & overlap neighborhoods plus ray corridors
                forceCorridor(level, forced, e0, q0, 16);
                forceCorridor(level, forced, e1, q1, 16);
                forceCorridor(level, forced, e0, midPos, 16);
                forceCorridor(level, forced, e1, midPos, 16);
                h.runAfterDelay(2, this::waitChunks);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void waitChunks() {
            if (cleaned) return;
            boolean pending = false;
            try {
                if (neighborhoodReady(level, aim0) && neighborhoodReady(level, aim1) && neighborhoodReady(level, midBlock)) {
                    pending = true;
                    step();
                    return;
                }
                chunkWaitTicks += 2;
                if (chunkWaitTicks >= 100) {
                    h.fail("Timed out waiting for overlap corridor chunks");
                    return;
                }
                pending = true;
                h.runAfterDelay(2, this::waitChunks);
            } finally {
                if (!pending) cleanup();
            }
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            try { if (sharedPig != null) sharedPig.discard(); } catch (Throwable ignored) {}
            try { if (op != null) level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED); } catch (Throwable ignored) {}
            for (var c : forced) {
                try { level.setChunkForced(c.x, c.z, false); } catch (Throwable ignored) {}
            }
            forced.clear();
        }

        private void step() {
            if (cleaned) return;
            var data = level.getDataStorage();
            var prev = data.get(StormStage.FACTORY, StormStage.FILE);
            boolean pending = false;
            try {
                if (!issued) {
                    issued = true;
                    stage = newLiveStage(level);
                    data.set(StormStage.FILE, stage);
                    startTick = level.getGameTime();
                    StormStage.update(level);

                    // Single operator at midPos is within 57 < 96 blocks of BOTH aim0 and aim1
                    op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "OverlapOp")) {
                        @Override protected int getPermissionLevel() { return 2; }
                    };
                    op.setGameMode(GameType.CREATIVE);
                    op.setPos(midPos.add(0, 3, 0));
                    level.addNewPlayer(op);

                    h.assertTrue(executeCmd(level, op, "flex storm draft 1 "
                            + aim1.getX() + " " + aim1.getY() + " " + aim1.getZ()) == 1,
                            "Failed to authorize head 1 for overlap test");
                    h.assertTrue(executeCmd(level, op, "flex storm draft 0 "
                            + aim0.getX() + " " + aim0.getY() + " " + aim0.getZ()) == 1,
                            "Failed to authorize head 0 for overlap test");

                    sharedPig = EntityType.PIG.create(level);
                    sharedPig.setNoAi(true);
                    sharedPig.setNoGravity(true);
                    sharedPig.setPos(midPos);
                    h.assertTrue(level.addFreshEntity(sharedPig), "Failed to spawn shared overlap pig");
                } else {
                    var before = sharedPig.getDeltaMovement();
                    var beforeBox = sharedPig.getBoundingBox();
                    var beforeMid = beforeBox.getCenter();
                    data.set(StormStage.FILE, stage);
                    StormStage.update(level);
                    long now = level.getGameTime();
                    long age = now - startTick;
                    if (age >= 76 && age <= 116) {
                        var pkt = stage.display(level, now);
                        var l0 = pkt.beam(0);
                        var l1 = pkt.beam(1);
                        if (l0 != null && l1 != null) {
                            var rig = StormAssets.load().join();
                            var frame = rig.frame(pkt.sample(rig, now));
                            var originVec = Vec3.atLowerCornerOf(ORIGIN);
                            Vec3[] pushes = new Vec3[2];
                            for (int head = 0; head < 2; head++) {
                                var beam = head == 0 ? l0 : l1;
                                double pwr = frame.action().head(head).power();
                                var eye = originVec.add(frame.eye(head).x, frame.eye(head).y, frame.eye(head).z);
                                var axis = new Vec3(frame.forward(head).x, frame.forward(head).y, frame.forward(head).z);
                                var line = beforeMid.subtract(eye);
                                double along = line.dot(axis);
                                var radial = line.subtract(axis.scale(along));
                                var vol = StormLightShape.sample(frame, head, beam.length(), false, 1, new Matrix4f(), 0, 0, 0, true);
                                double width = 0.78 * (vol.aperture() + vol.spread() * (along / vol.length()));
                                pushes[head] = StormDraft.push(before, axis, radial, width, pwr);
                            }
                            if (pushes[0] != null && pushes[1] != null) {
                                var after = sharedPig.getDeltaMovement();
                                var expected = StormDraft.combine(before, List.of(pushes[0], pushes[1]));
                                var only0 = StormDraft.combine(before, List.of(pushes[0]));
                                var only1 = StormDraft.combine(before, List.of(pushes[1]));
                                h.assertTrue(expected != null && after.distanceTo(expected) < 1.e-5,
                                        "Same-UUID same-tick velocity must match exact 2-beam superposition; after="
                                                + after + " expected=" + expected);
                                h.assertTrue(after.distanceTo(only0) > 1.e-3 && after.distanceTo(only1) > 1.e-3,
                                        "Both head 0 and head 1 must genuinely contribute on the same tick");
                                h.assertTrue(after.distanceTo(before) <= StormDraft.MAX_DELTA + 1.e-6,
                                        "Superposed single-tick delta must respect MAX_DELTA cap");
                                        h.succeed();
                                return;
                            }
                        }
                    }
                    if (age >= 120) {
                        h.fail("Timed out without observing genuine same-UUID same-tick 2-beam overlap");
                        return;
                    }
                }
                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail(e.getMessage());
            } finally {
                data.set(StormStage.FILE, prev);
                if (!pending) cleanup();
            }
        }
    }
}
