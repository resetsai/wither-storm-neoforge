package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormSpatialOpening;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormColumn;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * R3-1 Dedicated GameTests: anatomical priority (Tier 0-3), cold-chunk fail-closed queue,
 * glass-lining 100-tick debounce + immediate clear, 70-tick knockdown cooldown + lease exclusion,
 * player-fill & same-material cover rejection until authoritative commitRepair, body_v1 upper-bound
 * Y=2032 guard, non-center CORE/JAW window bake safety, and TissueBook cold container safety.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyWoundsTests {
    private static void releaseForced(ServerLevel world, List<ChunkPos> forced) {
        for (var pos : forced) {
            world.setChunkForced(pos.x, pos.z, false);
        }
        forced.clear();
    }

    private static void pollUntilReady(
            GameTestHelper h,
            ServerLevel world,
            List<ChunkPos> forced,
            int timeoutTicks,
            BooleanSupplier step) {
        var driver = new Object() {
            boolean done;
            boolean cleaned;
            int elapsed;

            void cleanup() {
                if (cleaned) {
                    return;
                }
                cleaned = true;
                releaseForced(world, forced);
            }
        };
        h.onEachTick(() -> {
            if (driver.done) {
                return;
            }
            driver.elapsed++;
            if (driver.elapsed >= timeoutTicks - 2) {
                driver.done = true;
                driver.cleanup();
                return;
            }
            try {
                if (step.getAsBoolean()) {
                    driver.done = true;
                    driver.cleanup();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                driver.done = true;
                driver.cleanup();
                throw failure;
            }
        });
        h.runAfterDelay(timeoutTicks - 1, () -> {
            if (!driver.done) {
                driver.done = true;
                driver.cleanup();
                h.fail("BodyWoundsTests timed out");
            }
        });
    }

    private static BlockPos findEyeCoreCell(StormEyeLayout layout) {
        var r = layout.region;
        for (int y = r.y(); y < r.y() + r.width(); y++) {
            for (int z = r.z(); z < r.z() + r.depth(); z++) {
                for (int x = r.x(); x < r.x() + r.width(); x++) {
                    int slot = layout.region.slot(x, y, z);
                    if (slot < 0 || layout.material[slot] == 0) {
                        continue;
                    }
                    int bit = layout.address[slot];
                    if (layout.core[0].get(bit)) {
                        return new BlockPos(x, y, z);
                    }
                }
            }
        }
        throw new IllegalStateException("No eye core cell found");
    }

    private static BlockPos findWindowCell(StormWindows window, StormVolume volume) {
        var b = window.owners;
        for (int y = b.y0(); y < b.y1(); y++) {
            for (int z = b.z0(); z < b.z1(); z++) {
                for (int x = b.x0(); x < b.x1(); x++) {
                    if (window.owners.contains(x, y, z) && volume.stateAt(x, y, z) > 0) {
                        return new BlockPos(x, y, z);
                    }
                }
            }
        }
        throw new IllegalStateException("No window cell found");
    }

    private static BlockPos findBodyCellWithStructuralNeighbor(
            StormVolume volume,
            WoundQueue queue,
            int minY,
            int maxY) {
        var b = volume.bounds();
        int yStart = Math.max(b.y0() + 2, minY);
        int yEnd = Math.min(b.y1() - 2, maxY);
        BlockState[] states = StormGenerator.states(volume);
        int[] head = new int[1];
        int[] ch = new int[1];
        for (int y = yStart; y < yEnd; y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2; x += 4) {
                    if (volume.stateAt(x, y, z) <= 0) {
                        continue;
                    }
                    var pos = new BlockPos(x, y, z);
                    if (queue.classifyTier(pos, head, ch) != WoundQueue.TIER_BODY) {
                        continue;
                    }
                    for (Direction dir : Direction.values()) {
                        var n = pos.relative(dir);
                        int ns = volume.stateAt(n.getX(), n.getY(), n.getZ());
                        if (ns > 0 && !states[ns].is(Blocks.GLASS)) {
                            return pos;
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("No body cell found in Y=[" + yStart + "," + yEnd + ")");
    }

    /**
     * Tier 0 blinded eye core (bit 4 = 16) > Tier 0 latched eye core (1 << ch)
     * > Tier 0 unlatched / UNVERIFIED > Tier 1 CORE/eye rim > Tier 2 JAW > Tier 3 torso/limb.
     */
    @GameTest(batch = "r31Wounds", template = "joint")
    public static void anatomicalPriorityOrdering(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var queue = new WoundQueue(rig);

        var eyeLayout0 = new StormEyeLayout(rig, StormEyeLayout.REGIONS[0]);
        var eyeLayout1 = new StormEyeLayout(rig, StormEyeLayout.REGIONS[1]);
        var eyeCore0 = findEyeCoreCell(eyeLayout0);
        var eyeCore1 = findEyeCoreCell(eyeLayout1);
        var coreCell = findWindowCell(StormWindows.CORE, volume);
        var jawCell = findWindowCell(StormWindows.JAW, volume);
        var bodyCell = findBodyCellWithStructuralNeighbor(volume, queue, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);

        int[] head = new int[1];
        int[] ch = new int[1];
        h.assertTrue(queue.classifyTier(eyeCore0, head, ch) == WoundQueue.TIER_OPTICAL_CORE,
                "Expected Tier 0 for optical core");
        h.assertTrue(queue.classifyTier(coreCell, head, ch) == WoundQueue.TIER_CORE_AND_EYE_RIM,
                "Expected Tier 1 for CORE window");
        h.assertTrue(queue.classifyTier(jawCell, head, ch) == WoundQueue.TIER_JAW,
                "Expected Tier 2 for JAW window");
        h.assertTrue(queue.classifyTier(bodyCell, head, ch) == WoundQueue.TIER_BODY,
                "Expected Tier 3 for torso/limb body");

        var blinded = new StormEyeMask(StormEyeMask.HEAD, 16, new BitSet());
        var latchedCh0 = new StormEyeMask(StormEyeMask.HEAD, 1, new BitSet());
        var latchedOtherCh = new StormEyeMask(StormEyeMask.HEAD, 2, new BitSet());
        var healthy = new StormEyeMask(StormEyeMask.HEAD, 0, new BitSet());
        int uBlind = WoundQueue.headUrgency(blinded, 0);
        int uLatch = WoundQueue.headUrgency(latchedCh0, 0);
        int uOther = WoundQueue.headUrgency(latchedOtherCh, 0);
        int uHealthy = WoundQueue.headUrgency(healthy, 0);
        int uUnverified = WoundQueue.headUrgency(StormEyeMask.UNVERIFIED, 0);
        h.assertTrue(uBlind == WoundQueue.URGENCY_BLINDED
                        && uLatch == WoundQueue.URGENCY_LATCHED
                        && uOther == WoundQueue.URGENCY_UNLATCHED
                        && uHealthy == WoundQueue.URGENCY_UNLATCHED
                        && uUnverified == WoundQueue.URGENCY_UNLATCHED
                        && uBlind < uLatch && uLatch < uHealthy,
                "Urgency ordering mismatch: blind=" + uBlind + " latch=" + uLatch
                        + " other=" + uOther + " healthy=" + uHealthy + " unverified=" + uUnverified);

        h.assertTrue(queue.classifyTier(eyeCore1, head, ch) == WoundQueue.TIER_OPTICAL_CORE && head[0] == 1,
                "Second head eye core not classified to head 1");
        LogUtils.getLogger().info("R31_PRIORITY tiers=0,1,2,3 urgencies={},{},{}", uBlind, uLatch, uHealthy);
        h.succeed();
    }

    /**
     * Cold-chunk fail-closed + glass-lining 100-tick debounce + immediate clear + 70-tick knockdown cooldown + lease.
     * Runs on live overworld chunks within volume bounds (GameTestServer does not create datapack dimensions).
     */
    @GameTest(batch = "r31Wounds", template = "joint", timeoutTicks = 400)
    public static void coldChunkGlassDebounceKnockdownAndLease(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");

        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var queue = new WoundQueue(rig);
        var wounds = new BodyWounds();

        var site = findBodyCellWithStructuralNeighbor(volume, queue, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        BlockPos neighbor = null;
        for (Direction dir : Direction.values()) {
            var n = site.relative(dir);
            if (volume.stateAt(n.getX(), n.getY(), n.getZ()) > 0) {
                neighbor = n;
                break;
            }
        }
        h.assertTrue(neighbor != null, "Expected solid volume neighbor for site");
        final var supportNeighbor = neighbor;
        final var authoredNeighborState = palette[volume.stateAt(
                supportNeighbor.getX(), supportNeighbor.getY(), supportNeighbor.getZ())];
        var sec = Section.at(site.getX(), site.getY(), site.getZ());
        int cx = site.getX() >> 4;
        int cz = site.getZ() >> 4;

        // 1. Cold-chunk fail-closed: mark section unknown -> NEVER returned.
        wounds.recordSection(sec, new long[]{site.asLong()});
        wounds.markUnknown(sec);
        h.assertTrue(wounds.isUnknown(site) && wounds.woundCount() == 0,
                "markUnknown must fail closed and drop repairable count");
        h.assertTrue(queue.selectNext(world, wounds, volume, site, 100L, p -> false, p -> true).isEmpty(),
                "Cold/unknown section must NEVER be returned by selectNext");

        // 2. Force-load 3x3 chunk neighborhood in overworld, place authored tissue neighbor + air site.
        var forced = new ArrayList<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.setChunkForced(cx + dx, cz + dz, true)) {
                    forced.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }
        pollUntilReady(h, world, forced, 390, () -> {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (world.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) {
                        return false;
                    }
                }
            }
            var origSite = world.getBlockState(site);
            var origNeighbor = world.getBlockState(supportNeighbor);
            try {
                world.setBlockAndUpdate(supportNeighbor, authoredNeighborState);
                world.setBlockAndUpdate(site, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{site.asLong()});

                var ready = queue.selectNext(world, wounds, volume, site, 500L, p -> false, p -> true);
                h.assertTrue(ready.isPresent() && ready.get().pos().equals(site),
                        "Loaded and resampled wound did not become READY");

                // Lease exclusion.
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 500L, site::equals, p -> true).isEmpty(),
                        "Leased wound must be excluded");

                // Glass-lining timed debounce (100 ticks) + immediate clear when glass is broken.
                world.setBlockAndUpdate(site, Blocks.GLASS.defaultBlockState());
                h.assertTrue(wounds.cellStatus(world, site) == BodyWounds.CellStatus.GLASS,
                        "Expected GLASS cell status");
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 500L, p -> false, p -> true).isEmpty(),
                        "Glass-lined wound must be blocked and debounced");
                world.setBlockAndUpdate(site, Blocks.AIR.defaultBlockState());
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 599L, p -> false, p -> true).isEmpty(),
                        "Glass debounce expired early at tick 99");
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 600L, p -> false, p -> true).isPresent(),
                        "Glass debounce did not expire at tick 100");

                // Immediate clear when glass is broken.
                queue.recordGlassLined(site, 700L);
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 701L, p -> false, p -> true).isEmpty(),
                        "Re-deferred wound missing");
                queue.clearGlassDebounce(site);
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 701L, p -> false, p -> true).isPresent(),
                        "clearGlassDebounce did not immediately restore readiness");

                // Knockdown 70-tick re-dispatch cooldown (locked P5).
                queue.recordKnockdown(site, 800L);
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 869L, p -> false, p -> true).isEmpty(),
                        "Knockdown cooldown expired early at tick 69");
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 870L, p -> false, p -> true).isPresent(),
                        "Knockdown cooldown did not expire at tick 70");

                // BodyWounds.clear() resets WoundQueue activeBySection via clearGeneration.
                wounds.clear();
                h.assertTrue(queue.selectNext(world, wounds, volume, site, 900L, p -> false, p -> true).isEmpty(),
                        "WoundQueue retained stale entry after BodyWounds.clear()");

                LogUtils.getLogger().info("R31_BODY_WOUNDS site={} glass=100 knockdown=70 lease=ok",
                        site.toShortString());
                return true;
            } finally {
                world.setBlockAndUpdate(site, origSite);
                world.setBlockAndUpdate(supportNeighbor, origNeighbor);
            }
        });
    }

    /**
     * Player-placed DEEPSLATE and same-material authored-block player fills must NEVER be accepted
     * as valid READY repair sources until an explicit authoritative commitRepair() clears persistent damage.
     */
    @GameTest(batch = "r31Wounds", template = "joint", timeoutTicks = 400)
    public static void playerPlacedDeepslateAndSameMaterialCoverRejectedUntilCommit(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");

        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var queue = new WoundQueue(rig);
        var wounds = new BodyWounds();

        var site = findBodyCellWithStructuralNeighbor(volume, queue, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        var sec = Section.at(site.getX(), site.getY(), site.getZ());
        int cx = site.getX() >> 4;
        int cz = site.getZ() >> 4;
        var forced = new ArrayList<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.setChunkForced(cx + dx, cz + dz, true)) {
                    forced.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }
        pollUntilReady(h, world, forced, 390, () -> {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (world.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) {
                        return false;
                    }
                }
            }
            var neighbors = new BlockPos[Direction.values().length];
            var origNeighbors = new BlockState[Direction.values().length];
            var origSite = world.getBlockState(site);
            BlockPos authoredNeighbor = null;
            BlockState authoredState = null;
            for (int i = 0; i < Direction.values().length; i++) {
                neighbors[i] = site.relative(Direction.values()[i]);
                origNeighbors[i] = world.getBlockState(neighbors[i]);
                int st = volume.stateAt(neighbors[i].getX(), neighbors[i].getY(), neighbors[i].getZ());
                if (authoredNeighbor == null && st > 0 && !palette[st].is(Blocks.GLASS)
                        && !palette[st].is(Blocks.DEEPSLATE)) {
                    authoredNeighbor = neighbors[i];
                    authoredState = palette[st];
                }
            }
            h.assertTrue(authoredNeighbor != null, "Expected non-deepslate authored neighbor");
            var neighborSec = Section.at(authoredNeighbor.getX(), authoredNeighbor.getY(), authoredNeighbor.getZ());
            try {
                world.setBlockAndUpdate(site, Blocks.AIR.defaultBlockState());
                long[] unknownCells = new long[neighbors.length];
                for (int i = 0; i < neighbors.length; i++) {
                    world.setBlockAndUpdate(neighbors[i], Blocks.DEEPSLATE.defaultBlockState());
                    unknownCells[i] = neighbors[i].asLong();
                }
                wounds.recordSection(sec, new long[]{site.asLong()}, unknownCells);
                if (!neighborSec.equals(sec)) {
                    wounds.recordSection(neighborSec, new long[0], new long[]{authoredNeighbor.asLong()});
                }

                // 1. Player DEEPSLATE rejected as repair source.
                var frontWithUnknown = wounds.inspect(world, volume, site, p -> false, p -> true);
                h.assertTrue(frontWithUnknown.isPresent()
                                && frontWithUnknown.get().reason() != WoundFront.Reason.READY,
                        "Player DEEPSLATE was accepted as READY repair source");

                // 2. Player replaces damaged neighbor with exact same authored material (no commitRepair).
                world.setBlockAndUpdate(authoredNeighbor, authoredState);
                wounds.recordSection(sec, new long[]{site.asLong()});
                if (!neighborSec.equals(sec)) {
                    wounds.recordSection(neighborSec, new long[0]);
                }
                var frontSameMaterialCover = wounds.inspect(world, volume, site, p -> false, p -> true);
                h.assertTrue(frontSameMaterialCover.isPresent()
                                && frontSameMaterialCover.get().reason() != WoundFront.Reason.READY,
                        "Same-material player cover bypassed persistent damage and became READY source");
                var coverAsTarget = wounds.inspect(world, volume, authoredNeighbor, p -> false, p -> true);
                h.assertTrue(coverAsTarget.isPresent()
                                && coverAsTarget.get().reason() == WoundFront.Reason.OCCUPIED,
                        "Same-material player cover should report OCCUPIED when inspected as target");

                // 3. Explicit authoritative commitRepair restores tissue identity and READY source.
                h.assertTrue(wounds.commitRepair(world, volume, authoredNeighbor),
                        "Authoritative commitRepair failed on matching authored block");
                var frontRestored = wounds.inspect(world, volume, site, p -> false, p -> true);
                h.assertTrue(frontRestored.isPresent()
                                && frontRestored.get().reason() == WoundFront.Reason.READY,
                        "Authoritative commitRepair did not restore READY source");

                LogUtils.getLogger().info("R31_PLAYER_COVER_GUARD site={} deepslate=blocked sameMaterial=blocked commit=READY",
                        site.toShortString());
                return true;
            } finally {
                world.setBlockAndUpdate(site, origSite);
                for (int i = 0; i < neighbors.length; i++) {
                    world.setBlockAndUpdate(neighbors[i], origNeighbors[i]);
                }
            }
        });
    }

    /**
     * Calling cellStatus / inspect on body_v1 upper boundary Y=2032 (and Y=2031 whose upper neighbor is 2032)
     * must fail closed without throwing IllegalArgumentException: Outside body_v1.
     */
    @GameTest(batch = "r31Wounds", template = "joint")
    public static void outOfBoundsY2032CellStatusAndInspectAtY2031(GameTestHelper h) {
        var world = h.getLevel();
        var volume = StormAssets.load().join().design().volume();
        var wounds = new BodyWounds();

        var upperOob = new BlockPos(0, StormColumn.HIGH, 0);
        var lowerOob = new BlockPos(0, StormColumn.LOW - 1, 0);
        var topEdge = new BlockPos(0, StormColumn.HIGH - 1, 0);

        h.assertTrue(wounds.isUnknown(upperOob) && wounds.isUnknown(lowerOob),
                "Out-of-bounds Y must report unknown");
        h.assertTrue(!wounds.containsWound(upperOob) && !wounds.containsWound(lowerOob),
                "Out-of-bounds Y must not report containsWound");
        h.assertTrue(wounds.cellStatus(world, upperOob) == BodyWounds.CellStatus.UNKNOWN
                        && wounds.cellStatus(world, lowerOob) == BodyWounds.CellStatus.UNKNOWN,
                "cellStatus on out-of-bounds Y must return UNKNOWN");
        h.assertTrue(wounds.inspect(world, volume, upperOob, p -> false, p -> true).isEmpty(),
                "inspect on Y=2032 must return Optional.empty()");
        // Must not throw when probing Y=2031's upper neighbor Y=2032.
        wounds.inspect(world, volume, topEdge, p -> false, p -> true);

        LogUtils.getLogger().info("R31_BOUNDS_GUARD yHigh={} yTop={} threw=false",
                StormColumn.HIGH, StormColumn.HIGH - 1);
        h.succeed();
    }

    /**
     * P0 regression: non-center solid cell dug inside CORE/JAW 5x5x5 window bakes directly via
     * StormPatch.bake() without crashing StormSpatialOpening.
     */
    @GameTest(batch = "r31Wounds", template = "joint")
    public static void nonCenterCoreJawHoleBakesWithoutOpeningCrash(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        for (var site : StormWindows.values()) {
            var halo = site.halo;
            var center = new BlockPos(halo.x0() + 2, halo.y0() + 2, halo.z0() + 2);
            BlockPos nonCenter = null;
            for (int y = halo.y0(); y < halo.y1() && nonCenter == null; y++) {
                for (int z = halo.z0(); z < halo.z1() && nonCenter == null; z++) {
                    for (int x = halo.x0(); x < halo.x1(); x++) {
                        if (volume.stateAt(x, y, z) > 0 && !(x == center.getX() && y == center.getY() && z == center.getZ())) {
                            nonCenter = new BlockPos(x, y, z);
                            break;
                        }
                    }
                }
            }
            h.assertTrue(nonCenter != null, "Expected non-center solid cell in window " + site);
            var edits = new StormEdits(volume);
            edits.dig(nonCenter.getX(), nonCenter.getY(), nonCenter.getZ());
            var view = edits.window(halo);
            boolean rejectedByStrictOpening = false;
            try {
                new StormSpatialOpening(view);
            } catch (IllegalArgumentException expected) {
                rejectedByStrictOpening = true;
            }
            h.assertTrue(rejectedByStrictOpening, "StormSpatialOpening should reject non-center edit for " + site);
            var result = StormPatch.bake(rig, view, site.owners, null);
            h.assertTrue(result.complete() && result.faces() > 0,
                    "Direct StormPatch.bake failed on battle-damaged window " + site);
        }
        LogUtils.getLogger().info("R31_P0_WINDOW_BAKE sites=CORE,JAW nonCenterBake=ok");
        h.succeed();
    }

    /**
     * TissueBook.reconcile() cold-chunk container safety:
     * an intact assimilated container whose chunk is unloaded must NOT be falsely marked damaged
     * under either changedCells=false or changedCells=true (prevents dangling containers key NPE).
     */
    @GameTest(batch = "r31Wounds", template = "joint", timeoutTicks = 600)
    public static void tissueBookColdChunkContainerSafety(GameTestHelper h) {
        new RigFixture(h, 220, true) {
            final BlockPos boxPos = new BlockPos(18, 1, 1);

            @Override
            boolean sample() {
                var at = origin.offset(boxPos);
                var book = rig.growth.tissue;
                var chest = Blocks.CHEST.defaultBlockState();
                grid.setBlockAndUpdate(at, chest);
                book.assimilate(rig, boxPos, chest);
                h.assertTrue(book.assimilated(boxPos) && !book.damaged(boxPos),
                        "Setup failed: chest not assimilated");

                // Unleased cold-view FlexRig (arm=true) whose chunk lookup returns null.
                var coldRig = new FlexRig(rig.id(), anchor, origin, true);
                coldRig.growth.read(rig.growth.save(), coldRig);
                var coldBook = coldRig.growth.tissue;

                boolean changedNoCell = coldBook.reconcile(coldRig, rig.projected().cells, false);
                h.assertTrue(!changedNoCell && !coldBook.damaged(boxPos) && coldBook.assimilated(boxPos),
                        "Cold-chunk reconcile(changedCells=false) falsely marked intact container damaged");

                // Even with changedCells=true and a placeholder AIR cell at boxPos, cold container must stay intact.
                var baseCells = rig.projected().cells;
                var placeholderCells = CellGrid.of(boxPos, boxPos,
                        p -> p.equals(boxPos) ? Blocks.AIR.defaultBlockState() : baseCells.getBlockState(p));
                coldBook.reconcile(coldRig, placeholderCells, true);
                h.assertTrue(!coldBook.damaged(boxPos) && coldBook.assimilated(boxPos),
                        "Cold-chunk reconcile(changedCells=true) stripped intact container or left dangling entry");

                LogUtils.getLogger().info("R31_TISSUE_COLD pos={} damaged=false assimilated=true",
                        boxPos.toShortString());
                return true;
            }
        }.run(560);
    }
}
