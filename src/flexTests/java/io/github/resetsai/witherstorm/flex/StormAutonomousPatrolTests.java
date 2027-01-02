package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * M6.2 PR 3 closure GameTests for 「眼部牵引光束」:
 * 1) Spatial eye-face locality for terrain slab lifting (far-corner vs same-side on-axis damage);
 * 2) Post-BreakEvent eye-budget re-check across all 4 control modes (intact, pre-event wound, in-event dark, in-event rim wound);
 * 3) Multi-head StormSignals zone coverage across all 3 auto anchors with single ThreadLocal listener;
 * 4) Multi-head patrol preferredExclude candidate competition + fallback & MULTI_LIFETIME (23999 vs 24000) boundary;
 * 5) Early cleanup before stage replacement preserves pre-existing StormStage;
 * 6) Live 1:1 3-head autonomous patrol: independent acquisition, 3 concurrent beams on 3 distinct targets,
 *    single-head retract on eye darkening without interrupting surviving 2 heads, and autonomous re-acquisition after repair.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormAutonomousPatrolTests {
    private static final BlockPos ORIGIN = new BlockPos(64000, 500, -960);
    private static final int LIVE_TIMEOUT = 540;

    @GameTest(template = "joint", timeoutTicks = 200, batch = "autonomousPatrolRim")
    public static void rimWoundAttenuatesTerrainSlabBudget(GameTestHelper h) {
        clearAllTestMasks();
        var level = h.getLevel();
        var rig = StormAssets.load().join();

        // 1) Spatial eye-face locality: intact = 1.0, dark = 0.0, far-corner pixel 0 = 1.0 on-axis, on-axis damage < 1.0
        h.assertTrue(StormEyeMask.CLEAR.gain(0, 0) == 1.0, "Intact eye must have on-axis gain 1.0");
        h.assertTrue(StormEyeMask.UNVERIFIED.gain(0, 0) == 0.0, "Unverified/dark eye must have gain 0.0");

        var farCornerBits = new BitSet(StormEyeMask.AREA);
        farCornerBits.set(0); // outer corner (-22, -22), far from optical axis (0, 0)
        var farCornerMask = new StormEyeMask(1, 0, farCornerBits);
        h.assertTrue(!farCornerMask.dark(), "Single far-corner pixel must remain non-dark");
        h.assertTrue(farCornerMask.gain(0, 0) == 1.0,
                "Far-corner pixel 0 must NOT attenuate on-axis gain(0, 0), got " + farCornerMask.gain(0, 0));

        var onAxisBits = new BitSet(StormEyeMask.AREA);
        onAxisBits.set(StormEyeMask.grid(0, 0)); // equal 1-pixel area directly on optical axis (0, 0)
        var onAxisMask = new StormEyeMask(1, 0, onAxisBits);
        h.assertTrue(!onAxisMask.dark(), "Single on-axis pixel must remain non-dark");
        double onAxisGain = onAxisMask.gain(0, 0);
        h.assertTrue(onAxisGain >= 0.32 && onAxisGain < 0.90,
                "Expected on-axis 1-pixel wound gain in [0.32, 0.90), got " + onAxisGain);

        h.assertTrue(BeamSlab.effectiveBudget(18, 1.0) == 18, "Intact effectiveBudget must be exact identity");
        h.assertTrue(BeamSlab.effectiveBudget(18, farCornerMask.gain(0, 0)) == 18,
                "Far-corner pixel 0 must preserve full budget 18");
        h.assertTrue(BeamSlab.effectiveBudget(18, onAxisGain) <= 17,
                "On-axis wound must drop budget 18 to <= 17");
        h.assertTrue(BeamSlab.effectiveBudget(18, 0.0) == 0, "Dark effectiveBudget must be 0");

        // Verify sectorGain(volume, radial, along) spatial projection directly
        long t0 = level.getGameTime();
        var cue = new StormScore.Cue(StormScore.Beat.PULL, t0, 1, 0, 0, -1, 1L);
        var pkt = new StormPacket(UUID.randomUUID(), t0, ORIGIN, 1, StormPacket.Mode.LIVE, 0, cue, cue);
        var frame = rig.frame(pkt.sample(rig, t0));
        var vol = StormLightShape.sample(frame, 1, 150.0, false, 1, new org.joml.Matrix4f(), 0, 0, 0, true);
        h.assertTrue(StormEyeMask.CLEAR.sectorGain(vol, 0, 0, 0, 100.0) == 1.0, "Intact sectorGain must be 1.0");
        h.assertTrue(StormEyeMask.UNVERIFIED.sectorGain(vol, 0, 0, 0, 100.0) == 0.0, "Dark sectorGain must be 0.0");
        h.assertTrue(farCornerMask.sectorGain(vol, 0, 0, 0, 100.0) == 1.0,
                "Far-corner pixel 0 must have on-axis sectorGain 1.0");
        h.assertTrue(onAxisMask.sectorGain(vol, 0, 0, 0, 100.0) < 0.90,
                "On-axis pixel must attenuate on-axis sectorGain");

        // 2) Live StormBeam.withEyeMask contrast on 2-block DEEPSLATE+DIRT+back-support slab (budget=18, resistance=17):
        //    Equal 1-pixel damage: far-corner pixel 0 PASSES arm(), while on-axis pixel REJECTS arm()!
        StormStage saved = null;
        var cell = h.absolutePos(new BlockPos(8, 6, 8));
        ServerPlayer op = null;
        boolean stageReplaced = false;
        try {
            saved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            var stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            stageReplaced = true;
            StormStage.update(level);
            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RimSlabOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(Vec3.atCenterOf(cell).add(0, 3, 0));
            level.addNewPlayer(op);

            // Clear 5x5x5 box around cell, then build 2-block slab: DEEPSLATE(7) + DIRT(2) + 1 back-support STONE(8) => resistance=17, budget=18
            for (int dy = -2; dy <= 3; dy++) {
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        level.setBlockAndUpdate(cell.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            level.setBlockAndUpdate(cell, Blocks.DEEPSLATE.defaultBlockState());
            level.setBlockAndUpdate(cell.east(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(cell.below(), Blocks.STONE.defaultBlockState());

            var lift = new StormLift(op, stage.packet(level.getGameTime()).id(), cell, Direction.UP, 1);
            h.assertTrue(lift.budget == 18 && lift.resistance == 17,
                    "Expected 2-block deepslate+dirt+back-support slab budget=18 resistance=17, got "
                            + lift.budget + "/" + lift.resistance);

            var armCue = new StormScore.Cue(StormScore.Beat.PULL, level.getGameTime(), 1, 0, 0, -1, 1L);
            final ServerPlayer finalOp = op;

            // Far-corner pixel 0 accepts the exact 17/18 slab (locality preserved!)
            var farBeam = StormBeam.withEyeMask((w, id) -> id.equals(finalOp.getUUID()) ? finalOp : null,
                    (w, head) -> farCornerMask);
            farBeam.arm(op, cell, armCue, lift);
            h.assertTrue(farBeam.armed(1), "Far-corner pixel 0 must NOT reject on-axis 17/18 slab");
            farBeam.resetAll();

            // Equal-area on-axis pixel rejects the exact same 17/18 slab
            var axisBeam = StormBeam.withEyeMask((w, id) -> id.equals(finalOp.getUUID()) ? finalOp : null,
                    (w, head) -> onAxisMask);
            boolean rejected = false;
            try {
                axisBeam.arm(op, cell, armCue, lift);
            } catch (IllegalArgumentException | IllegalStateException e) {
                rejected = e.getMessage() != null && e.getMessage().contains("眼缘缺损");
            }
            h.assertTrue(rejected, "On-axis 1-pixel wound must reject 17/18 slab");
            axisBeam.resetAll();
        } finally {
            level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(cell.east(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(cell.below(), Blocks.AIR.defaultBlockState());
            if (op != null) {
                try { executeCmd(level, op, "flex storm stop"); } catch (Exception ignored) {}
                level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            }
            if (stageReplaced) level.getDataStorage().set(StormStage.FILE, saved);
            clearAllTestMasks();
        }
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 520, batch = "autonomousPatrolBreakEvent")
    public static void breakEventRimWoundRechecksBudgetAndAbortsCleanly(GameTestHelper h) {
        new BreakEventControlRun(h).start();
    }

    private static final class BreakEventControlRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final LinkedHashSet<ChunkPos> forced = new LinkedHashSet<>();
        private static final int SCALE = 32;
        private final BlockPos cell;
        private final BlockPos origin;
        private final AtomicReference<StormEyeMask> activeMask = new AtomicReference<>(StormEyeMask.CLEAR);
        private final AtomicInteger breakEvents = new AtomicInteger();
        private ServerPlayer op;
        private StormRig rig;
        private StormStage savedStage;
        private boolean stageReplaced;
        private boolean cleaned;
        private int mode; // 0=pre-event wound, 1=in-event rim wound, 2=in-event dark, 3=intact
        private StormBeam beam;
        private TendrilCut cut;
        private StormWindow window;
        private StormScore.Cue cue;
        private UUID stageId;
        private Consumer<BlockEvent.BreakEvent> listener;
        private int waitTicks;
        private int totalTicks;
        private boolean initialized;
        private Vec3 eye;

        BreakEventControlRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
            this.cell = h.absolutePos(new BlockPos(8, 120, 8));
            // Exact proven RealTerrainRingFeedTests geometry (SCALE=32): Head 1 ray hits cell cleanly on Direction.NORTH
            this.origin = cell.offset(-4, 15, -71);
        }

        private static StormEyeMask onAxisWoundMask() {
            var bits = new BitSet(StormEyeMask.AREA);
            bits.set(StormEyeMask.grid(0, 0));
            return new StormEyeMask(1, 0, bits);
        }

        private static StormEyeMask darkEyeMask() {
            var bits = new BitSet(StormEyeMask.AREA);
            bits.set(StormEyeMask.grid(0, 0));
            return new StormEyeMask(1, 1, bits);
        }

        void start() {
            try {
                clearAllTestMasks();
                rig = StormAssets.load().join();
                var m = rig.head(1);
                this.eye = Vec3.atLowerCornerOf(origin).add(m.eye().x() / SCALE, m.eye().y() / SCALE, m.eye().z() / SCALE);
                forceCorridor(level, forced, eye, Vec3.atCenterOf(cell), 12);
                h.onEachTick(this::onTick);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void onTick() {
            if (cleaned) return;
            totalTicks++;
            if (totalTicks >= 500) {
                cleanup();
                h.fail("BreakEventControlRun timed out at mode=" + mode + " initialized=" + initialized);
                return;
            }
            try {
                if (!initialized) {
                    if (!corridorReady(level, eye, Vec3.atCenterOf(cell), 12)) return;
                    initActor();
                    startMode(0);
                    initialized = true;
                    return;
                }
                tickMode();
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void initActor() {
            savedStage = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            var stage = newLiveStage(level, origin, SCALE);
            stageId = stage.packet(level.getGameTime()).id();
            level.getDataStorage().set(StormStage.FILE, stage);
            stageReplaced = true;
            StormStage.update(level);

            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BreakBudgetOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(Vec3.atCenterOf(cell).add(0, 3, 0));
            level.addNewPlayer(op);

            window = new StormWindow();
            beam = StormBeam.withEyeMask((w, id) -> id.equals(op.getUUID()) ? op : null,
                    (w, head) -> activeMask.get());
            cut = new TendrilCut(stageId, (w, id) -> id.equals(op.getUUID()) ? op : null, (w, g, p) -> true);
            listener = event -> {
                if (event.getPlayer() != op || !event.getPos().equals(cell)) return;
                breakEvents.incrementAndGet();
                if (mode == 1) activeMask.set(onAxisWoundMask());
                else if (mode == 2) activeMask.set(darkEyeMask());
            };
            NeoForge.EVENT_BUS.addListener(listener);
        }

        private void startMode(int nextMode) {
            this.mode = nextMode;
            this.waitTicks = 0;
            breakEvents.set(0);
            activeMask.set(StormEyeMask.CLEAR);
            beam.resetAll();

            // Isolated single DEEPSLATE block: budget=9, resistance=7
            for (int dy = -1; dy <= 2; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlockAndUpdate(cell.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            level.setBlockAndUpdate(cell, Blocks.DEEPSLATE.defaultBlockState());

            long now = level.getGameTime();
            var lift = new StormLift(op, stageId, cell, Direction.NORTH, 1);
            h.assertTrue(lift.budget == 9 && lift.resistance == 7,
                    "Expected isolated deepslate 9/7, got " + lift.budget + "/" + lift.resistance);
            var idle = StormScore.idle();
            var idlePkt = new StormPacket(stageId, now, origin, SCALE, StormPacket.Mode.LIVE, now, idle, idle);
            var idleFrame = rig.frame(idlePkt.sample(rig, now));
            var plan = StormAim.plan(idleFrame, 1, StormPacket.target(cell, origin, SCALE), now, 2874);
            h.assertTrue(plan.reachable(), "BreakEvent target unreachable: " + plan.reason());
            cue = plan.cue();
            beam.arm(op, cell, cue, lift);
            h.assertTrue(beam.armed(1), "Mode " + mode + " failed to arm with intact eye");
            if (mode == 0) {
                // Inject on-axis rim wound AFTER arm(), BEFORE strikeHead/BreakEvent
                activeMask.set(onAxisWoundMask());
            }
        }

        private void tickMode() {
            waitTicks++;
            StormStage.update(level);
            long now = level.getGameTime();
            var pkt = new StormPacket(stageId, now, origin, SCALE, StormPacket.Mode.LIVE, (long) cue.start(),
                    StormScore.idle(), cue, cell, StormPaths.EMPTY, null);
            var frame = rig.frame(pkt.sample(rig, now));
            var receipts = beam.update(level, frame, pkt, cut, window, true);
            boolean settled = !beam.armed(1);
            if (settled) {
                if (mode == 0) {
                    h.assertTrue(breakEvents.get() == 0, "Mode 0 pre-event wound must not fire BreakEvent, got " + breakEvents.get());
                    h.assertTrue(receipts.isEmpty(), "Mode 0 pre-event wound must produce 0 receipts");
                    h.assertTrue(level.getBlockState(cell).is(Blocks.DEEPSLATE), "Mode 0 source block must remain intact");
                } else if (mode == 1) {
                    h.assertTrue(breakEvents.get() == 1, "Mode 1 in-event rim wound must fire BreakEvent once, got " + breakEvents.get());
                    h.assertTrue(receipts.isEmpty(), "Mode 1 in-event rim wound must abort with 0 receipts");
                    h.assertTrue(level.getBlockState(cell).is(Blocks.DEEPSLATE), "Mode 1 source block must remain intact");
                    activeMask.set(StormEyeMask.CLEAR);
                    var retryCue = new StormScore.Cue(StormScore.Beat.PULL, now, 1, 0, 0, -1, 2L);
                    var retryLift = new StormLift(op, stageId, cell, Direction.NORTH, 1);
                    beam.arm(op, cell, retryCue, retryLift);
                    h.assertTrue(beam.armed(1), "Mode 1 aborted claim must be immediately re-acquirable");
                    beam.resetAll();
                } else if (mode == 2) {
                    h.assertTrue(breakEvents.get() == 1, "Mode 2 in-event dark eye must fire BreakEvent once");
                    h.assertTrue(receipts.isEmpty(), "Mode 2 in-event dark eye must abort with 0 receipts");
                    h.assertTrue(level.getBlockState(cell).is(Blocks.DEEPSLATE), "Mode 2 source block must remain intact");
                } else if (mode == 3) {
                    h.assertTrue(breakEvents.get() == 1, "Mode 3 intact eye must fire BreakEvent once");
                    h.assertTrue(receipts.size() == 1, "Mode 3 intact eye must produce 1 receipt");
                    h.assertTrue(level.getBlockState(cell).isAir(), "Mode 3 intact eye must excavate block to air");
                    cleanup();
                    h.succeed();
                    return;
                }
                startMode(mode + 1);
                return;
            }
            if (waitTicks >= 115) {
                cleanup();
                h.fail("Mode " + mode + " timed out waiting for beam strike (events=" + breakEvents.get() + ")");
            }
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            if (listener != null) NeoForge.EVENT_BUS.unregister(listener);
            if (beam != null) beam.resetAll();
            level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            if (op != null && !op.isRemoved()) level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            if (stageReplaced) level.getDataStorage().set(StormStage.FILE, savedStage);
            for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
            forced.clear();
            clearAllTestMasks();
        }
    }

    @GameTest(template = "joint", timeoutTicks = 300, batch = "autonomousPatrolSignals")
    public static void multiHeadSignalsCoverAllThreeZones(GameTestHelper h) {
        clearAllTestMasks();
        var level = h.getLevel();
        var forced = new LinkedHashSet<ChunkPos>();
        Pig[] pigs = new Pig[StormBeam.HEADS];
        var st = new Object() {
            boolean done;
            int elapsed;
            boolean stageReplaced;
            StormStage saved;
            StormPatrol patrol;
            ServerPlayer op;
        };
        Runnable cleanup = () -> {
            if (st.done) return;
            st.done = true;
            if (st.patrol != null) st.patrol.end(level.getGameTime(), "signal test end", false);
            for (var pig : pigs) if (pig != null && !pig.isRemoved()) pig.discard();
            if (st.op != null) {
                try { executeCmd(level, st.op, "flex storm stop"); } catch (Exception ignored) {}
                if (!st.op.isRemoved()) level.removePlayerImmediately(st.op, Entity.RemovalReason.DISCARDED);
            }
            if (st.stageReplaced) level.getDataStorage().set(StormStage.FILE, st.saved);
            for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
            forced.clear();
            clearAllTestMasks();
        };
        try {
            var rig = StormAssets.load().join();
            st.saved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            var stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            st.stageReplaced = true;
            StormStage.update(level);
            var op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "MultiSigOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            st.op = op;
            op.setGameMode(GameType.CREATIVE);
            op.setPos(ORIGIN.getX() + 0.5, ORIGIN.getY() + 20.0, ORIGIN.getZ() + 80.0);
            level.addNewPlayer(op);

            long t0 = level.getGameTime();
            var pkt = stage.packet(t0);
            var frame = rig.frame(pkt.sample(rig, t0));
            var patrol = StormPatrol.multi(op, pkt, frame, -1, null);
            st.patrol = patrol;
            for (int head = 0; head < StormBeam.HEADS; head++) {
                var c = patrol.center(head);
                int cx = c.getX() >> 4, cz = c.getZ() >> 4;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        var cp = new ChunkPos(cx + dx, cz + dz);
                        if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
                    }
                }
            }
            h.onEachTick(() -> {
                if (st.done) return;
                st.elapsed++;
                if (st.elapsed >= 280) {
                    cleanup.run();
                    h.fail("Timed out waiting for multi-head signal chunks");
                    return;
                }
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    var c = patrol.center(head);
                    int cx = c.getX() >> 4, cz = c.getZ() >> 4;
                    int safeY = Math.clamp(c.getY(), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
                    if (!TendrilTrace.loaded(level, c)) return;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (!TendrilTrace.loaded(level, new BlockPos(((cx + dx) << 4) + 8, safeY, ((cz + dz) << 4) + 8))) {
                                return;
                            }
                        }
                    }
                }
                try {
                    StormStage.update(level);
                    long now = level.getGameTime();
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        var c = patrol.center(head);
                        var pig = EntityType.PIG.create(level);
                        pig.setNoAi(true);
                        pig.setNoGravity(true);
                        pig.moveTo(c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5, 0, 0);
                        level.addFreshEntity(pig);
                        pigs[head] = pig;
                        var event = new VanillaGameEvent(level, GameEvent.BLOCK_DESTROY, pig.position(),
                                GameEvent.Context.of(pig));
                        StormSignals.listen(event);
                    }
                    patrol.signals.update(now);
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        double w = patrol.signals.weight(pigs[head]);
                        h.assertTrue(w > 0.10, "Expected head " + head + " signal weight > 0.10, got " + w);
                    }
                    cleanup.run();
                    h.succeed();
                } catch (Throwable t) {
                    cleanup.run();
                    throw t;
                }
            });
        } catch (Throwable t) {
            cleanup.run();
            throw t;
        }
    }

    @GameTest(template = "joint", timeoutTicks = 300, batch = "autonomousPatrolState")
    public static void multiPatrolLifetimeAndTargetFanOut(GameTestHelper h) {
        clearAllTestMasks();
        h.assertTrue(StormPatrol.MULTI_LIFETIME == 24000L,
                "Multi-head autonomous patrol lifetime must be 24000 ticks (20 min)");
        h.assertTrue(StormPatrol.Mode.values().length == 4,
                "StormPatrol.Mode enum must remain backward-compatible (4 modes)");

        var level = h.getLevel();
        var forced = new LinkedHashSet<ChunkPos>();
        Pig[] pigs = new Pig[2];
        var st = new Object() {
            boolean done;
            int elapsed;
            boolean stageReplaced;
            boolean pigsSpawned;
            StormStage saved;
            StormPatrol patrol;
            ServerPlayer op;
        };
        Runnable cleanup = () -> {
            if (st.done) return;
            st.done = true;
            if (st.patrol != null) st.patrol.end(level.getGameTime(), "unit test end", false);
            for (var pig : pigs) if (pig != null && !pig.isRemoved()) pig.discard();
            if (st.op != null) {
                try { executeCmd(level, st.op, "flex storm stop"); } catch (Exception ignored) {}
                if (!st.op.isRemoved()) level.removePlayerImmediately(st.op, Entity.RemovalReason.DISCARDED);
            }
            if (st.stageReplaced) level.getDataStorage().set(StormStage.FILE, st.saved);
            for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
            forced.clear();
            clearAllTestMasks();
        };
        try {
            var rig = StormAssets.load().join();
            st.saved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            StormEyeLedger.setTestMask(1, StormEyeMask.CLEAR);
            var stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            st.stageReplaced = true;
            StormStage.update(level);

            var op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "MultiStateOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            st.op = op;
            op.setGameMode(GameType.CREATIVE);
            op.setPos(ORIGIN.getX() + 0.5, ORIGIN.getY() + 20.0, ORIGIN.getZ() + 80.0);
            level.addNewPlayer(op);

            long t0 = level.getGameTime();
            var pkt = stage.packet(t0);
            var frame = rig.frame(pkt.sample(rig, t0));
            var patrol = StormPatrol.multi(op, pkt, frame, -1, null);
            st.patrol = patrol;
            h.assertTrue(patrol.multi() && patrol.pulling(), "Expected multi pulling patrol");
            h.assertTrue(!patrol.ready(0, t0 + 11) && patrol.ready(0, t0 + 12), "Head 0 stagger must start at t+12");
            h.assertTrue(!patrol.ready(1, t0 + 17) && patrol.ready(1, t0 + 18), "Head 1 stagger must start at t+18");
            h.assertTrue(!patrol.ready(2, t0 + 23) && patrol.ready(2, t0 + 24), "Head 2 stagger must start at t+24");
            patrol.scanned(0, t0 + 12);
            h.assertTrue(patrol.headScans(0) == 1 && patrol.headScans(1) == 0, "Per-head scan counters must be independent");
            patrol.locked(1, t0 + 18);
            patrol.released(1, t0 + 40, false);
            h.assertTrue(patrol.headLocks(1) == 1 && patrol.headAborts(1) == 1 && patrol.headAborts(0) == 0,
                    "Per-head lock/abort counters must be independent");

            var c1 = patrol.center(1);
            var eye1 = Vec3.atLowerCornerOf(ORIGIN).add(rig.head(1).eye().x(), rig.head(1).eye().y(), rig.head(1).eye().z());
            // Pad=4 (±64 blocks) covers max idle body sway (~46 blocks) around the rest-pose corridor
            forceCorridor(level, forced, eye1, Vec3.atCenterOf(c1), 16, 4);

            h.onEachTick(() -> {
                if (st.done) return;
                st.elapsed++;
                if (st.elapsed >= 280) {
                    cleanup.run();
                    h.fail("Timed out waiting for multiPatrolLifetimeAndTargetFanOut clear sight/chunks (pigsSpawned="
                            + st.pigsSpawned + ")");
                    return;
                }
                long now = level.getGameTime();
                var curPkt = stage.packet(now);
                var curFrame = rig.frame(curPkt.sample(rig, now));
                var face = curFrame.eye(1);
                var curEye1 = Vec3.atLowerCornerOf(ORIGIN).add(face.x, face.y, face.z);
                if (!corridorReady(level, curEye1, Vec3.atCenterOf(c1), 16)) return;
                try {
                    StormStage.update(level);
                    if (!st.pigsSpawned) {
                        for (int dy = -1; dy <= 3; dy++) {
                            for (int dx = -3; dx <= 3; dx++) {
                                for (int dz = -3; dz <= 3; dz++) {
                                    level.setBlockAndUpdate(c1.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                                }
                            }
                        }
                        var pigA = EntityType.PIG.create(level);
                        pigA.setNoAi(true);
                        pigA.setNoGravity(true);
                        pigA.moveTo(c1.getX() + 0.5, c1.getY() + 0.5, c1.getZ() + 0.5, 0, 0);
                        level.addFreshEntity(pigA);
                        pigs[0] = pigA;

                        var pigB = EntityType.PIG.create(level);
                        pigB.setNoAi(true);
                        pigB.setNoGravity(true);
                        // Place pigB on the exact same optical ray as pigA (1.5 blocks closer to eye1)
                        pigB.moveTo(c1.getX() + 0.5, c1.getY() + 0.5, c1.getZ() - 1.5, 0, 0);
                        level.addFreshEntity(pigB);
                        pigs[1] = pigB;
                        st.pigsSpawned = true;
                    }
                    var pigA = pigs[0];
                    var pigB = pigs[1];

                    StormSignals.listen(new VanillaGameEvent(level, GameEvent.BLOCK_DESTROY, pigA.position(), GameEvent.Context.of(pigA)));
                    patrol.signals.update(now);

                    var withoutExcl = StormHunt.scan(op, curPkt, curFrame, 1, c1, patrol.signals, StormHunt.Use.PULL, Set.of(), true);
                    if (withoutExcl == null) {
                        // Transient idle sway / HORIZON head turn can briefly occlude the eye socket on one tick;
                        // retry on the next tick just like live autonomous patrol does.
                        return;
                    }
                    h.assertTrue(withoutExcl.subject().getUUID().equals(pigA.getUUID()),
                            "Without preferredExclude, higher-scoring pigA must win (got="
                                    + withoutExcl.subject().getUUID() + " pigA=" + pigA.getUUID() + ")");
                    var withExcl = StormHunt.scan(op, curPkt, curFrame, 1, c1, patrol.signals, StormHunt.Use.PULL,
                            Set.of(pigA.getUUID()), true);
                    h.assertTrue(withExcl != null && withExcl.subject().getUUID().equals(pigB.getUUID()),
                            "With preferredExclude={pigA}, competing unoccupied pigB must win (got="
                                    + (withExcl == null ? "null" : withExcl.subject().getUUID())
                                    + " pigA=" + pigA.getUUID() + " pigB=" + pigB.getUUID() + ")");
                    pigB.discard();
                    var fallback = StormHunt.scan(op, curPkt, curFrame, 1, c1, patrol.signals, StormHunt.Use.PULL,
                            Set.of(pigA.getUUID()), true);
                    h.assertTrue(fallback != null && fallback.subject().getUUID().equals(pigA.getUUID()),
                            "When no unoccupied candidate remains, preferredExclude must fall back to pigA");

                    // Exact MULTI_LIFETIME boundary check: valid at start + 23999, expired at start + 24000
                    var lifePatrol = StormPatrol.multi(op, curPkt, curFrame, -1, null);
                    long savedTime = level.getLevelData().getGameTime();
                    try {
                        for (long dt = 1; dt < StormPatrol.MULTI_LIFETIME; dt++) {
                            long simTime = now + dt;
                            ((net.minecraft.world.level.storage.PrimaryLevelData) level.getLevelData()).setGameTime(simTime);
                            var simPkt = new StormPacket(curPkt.id(), simTime, curPkt.origin(), curPkt.divisor(),
                                    curPkt.mode(), curPkt.epoch(), curPkt.cue(), curPkt.cue());
                            h.assertTrue(lifePatrol.valid(level, simPkt), "Patrol unexpectedly invalid at dt=" + dt);
                        }
                        long expireTime = now + StormPatrol.MULTI_LIFETIME;
                        ((net.minecraft.world.level.storage.PrimaryLevelData) level.getLevelData()).setGameTime(expireTime);
                        var expPkt = new StormPacket(curPkt.id(), expireTime, curPkt.origin(), curPkt.divisor(),
                                curPkt.mode(), curPkt.epoch(), curPkt.cue(), curPkt.cue());
                        h.assertTrue(!lifePatrol.valid(level, expPkt), "Patrol must expire at t = start + 24000");
                    } finally {
                        ((net.minecraft.world.level.storage.PrimaryLevelData) level.getLevelData()).setGameTime(savedTime);
                        lifePatrol.end(savedTime, "lifetime check end", false);
                    }
                    cleanup.run();
                    h.succeed();
                } catch (Throwable t) {
                    cleanup.run();
                    throw t;
                }
            });
        } catch (Throwable t) {
            cleanup.run();
            throw t;
        }
    }

    @GameTest(template = "joint", batch = "autonomousPatrolCleanup")
    public static void earlyCleanupBeforeStageReplacePreservesExistingStage(GameTestHelper h) {
        clearAllTestMasks();
        var level = h.getLevel();
        StormStage originalSaved = null;
        boolean stageReplaced = false;
        try {
            originalSaved = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            var sentinel = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, sentinel);
            stageReplaced = true;
            var run = new AutonomousPatrolRun(h);
            // Trigger cleanup() BEFORE begin() has replaced StormStage
            run.cleanup();
            var after = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            h.assertTrue(after == sentinel,
                    "Early cleanup before stage replacement must NOT overwrite pre-existing StormStage");
        } finally {
            if (stageReplaced) level.getDataStorage().set(StormStage.FILE, originalSaved);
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
        private final Pig[] pigs = new Pig[StormBeam.HEADS];
        private final Vec3[] startPos = new Vec3[StormBeam.HEADS];
        private final BlockPos[] centers = new BlockPos[StormBeam.HEADS];
        private final Vec3[] eyePos = new Vec3[StormBeam.HEADS];
        private ServerPlayer op;
        private StormStage stage;
        private StormStage savedStage;
        private boolean stageReplaced;
        private int elapsed;
        private boolean ready, issued, sawAllThreeLocked, sawAllThreePulled, darkenedHead1, sawHead1Retracted,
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
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    var m = rig.head(head);
                    var e = m.eye();
                    var f = m.forward();
                    eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x(), e.y(), e.z());
                    centers[head] = BlockPos.containing(eyePos[head].add(f.x() * 150.0, f.y() * 150.0, f.z() * 150.0));
                    forceCorridor(level, forced, eyePos[head], Vec3.atCenterOf(centers[head]), 16);
                }
                h.onEachTick(this::onTick);
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        private void begin() throws CommandSyntaxException {
            savedStage = level.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
            for (int head = 0; head < StormBeam.HEADS; head++) StormEyeLedger.setTestMask(head, StormEyeMask.CLEAR);
            stage = newLiveStage(level, ORIGIN);
            level.getDataStorage().set(StormStage.FILE, stage);
            stageReplaced = true;
            StormStage.update(level);

            op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "AutoPatrolOp")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setGameMode(GameType.CREATIVE);
            op.setPos(ORIGIN.getX() + 0.5, ORIGIN.getY() + 20.0, ORIGIN.getZ() + 80.0);
            level.addNewPlayer(op);

            for (int head = 0; head < StormBeam.HEADS; head++) {
                var c = centers[head];
                for (int dy = -1; dy <= 3; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            level.setBlockAndUpdate(c.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                        }
                    }
                }
                var pig = EntityType.PIG.create(level);
                pig.setNoAi(true);
                pig.setNoGravity(true);
                pig.setPersistenceRequired();
                pig.moveTo(c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5, 0, 0);
                level.addFreshEntity(pig);
                pigs[head] = pig;
                startPos[head] = pig.position();
            }

            int res = executeCmd(level, op, "flex storm patrol multi");
            h.assertTrue(res > 0, "Expected /flex storm patrol multi to succeed");
            h.assertTrue(stage.activePatrol() != null && stage.activePatrol().multi(), "Expected active multi patrol");
        }

        private void onTick() {
            if (cleaned) return;
            elapsed++;
            if (elapsed >= LIVE_TIMEOUT - 20) {
                cleanup();
                h.fail("Autonomous 3-head patrol timed out: ready=" + ready + " locked=" + sawAllThreeLocked
                        + " pulled=" + sawAllThreePulled + " darkened=" + darkenedHead1
                        + " retracted=" + sawHead1Retracted + " reacquired=" + sawHead1Reacquired
                        + " drafts=" + (stage != null && stage.activeDraft(0) != null)
                        + "/" + (stage != null && stage.activeDraft(1) != null)
                        + "/" + (stage != null && stage.activeDraft(2) != null));
                return;
            }
            try {
                if (!ready) {
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        if (!corridorReady(level, eyePos[head], Vec3.atCenterOf(centers[head]), 16)) return;
                    }
                    ready = true;
                }
                if (!issued) {
                    begin();
                    issued = true;
                }
                StormStage.update(level);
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
                        if (pigs[head].getDeltaMovement().length() <= 0.05
                                && pigs[head].position().distanceTo(startPos[head]) <= 0.05) {
                            allMoved = false;
                            break;
                        }
                    }
                    if (allMoved) {
                        sawAllThreePulled = true;
                        head1InitialLocks = stage.activePatrol().headLocks(1);
                        var darkBits = new BitSet(StormEyeMask.AREA);
                        darkBits.set(StormEyeMask.grid(0, 0));
                        var darkMask = new StormEyeMask(1, 1, darkBits);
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
                        var c1 = centers[1];
                        pigs[1].setPos(c1.getX() + 0.5, c1.getY() + 0.5, c1.getZ() + 0.5);
                        pigs[1].setDeltaMovement(Vec3.ZERO);
                        StormEyeLedger.setTestMask(1, StormEyeMask.CLEAR);
                        repairedHead1 = true;
                    }
                } else if (repairedHead1 && !sawHead1Reacquired) {
                    if (stage.activeDraft(1) != null && stage.activePatrol().headLocks(1) > head1InitialLocks) {
                        sawHead1Reacquired = true;
                        // Verify explicit patrol stop clears all drafts with zero residual pull
                        executeCmd(level, op, "flex storm patrol stop");
                        h.assertTrue(stage.activePatrol() == null, "Stopped patrol must clear activePatrol");
                        for (int head = 0; head < StormBeam.HEADS; head++) {
                            h.assertTrue(stage.activeDraft(head) == null,
                                    "Stopped patrol must clear draft on head " + head);
                            pigs[head].setDeltaMovement(Vec3.ZERO);
                        }
                        StormStage.update(level);
                        for (int head = 0; head < StormBeam.HEADS; head++) {
                            h.assertTrue(pigs[head].getDeltaMovement().length() <= 1e-4,
                                    "Stopped patrol must apply zero residual pull on head " + head);
                        }
                        cleanup();
                        h.succeed();
                        return;
                    }
                }
            } catch (CommandSyntaxException e) {
                cleanup();
                h.fail("Command failed: " + e.getMessage());
            } catch (Throwable t) {
                cleanup();
                throw t;
            }
        }

        void cleanup() {
            if (cleaned) return;
            cleaned = true;
            try {
                clearAllTestMasks();
                if (stage != null && op != null) {
                    try { executeCmd(level, op, "flex storm patrol stop"); } catch (Exception ignored) {}
                    try { executeCmd(level, op, "flex storm stop"); } catch (Exception ignored) {}
                }
                for (var pig : pigs) if (pig != null && !pig.isRemoved()) pig.discard();
                if (op != null && !op.isRemoved()) level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
                if (stageReplaced) level.getDataStorage().set(StormStage.FILE, savedStage);
            } finally {
                for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
                forced.clear();
            }
        }
    }

    private static void clearAllTestMasks() {
        for (int head = 0; head < StormBeam.HEADS; head++) StormEyeLedger.setTestMask(head, null);
    }

    private static StormStage newLiveStage(ServerLevel level, BlockPos origin) {
        return newLiveStage(level, origin, 1);
    }

    private static StormStage newLiveStage(ServerLevel level, BlockPos origin, int divisor) {
        var tag = new CompoundTag();
        var id = UUID.randomUUID();
        tag.putInt("Format", 1);
        tag.putUUID("Id", id);
        tag.putLong("Origin", origin.asLong());
        tag.putString("Mode", "LIVE");
        tag.putInt("Divisor", divisor);
        tag.putLong("Epoch", 1);
        var policy = new StormPolicy(id, null);
        policy.mode(StormPolicy.Mode.ALL);
        policy.range(StormDraft.RADIUS);
        tag.put("Targeting", policy.save());
        return StormStage.FACTORY.deserializer().apply(tag, level.registryAccess());
    }

    private static int executeCmd(ServerLevel level, ServerPlayer player, String command) throws CommandSyntaxException {
        return level.getServer().getCommands().getDispatcher()
                .execute(command, player.createCommandSourceStack().withPermission(2));
    }

    private static void forceCorridor(ServerLevel level, Set<ChunkPos> forced, Vec3 from, Vec3 to, int steps) {
        forceCorridor(level, forced, from, to, steps, 2);
    }

    private static void forceCorridor(ServerLevel level, Set<ChunkPos> forced, Vec3 from, Vec3 to, int steps, int pad) {
        var eyeChunk = BlockPos.containing(from);
        int ecx = eyeChunk.getX() >> 4, ecz = eyeChunk.getZ() >> 4;
        int eyePad = Math.max(5, pad + 1);
        for (int dx = -eyePad; dx <= eyePad; dx++) {
            for (int dz = -eyePad; dz <= eyePad; dz++) {
                var cp = new ChunkPos(ecx + dx, ecz + dz);
                if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            var p = BlockPos.containing(from.lerp(to, t));
            int cx = p.getX() >> 4, cz = p.getZ() >> 4;
            for (int dx = -pad; dx <= pad; dx++) {
                for (int dz = -pad; dz <= pad; dz++) {
                    var cp = new ChunkPos(cx + dx, cz + dz);
                    if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
                }
            }
        }
    }

    /**
     * Verify every interior chunk (and its ±1 neighbors, all guaranteed strictly inside the pad=2 forced band)
     * along {@code from -> to} has reached ENTITY_TICKING. Clamps Y to world build height so eyes above Y=319
     * do not false-negative on {@link ServerLevel#isInWorldBounds(BlockPos)}.
     */
    private static boolean corridorReady(ServerLevel level, Vec3 from, Vec3 to, int steps) {
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            var p = BlockPos.containing(from.lerp(to, t));
            int safeY = Math.clamp(p.getY(), minY, maxY);
            int cx = p.getX() >> 4, cz = p.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (!TendrilTrace.loaded(level, new BlockPos(((cx + dx) << 4) + 8, safeY, ((cz + dz) << 4) + 8))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
