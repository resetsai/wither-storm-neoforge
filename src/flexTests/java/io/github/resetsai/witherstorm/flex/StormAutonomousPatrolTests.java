package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * M6.2 PR 3 closure GameTests for 「眼部牵引光束」:
 * 1) Rim-wound attenuation wired into terrain slab lifting (StormEyeMask.rimGain -> BeamSlab.effectiveBudget -> StormBeam);
 * 2) Multi-head autonomous patrol long-running lifetime & target fan-out (preferredExclude);
 * 3) Live 1:1 3-head autonomous patrol: independent acquisition, 3 concurrent beams on 3 distinct targets,
 *    single-head retract on eye darkening without interrupting surviving 2 heads, and autonomous re-acquisition after repair.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormAutonomousPatrolTests {
    private static final BlockPos ORIGIN = new BlockPos(64000, 500, -960);
    private static final int LIVE_TIMEOUT = 420;

    @GameTest(template = "joint", batch = "autonomousPatrol")
    public static void rimWoundAttenuatesTerrainSlabBudget(GameTestHelper h) {
        var level = h.getLevel();
        StormAssets.load().join();

        // 1) Monotonic rimGain() curve: intact = 1.0, partial rim wound < 0.7, dark = 0.0
        h.assertTrue(StormEyeMask.CLEAR.rimGain() == 1.0, "Intact eye must have rimGain 1.0");
        h.assertTrue(StormEyeMask.UNVERIFIED.rimGain() == 0.0, "Unverified/dark eye must have rimGain 0.0");

        // Damage ~25% of middle eye's outer rim (484 pixels) without touching core optical shafts
        var damaged = new BitSet(StormEyeMask.AREA);
        int marked = 0;
        for (int py = 0; py < StormEyeMask.SIDE && marked < 484; py++) {
            for (int px = 0; px < StormEyeMask.SIDE && marked < 484; px++) {
                if (Math.abs(px - 22) <= 4 && Math.abs(py - 22) <= 4) continue;
                damaged.set(py * StormEyeMask.SIDE + px);
                marked++;
            }
        }
        var rimMask = new StormEyeMask(1, 0, damaged);
        h.assertTrue(!rimMask.dark(), "25% rim wound must remain non-dark");
        double gain = rimMask.rimGain();
        h.assertTrue(gain > 0.32 && gain < 0.70, "Expected 25% rim wound gain in (0.32, 0.70), got " + gain);
        h.assertTrue(BeamSlab.effectiveBudget(9, 1.0) == 9, "Intact effectiveBudget must be exact identity");
        h.assertTrue(BeamSlab.effectiveBudget(9, gain) <= 6, "Wounded effectiveBudget must drop below deepslate weight 7");
        h.assertTrue(BeamSlab.effectiveBudget(9, 0.0) == 0, "Dark effectiveBudget must be 0");

        // 2) Live StormBeam.withEyeMask check: 1-block DEEPSLATE (weight 7 < budget 9) passes intact eye,
        //    but is rejected by rim-wounded eye (effectiveBudget <= 6 <= resistance 7)
        var saved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
        var cell = h.absolutePos(new BlockPos(2, 4, 2));
        ServerPlayer op = null;
        try {
            var stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            StormStage.update(level);
            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RimSlabOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(Vec3.atCenterOf(cell).add(0, 2, 0));
            level.addNewPlayer(op);

            // Clear 3x3x4 box around cell so it has zero side/back support (resistance = weight(DEEPSLATE) = 7)
            for (int dy = -1; dy <= 3; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlockAndUpdate(cell.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            level.setBlockAndUpdate(cell, Blocks.DEEPSLATE.defaultBlockState());

            var lift = new StormLift(op, stage.packet(level.getGameTime()).id(), cell, Direction.UP, 1);
            h.assertTrue(lift.budget == 9 && lift.resistance == 7,
                    "Expected isolated deepslate slab budget=9 resistance=7, got " + lift.budget + "/" + lift.resistance);

            var cue = new StormScore.Cue(StormScore.Beat.PULL, level.getGameTime(), 1, 0, 0, -1, 1L);
            final ServerPlayer finalOp = op;

            // Intact eye accepts the deepslate slab
            var intactBeam = StormBeam.withEyeMask((w, id) -> id.equals(finalOp.getUUID()) ? finalOp : null,
                    (w, head) -> StormEyeMask.CLEAR);
            intactBeam.arm(op, cell, cue, lift);
            h.assertTrue(intactBeam.armed(1), "Intact eye must arm isolated deepslate slab");
            intactBeam.resetAll();

            // Rim-wounded eye rejects the same deepslate slab due to attenuated effectiveBudget
            var woundedBeam = StormBeam.withEyeMask((w, id) -> id.equals(finalOp.getUUID()) ? finalOp : null,
                    (w, head) -> rimMask);
            boolean rejected = false;
            try {
                woundedBeam.arm(op, cell, cue, lift);
            } catch (IllegalArgumentException | IllegalStateException e) {
                rejected = e.getMessage() != null && e.getMessage().contains("眼缘缺损");
            }
            h.assertTrue(rejected, "Rim-wounded eye must reject overweight deepslate slab");
            woundedBeam.resetAll();
        } finally {
            level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            if (op != null) {
                try { executeCmd(level, op, "flex storm stop"); } catch (Exception ignored) {}
                level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            }
            if (saved != null) level.getDataStorage().set(StormStage.FILE, saved);
            clearAllTestMasks();
        }
        h.succeed();
    }

    @GameTest(template = "joint", batch = "autonomousPatrol")
    public static void multiPatrolLifetimeAndTargetFanOut(GameTestHelper h) {
        h.assertTrue(StormPatrol.MULTI_LIFETIME == 24000L,
                "Multi-head autonomous patrol lifetime must be 24000 ticks (20 min)");
        h.assertTrue(StormPatrol.Mode.values().length == 4,
                "StormPatrol.Mode enum must remain backward-compatible (4 modes)");

        // Verify preferredExclude prefers un-targeted entity UUID when both are in sector
        var level = h.getLevel();
        var rig = StormAssets.load().join();
        var saved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
        var center = h.absolutePos(new BlockPos(2, 3, 2));
        ServerPlayer op = null;
        Husk huskA = null, huskB = null;
        try {
            var previewCue = new StormScore.Cue(StormScore.Beat.PULL, 0, 1, 0, 0, -1, 0L);
            var preview = rig.frame(StormScore.sample(94, previewCue));
            var e1 = preview.eye(1);
            var f1 = preview.forward(1);
            // Place storm origin so that head 1's eye + forward * 84 lands right on 'center'
            var origin = BlockPos.containing(Vec3.atCenterOf(center)
                    .subtract(e1.x + f1.x * 84.0, e1.y + f1.y * 84.0, e1.z + f1.z * 84.0));
            var stage = newLiveStage(level, origin);
            level.getDataStorage().set(StormStage.FILE, stage);
            StormStage.update(level);

            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "FanOutOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(Vec3.atCenterOf(center).add(0, 3, 0));
            level.addNewPlayer(op);

            huskA = EntityType.HUSK.create(level);
            huskB = EntityType.HUSK.create(level);
            huskA.setNoAi(true);
            huskB.setNoAi(true);
            huskA.moveTo(center.getX() + 0.5, center.getY() + 0.5, center.getZ() + 0.5, 0, 0);
            huskB.moveTo(center.getX() + 2.5, center.getY() + 0.5, center.getZ() + 0.5, 0, 0);
            level.addFreshEntity(huskA);
            level.addFreshEntity(huskB);

            var frame = rig.frame(stage.packet(level.getGameTime()).sample(rig, level.getGameTime()));
            var first = StormHunt.scan(op, stage.packet(level.getGameTime()), frame, 1, center,
                    null, StormHunt.Use.PULL, Set.of(), true);
            h.assertTrue(first != null, "Expected first scan to find a husk");
            var second = StormHunt.scan(op, stage.packet(level.getGameTime()), frame, 1, center,
                    null, StormHunt.Use.PULL, Set.of(first.subject().getUUID()), true);
            h.assertTrue(second != null && !second.subject().getUUID().equals(first.subject().getUUID()),
                    "preferredExclude must fan out to the second distinct target");
        } finally {
            if (huskA != null) huskA.discard();
            if (huskB != null) huskB.discard();
            if (op != null) {
                try { executeCmd(level, op, "flex storm stop"); } catch (Exception ignored) {}
                level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            }
            if (saved != null) level.getDataStorage().set(StormStage.FILE, saved);
            clearAllTestMasks();
        }
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = LIVE_TIMEOUT, batch = "autonomousPatrolLive")
    public static void threeHeadAutonomousPatrolLocksAndRetractsIndependently(GameTestHelper h) {
        new AutonomousPatrolRun(h).start();
    }

    private static final class AutonomousPatrolRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final LinkedHashSet<ChunkPos> forced = new LinkedHashSet<>();
        private final Husk[] husks = new Husk[StormBeam.HEADS];
        private final Vec3[] startPos = new Vec3[StormBeam.HEADS];
        private final BlockPos[] centers = new BlockPos[StormBeam.HEADS];
        private final Vec3[] eyePos = new Vec3[StormBeam.HEADS];
        private ServerPlayer op;
        private StormStage stage;
        private StormStage savedStage;
        private long startTick;
        private int chunkWaitTicks;
        private boolean issued, sawAllThreeLocked, sawAllThreePulled, darkenedHead1, sawHead1Retracted,
                repairedHead1, sawHead1Reacquired, cleaned;
        private int head1InitialLocks;

        AutonomousPatrolRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
        }

        void start() {
            try {
                clearAllTestMasks();
                var rig = StormAssets.load().join();
                var idleFrame = rig.frame(StormScore.sample(0, StormScore.idle()));
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    var e = idleFrame.eye(head);
                    var f = idleFrame.forward(head);
                    eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x, e.y, e.z);
                    centers[head] = BlockPos.containing(eyePos[head].add(f.x * 84.0, f.y * 84.0, f.z * 84.0));
                    forceCorridor(level, forced, eyePos[head], Vec3.atCenterOf(centers[head]), 6);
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
                    if (!neighborhoodReady(level, centers[head])) { ready = false; break; }
                }
                if (ready) {
                    pending = true;
                    step();
                    return;
                }
                chunkWaitTicks += 2;
                if (chunkWaitTicks >= 100) {
                    h.fail("Timed out waiting for autonomous patrol chunks");
                    return;
                }
                pending = true;
                h.runAfterDelay(2, this::waitChunks);
            } finally {
                if (!pending) cleanup();
            }
        }

        private void begin() throws CommandSyntaxException {
            savedStage = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            startTick = level.getGameTime();
            StormStage.update(level);

            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "AutoPatrolOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(ORIGIN.getX() + 0.5, ORIGIN.getY() + 20.0, ORIGIN.getZ() + 80.0);
            level.addNewPlayer(op);

            for (int head = 0; head < StormBeam.HEADS; head++) {
                // Clear small air pocket around target so sight & pull have zero obstruction
                var c = centers[head];
                for (int dy = -1; dy <= 3; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            level.setBlockAndUpdate(c.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                        }
                    }
                }
                var husk = EntityType.HUSK.create(level);
                husk.setNoAi(true);
                husk.setNoGravity(true);
                husk.moveTo(c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5, 0, 0);
                level.addFreshEntity(husk);
                husks[head] = husk;
                startPos[head] = husk.position();
            }

            int res = executeCmd(level, op, "flex storm patrol multi");
            h.assertTrue(res > 0, "Expected /flex storm patrol multi to succeed");
            h.assertTrue(stage.activePatrol() != null && stage.activePatrol().multi(), "Expected active multi patrol");
        }

        private void step() {
            if (cleaned) return;
            boolean pending = false;
            try {
                if (!issued) {
                    begin();
                    issued = true;
                }
                StormStage.update(level);
                long elapsed = level.getGameTime() - startTick;
                var pkt = stage.display(level, level.getGameTime());

                if (!sawAllThreeLocked && stage.activeDraft(0) != null && stage.activeDraft(1) != null && stage.activeDraft(2) != null) {
                    Set<UUID> subjects = Set.of(
                            stage.activeDraft(0).lockedSubject(),
                            stage.activeDraft(1).lockedSubject(),
                            stage.activeDraft(2).lockedSubject());
                    h.assertTrue(subjects.size() == 3, "All 3 heads must lock 3 distinct target UUIDs");
                    sawAllThreeLocked = true;
                }

                if (sawAllThreeLocked && !sawAllThreePulled && pkt.beams().size() == 3) {
                    boolean allMoved = true;
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        if (husks[head].position().distanceTo(startPos[head]) <= 0.05) {
                            allMoved = false;
                            break;
                        }
                    }
                    if (allMoved) {
                        sawAllThreePulled = true;
                        head1InitialLocks = stage.activePatrol().headLocks(1);
                        // Darken Head 1 eye -> Head 1 must retract cleanly while Heads 0 & 2 keep pulling
                        var darkMask = new StormEyeMask(1, 1, new BitSet());
                        StormEyeLedger.setTestMask(1, darkMask);
                        darkenedHead1 = true;
                    }
                } else if (darkenedHead1 && !sawHead1Retracted) {
                    if (stage.activeDraft(1) == null) {
                        h.assertTrue(stage.activeDraft(0) != null && stage.activeDraft(2) != null,
                                "Darkening Head 1 must NOT interrupt surviving Heads 0 and 2");
                        h.assertTrue(stage.activePatrol().headAborts(1) >= 1,
                                "Head 1 retract must increment headAborts[1]");
                        sawHead1Retracted = true;
                        // Reset husk 1 back to center 1 and repair eye 1 so Head 1 can autonomously re-acquire
                        var c1 = centers[1];
                        husks[1].setPos(c1.getX() + 0.5, c1.getY() + 0.5, c1.getZ() + 0.5);
                        husks[1].setDeltaMovement(Vec3.ZERO);
                        clearAllTestMasks();
                        repairedHead1 = true;
                    }
                } else if (repairedHead1 && !sawHead1Reacquired) {
                    if (stage.activeDraft(1) != null && stage.activePatrol().headLocks(1) > head1InitialLocks) {
                        sawHead1Reacquired = true;
                        h.succeed();
                        return;
                    }
                }

                if (elapsed >= LIVE_TIMEOUT - 120) {
                    h.fail("Autonomous 3-head patrol timed out: locked=" + sawAllThreeLocked
                            + " pulled=" + sawAllThreePulled + " darkened=" + darkenedHead1
                            + " retracted=" + sawHead1Retracted + " reacquired=" + sawHead1Reacquired
                            + " beams=" + pkt.beams().size()
                            + " drafts=" + (stage.activeDraft(0) != null) + "/" + (stage.activeDraft(1) != null) + "/" + (stage.activeDraft(2) != null));
                    return;
                }
                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail("Command failed: " + e.getMessage());
            } finally {
                if (!pending) cleanup();
            }
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            clearAllTestMasks();
            if (stage != null && op != null) {
                try { executeCmd(level, op, "flex storm patrol stop"); } catch (Exception ignored) {}
                try { executeCmd(level, op, "flex storm stop"); } catch (Exception ignored) {}
            }
            for (var husk : husks) if (husk != null && !husk.isRemoved()) husk.discard();
            if (op != null && !op.isRemoved()) level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            if (savedStage != null) level.getDataStorage().set(StormStage.FILE, savedStage);
            for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
            forced.clear();
        }
    }

    private static void clearAllTestMasks() {
        for (int head = 0; head < StormBeam.HEADS; head++) StormEyeLedger.setTestMask(head, null);
    }

    private static StormStage newLiveStage(ServerLevel level, BlockPos origin) {
        var tag = new CompoundTag();
        var id = UUID.randomUUID();
        tag.putInt("Format", 1);
        tag.putUUID("Id", id);
        tag.putLong("Origin", origin.asLong());
        tag.putString("Mode", "LIVE");
        tag.putInt("Divisor", 1);
        tag.putLong("Epoch", 1);
        var policy = new StormPolicy(id, null);
        policy.range(StormDraft.RADIUS);
        tag.put("Targeting", policy.save());
        return StormStage.FACTORY.deserializer().apply(tag, level.registryAccess());
    }

    private static int executeCmd(ServerLevel level, ServerPlayer player, String command) throws CommandSyntaxException {
        return level.getServer().getCommands().getDispatcher()
                .execute(command, player.createCommandSourceStack().withPermission(2));
    }

    private static boolean neighborhoodReady(ServerLevel level, BlockPos center) {
        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!level.isPositionEntityTicking(new BlockPos((cx + dx) << 4, center.getY(), (cz + dz) << 4)))
                    return false;
            }
        }
        return true;
    }

    private static void forceCorridor(ServerLevel level, Set<ChunkPos> forced, Vec3 from, Vec3 to, int steps) {
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            var p = BlockPos.containing(from.lerp(to, t));
            int cx = p.getX() >> 4, cz = p.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    var cp = new ChunkPos(cx + dx, cz + dz);
                    if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
                }
            }
        }
    }
}
