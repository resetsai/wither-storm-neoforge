package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * M6.2 PR 2 closure GameTests for 「眼部牵引光束」:
 * 1. Arbitrary irregular / disjoint / glass-lined eye wounds via real StormEyeLayout + palette identity + cold-reload ledger verification.
 * 2. Live 1:1 multi-beam mid-draft eye darkening (real StormEyeLayout core mask via StormEyeLedger) -> stops only damaged head,
 *    promotes primary smoothly, verifies live active-draft vanilla block placement, auto-select skips dark eye, all-dark rejects, repair re-arms.
 * 3. Live 1:1 real overlap (Pair 0,1) with real StormEyeLayout rim wound -> attenuates only the wounded head's contribution on the shared UUID, repair restores full pull.
 * 4. Direct force-curve & StormEscape checks for center dominance over creative flight and outer-rim escape.
 * 5. Direct StormEscape state-machine test for multi-beam wounded-rim exit isolation (no false escape while captured by healthy beam, then clean exit).
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormBeamClosureTests {
    private static final BlockPos ORIGIN = new BlockPos(62000, 500, -960);
    private static final int EYE_DARK_TIMEOUT = 360;
    private static final int RIM_OVERLAP_TIMEOUT = 280;

    @GameTest(template = "joint", batch = "multiBeamClosure")
    public static void arbitraryIrregularAndGlassWoundEyeAttenuationAndRecovery(GameTestHelper h) throws IOException {
        var rig = StormAssets.load().join();
        var region = StormEyeLayout.REGIONS[1];
        var layout = new StormEyeLayout(rig, region);
        var palette = StormGenerator.states(rig.design().volume());
        var glassState = Blocks.GLASS.defaultBlockState();
        var lost = new BitSet(region.size());

        // 1) Arbitrary irregular L-shaped rim wound + separate disjoint corner wound
        var lSlots = new ArrayList<Integer>();
        int[][] lPixels = {{19, 0}, {19, 1}, {19, 2}, {18, 2}};
        for (var uv : lPixels) collectEyeSlotsAtPixel(rig, region, layout, uv[0], uv[1], lSlots);
        var cornerSlots = new ArrayList<Integer>();
        collectEyeSlotsAtPixel(rig, region, layout, -19, -19, cornerSlots);
        h.assertTrue(!lSlots.isEmpty() && !cornerSlots.isEmpty(),
                "Expected authored eye slots for L-shaped and corner wounds");

        for (int s : lSlots) lost.set(layout.address[s]);
        for (int s : cornerSlots) lost.set(layout.address[s]);

        var rimMask = layout.resolve(lost, 0);
        h.assertTrue(!rimMask.dark(), "Irregular rim wounds alone must NOT extinguish the eye");
        h.assertTrue(rimMask.gain(19.5, 0.5) < 0.5, "L-shaped rim sector must be attenuated: " + rimMask.gain(19.5, 0.5));
        h.assertTrue(rimMask.gain(-18.5, -18.5) < 0.5, "Disjoint corner sector must be attenuated: " + rimMask.gain(-18.5, -18.5));
        h.assertTrue(rimMask.gain(0.5, 0.5) == 1.0 && rimMask.gain(-18.5, 18.5) == 1.0,
                "Undamaged center and opposite sector must remain at full 1.0 gain");

        // 2) Glass lining (0003-wound-lining): StormEyeLedger checks exact state != palette[id],
        //    so replacing any eye block with Blocks.GLASS still evaluates missing == true.
        for (int s : lSlots) {
            int id = layout.material[s];
            h.assertTrue(glassState != palette[id],
                    "Blocks.GLASS must never match authored eye palette state " + palette[id]);
            lost.set(layout.address[s], glassState != palette[id]);
        }
        var glassMask = layout.resolve(lost, 0);
        h.assertTrue(!glassMask.dark() && glassMask.gain(19.5, 0.5) < 0.5,
                "Glass lining in an eye wound must keep the sector attenuated");

        // 3) Partial core erosion stays lit; full core piercing extinguishes; partial repair stays latched; full repair clears
        var coreBits = layout.core[0];
        var coreIndices = new ArrayList<Integer>();
        for (int b = coreBits.nextSetBit(0); b >= 0; b = coreBits.nextSetBit(b + 1)) coreIndices.add(b);
        h.assertTrue(coreIndices.size() >= 2, "Expected multi-layer core channel");

        for (int i = 0; i < coreIndices.size() - 1; i++) lost.set(coreIndices.get(i));
        h.assertTrue(!layout.resolve(lost, 0).dark(),
                "Partial core erosion leaving 1 intact layer must stay lit");

        int lastCoreBit = coreIndices.get(coreIndices.size() - 1);
        lost.set(lastCoreBit);
        var darkMask = layout.resolve(lost, 0);
        h.assertTrue(darkMask.dark() && (darkMask.latches() & 1) != 0,
                "Piercing final core layer must extinguish eye and latch channel 0");

        // Cold-reload persistence check via StormEyeLedger.open on isolated temp dir
        var dir = Files.createTempDirectory("eye-closure-");
        var file = dir.resolve(region.file() + ".dat");
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        var tag = new CompoundTag();
        tag.putInt("Format", 1);
        tag.putInt("Trip", darkMask.latches());
        tag.putLongArray("Damage", lost.toLongArray());
        var root = new CompoundTag();
        root.putInt("DataVersion", 3955);
        root.put("data", tag);
        NbtIo.writeCompressed(root, file);
        var storage = new DimensionDataStorage(dir.toFile(), h.getLevel().getServer().getFixerUpper(), h.getLevel().registryAccess());
        var reloaded = StormEyeLedger.open(storage, dir, region).mask();
        h.assertTrue(reloaded.dark() && reloaded.latches() == darkMask.latches() && reloaded.same(darkMask),
                "Cold-reloaded eye ledger must preserve arbitrary wound + core latch");

        // Partial repair (all except 1 core block) must remain latched dark
        for (int i = 0; i < coreIndices.size() - 1; i++) lost.clear(coreIndices.get(i));
        var partialMask = layout.resolve(lost, darkMask.latches());
        h.assertTrue(partialMask.dark(), "Incomplete core repair must keep eye latched dark");

        // Full exact restoration clears latch and restores 1.0 gain
        lost.clear();
        var restored = layout.resolve(lost, partialMask.latches());
        h.assertTrue(restored == StormEyeMask.CLEAR && !restored.dark() && restored.gain(19.5, 0.5) == 1.0,
                "Full exact restoration must clear latch and restore 1.0 gain");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "multiBeamClosure")
    public static void outerRimEscapeAndCreativeFlightDominance(GameTestHelper h) {
        var axis = new Vec3(0, 0, 1);
        double width = 16.0;

        // 1) Center dominance over creative flight: creative-fly thrust (+0.45 away from eye) is overcome
        var flyAway = axis.scale(0.45);
        var centerNext = StormDraft.velocity(flyAway, axis, Vec3.ZERO, width, 1.0);
        h.assertTrue(centerNext != null && centerNext.dot(axis) < 0.0,
                "Center beam pull must overpower creative-flight outward velocity: " + centerNext);
        var vel = flyAway;
        for (int i = 0; i < 6; i++) {
            vel = StormDraft.velocity(vel.add(axis.scale(0.12)), axis, Vec3.ZERO, width, 1.0);
            h.assertTrue(vel != null, "Center pull must stay active");
        }
        h.assertTrue(vel.dot(axis) < -0.5, "Sustained center pull must strongly dominate creative flight: " + vel);

        // 2) Outer rim escape: creative lateral thrust at outer rim exits beam and earns StormEscape credit
        //    At width=16.0: 11.0/16=0.6875 (>=MIN_FORCE), 12.2/16=0.7625 (>=MIN_FORCE), 13.4/16=0.8375 (<MIN_FORCE)
        var pig = new Pig(EntityType.PIG, h.getLevel());
        pig.setPos(0, 100, 0);
        var escape = new StormEscape();
        long order = 600L;
        var rimRadial = new Vec3(11.0, 0, 0);
        var rimPush = StormDraft.push(Vec3.ZERO, axis, rimRadial, width, 1.0);
        h.assertTrue(rimPush != null && rimPush.length() < 0.05,
                "Outer rim pull must be weak enough for lateral escape: " + rimPush);
        var creativeOut = new Vec3(0.35, 0, 0);
        var rimNet = StormDraft.velocity(creativeOut, axis, rimRadial, width, 1.0);
        h.assertTrue(rimNet != null && rimNet.x > 0.25,
                "Creative lateral thrust at outer rim must retain net outward motion: " + rimNet);

        escape.touch(pig, 600, order, 1, new StormEscape.Contact(new Vec3(11.0, 100, 0), axis, rimRadial, width, 1.0, rimPush));
        escape.touch(pig, 601, order, 1, new StormEscape.Contact(new Vec3(12.2, 100, 0), axis, new Vec3(12.2, 0, 0), width, 1.0, rimPush));
        var back = escape.backtrack(pig, 602, order, 1, new Vec3(13.4, 100, 0));
        h.assertTrue(back != null, "Outward rim crossing must produce a valid backtrack vector");
        escape.leave(pig, 602, order, new Vec3(13.4, 100, 0), 1);
        h.assertTrue(escape.bonus(pig, 602) > 0.0, "Clean outer-rim escape must record StormEscape bonus");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "multiBeamClosure")
    public static void overlappingWoundedRimExitNoFalseEscapeThenCleanExit(GameTestHelper h) {
        var pig = new Pig(EntityType.PIG, h.getLevel());
        pig.setPos(0, 100, 0);
        var escape = new StormEscape();
        var axis0 = new Vec3(0, 0, 1);
        var axis1 = new Vec3(0.15, 0, 0.988686).normalize();
        double width = 16.0;
        long order0 = 700L, order1 = 705L;

        // Head 0 has attenuated rim power (0.45), Head 1 is healthy (1.0); radial1 is along +Y (orthogonal to axis1)
        var c0a = new StormEscape.Contact(new Vec3(11.0, 100, 0), axis0, new Vec3(11.0, 0, 0), width, 0.45, new Vec3(0, 0, -0.02));
        var c1a = new StormEscape.Contact(new Vec3(11.0, 100, 0), axis1, new Vec3(0, 2.0, 0), width, 1.0, new Vec3(0, 0, -0.25));
        escape.touch(pig, 700, order0, 0, c0a);
        escape.touch(pig, 700, order1, 1, c1a);

        var c0b = new StormEscape.Contact(new Vec3(12.2, 100, 0), axis0, new Vec3(12.2, 0, 0), width, 0.45, new Vec3(0, 0, -0.01));
        var c1b = new StormEscape.Contact(new Vec3(12.2, 100, 0), axis1, new Vec3(0, 2.0, 0), width, 1.0, new Vec3(0, 0, -0.22));
        escape.touch(pig, 701, order0, 0, c0b);
        escape.touch(pig, 701, order1, 1, c1b);

        // Tick 702: exits wounded Head 0's outer rim, but Head 1 STILL pulls this tick -> NO false escape
        var c1c = new StormEscape.Contact(new Vec3(13.4, 100, 0), axis1, new Vec3(0, 2.0, 0), width, 1.0, new Vec3(0, 0, -0.20));
        escape.touch(pig, 702, order1, 1, c1c);
        h.assertTrue(escape.backtrack(pig, 702, order0, 0, new Vec3(13.4, 100, 0)) == null,
                "Exiting wounded Head 0 while still pulled by healthy Head 1 must NOT trigger escape");
        h.assertTrue(escape.bonus(pig, 702) == 0.0, "No false escape bonus while still captured by Head 1");

        // Tick 703..705: walks outward along +Y (orthogonal to axis1) out of Head 1 -> single valid escape credit
        escape.touch(pig, 703, order1, 1, new StormEscape.Contact(new Vec3(0, 111.0, 0), axis1, new Vec3(0, 11.0, 0), width, 1.0, new Vec3(0, 0, -0.05)));
        escape.touch(pig, 704, order1, 1, new StormEscape.Contact(new Vec3(0, 112.2, 0), axis1, new Vec3(0, 12.2, 0), width, 1.0, new Vec3(0, 0, -0.03)));
        var exitBack = escape.backtrack(pig, 705, order1, 1, new Vec3(0, 113.4, 0));
        h.assertTrue(exitBack != null, "Clean exit from remaining healthy beam must produce backtrack");
        escape.leave(pig, 705, order1, new Vec3(0, 113.4, 0), 1);
        h.assertTrue(escape.bonus(pig, 705) > 0.0, "Clean exit from all beams must record escape credit");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = EYE_DARK_TIMEOUT, batch = "multiBeamClosureEyeDark")
    public static void midDraftEyeDarkeningStopsOnlyDamagedHeadAndPromotesPrimary(GameTestHelper h) {
        new MidDraftEyeDarkRun(h).start();
    }

    @GameTest(template = "joint", timeoutTicks = RIM_OVERLAP_TIMEOUT, batch = "multiBeamClosureRimOverlap")
    public static void damagedRimAttenuatesOnlyDamagedBeamInOverlap(GameTestHelper h) {
        new RimWoundOverlapRun(h).start();
    }

    // ---- Shared helpers ----

    private static void clearAllTestMasks() {
        for (int head = 0; head < StormBeam.HEADS; head++) {
            StormEyeLedger.setTestMask(head, null);
        }
    }

    private static void collectEyeSlotsAtPixel(StormRig rig, StormEyeLayout.Region region, StormEyeLayout layout,
                                               int targetU, int targetV, List<Integer> out) {
        var head = rig.head(region.head());
        var local = new Vector3d();
        int n = region.size();
        for (int i = 0; i < n; i++) {
            if (layout.material[i] == 0) continue;
            int x = region.cx(i), y = region.cy(i), z = region.cz(i);
            head.basis().transformInverse(local.set(x + 0.5, y + 0.5, z + 0.5).sub(head.eye()));
            if ((int) Math.floor(local.x) == targetU && (int) Math.floor(local.y) == targetV) {
                out.add(i);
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

    private static void forceCorridor(ServerLevel level, Set<ChunkPos> ownedForced, Vec3 from, Vec3 to, int steps) {
        var unique = new LinkedHashSet<ChunkPos>();
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            var p = i == steps ? to : from.lerp(to, t);
            int cx = BlockPos.containing(p).getX() >> 4;
            int cz = BlockPos.containing(p).getZ() >> 4;
            int pad = (i == 0 || i == steps) ? 3 : 2;
            for (int dx = -pad; dx <= pad; dx++) {
                for (int dz = -pad; dz <= pad; dz++) {
                    unique.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }
        for (var cp : unique) {
            if (!ownedForced.contains(cp) && level.setChunkForced(cp.x, cp.z, true)) {
                ownedForced.add(cp);
            }
            level.getChunk(cp.x, cp.z);
        }
    }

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

    /**
     * Live 1:1 3-head concurrent draft -> live active-draft vanilla block placement ->
     * pierce Head 0 via real StormEyeLayout core mask -> Head 0 stops & is revoked,
     * Head 1 promotes smoothly (switchTick > 0), Head 2 survives, concurrent & non-concurrent
     * auto-head (-1) skips dark Head 0, explicit dark & all-3-dark reject, and repair re-arms.
     */
    private static final class MidDraftEyeDarkRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final LinkedHashSet<ChunkPos> forced = new LinkedHashSet<>();
        private final ServerPlayer[] ops = new ServerPlayer[StormBeam.HEADS];
        private final Pig[] pigs = new Pig[StormBeam.HEADS];
        private final BlockPos[] aims = new BlockPos[StormBeam.HEADS];
        private final Vec3[] eyePos = new Vec3[StormBeam.HEADS];
        private StormStage stage;
        private BlockPos liveSupportPos;
        private BlockState liveSupportPrev;
        private BlockPos liveBuildPos;
        private BlockState liveBuildPrev;
        private StormRig rig;
        private long startTick;
        private boolean issued, cleaned;
        private int phase;
        private int chunkWaitTicks;

        MidDraftEyeDarkRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
        }

        void start() {
            clearAllTestMasks();
            try {
                rig = StormAssets.load().join();
                var previewCue = new StormScore.Cue(StormScore.Beat.PULL, 0, 1, 0, 0, -1, 0L);
                var pullPreview = rig.frame(StormScore.sample(94, previewCue));
                for (int head = 0; head < StormBeam.HEADS; head++) {
                    var e = pullPreview.eye(head);
                    var f = pullPreview.forward(head);
                    eyePos[head] = Vec3.atLowerCornerOf(ORIGIN).add(e.x, e.y, e.z);
                    double lateralX = head == 1 ? -20.0 : (head == 0 ? 12.0 : -12.0);
                    aims[head] = BlockPos.containing(eyePos[head].add(f.x * 84.0 + lateralX, f.y * 84.0, f.z * 84.0));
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
                if (h.getTick() >= EYE_DARK_TIMEOUT - 5) {
                    h.fail("Hard tick guard triggered during waitChunks; tick=" + h.getTick());
                    return;
                }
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
                    h.fail("Timed out waiting for mid-draft eye-darkening chunks");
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
            clearAllTestMasks();
            if (liveBuildPos != null && liveBuildPrev != null) {
                try { level.setBlock(liveBuildPos, liveBuildPrev, 3); } catch (Throwable ignored) {}
            }
            if (liveSupportPos != null && liveSupportPrev != null) {
                try { level.setBlock(liveSupportPos, liveSupportPrev, 3); } catch (Throwable ignored) {}
            }
            for (var p : pigs) {
                if (p != null) try { p.discard(); } catch (Throwable ignored) {}
            }
            for (var op : ops) {
                if (op != null) try { level.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED); } catch (Throwable ignored) {}
            }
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
                if (h.getTick() >= EYE_DARK_TIMEOUT - 5) {
                    h.fail("Hard tick guard triggered in MidDraftEyeDarkRun; tick=" + h.getTick() + " phase=" + phase);
                    return;
                }
                if (!issued) {
                    stage = newLiveStage(level);
                    data.set(StormStage.FILE, stage);
                    startTick = level.getGameTime();
                    StormStage.update(level);
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        ops[head] = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "EyeDarkOp" + head)) {
                            @Override protected int getPermissionLevel() { return 2; }
                        };
                        ops[head].setGameMode(GameType.CREATIVE);
                        ops[head].setPos(Vec3.atCenterOf(aims[head]).add(0, 2, 0));
                        level.addNewPlayer(ops[head]);

                        pigs[head] = new Pig(EntityType.PIG, level);
                        pigs[head].setNoAi(true);
                        pigs[head].setNoGravity(true);
                        pigs[head].setPos(Vec3.atCenterOf(aims[head]));
                        level.addFreshEntity(pigs[head]);
                    }
                    for (int head = 0; head < StormBeam.HEADS; head++) {
                        h.assertTrue(executeCmd(level, ops[head], "flex storm draft " + head + " "
                                + aims[head].getX() + " " + aims[head].getY() + " " + aims[head].getZ()) == 1,
                                "Expected draft command to succeed for head " + head);
                    }
                    issued = true;
                }

                data.set(StormStage.FILE, stage);
                StormStage.update(level);
                long age = level.getGameTime() - startTick;
                var state = stage.display(level, level.getGameTime());

                if (phase == 0 && age >= 78 && state.beams().size() == 3) {
                    // Real vanilla ServerPlayerGameMode.useItem (non-block) + useItemOn (BlockItem) inside Head 1's active draft zone
                    liveSupportPos = aims[1].above(2);
                    liveSupportPrev = level.getBlockState(liveSupportPos);
                    liveBuildPos = aims[1].above(3);
                    liveBuildPrev = level.getBlockState(liveBuildPos);
                    level.setBlock(liveSupportPos, Blocks.STONE.defaultBlockState(), 3);
                    level.setBlock(liveBuildPos, Blocks.AIR.defaultBlockState(), 3);
                    ops[1].setPos(Vec3.atCenterOf(liveBuildPos).add(2.0, 0.0, 0.0));
                    ops[1].setGameMode(GameType.SURVIVAL);

                    ops[1].setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SNOWBALL, 2));
                    var useItemRes = ops[1].gameMode.useItem(ops[1], level, ops[1].getMainHandItem(), InteractionHand.MAIN_HAND);
                    h.assertTrue(useItemRes.consumesAction() && ops[1].getMainHandItem().getCount() == 1,
                            "Vanilla gameMode.useItem inside active live draft zone must succeed and consume 1 item: " + useItemRes);

                    ops[1].setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS, 2));
                    var hit = new BlockHitResult(Vec3.atCenterOf(liveSupportPos).add(0, 0.5, 0), Direction.UP, liveSupportPos, false);
                    var useOnRes = ops[1].gameMode.useItemOn(ops[1], level, ops[1].getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    h.assertTrue(useOnRes.consumesAction() && ops[1].getMainHandItem().getCount() == 1,
                            "Vanilla gameMode.useItemOn block placement inside active live draft zone must succeed: " + useOnRes);
                    h.assertTrue(level.getBlockState(liveBuildPos).is(Blocks.OAK_PLANKS),
                            "Placed OAK_PLANKS block must exist immediately after useItemOn");
                    ops[1].setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    ops[1].setGameMode(GameType.CREATIVE);

                    // Apply real StormEyeLayout core-0 piercing mask for Head 0 mid-draft
                    var layout0 = new StormEyeLayout(rig, StormEyeLayout.REGIONS[0]);
                    var dark0 = layout0.resolve(layout0.core[0], 0);
                    h.assertTrue(dark0.dark(), "Expected real layout0 core piercing to be dark");
                    StormEyeLedger.setTestMask(0, dark0);
                    h.assertTrue(StormEyeLedger.sample(level, 0).dark(), "Head 0 must report dark");
                    h.assertTrue(!StormEyeLedger.sample(level, 1).dark() && !StormEyeLedger.sample(level, 2).dark(),
                            "Heads 1 and 2 must remain unaffected");
                    phase = 1;
                    pending = true;
                    h.runAfterDelay(1, this::step);
                    return;
                }

                if (phase == 1) {
                    h.assertTrue(level.getBlockState(liveBuildPos).is(Blocks.OAK_PLANKS),
                            "Placed OAK_PLANKS block must survive subsequent StormStage.update(level) tick under active draft");
                    h.assertTrue(state.beam(0) == null, "Darkened Head 0 beam must stop immediately");
                    h.assertTrue(state.cue().lead() == 1, "Head 1 must be promoted to primary: " + state.cue().lead());
                    h.assertTrue(state.switchTick() > 0, "Promotion on eye darkening must set switchTick for smooth blend");
                    h.assertTrue(state.beams().size() == 2 && state.beam(1) != null && state.beam(2) != null,
                            "Surviving Heads 1 and 2 must remain active: " + state.beams().size());

                    // Explicit request for dark Head 0 while concurrent must be rejected
                    h.assertTrue(executeCmd(level, ops[0], "flex storm draft 0 "
                            + aims[0].getX() + " " + aims[0].getY() + " " + aims[0].getZ()) == 0,
                            "Explicit draft 0 on dark Head 0 must be rejected");

                    // Release surviving drafts and wait INTERRUPT_TICKS so transition(time) allows fresh non-concurrent drafts
                    h.assertTrue(executeCmd(level, ops[1], "flex storm release") == 1, "Release surviving drafts");
                    phase = 2;
                    pending = true;
                    h.runAfterDelay(StormScore.INTERRUPT_TICKS + 1, this::step);
                    return;
                }

                if (phase == 2) {
                    h.assertTrue(executeCmd(level, ops[0], "flex storm draft 0 "
                            + aims[0].getX() + " " + aims[0].getY() + " " + aims[0].getZ()) == 0,
                            "Non-concurrent explicit draft 0 on dark Head 0 must be rejected");

                    // Non-concurrent auto-head (-1) with Head 0 dark skips dark Head 0 and picks healthy Head 1
                    h.assertTrue(executeCmd(level, ops[1], "flex storm draft -1 "
                            + aims[1].getX() + " " + aims[1].getY() + " " + aims[1].getZ()) == 1,
                            "Non-concurrent draft -1 must pick healthy Head 1 while Head 0 is dark");
                    var afterNonConc = stage.packet(level.getGameTime());
                    h.assertTrue(afterNonConc.cue().lead() != 0,
                            "Non-concurrent draft -1 must not assign dark Head 0: lead=" + afterNonConc.cue().lead());

                    // Concurrent auto-head (-1) with Head 0 dark & Head 1 active skips dark Head 0 and picks Head 2
                    h.assertTrue(executeCmd(level, ops[2], "flex storm draft -1 "
                            + aims[2].getX() + " " + aims[2].getY() + " " + aims[2].getZ()) == 1,
                            "Concurrent auto-head (-1) must skip dark Head 0 and select healthy Head 2");
                    var afterSkip = stage.packet(level.getGameTime());
                    h.assertTrue(afterSkip.extraCues().stream().anyMatch(c -> c.lead() == 2)
                            && afterSkip.extraCues().stream().noneMatch(c -> c.lead() == 0),
                            "Concurrent auto-head (-1) must have assigned Head 2, not dark Head 0");

                    h.assertTrue(executeCmd(level, ops[1], "flex storm release") == 1, "Release drafts before all-dark check");
                    phase = 3;
                    pending = true;
                    h.runAfterDelay(StormScore.INTERRUPT_TICKS + 1, this::step);
                    return;
                }

                if (phase == 3) {
                    // Darken ALL 3 heads via real StormEyeLayout core masks and verify non-concurrent draft -1 rejects
                    for (int hIdx : new int[]{1, 2}) {
                        var lay = new StormEyeLayout(rig, StormEyeLayout.REGIONS[hIdx]);
                        StormEyeLedger.setTestMask(hIdx, lay.resolve(lay.core[0], 0));
                    }
                    h.assertTrue(executeCmd(level, ops[1], "flex storm draft -1 "
                            + aims[1].getX() + " " + aims[1].getY() + " " + aims[1].getZ()) == 0,
                            "Non-concurrent draft -1 must reject when all 3 eyes are dark");

                    // Restore all eyes and verify Head 0 can be re-authorized cleanly
                    clearAllTestMasks();
                    h.assertTrue(!StormEyeLedger.sample(level, 0).dark()
                            && !StormEyeLedger.sample(level, 1).dark()
                            && !StormEyeLedger.sample(level, 2).dark(),
                            "Clearing eye masks must restore all 3 heads");
                    h.assertTrue(executeCmd(level, ops[0], "flex storm draft 0 "
                            + aims[0].getX() + " " + aims[0].getY() + " " + aims[0].getZ()) == 1,
                            "Repaired Head 0 must accept fresh draft authorization");

                    cleanup();
                    h.succeed();
                    return;
                }

                if (age >= 220) {
                    h.fail("Timed out before mid-draft eye darkening completed; age=" + age
                            + " phase=" + phase + " beams=" + state.beams().size());
                    return;
                }

                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail("Unexpected CommandSyntaxException: " + e.getMessage());
            } finally {
                data.set(StormStage.FILE, prev);
                if (!pending) cleanup();
            }
        }
    }

    /**
     * Live 1:1 real overlap (Pair 0,1 at s=500) on a single shared Pig UUID:
     * builds a real StormEyeLayout rim wound mask at the pig's exact projected eye pixel for Head 1,
     * verifies Head 1's mask.gain < 0.5 while Head 0 stays 1.0, verifies live combined impulse
     * on the pig is strictly attenuated compared to repaired state, then clears Head 1 wound and
     * verifies full combined pull returns.
     */
    private static final class RimWoundOverlapRun {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final LinkedHashSet<ChunkPos> forced = new LinkedHashSet<>();
        private BlockPos aim0, aim1, midBlock;
        private Vec3 midPos;
        private ServerPlayer op;
        private Pig sharedPig;
        private StormStage stage;
        private StormRig rig;
        private long startTick;
        private boolean issued, cleaned;
        private int samplePhase;
        private int chunkWaitTicks;

        RimWoundOverlapRun(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
        }

        void start() {
            clearAllTestMasks();
            try {
                rig = StormAssets.load().join();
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

                forceCorridor(level, forced, e0, q0, 32);
                forceCorridor(level, forced, e1, q1, 32);
                forceCorridor(level, forced, e0, midPos, 32);
                forceCorridor(level, forced, e1, midPos, 32);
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
                if (h.getTick() >= RIM_OVERLAP_TIMEOUT - 5) {
                    h.fail("Hard tick guard triggered during rim waitChunks; tick=" + h.getTick());
                    return;
                }
                if (neighborhoodReady(level, aim0) && neighborhoodReady(level, aim1)
                        && neighborhoodReady(level, midBlock) && level.isPositionEntityTicking(midBlock)) {
                    pending = true;
                    step();
                    return;
                }
                chunkWaitTicks += 2;
                if (chunkWaitTicks >= 100) {
                    h.fail("Timed out waiting for rim-overlap chunks");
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
            clearAllTestMasks();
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
                if (h.getTick() >= RIM_OVERLAP_TIMEOUT - 5) {
                    h.fail("Hard tick guard triggered in RimWoundOverlapRun; tick=" + h.getTick() + " samplePhase=" + samplePhase);
                    return;
                }
                if (!issued) {
                    stage = newLiveStage(level);
                    data.set(StormStage.FILE, stage);
                    startTick = level.getGameTime();
                    StormStage.update(level);

                    op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RimOverlapOp")) {
                        @Override protected int getPermissionLevel() { return 2; }
                    };
                    op.setGameMode(GameType.CREATIVE);
                    op.setPos(midPos.add(0, 2, 0));
                    level.addNewPlayer(op);

                    h.assertTrue(executeCmd(level, op, "flex storm draft 1 "
                            + aim1.getX() + " " + aim1.getY() + " " + aim1.getZ()) == 1,
                            "Expected Head 1 draft to succeed");
                    h.assertTrue(executeCmd(level, op, "flex storm draft 0 "
                            + aim0.getX() + " " + aim0.getY() + " " + aim0.getZ()) == 1,
                            "Expected Head 0 concurrent draft to succeed");

                    sharedPig = EntityType.PIG.create(level);
                    h.assertTrue(sharedPig != null, "Failed to create shared overlap pig");
                    sharedPig.setNoAi(true);
                    sharedPig.setNoGravity(true);
                    sharedPig.setPos(midPos);
                    sharedPig.setDeltaMovement(Vec3.ZERO);
                    h.assertTrue(level.addFreshEntity(sharedPig), "Failed to spawn shared overlap pig");
                    issued = true;
                } else {
                    data.set(StormStage.FILE, stage);
                    long now = level.getGameTime();
                    long age = now - startTick;
                    if (age >= 76 && age <= 116) {
                        sharedPig.setPos(midPos);
                        sharedPig.setDeltaMovement(Vec3.ZERO);
                        var beforeMid = sharedPig.getBoundingBox().getCenter();
                        StormStage.update(level);
                        var liveState = stage.display(level, now);
                        var l0 = liveState.beam(0);
                        var l1 = liveState.beam(1);
                        if (l0 != null && l1 != null) {
                            var frame = rig.frame(liveState.sample(rig, now));
                            var originVec = Vec3.atLowerCornerOf(ORIGIN);
                            var e0 = originVec.add(frame.eye(0).x, frame.eye(0).y, frame.eye(0).z);
                            var ax0 = new Vec3(frame.forward(0).x, frame.forward(0).y, frame.forward(0).z);
                            var line0 = beforeMid.subtract(e0);
                            double along0 = line0.dot(ax0);
                            var radial0 = line0.subtract(ax0.scale(along0));
                            var vol0 = StormLightShape.sample(frame, 0, l0.length(), false, 1, new Matrix4f(), 0, 0, 0, true);
                            double width0 = 0.78 * (vol0.aperture() + vol0.spread() * (along0 / vol0.length()));
                            double pwr0 = frame.action().head(0).power();
                            var push0Full = StormDraft.push(Vec3.ZERO, ax0, radial0, width0, pwr0);

                            var e1 = originVec.add(frame.eye(1).x, frame.eye(1).y, frame.eye(1).z);
                            var ax1 = new Vec3(frame.forward(1).x, frame.forward(1).y, frame.forward(1).z);
                            var line1 = beforeMid.subtract(e1);
                            double along1 = line1.dot(ax1);
                            var radial1 = line1.subtract(ax1.scale(along1));
                            var vol1 = StormLightShape.sample(frame, 1, l1.length(), false, 1, new Matrix4f(), 0, 0, 0, true);
                            double width1 = 0.78 * (vol1.aperture() + vol1.spread() * (along1 / vol1.length()));
                            double pwr1 = frame.action().head(1).power();
                            var push1Full = StormDraft.push(Vec3.ZERO, ax1, radial1, width1, pwr1);

                            if (pwr0 >= 0.35 && pwr1 >= 0.35 && l0.length() > along0 && l1.length() > along1 && push0Full != null && push1Full != null) {
                                double k1 = vol1.aperture() / (0.8 * width1);
                                var m1 = vol1.modelView();
                                double gx = k1 * (m1.m00() * radial1.x + m1.m01() * radial1.y + m1.m02() * radial1.z);
                                double gy = k1 * (m1.m10() * radial1.x + m1.m11() * radial1.y + m1.m12() * radial1.z);
                                var after = sharedPig.getDeltaMovement();

                                if (samplePhase == 0) {
                                    var expectedHealthy = StormDraft.combine(Vec3.ZERO, List.of(push0Full, push1Full));
                                    h.assertTrue(expectedHealthy != null && after.distanceTo(expectedHealthy) < 1.e-5,
                                            "Healthy overlap must match exact 2-beam superposition: after=" + after
                                                    + " expected=" + expectedHealthy + " age=" + age
                                                    + " pwr0=" + pwr0 + " pwr1=" + pwr1
                                                    + " ticking=" + level.isPositionEntityTicking(midBlock)
                                                    + " tracked=" + (level.getEntity(sharedPig.getUUID()) == sharedPig));

                                    int cu = Math.clamp((int) Math.floor(gx), -21, 20);
                                    int cv = Math.clamp((int) Math.floor(gy), -21, 20);
                                    var region1 = StormEyeLayout.REGIONS[1];
                                    var layout1 = new StormEyeLayout(rig, region1);
                                    var patchSlots = new ArrayList<Integer>();
                                    for (int du = -2; du <= 2; du++) {
                                        for (int dv = -2; dv <= 2; dv++) {
                                            collectEyeSlotsAtPixel(rig, region1, layout1, cu + du, cv + dv, patchSlots);
                                        }
                                    }
                                    h.assertTrue(!patchSlots.isEmpty(), "Expected rim slots at projected pixel (" + cu + "," + cv + ")");
                                    var lost1 = new BitSet(region1.size());
                                    for (int s : patchSlots) lost1.set(layout1.address[s]);
                                    var mask1 = layout1.resolve(lost1, 0);
                                    StormEyeLedger.setTestMask(1, mask1);

                                    var mask0 = StormEyeLedger.sample(level, 0);
                                    h.assertTrue(!mask1.dark() && mask1.gain(gx, gy) < 0.5,
                                            "Head 1 rim wound must attenuate projected sector: gain=" + mask1.gain(gx, gy));
                                    h.assertTrue(mask0 == StormEyeMask.CLEAR && mask0.gain(0, 0) == 1.0,
                                            "Head 0 must remain undamaged");
                                    samplePhase = 1;
                                } else if (samplePhase == 1) {
                                    var mask1 = StormEyeLedger.sample(level, 1);
                                    double gain1 = mask1.gain(gx, gy);
                                    var push1Wounded = StormDraft.push(Vec3.ZERO, ax1, radial1, width1, pwr1 * gain1);
                                    var expectedWounded = push1Wounded == null
                                            ? StormDraft.combine(Vec3.ZERO, List.of(push0Full))
                                            : StormDraft.combine(Vec3.ZERO, List.of(push0Full, push1Wounded));
                                    var expectedUnwounded = StormDraft.combine(Vec3.ZERO, List.of(push0Full, push1Full));
                                    h.assertTrue(expectedWounded != null && after.distanceTo(expectedWounded) < 1.e-5,
                                            "Wounded overlap must match exact Head0-full + Head1-attenuated superposition: after="
                                                    + after + " expected=" + expectedWounded + " gain1=" + gain1);
                                    h.assertTrue(after.length() < expectedUnwounded.length() * 0.90,
                                            "Head 1 rim wound must strictly attenuate same-tick combined pull: wounded="
                                                    + after.length() + " unwounded=" + expectedUnwounded.length());
                                    StormEyeLedger.setTestMask(1, null);
                                    h.assertTrue(StormEyeLedger.sample(level, 1) == StormEyeMask.CLEAR,
                                            "Clearing Head 1 rim wound must return CLEAR mask");
                                    samplePhase = 2;
                                } else if (samplePhase == 2) {
                                    var expectedRepaired = StormDraft.combine(Vec3.ZERO, List.of(push0Full, push1Full));
                                    h.assertTrue(expectedRepaired != null && after.distanceTo(expectedRepaired) < 1.e-5,
                                            "Repaired overlap must restore exact full 2-beam superposition: after="
                                                    + after + " expected=" + expectedRepaired);
                                    cleanup();
                                    h.succeed();
                                    return;
                                }
                            }
                        }
                    } else {
                        StormStage.update(level);
                    }
                    if (age >= 115) {
                        h.fail("Timed out waiting for rim-wound overlap comparison; age=" + age + " samplePhase=" + samplePhase);
                        return;
                    }
                }
                pending = true;
                h.runAfterDelay(1, this::step);
            } catch (CommandSyntaxException e) {
                h.fail("Unexpected CommandSyntaxException: " + e.getMessage());
            } finally {
                data.set(StormStage.FILE, prev);
                if (!pending) cleanup();
            }
        }
    }
}
