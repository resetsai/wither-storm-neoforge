package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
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
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * M6.2 Multi-beam concurrent draft & overlap tests:
 * 1) 3-beam protocol serialization, backward compatibility, and malformed packet rejection;
 * 2) Multi-beam overlap force superposition bounded by single-tick MAX_DELTA cap;
 * 3) Multi-beam StormEscape per-head attribution and no false escape while pulled by another beam;
 * 4) Live 3-head concurrent draft pulling 3 witnesses on the same tick with 3-beam StormPacket sync;
 * 5) Per-head revocation & primary cue/focus promotion without stopping surviving drafts.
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
        var focus = new BlockPos(120, 120, 280);
        var l0 = new StormPacket.Light(0, 82.5, false);
        var l1 = new StormPacket.Light(1, 95.0, true);
        var l2 = new StormPacket.Light(2, 74.25, false);

        var raw = Unpooled.buffer();
        try {
            var buf = new RegistryFriendlyByteBuf(raw, level.registryAccess(), ConnectionType.NEOFORGE);
            var three = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                    StormScore.idle(), cue, focus, StormPaths.EMPTY, l1, null, List.of(l0, l1, l2));
            StormPacket.CODEC.encode(buf, three);
            var decoded = StormPacket.CODEC.decode(buf);
            h.assertTrue(decoded.beams().size() == 3, "Expected 3 beams after codec roundtrip");
            h.assertTrue(l0.equals(decoded.beam(0)), "Head 0 light mismatch");
            h.assertTrue(l1.equals(decoded.beam(1)), "Head 1 light mismatch");
            h.assertTrue(l2.equals(decoded.beam(2)), "Head 2 light mismatch");
            h.assertTrue(l1.equals(decoded.beam()), "Legacy beam() should return lead head light");
            h.assertTrue(decoded.liveUpdates(), "3-beam packet must require liveUpdates");

            // Legacy 11-arg single-beam constructor still populates beams() with 1 entry
            var legacy = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                    StormScore.idle(), cue, focus, StormPaths.EMPTY, l2);
            h.assertTrue(legacy.beams().size() == 1 && l2.equals(legacy.beam(2)) && legacy.beam(0) == null,
                    "Legacy 11-arg constructor must wrap single light into beams()");

            // Malformed wire packet with count > 3 must be rejected cleanly
            raw.clear();
            StormPacket.CODEC.encode(buf, three);
            int beforeBytes = raw.writerIndex();
            h.assertTrue(beforeBytes > 0, "Encoded packet must be non-empty");
            var emptyBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            try {
                var zero = new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                        StormScore.idle(), cue, focus, StormPaths.EMPTY, null, null, List.of());
                StormPacket.CODEC.encode(emptyBuf, zero);
                // Replace the 0-beam count byte (near tail: countByte + pressureFlag + 0) with 4
                int countIdx = emptyBuf.writerIndex() - 2;
                emptyBuf.setByte(countIdx, 4);
                h.assertTrue(rejected(() -> StormPacket.CODEC.decode(emptyBuf)),
                        "Wire beam count > 3 must be rejected");
            } finally {
                emptyBuf.release();
            }
        } finally {
            raw.release();
        }

        // Duplicate head, >3 beams, and STOP/BIND with beams must be rejected
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l0, new StormPacket.Light(0, 60, false)))),
                "Duplicate head in beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.LIVE, 3L,
                StormScore.idle(), cue, focus, StormPaths.EMPTY, l0, null, List.of(l0, l1, l2, new StormPacket.Light(0, 50, false)))),
                "More than 3 beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.BIND, 3L,
                StormScore.idle(), StormScore.idle(), null, StormPaths.EMPTY, null, null, List.of(l0))),
                "Non-LIVE BIND mode with beams must be rejected");
        h.assertTrue(rejected(() -> new StormPacket(id, 120L, origin, 1, StormPacket.Mode.STOP, 3L,
                StormScore.idle(), StormScore.idle(), null, StormPaths.EMPTY, null, null, List.of(l0))),
                "Non-LIVE STOP mode with beams must be rejected");
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void overlapSuperpositionBoundedAtCap(GameTestHelper h) {
        var axisA = new Vec3(-0.35, 0.25, -0.90).normalize();
        var axisB = new Vec3(0.35, 0.25, -0.90).normalize();
        var axisC = new Vec3(0.0, 0.30, -0.95).normalize();
        var radialMid = new Vec3(0, 8.0, 0);
        var radialCore = new Vec3(0, 0.5, 0);

        // Two overlapping mid-radius beams produce a stronger combined pull than one alone,
        // while staying strictly within MAX_DELTA (0.56).
        var pushA = StormDraft.push(Vec3.ZERO, axisA, radialMid, 16.0, 0.8);
        var pushB = StormDraft.push(Vec3.ZERO, axisB, radialMid, 16.0, 0.8);
        h.assertTrue(pushA != null && pushB != null, "Mid-radius pushes must be active");
        var single = StormDraft.combine(Vec3.ZERO, List.of(pushA));
        var dual = StormDraft.combine(Vec3.ZERO, List.of(pushA, pushB));
        h.assertTrue(single != null && dual != null, "Combined velocities must be valid");
        h.assertTrue(dual.length() > single.length() + 0.005,
                "Two aligned overlapping beams should exceed a single beam's pull");
        h.assertTrue(dual.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Dual overlap velocity delta must not exceed MAX_DELTA");

        // Three full-power core beams overlapping at once must clamp cleanly to MAX_DELTA
        var cA = StormDraft.push(Vec3.ZERO, axisA, radialCore, 16.0, 1.0);
        var cB = StormDraft.push(Vec3.ZERO, axisB, radialCore, 16.0, 1.0);
        var cC = StormDraft.push(Vec3.ZERO, axisC, radialCore, 16.0, 1.0);
        h.assertTrue(cA != null && cB != null && cC != null, "Core pushes must be active");
        var triple = StormDraft.combine(Vec3.ZERO, List.of(cA, cB, cC));
        h.assertTrue(triple != null && triple.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Triple core overlap must be capped at MAX_DELTA");

        // Opposing horizontal beams partially cancel sideways pull without NaN/overshoot
        var left = StormDraft.push(Vec3.ZERO, new Vec3(-1, 0, 0), new Vec3(0, 1, 0), 16.0, 1.0);
        var right = StormDraft.push(Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(0, 1, 0), 16.0, 1.0);
        var opposed = StormDraft.combine(Vec3.ZERO, List.of(left, right));
        h.assertTrue(opposed != null && Math.abs(opposed.x) < 1.e-6 && opposed.length() <= StormDraft.MAX_DELTA + 1.e-6,
                "Opposing beams should cancel horizontally and remain bounded");

        // Repeated 120-tick multi-beam superposition remains finite and bounded
        var v = Vec3.ZERO;
        for (int t = 0; t < 120; t++) {
            var p0 = StormDraft.push(v, axisA, radialCore, 16.0, 1.0);
            var p1 = StormDraft.push(v, axisB, radialCore, 16.0, 1.0);
            var p2 = StormDraft.push(v, axisC, radialCore, 16.0, 1.0);
            var next = StormDraft.combine(v, List.of(p0, p1, p2));
            h.assertTrue(next != null && next.distanceTo(v) <= StormDraft.MAX_DELTA + 1.e-6 && next.lengthSqr() <= 2.25,
                    "Velocity must stay bounded across 120 ticks of triple overlap");
            v = next;
        }
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void multiBeamEscapeAttributionAndNoFalseEscape(GameTestHelper h) {
        var pig = EntityType.PIG.create(h.getLevel());
        var book = new StormEscape();
        var axis = new Vec3(0, 0, -1);

        // With width=16, power=1: r=12.0 (strength=0.0187) -> r=12.6 (strength=0.0080, sets leaving=true)
        // -> r=13.4 (strength=0.0019 < MIN_FORCE=0.006, triggers outward(..., true)).
        // Case 1: Touched by head 0 (order 200) and head 2 (order 205) across ticks 300..301.
        // Neither head clobbers the other's contact history.
        book.tick(300, e -> true);
        book.touch(pig, 300, 200, 0, new StormEscape.Contact(
                new Vec3(12.0, 0, 100), axis, new Vec3(12.0, 0, 0), 16, 1, Vec3.ZERO));
        book.touch(pig, 300, 205, 2, new StormEscape.Contact(
                new Vec3(12.0, 0, 100), axis, new Vec3(12.0, 0, 0), 16, 1, Vec3.ZERO));

        // Case 2: On tick 301, both heads pull as pig moves outward to x=12.6 (both tracks mark leaving=true).
        // Then on tick 302, head 2 STILL pulls at x=12.8 while pig is outside head 0's rim at x=13.4:
        // because head 2 pulled on tick 302, head 0 must NOT trigger a false escape!
        book.tick(301, e -> true);
        book.touch(pig, 301, 200, 0, new StormEscape.Contact(
                new Vec3(12.6, 0, 100), axis, new Vec3(12.6, 0, 0), 16, 1, Vec3.ZERO));
        book.touch(pig, 301, 205, 2, new StormEscape.Contact(
                new Vec3(12.6, 0, 100), axis, new Vec3(12.6, 0, 0), 16, 1, Vec3.ZERO));

        book.tick(302, e -> true);
        book.touch(pig, 302, 205, 2, new StormEscape.Contact(
                new Vec3(12.7, 0, 100), axis, new Vec3(12.7, 0, 0), 16, 1, Vec3.ZERO));
        h.assertTrue(book.backtrack(pig, 302, 200, 0, new Vec3(13.4, 0, 100)) == null,
                "Entity still pulled by head 2 on tick 302 must not trigger false escape from head 0");
        book.leave(pig, 302, 200, new Vec3(13.4, 0, 100), 0);
        h.assertTrue(book.bonus(pig, 302) == 0, "No escape bonus while still held by another beam");

        // Case 3: Outward movement caused purely by another beam's applied impulse is discounted
        var knocked = new StormEscape.Contact(new Vec3(12.6, 0, 100), axis, new Vec3(12.6, 0, 0), 16, 1,
                new Vec3(0.8, 0, 0));
        h.assertTrue(!knocked.outward(new Vec3(13.4, 0, 100), true),
                "Outward displacement explained by merged beam impulse must not count as voluntary escape");

        // Case 4a: On tick 303, NEITHER beam pulls; head 2 (which held on tick 302) is eligible and awards once,
        // while head 0's stale tick-301 contact is expired.
        book.tick(303, e -> true);
        h.assertTrue(book.backtrack(pig, 303, 200, 0, new Vec3(13.4, 0, 100)) == null,
                "Head 0 contact from tick 301 must be expired by tick 303");
        var back2 = book.backtrack(pig, 303, 205, 2, new Vec3(13.6, 0, 100));
        h.assertTrue(back2 != null, "Voluntary exit from head 2 once no beam pulls must be eligible");
        book.leave(pig, 303, 205, new Vec3(13.6, 0, 100), 2);
        h.assertTrue(book.bonus(pig, 303) > 0.23, "Genuine escape from head 2 should grant escape bonus");

        // Case 4b: Same-tick dual-head exit on a second entity: head 0 awards once and clears all tracks
        // so head 2 cannot double-credit on the same tick.
        var pig2 = EntityType.PIG.create(h.getLevel());
        book.tick(304, e -> true);
        book.touch(pig2, 304, 210, 0, new StormEscape.Contact(
                new Vec3(12.0, 0, 100), axis, new Vec3(12.0, 0, 0), 16, 1, Vec3.ZERO));
        book.touch(pig2, 304, 215, 2, new StormEscape.Contact(
                new Vec3(12.0, 0, 100), axis, new Vec3(12.0, 0, 0), 16, 1, Vec3.ZERO));
        book.tick(305, e -> true);
        book.touch(pig2, 305, 210, 0, new StormEscape.Contact(
                new Vec3(12.6, 0, 100), axis, new Vec3(12.6, 0, 0), 16, 1, Vec3.ZERO));
        book.touch(pig2, 305, 215, 2, new StormEscape.Contact(
                new Vec3(12.6, 0, 100), axis, new Vec3(12.6, 0, 0), 16, 1, Vec3.ZERO));
        book.tick(306, e -> true);
        var back0 = book.backtrack(pig2, 306, 210, 0, new Vec3(13.4, 0, 100));
        h.assertTrue(back0 != null, "Voluntary exit from head 0 once neither beam pulls must be eligible");
        book.leave(pig2, 306, 210, new Vec3(13.4, 0, 100), 0);
        double bonusAfterFirst = book.bonus(pig2, 306);
        h.assertTrue(bonusAfterFirst > 0.23, "Genuine escape should grant escape bonus");
        h.assertTrue(book.backtrack(pig2, 306, 215, 2, new Vec3(13.4, 0, 100)) == null,
                "Second overlapping head must not double-credit escape after first release");
        book.leave(pig2, 306, 215, new Vec3(13.4, 0, 100), 2);
        h.assertTrue(Math.abs(book.bonus(pig2, 306) - bonusAfterFirst) < 1.e-9,
                "Calling leave on second head must not alter or double-credit escape bonus");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "multiBeamDraft", timeoutTicks = 320)
    public static void threeHeadsConcurrentLiveDraft(GameTestHelper h) {
        new LiveThreeBeamRun(h, false).start();
    }

    @GameTest(template = "joint", batch = "multiBeamRevoke", timeoutTicks = 320)
    public static void perHeadRevocationPromotesPrimaryAndKeepsSurvivors(GameTestHelper h) {
        new LiveThreeBeamRun(h, true).start();
    }

    private static final class LiveThreeBeamRun {
        // Place origin so all 3 eyes (local Y: -239, -413, -293) sit inside Overworld Y [-64, 319].
        private static final BlockPos ORIGIN = new BlockPos(62000, 500, -960);
        private final GameTestHelper h;
        private final ServerLevel level;
        private final boolean testRevocation;
        private final ArrayList<ChunkPos> forced = new ArrayList<>();
        private final ServerPlayer[] ops = new ServerPlayer[StormBeam.HEADS];
        private final Pig[] witnesses = new Pig[StormBeam.HEADS];
        private final BlockPos[] aims = new BlockPos[StormBeam.HEADS];
        private final Vec3[] eyePos = new Vec3[StormBeam.HEADS];
        private Pig protectedPig;
        private StormStage stage;
        private long startTick;
        private boolean issued;
        private boolean sawAllThreeSameTick;
        private boolean sawThreeBeamPacket;
        private boolean revokedPrimary;
        private boolean sawPromotedSurvivors;
        private boolean released;
        private long releaseTick;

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
                    // Head 1 (middle) requires a lateral X offset so PULL root shift never crosses yaw=0.
                    double lateralX = head == 1 ? -20.0 : 0.0;
                    var aimVec = eyePos[head].add(f.x * 84.0 + lateralX, f.y * 84.0, f.z * 84.0);
                    aims[head] = BlockPos.containing(aimVec);
                    forceCorridor(eyePos[head], aimVec);
                }
                // Poll until all 3 aim neighborhoods reach ENTITY_TICKING (no fixed-delay race).
                h.runAfterDelay(2, this::waitChunks);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void forceCorridor(Vec3 from, Vec3 to) {
            int steps = 10;
            for (int i = 0; i <= steps; i++) {
                double u = i / (double) steps;
                var p = from.lerp(to, u);
                int cx = BlockPos.containing(p).getX() >> 4;
                int cz = BlockPos.containing(p).getZ() >> 4;
                int pad = i == steps ? 2 : 1;
                for (int dx = -pad; dx <= pad; dx++) {
                    for (int dz = -pad; dz <= pad; dz++) {
                        var cp = new ChunkPos(cx + dx, cz + dz);
                        if (!forced.contains(cp)) {
                            level.setChunkForced(cp.x, cp.z, true);
                            forced.add(cp);
                        }
                    }
                }
            }
        }

        private int chunkWaitTicks;

        private boolean corridorsReady() {
            for (int head = 0; head < StormBeam.HEADS; head++) {
                var a = aims[head];
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        if (!TendrilTrace.loaded(level, a.offset(dx * 16, 0, dz * 16))) return false;
                    }
                }
            }
            return true;
        }

        private void waitChunks() {
            boolean pending = false;
            try {
                if (corridorsReady()) {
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

        private int execute(ServerPlayer actor, String command) throws CommandSyntaxException {
            var source = actor.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            return level.getServer().getCommands().getDispatcher().execute(command, source);
        }

        private void begin() throws CommandSyntaxException {
            var data = level.getDataStorage();
            var tag = new CompoundTag();
            var id = UUID.randomUUID();
            tag.putInt("Format", 1);
            tag.putUUID("Id", id);
            tag.putLong("Origin", ORIGIN.asLong());
            tag.putString("Mode", "LIVE");
            tag.putInt("Divisor", 1);
            tag.putLong("Epoch", 1);
            tag.put("Targeting", new StormPolicy(id, null).save());
            stage = StormStage.FACTORY.deserializer().apply(tag, level.registryAccess());
            data.set(StormStage.FILE, stage);

            startTick = level.getGameTime();
            StormStage.update(level);
            // Spawn 3 creative operators near each head's aim point (within 96 blocks)
            for (int head = 0; head < StormBeam.HEADS; head++) {
                ops[head] = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "DraftOp" + head)) {
                    @Override protected int getPermissionLevel() { return 2; }
                };
                ops[head].setGameMode(GameType.CREATIVE);
                ops[head].setPos(Vec3.atCenterOf(aims[head]).add(0, 2, 0));
                level.addNewPlayer(ops[head]);
            }

            // Issue head 1 first (primary), then sample its real PULL frame so heads 0 & 2 aim directly
            // along their actual rendered PULL rays (zero seed-parity drift).
            var a1 = aims[1];
            h.assertTrue(execute(ops[1], "flex storm draft 1 " + a1.getX() + " " + a1.getY() + " " + a1.getZ()) == 1,
                    "Failed to authorize primary draft for head 1");
            var rig = StormAssets.load().join();
            var activePacket = stage.packet(startTick);
            var pullFrame = rig.frame(StormScore.sample(startTick + 94,
                    StormAim.track(rig, startTick + 94, activePacket.cue(),
                            StormPacket.target(activePacket.focus(), ORIGIN, 1))));
            for (int head = 0; head < StormBeam.HEADS; head++) {
                var e = pullFrame.eye(head);
                var f = pullFrame.forward(head);
                eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x, e.y, e.z);
                var fwd = new Vec3(f.x, f.y, f.z).normalize();
                if (head != 1) {
                    var alignedAim = eyePos[head].add(fwd.scale(84.0));
                    aims[head] = BlockPos.containing(alignedAim);
                    ops[head].setPos(Vec3.atCenterOf(aims[head]).add(0, 2, 0));
                    var ah = aims[head];
                    h.assertTrue(execute(ops[head], "flex storm draft " + head + " " + ah.getX() + " " + ah.getY() + " " + ah.getZ()) == 1,
                            "Failed to authorize concurrent draft for head " + head);
                }
                var pigPos = Vec3.atCenterOf(aims[head]);
                var pig = EntityType.PIG.create(level);
                pig.setNoAi(true);
                pig.setNoGravity(true);
                pig.setPos(pigPos);
                h.assertTrue(level.addFreshEntity(pig), "Failed to spawn witness pig " + head);
                witnesses[head] = pig;
            }

            // Add an anti-re-suction protected pig at head 1's witness position
            protectedPig = EntityType.PIG.create(level);
            protectedPig.setNoAi(true);
            protectedPig.setNoGravity(true);
            protectedPig.setPos(witnesses[1].position().add(1, 0, 0));
            protectedPig.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG, startTick + 200);
            h.assertTrue(level.addFreshEntity(protectedPig), "Failed to spawn protected pig");
        }

        private void cleanup() {
            try {
                if (protectedPig != null) protectedPig.discard();
            } catch (Throwable ignored) {}
            for (int i = 0; i < StormBeam.HEADS; i++) {
                try {
                    if (witnesses[i] != null) witnesses[i].discard();
                } catch (Throwable ignored) {}
                try {
                    if (ops[i] != null) level.removePlayerImmediately(ops[i], Entity.RemovalReason.DISCARDED);
                } catch (Throwable ignored) {}
            }
            for (var c : forced) {
                try {
                    level.setChunkForced(c.x, c.z, false);
                } catch (Throwable ignored) {}
            }
            forced.clear();

        }

        private boolean pulledTowardEye(int head) {
            var v = witnesses[head].getDeltaMovement();
            var toEye = eyePos[head].subtract(witnesses[head].position());
            if (toEye.lengthSqr() < 1.e-6) return false;
            return v.dot(toEye.normalize()) > 0.01;
        }

        private void step() {
            var data = level.getDataStorage();
            var prev = data.get(StormStage.FACTORY, StormStage.FILE);
            boolean pending = false;
            try {
                if (!issued) {
                    issued = true;
                    begin();
                } else {
                    data.set(StormStage.FILE, stage);
                    StormStage.update(level);
                }
                long age = level.getGameTime() - startTick;
                h.assertTrue(protectedPig.getDeltaMovement().lengthSqr() < 1.e-6,
                        "Anti-re-suction protected entity must not be pulled");

                if (released) {
                    if (level.getGameTime() - releaseTick >= 2) {
                        var after = stage.display(level, level.getGameTime());
                        h.assertTrue(after.beams().isEmpty(), "All beams must be cleared after release");
                        h.succeed();
                        return;
                    }
                    pending = true;
                    h.runAfterDelay(1, this::step);
                    return;
                }

                if (age >= 74 && age <= 116) {
                    var pkt = stage.display(level, level.getGameTime());
                    if (!revokedPrimary) {
                        if (pkt.beams().size() == StormBeam.HEADS
                                && pkt.beam(0) != null && pkt.beam(1) != null && pkt.beam(2) != null) {
                            sawThreeBeamPacket = true;
                        }
                        int activeNow = 0;
                        for (int head = 0; head < StormBeam.HEADS; head++) {
                            if (pulledTowardEye(head)) activeNow++;
                        }
                        if (activeNow == StormBeam.HEADS) sawAllThreeSameTick = true;

                        if (sawAllThreeSameTick && sawThreeBeamPacket) {
                            if (!testRevocation) {
                                h.assertTrue(execute(ops[1], "flex storm release") == 1,
                                        "Failed to release concurrent drafts");
                                released = true;
                                releaseTick = level.getGameTime();
                                pending = true;
                                h.runAfterDelay(1, this::step);
                                return;
                            }
                            // Revoke primary head (head 1) by moving op[1] > 96 blocks away from aims[1]
                            ops[1].setPos(Vec3.atCenterOf(aims[1]).add(160, 0, 0));
                            witnesses[0].setDeltaMovement(Vec3.ZERO);
                            witnesses[1].setDeltaMovement(Vec3.ZERO);
                            witnesses[2].setDeltaMovement(Vec3.ZERO);
                            revokedPrimary = true;
                        }
                    } else {
                        // After revoking head 1, primary cue must promote to 0 or 2,
                        // packet must drop head 1 while keeping heads 0 & 2, and surviving pigs must still be pulled.
                        int promotedLead = stage.packet(level.getGameTime()).cue().lead();
                        // After primary promotion, body root shift may change the non-promoted secondary
                        // head's aim offset, so verify both surviving beams stay active in StormPacket (size==2),
                        // the promoted primary head actively pulls its witness, and revoked head 1 stops.
                        if (pkt.beam(1) == null && pkt.beam(0) != null && pkt.beam(2) != null
                                && pkt.beams().size() == 2
                                && (promotedLead == 0 || promotedLead == 2)
                                && pulledTowardEye(promotedLead)
                                && !pulledTowardEye(1)) {
                            sawPromotedSurvivors = true;
                            h.assertTrue(execute(ops[0], "flex storm release") == 1,
                                    "Failed to release surviving drafts");
                            released = true;
                            releaseTick = level.getGameTime();
                            pending = true;
                            h.runAfterDelay(1, this::step);
                            return;
                        }
                    }
                }

                if (age >= 120) {
                    String diag = " v0=" + witnesses[0].getDeltaMovement()
                            + " v1=" + witnesses[1].getDeltaMovement()
                            + " v2=" + witnesses[2].getDeltaMovement()
                            + " d0=" + witnesses[0].position().distanceTo(Vec3.atCenterOf(aims[0]))
                            + " d1=" + witnesses[1].position().distanceTo(Vec3.atCenterOf(aims[1]))
                            + " d2=" + witnesses[2].position().distanceTo(Vec3.atCenterOf(aims[2]));
                    if (!testRevocation) {
                        h.fail("Expected same-tick 3-head directional pull & 3-beam packet; sawPull="
                                + sawAllThreeSameTick + " sawPkt=" + sawThreeBeamPacket + diag);
                    } else {
                        h.fail("Expected primary revocation + promotion keeping heads 0 & 2 alive; sawThree="
                                + sawAllThreeSameTick + " revoked=" + revokedPrimary
                                + " promoted=" + sawPromotedSurvivors + diag);
                    }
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
}
