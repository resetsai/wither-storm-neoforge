package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Round 3 external red-team hardening Dedicated GameTests (server-dist safe: zero client GL refs).
 * Covers P1-1 through P2-7 using production paths without manual shortcut helpers.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormScarHardeningTests {
    private static void releaseForced(ServerLevel world, List<ChunkPos> forced) {
        for (var pos : forced) world.setChunkForced(pos.x, pos.z, false);
        forced.clear();
    }

    private static void pollUntilReady(
            GameTestHelper h, ServerLevel world, List<ChunkPos> forced, int timeoutTicks, BooleanSupplier step) {
        var driver = new Object() {
            boolean done, cleaned;
            int elapsed;
            void cleanup() { if (!cleaned) { cleaned = true; releaseForced(world, forced); } }
        };
        h.onEachTick(() -> {
            if (driver.done) return;
            if (++driver.elapsed >= timeoutTicks - 2) { driver.done = true; driver.cleanup(); return; }
            try {
                if (step.getAsBoolean()) { driver.done = true; driver.cleanup(); h.succeed(); }
            } catch (RuntimeException | AssertionError failure) {
                driver.done = true; driver.cleanup(); throw failure;
            }
        });
        h.runAfterDelay(timeoutTicks - 1, () -> {
            if (!driver.done) { driver.done = true; driver.cleanup(); h.fail("StormScarHardeningTests timed out"); }
        });
    }

    private static List<BlockPos> sampleDistinctSectionCells(StormVolume volume, int count) {
        var picked = new ArrayList<BlockPos>(count);
        var seen = new HashSet<Section>();
        var b = volume.bounds();
        for (int y = b.y0(); y < b.y1() && picked.size() < count; y += 2) {
            for (int z = b.z0(); z < b.z1() && picked.size() < count; z += 2) {
                for (int x = b.x0(); x < b.x1() && picked.size() < count; x += 2) {
                    if (volume.stateAt(x, y, z) > 0 && seen.add(Section.at(x, y, z))) {
                        picked.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        return picked;
    }

    private static BlockPos findBodyCellWithNeighbor(
            StormVolume volume, WoundQueue queue, BlockState[] palette, int minY, int maxY, BlockState wantNeighbor) {
        var b = volume.bounds();
        int[] head = new int[1];
        int[] ch = new int[1];
        for (int y = Math.max(b.y0() + 2, minY); y < Math.min(b.y1() - 2, maxY); y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2; x += 4) {
                    if (volume.stateAt(x, y, z) <= 0) continue;
                    var pos = new BlockPos(x, y, z);
                    if (queue.classifyTier(pos, head, ch) != WoundQueue.TIER_BODY) continue;
                    for (Direction dir : Direction.values()) {
                        var n = pos.relative(dir);
                        int ns = volume.stateAt(n.getX(), n.getY(), n.getZ());
                        if (ns <= 0) continue;
                        if (wantNeighbor == null ? !palette[ns].is(Blocks.GLASS) : palette[ns].equals(wantNeighbor)) {
                            return pos;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static byte[] encodeFullUnknown(StormVolume volume, Section sec) {
        var scratch = StormEdits.verified(volume);
        scratch.replaceSection(sec, (x, y, z, bs, bg) -> Cell.UNKNOWN);
        return scratch.snapshot(sec).encode();
    }

    private static byte[] encodeCleared(StormVolume volume, Section sec) {
        var heal = StormEdits.verified(volume);
        heal.replaceSection(sec, (x, y, z, bs, bg) -> Cell.UNKNOWN);
        heal.replaceSection(sec, (x, y, z, bs, bg) -> bs == 0 ? Cell.AIR : new Cell(bs, bg));
        return heal.snapshot(sec).encode();
    }

    private static void saturateClient(StormScarState state, StormVolume volume, UUID id, long epoch, long[] rev) {
        var batch = new ArrayList<byte[]>(4);
        for (int i = 0; i < 256; i++) {
            var sec = new Section(200 + (i & 31), 0, 200 + (i >> 5));
            batch.add(encodeFullUnknown(volume, sec));
            if (batch.size() == 4 || i == 255) {
                state.receive(new StormScarPacket(id, rev[0], rev[0], i < 4, epoch, batch));
                state.installPending(volume);
                batch.clear();
                rev[0]++;
            }
        }
    }

    private static List<ChunkPos> forceRadius(ServerLevel world, int cx, int cz) {
        var forced = new ArrayList<ChunkPos>(9);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (world.setChunkForced(cx + dx, cz + dz, true)) forced.add(new ChunkPos(cx + dx, cz + dz));
        }
        return forced;
    }

    private static boolean radiusReady(ServerLevel world, int cx, int cz) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (world.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) return false;
        }
        return true;
    }

    /** [P1-1] Real StormDamageStore NBT save/reload + rapid break-refill preserves damaged identity. */
    @GameTest(batch = "r31Scars", template = "joint", timeoutTicks = 400)
    public static void p11_saveReloadSameMaterialCoverAndRapidBreakRefill(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var queue = new WoundQueue(rig);

        var site = findBodyCellWithNeighbor(volume, queue, palette,
                world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4, Blocks.OBSIDIAN.defaultBlockState());
        if (site == null) {
            site = findBodyCellWithNeighbor(volume, queue, palette,
                    world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4, null);
        }
        h.assertTrue(site != null, "No body cell with solid neighbor");
        final var target = site;
        BlockPos neighbor = null;
        BlockState neighborState = null;
        for (Direction dir : Direction.values()) {
            var n = target.relative(dir);
            int ns = volume.stateAt(n.getX(), n.getY(), n.getZ());
            if (ns > 0 && !palette[ns].is(Blocks.GLASS)) {
                neighbor = n;
                neighborState = palette[ns];
                if (neighborState.is(Blocks.OBSIDIAN)) break;
            }
        }
        h.assertTrue(neighbor != null && neighborState != null, "Expected authored solid neighbor");
        final var coverPos = neighbor;
        final var coverState = neighborState;
        final var sec = Section.at(target.getX(), target.getY(), target.getZ());
        final var coverSec = Section.at(coverPos.getX(), coverPos.getY(), coverPos.getZ());
        int cx = target.getX() >> 4;
        int cz = target.getZ() >> 4;

        var forced = forceRadius(world, cx, cz);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!radiusReady(world, cx, cz)) return false;
            var origSite = world.getBlockState(target);
            var origCover = world.getBlockState(coverPos);
            try {
                world.setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
                world.setBlockAndUpdate(coverPos, Blocks.AIR.defaultBlockState());
                world.setBlockAndUpdate(coverPos, coverState);

                // Rapid break + same-material refill BEFORE sampling records damaged cell.
                var wounds = new BodyWounds();
                h.assertTrue(wounds.markDamaged(coverSec, coverPos.asLong()), "markDamaged must record break");

                // Real StormDamageStore NBT save -> clear (server stop) -> read -> restore.
                var savedStore = new StormDamageStore();
                savedStore.update(wounds.snapshotDamagedCells());
                CompoundTag persisted = savedStore.save(new CompoundTag(), world.registryAccess());
                wounds.clear();
                h.assertTrue(!wounds.isPersistentlyDamaged(coverSec, coverPos.asLong()), "clear must wipe memory");

                var reloadedStore = StormDamageStore.read(persisted);
                h.assertTrue(!reloadedStore.isUnverified(), "Persisted StormDamageStore must decode cleanly");
                wounds.restoreDamagedCells(reloadedStore.snapshot());
                h.assertTrue(wounds.isPersistentlyDamaged(coverSec, coverPos.asLong()),
                        "Restored damaged cell identity lost across save/reload");

                // Resample finding actual == expected at coverPos must keep rejecting it as READY source.
                wounds.recordSection(sec, new long[]{target.asLong()});
                if (!coverSec.equals(sec)) wounds.recordSection(coverSec, new long[0]);
                var afterReload = wounds.inspect(world, volume, target, p -> false, p -> true);
                h.assertTrue(afterReload.isPresent() && afterReload.get().reason() != WoundFront.Reason.READY,
                        "Same-material cover became READY source after save/reload without commitRepair");

                // Explicit authoritative commitRepair restores READY source.
                h.assertTrue(wounds.commitRepair(world, volume, coverPos), "commitRepair failed on matching block");
                var restored = wounds.inspect(world, volume, target, p -> false, p -> true);
                h.assertTrue(restored.isPresent() && restored.get().reason() == WoundFront.Reason.READY,
                        "Authoritative commitRepair did not restore READY source");
                h.assertTrue(StormDamageStore.read(new CompoundTag()).isUnverified(),
                        "Corrupt/empty NBT must fail closed as unverified");

                LogUtils.getLogger().info("R33_P11_PERSIST ok=true site={} cover={}",
                        target.toShortString(), coverPos.toShortString());
                return true;
            } finally {
                world.setBlockAndUpdate(target, origSite);
                world.setBlockAndUpdate(coverPos, origCover);
            }
        });
    }

    /** [P1-2] Real StormScars.drain() wakes budgetDeferred after intra-tick capacity release. */
    @GameTest(batch = "r31Scars", template = "joint", timeoutTicks = 400)
    public static void p12_serverDrainBudgetExhaustionAndRecovery(GameTestHelper h) {
        var world = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var solid = findBodyCellWithNeighbor(volume, new WoundQueue(rig), palette,
                world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4, null);
        h.assertTrue(solid != null, "Expected body cell in overworld Y range");
        var deferredSec = Section.at(solid.getX(), solid.getY(), solid.getZ());
        var donorSec = new Section(200, 10, 200);
        int cx = deferredSec.x();
        int cz = deferredSec.z();

        var forced = new ArrayList<ChunkPos>(2);
        if (world.setChunkForced(cx, cz, true)) forced.add(new ChunkPos(cx, cz));
        if (world.setChunkForced(donorSec.x(), donorSec.z(), true)) {
            forced.add(new ChunkPos(donorSec.x(), donorSec.z()));
        }
        pollUntilReady(h, world, forced, 390, () -> {
            if (world.getChunkSource().getChunkNow(cx, cz) == null
                    || world.getChunkSource().getChunkNow(donorSec.x(), donorSec.z()) == null) {
                return false;
            }
            var scars = StormScars.get(world);
            var authority = scars.authorityForTest();
            var filled = new ArrayList<Section>(256);
            try {
                for (int i = 0; i < 256; i++) {
                    var s = new Section(200 + (i & 31), 10, 200 + (i >> 5));
                    authority.replaceSection(s, (x, y, z, bs, bg) -> Cell.UNKNOWN);
                    filled.add(s);
                }
                h.assertTrue(authority.editCount() == StormEdits.MAX_EDITS,
                        "Expected MAX_EDITS saturation, got " + authority.editCount());
                scars.enqueue(deferredSec);
                scars.drain();
                h.assertTrue(scars.deferredBudgetCount() >= 1, "Expected deferredSec in budgetDeferred");

                // Normal drain() resampling donorSec frees 4096 edits IN-TICK.
                scars.enqueue(donorSec);
                scars.drain();
                h.assertTrue(authority.editCount() < StormEdits.MAX_EDITS, "donorSec resample did not free capacity");

                // Next drain() must wake and recover deferredSec without any external capacity drop.
                scars.drain();
                h.assertTrue(scars.deferredBudgetCount() == 0,
                        "StormScars.drain() stayed frozen after intra-tick release: " + scars.deferredBudgetCount());
                LogUtils.getLogger().info("R33_P12_SERVER_DRAIN recovered=true edits={}", authority.editCount());
                return true;
            } finally {
                for (var s : filled) {
                    authority.replaceSection(s, (x, y, z, bs, bg) -> bs == 0 ? Cell.AIR : new Cell(bs, bg));
                }
            }
        });
    }

    /** [P1-3] Client StormScarState multi-pass recovery for 5 (2p), 9 (3p), and 513 (cap+resync). */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void p13_clientDeferredRecovery5_9_513(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var stageId = UUID.randomUUID();
        var donorSec = new Section(200, 0, 200);
        var cells = sampleDistinctSectionCells(volume, 513);
        h.assertTrue(cells.size() >= 513, "Expected >= 513 distinct solid sections, got " + cells.size());

        assertMultiPassRecovery(h, volume, stageId, 1L, donorSec, cells.subList(0, 5), 2);
        assertMultiPassRecovery(h, volume, stageId, 2L, donorSec, cells.subList(0, 9), 3);

        var state = new StormScarState();
        long[] rev = {1L};
        saturateClient(state, volume, stageId, 3L, rev);
        var batch = new ArrayList<byte[]>(4);
        for (int i = 0; i < 513; i++) {
            var p = cells.get(i);
            var ed = new StormEdits(volume);
            ed.dig(p.getX(), p.getY(), p.getZ());
            batch.add(ed.snapshot(Section.at(p.getX(), p.getY(), p.getZ())).encode());
            if (batch.size() == 4 || i == 512) {
                state.receive(new StormScarPacket(stageId, rev[0], rev[0], false, 3L, batch));
                state.installPending(volume);
                batch.clear();
                rev[0]++;
            }
        }
        h.assertTrue(state.deferredBudgetCount() == 512, "Expected cap 512, got " + state.deferredBudgetCount());
        h.assertTrue(state.needsResync(), "Expected needsResync() after 513th deferred eviction");
        h.assertTrue(state.edits() == null && !state.unedited(),
                "Expected edits()==null and unedited()==false while resyncRequired");

        state.receive(new StormScarPacket(stageId, rev[0], rev[0], true, 4L, List.of()));
        state.installPending(volume);
        h.assertTrue(state.deferredBudgetCount() == 0 && !state.needsResync() && state.openings().length == 0,
                "Valid higher-epoch reset did not clear resyncRequired");
        LogUtils.getLogger().info("R33_P13_DEFERRED cases=5,9,513 ok=true");
        h.succeed();
    }

    private static void assertMultiPassRecovery(
            GameTestHelper h, StormVolume volume, UUID id, long epoch,
            Section donorSec, List<BlockPos> targets, int expectedPasses) {
        var state = new StormScarState();
        long[] rev = {1L};
        saturateClient(state, volume, id, epoch, rev);
        var batch = new ArrayList<byte[]>(4);
        for (int i = 0; i < targets.size(); i++) {
            var p = targets.get(i);
            var ed = new StormEdits(volume);
            ed.dig(p.getX(), p.getY(), p.getZ());
            batch.add(ed.snapshot(Section.at(p.getX(), p.getY(), p.getZ())).encode());
            if (batch.size() == 4 || i == targets.size() - 1) {
                state.receive(new StormScarPacket(id, rev[0], rev[0], false, epoch, batch));
                state.installPending(volume);
                batch.clear();
                rev[0]++;
            }
        }
        h.assertTrue(state.deferredBudgetCount() == targets.size(), "Expected " + targets.size() + " deferred");
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, epoch, List.of(encodeCleared(volume, donorSec))));
        for (int pass = 1; pass <= expectedPasses; pass++) {
            state.installPending(volume);
            int expectedRem = Math.max(0, targets.size() - pass * 4);
            h.assertTrue(state.deferredBudgetCount() == expectedRem,
                    "Pass " + pass + " for n=" + targets.size() + ": expected rem=" + expectedRem
                            + " got " + state.deferredBudgetCount());
        }
        h.assertTrue(state.openings().length == targets.size() && !state.needsResync(),
                "Multi-pass recovery mismatch for n=" + targets.size());
    }

    /** [P2-4] In-place StormScarIndex.Plan.add() bumps revision() and sectionToken() on same ref. */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void p24_inPlacePlanAddBumpsRevisionAndSectionToken(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var plan = new StormScarIndex().plan(rig, (x, y, z) -> true);
        StormEdits sameRef = plan.edits();

        var cells = new ArrayList<BlockPos>(2);
        var b = StormWindows.CORE.owners;
        for (int y = b.y0(); y < b.y1() && cells.size() < 2; y++) {
            for (int z = b.z0(); z < b.z1() && cells.size() < 2; z++) {
                for (int x = b.x0(); x < b.x1() && cells.size() < 2; x++) {
                    if (volume.stateAt(x, y, z) > 0) cells.add(new BlockPos(x, y, z));
                }
            }
        }
        h.assertTrue(cells.size() == 2, "Expected 2 authored solids in CORE window");
        var first = cells.get(0);
        var second = cells.get(1);
        var sec = Section.at(second.getX(), second.getY(), second.getZ());

        plan.beginBatch();
        h.assertTrue(plan.add(first.getX(), first.getY(), first.getZ()), "First CORE wound add failed");
        long rev1 = sameRef.revision();
        long tok1 = sameRef.sectionToken(sec);

        plan.beginBatch();
        h.assertTrue(plan.add(second.getX(), second.getY(), second.getZ()), "Second CORE wound add failed");
        h.assertTrue(plan.edits() == sameRef, "Expected same StormEdits ref on in-place update");
        h.assertTrue(sameRef.revision() > rev1 && sameRef.sectionToken(sec) > tok1,
                "In-place Plan.add() must bump revision() and sectionToken()");
        LogUtils.getLogger().info("R33_P24_WINDOW_REV rev={}->{} tok={}->{}",
                rev1, sameRef.revision(), tok1, sameRef.sectionToken(sec));
        h.succeed();
    }

    /** [P2-5] Invalid higher-epoch reset preserves valid display; valid empty reset clears cleanly. */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void p25_invalidResetPreservesValidDisplayAndValidEmptyClears(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var cell = sampleDistinctSectionCells(volume, 1).getFirst();
        var sec = Section.at(cell.getX(), cell.getY(), cell.getZ());
        var ed = new StormEdits(volume);
        ed.dig(cell.getX(), cell.getY(), cell.getZ());
        byte[] validSnap = ed.snapshot(sec).encode();
        var id = UUID.randomUUID();

        var state = new StormScarState();
        state.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(validSnap)));
        state.installPending(volume);
        h.assertTrue(state.openings().length == 1, "Expected 1 opening at epoch 1");

        // Corrupt bytes and mismatched volume SHA-256 on higher epoch must NOT clear valid display.
        state.receive(new StormScarPacket(id, 20L, 2L, true, 2L, List.of(new byte[]{1, 2, 3})));
        state.installPending(volume);
        h.assertTrue(state.openings().length == 1, "Corrupt higher-epoch reset wiped valid display");

        byte[] badHash = validSnap.clone();
        badHash[10] ^= 0x55;
        state.receive(new StormScarPacket(id, 30L, 3L, true, 2L, List.of(badHash)));
        state.installPending(volume);
        h.assertTrue(state.openings().length == 1, "Mismatched-hash reset wiped valid display");

        // Valid empty reset cleanly clears display.
        state.receive(new StormScarPacket(id, 40L, 4L, true, 2L, List.of()));
        state.installPending(volume);
        h.assertTrue(state.openings().length == 0 && state.unedited(), "Valid empty reset failed to clear");

        // Pre-volume staged reset: corrupt higher epoch cannot clobber valid staged reset.
        var fresh = new StormScarState();
        fresh.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(validSnap)));
        fresh.receive(new StormScarPacket(id, 20L, 2L, true, 2L, List.of(new byte[]{9, 9})));
        fresh.installPending(volume);
        h.assertTrue(fresh.openings().length == 1, "Staged valid reset clobbered by corrupt higher epoch");
        LogUtils.getLogger().info("R33_P25_ATOMIC_RESET ok=true");
        h.succeed();
    }

    /** [P2-6] Real glass removal + resample auto-clears debounce without manual helper; preserves knockdown. */
    @GameTest(batch = "r31Scars", template = "joint", timeoutTicks = 400)
    public static void p26_realGlassRemovalAutoClearsDebouncePreservesKnockdown(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var queue = new WoundQueue(rig);

        var site = findBodyCellWithNeighbor(volume, queue, palette,
                world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4, null);
        h.assertTrue(site != null, "No body cell found");
        final var glassSite = site;
        BlockPos support = null;
        BlockState supportMat = null;
        for (Direction dir : Direction.values()) {
            var n = glassSite.relative(dir);
            int ns = volume.stateAt(n.getX(), n.getY(), n.getZ());
            if (ns > 0 && !palette[ns].is(Blocks.GLASS)) { support = n; supportMat = palette[ns]; break; }
        }
        h.assertTrue(support != null && supportMat != null, "Expected authored solid neighbor for glassSite");
        final var supportPos = support;
        final var supportState = supportMat;
        BlockPos second = null;
        var b = volume.bounds();
        for (int dx = 2; dx <= 6 && second == null; dx++) {
            var cand = glassSite.offset(dx, 0, 0);
            if (b.contains(cand.getX(), cand.getY(), cand.getZ())
                    && volume.stateAt(cand.getX(), cand.getY(), cand.getZ()) > 0) {
                second = cand;
            }
        }
        h.assertTrue(second != null, "Expected second solid cell for knockdown isolation");
        final var knockSite = second;
        final var sec = Section.at(glassSite.getX(), glassSite.getY(), glassSite.getZ());
        final var knockSec = Section.at(knockSite.getX(), knockSite.getY(), knockSite.getZ());
        int cx = glassSite.getX() >> 4;
        int cz = glassSite.getZ() >> 4;

        var forced = forceRadius(world, cx, cz);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!radiusReady(world, cx, cz)) return false;
            var origGlass = world.getBlockState(glassSite);
            var origSupport = world.getBlockState(supportPos);
            var origKnock = world.getBlockState(knockSite);
            try {
                var wounds = new BodyWounds();
                long now = 100L;
                world.setBlockAndUpdate(supportPos, supportState);
                world.setBlockAndUpdate(glassSite, Blocks.GLASS.defaultBlockState());
                world.setBlockAndUpdate(knockSite, Blocks.AIR.defaultBlockState());
                if (knockSec.equals(sec)) {
                    long[] both = new long[]{glassSite.asLong(), knockSite.asLong()};
                    Arrays.sort(both);
                    wounds.recordSection(sec, both);
                } else {
                    wounds.recordSection(sec, new long[]{glassSite.asLong()});
                    wounds.recordSection(knockSec, new long[]{knockSite.asLong()});
                }
                queue.recordKnockdown(knockSite, now);

                // Observes GLASS -> records 100-tick linedUntil debounce; knockSite blocked by 70-tick cooldown.
                var first = queue.selectNext(world, wounds, volume, glassSite, now, p -> false, p -> true);
                h.assertTrue(first.isEmpty(), "Expected empty selection while glass-lined and knockdown active");

                // Break glass and run normal section resample (NO manual clearGlassDebounce call!).
                world.setBlockAndUpdate(glassSite, Blocks.AIR.defaultBlockState());
                if (knockSec.equals(sec)) {
                    long[] both = new long[]{glassSite.asLong(), knockSite.asLong()};
                    Arrays.sort(both);
                    wounds.recordSection(sec, both);
                } else {
                    wounds.recordSection(sec, new long[]{glassSite.asLong()});
                }

                // Immediate selectNext (now + 1) must select glassSite while knockSite remains on cooldown.
                var afterBreak = queue.selectNext(world, wounds, volume, glassSite, now + 1, p -> false, p -> true);
                h.assertTrue(afterBreak.isPresent() && afterBreak.get().pos().equals(glassSite),
                        "Glass removal + resample did not auto-clear debounce without manual helper");
                var knockBlocked = queue.selectNext(
                        world, wounds, volume, knockSite, now + 1, p -> p.equals(glassSite), p -> true);
                h.assertTrue(knockBlocked.isEmpty(), "Clearing glass debounce must NOT clear knockdown cooldown");

                LogUtils.getLogger().info("R33_P26_GLASS_WIRING site={} knock={} ok=true",
                        glassSite.toShortString(), knockSite.toShortString());
                return true;
            } finally {
                world.setBlockAndUpdate(glassSite, origGlass);
                world.setBlockAndUpdate(supportPos, origSupport);
                world.setBlockAndUpdate(knockSite, origKnock);
            }
        });
    }

    /** [P2-7] Incremental StormHoleMask preserves overlapping 3x3x3 coverage and scales incrementally. */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void p27_incrementalHoleMaskOverlapAndScaling(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var cells = sampleDistinctSectionCells(volume, 201);
        h.assertTrue(cells.size() >= 201, "Expected >= 201 distinct solid cells");

        // Overlapping holes A and B (distance 1): removing A must preserve all 27 cells around B.
        var mask = new StormHoleMask();
        var a = new BlockPos(10, 20, 30);
        var b = new BlockPos(11, 20, 30);
        mask.replaceSection(null, new long[]{a.asLong(), b.asLong()});
        mask.replaceSection(new long[]{a.asLong(), b.asLong()}, new long[]{b.asLong()});
        h.assertTrue(!mask.include(9, 20, 30), "A-only neighbor should clear when A is removed");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    h.assertTrue(mask.include(b.getX() + dx, b.getY() + dy, b.getZ() + dz),
                            "Removing overlapping hole A corrupted hole B coverage");
                }
            }
        }
        mask.replaceSection(new long[]{b.asLong()}, new long[0]);
        h.assertTrue(mask.pageCount() == 0, "Expected 0 active pages after clearing all holes");

        // 200 historical wounds + 1 incremental wound through StormScarState matches 3x3x3 coverage.
        var state = new StormScarState();
        var id = UUID.randomUUID();
        long rev = 1L;
        var batch = new ArrayList<byte[]>(4);
        for (int i = 0; i < 200; i++) {
            var p = cells.get(i);
            var ed = new StormEdits(volume);
            ed.dig(p.getX(), p.getY(), p.getZ());
            batch.add(ed.snapshot(Section.at(p.getX(), p.getY(), p.getZ())).encode());
            if (batch.size() == 4 || i == 199) {
                state.receive(new StormScarPacket(id, rev, rev, i < 4, 1L, batch));
                state.installPending(volume);
                batch.clear();
                rev++;
            }
        }
        var extra = cells.get(200);
        var extraEd = new StormEdits(volume);
        extraEd.dig(extra.getX(), extra.getY(), extra.getZ());
        state.receive(new StormScarPacket(id, rev, rev, false, 1L,
                List.of(extraEd.snapshot(Section.at(extra.getX(), extra.getY(), extra.getZ())).encode())));
        state.installPending(volume);

        var liveMask = state.holeMask();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    h.assertTrue(liveMask.include(extra.getX() + dx, extra.getY() + dy, extra.getZ() + dz),
                            "Incremental HoleMask missed 3x3x3 neighbor of 201st wound");
                }
            }
        }
        LogUtils.getLogger().info("R33_P27_HOLEMASK_INC holes={} ok=true", state.openings().length);
        h.succeed();
    }
}
