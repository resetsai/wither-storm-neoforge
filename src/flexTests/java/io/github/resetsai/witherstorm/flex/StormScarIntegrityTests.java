package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Round-5 integrity Dedicated GameTests for PR #73 (P1-1..P1-4, P2-5..P2-11). */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormScarIntegrityTests {
    private static final int TIMEOUT = 200;

    private StormScarIntegrityTests() {}

    private static Section sectionOf(BlockPos p) {
        return Section.at(p.getX(), p.getY(), p.getZ());
    }

    private static List<BlockPos> sampleDistinctSectionCells(StormVolume volume, int count, int minY, int maxY) {
        var picked = new ArrayList<BlockPos>(count);
        var seen = new HashSet<Section>();
        var b = volume.bounds();
        int yStart = Math.max(b.y0(), minY);
        int yEnd = Math.min(b.y1(), maxY);
        for (int y = yStart; y < yEnd && picked.size() < count; y += 2) {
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

    private static byte[] digWire(StormVolume vol, BlockPos pos) {
        var scratch = new StormEdits(vol);
        scratch.dig(pos.getX(), pos.getY(), pos.getZ());
        return scratch.snapshot(sectionOf(pos)).encode();
    }

    private static byte[] encodeFullUnknown(StormVolume volume, Section sec) {
        var scratch = StormEdits.verified(volume);
        scratch.replaceSection(sec, (x, y, z, bs, bg) -> Cell.UNKNOWN);
        return scratch.snapshot(sec).encode();
    }

    private static byte[] encodePartialUnknown(StormVolume volume, Section sec, int unknownCount) {
        var scratch = StormEdits.verified(volume);
        scratch.replaceSection(sec, (x, y, z, bs, bg) -> Cell.UNKNOWN);
        int[] rem = {unknownCount};
        scratch.replaceSection(sec, (x, y, z, bs, bg) -> {
            if (rem[0] > 0) {
                rem[0]--;
                return Cell.UNKNOWN;
            }
            return bs == 0 ? Cell.AIR : new Cell(bs, bg);
        });
        return scratch.snapshot(sec).encode();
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

    private static CompoundTag damageTag(Map<String, long[]> entries) {
        CompoundTag root = new CompoundTag();
        root.putInt("Format", 1);
        CompoundTag cells = new CompoundTag();
        for (var e : entries.entrySet()) {
            cells.putLongArray(e.getKey(), e.getValue());
        }
        root.put("DamagedCells", cells);
        return root;
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p11_unverifiedDamageStoreFailsClosed(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormDamageStore bad = StormDamageStore.read(new CompoundTag());
        h.assertTrue(bad.isUnverified() && bad.snapshot().isEmpty(), "Corrupt NBT must mark store unverified");
        Section sec = new Section(430, 4, 430);
        BlockPos pos = new BlockPos(430 << 4, 4 << 4, 430 << 4);
        bad.update(Map.of(sec, new long[]{pos.asLong()}));
        h.assertTrue(bad.snapshot().isEmpty(), "Unverified store must ignore update()");
        boolean threw = false;
        try {
            bad.save(new CompoundTag(), world.registryAccess());
        } catch (IllegalStateException expected) {
            threw = true;
        }
        h.assertTrue(threw, "Unverified store save() must throw IllegalStateException");
        StormScars unverifiedScars = new StormScars(world, bad);
        h.assertTrue(unverifiedScars.damageUnverified(), "StormScars must propagate unverified store fail-closed");
        LogUtils.getLogger().info("R5_P11_UNVERIFIED_FAIL_CLOSED_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p12_invalidStagedResetTriggersResyncLoop(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 1, -48, 240);
        h.assertTrue(!cells.isEmpty(), "Need 1 solid cell");

        StormScarState state = new StormScarState();
        UUID id = UUID.randomUUID();
        byte[] badHash = digWire(vol, cells.get(0));
        badHash[10] ^= 0x55;
        state.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(badHash)));
        state.installPending(vol);
        h.assertTrue(state.needsResync(), "Invalid staged reset must set resyncRequired=true");
        h.assertTrue(id.equals(state.resyncId()), "resyncId() must expose failed reset UUID when activeId==null");
        h.assertTrue(state.edits() == null && !state.unedited(), "Failed staged reset must fail closed");

        // Recovery via valid higher-epoch reset clears resyncRequired and installs hole.
        state.receive(new StormScarPacket(id, 20L, 2L, true, 2L, List.of(digWire(vol, cells.get(0)))));
        state.installPending(vol);
        h.assertTrue(!state.needsResync() && state.totalHoles() == 1,
                "Valid reset must clear resyncRequired and commit cleanly");
        LogUtils.getLogger().info("R5_P12_INVALID_STAGED_RESYNC_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p13_unrelatedSectionResamplePreservesGlassFaceDebounce(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var rig = StormAssets.load().join();
        StormVolume vol = rig.design().volume();
        BlockState[] palette = StormGenerator.states(vol);
        int minY = world.getMinBuildHeight() + 4;
        int maxY = world.getMaxBuildHeight() - 4;
        var b = vol.bounds();
        BlockPos holeA = null;
        BlockPos glassNeighbor = null;
        BlockPos holeB = null;
        for (int y = Math.max(b.y0() + 2, minY); y < Math.min(b.y1() - 2, maxY) && holeA == null; y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2 && holeA == null; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2 && holeA == null; x += 4) {
                    if (vol.stateAt(x, y, z) <= 0) continue;
                    BlockPos p = new BlockPos(x, y, z);
                    Section s = sectionOf(p);
                    BlockPos n = p.above();
                    BlockPos other = new BlockPos(x + 2, y, z);
                    if (sectionOf(n).equals(s) && sectionOf(other).equals(s)
                            && vol.stateAt(n.getX(), n.getY(), n.getZ()) > 0
                            && vol.stateAt(other.getX(), other.getY(), other.getZ()) > 0
                            && !palette[vol.stateAt(n.getX(), n.getY(), n.getZ())].is(Blocks.GLASS)) {
                        holeA = p;
                        glassNeighbor = n;
                        holeB = other;
                    }
                }
            }
        }
        h.assertTrue(holeA != null, "Need 2 cells + neighbor in same Overworld section");
        Section sec = sectionOf(holeA);
        world.setChunkForced(sec.x(), sec.z(), true);
        world.getChunk(sec.x(), sec.z());
        BlockState origA = world.getBlockState(holeA);
        BlockState origN = world.getBlockState(glassNeighbor);
        BlockState origB = world.getBlockState(holeB);
        try {
            world.setBlock(holeA, Blocks.AIR.defaultBlockState(), 2);
            world.setBlock(glassNeighbor, Blocks.GLASS.defaultBlockState(), 2);
            world.setBlock(holeB, Blocks.AIR.defaultBlockState(), 2);

            BodyWounds wounds = new BodyWounds();
            WoundQueue queue = new WoundQueue(rig);
            wounds.recordSection(sec, new long[]{holeA.asLong()});
            queue.recordGlassLined(holeA, 100L);
            h.assertTrue(queue.selectNext(world, wounds, vol, holeA, 105L, p -> false, p -> true).isEmpty(),
                    "holeA should be glass-debounced at tick 105");

            // Unrelated change in SAME section (holeB added) must NOT clear holeA's glass debounce.
            wounds.recordSection(sec, new long[]{holeA.asLong(), holeB.asLong()});
            final BlockPos bRef = holeB;
            h.assertTrue(queue.selectNext(world, wounds, vol, holeA, 110L, p -> p.equals(bRef), p -> true).isEmpty(),
                    "Unrelated same-section resample must preserve holeA glass debounce");
        } finally {
            world.setBlock(holeA, origA, 2);
            world.setBlock(glassNeighbor, origN, 2);
            world.setBlock(holeB, origB, 2);
            world.setChunkForced(sec.x(), sec.z(), false);
        }
        LogUtils.getLogger().info("R5_P13_GLASS_DEBOUNCE_PRESERVED_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p14_observeCoalescesDamageStoreSyncIntoDrain(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(
                vol, 1, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        h.assertTrue(!cells.isEmpty(), "Need 1 Overworld solid cell");
        BlockPos pos = cells.get(0);
        Section sec = sectionOf(pos);
        StormDamageStore freshStore = StormDamageStore.read(damageTag(Map.of()));
        StormScars scars = new StormScars(world, freshStore);
        scars.observeBlock(pos, Blocks.AIR.defaultBlockState());
        h.assertTrue(scars.localWounds().isPersistentlyDamaged(sec, pos.asLong()),
                "In-memory damaged mark must be immediate in observeBlock()");
        h.assertTrue(scars.damageStore().snapshot().isEmpty(),
                "observeBlock() hot path must NOT synchronously flush StormDamageStore");
        scars.drain();
        long[] saved = scars.damageStore().snapshot().get(sec);
        boolean found = false;
        if (saved != null) {
            for (long p : saved) {
                if (p == pos.asLong()) { found = true; break; }
            }
        }
        h.assertTrue(found, "Coalesced drain() must flush damaged cell to StormDamageStore");
        LogUtils.getLogger().info("R5_P14_COALESCED_STORE_SYNC_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p25_observeBeforeAssetsReadyBuffersAndApplies(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormVolume vol = StormAssets.load().join().design().volume();
        BlockState[] palette = StormGenerator.states(vol);
        List<BlockPos> cells = sampleDistinctSectionCells(
                vol, 2, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        h.assertTrue(cells.size() >= 2, "Need 2 Overworld solid cells");
        BlockPos damagedPos = cells.get(0);
        BlockPos intactPos = cells.get(1);
        Section damagedSec = sectionOf(damagedPos);
        Section intactSec = sectionOf(intactPos);
        BlockState authored = palette[vol.stateAt(intactPos.getX(), intactPos.getY(), intactPos.getZ())];

        StormDamageStore freshStore = StormDamageStore.read(damageTag(Map.of()));
        StormScars isolated = new StormScars(world, freshStore);
        isolated.bufferPendingDamage(damagedPos.asLong(), Blocks.AIR.defaultBlockState());
        isolated.bufferPendingDamage(intactPos.asLong(), authored);
        isolated.drain();
        h.assertTrue(isolated.damageStore().snapshot().containsKey(damagedSec),
                "Buffered pre-asset damage must apply and persist on drain()");
        h.assertTrue(!isolated.damageStore().snapshot().containsKey(intactSec),
                "Buffered authored-state write must not cause false-positive damage");
        LogUtils.getLogger().info("R5_P25_PRE_ASSET_BUFFER_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p26_listenersDoNotLeakAcrossRestart(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormAssets.load().join();
        var savedListeners = new ArrayList<>(StormScars.listenersForTest());
        StormScars isolated = new StormScars(world, StormDamageStore.read(damageTag(Map.of())));
        StormScars prevActive = StormScars.swapActiveForTest(isolated);
        try {
            AtomicInteger hits = new AtomicInteger();
            StormScars.onSectionChange(sec -> hits.incrementAndGet());
            StormScars.clearActiveForServer(world.getServer());
            StormScars fresh = new StormScars(world, StormDamageStore.read(damageTag(Map.of())));
            StormScars.swapActiveForTest(fresh);
            Section unloaded = new Section(440, 4, 440);
            for (int i = 0; i < 22; i++) {
                fresh.enqueue(unloaded);
                fresh.drain();
            }
            h.assertTrue(hits.get() == 0, "Listeners registered before server stop must not fire after restart");
        } finally {
            StormScars.swapActiveForTest(prevActive);
            StormScars.listenersForTest().clear();
            StormScars.listenersForTest().addAll(savedListeners);
        }
        LogUtils.getLogger().info("R5_P26_LISTENER_CLEANUP_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p27_damageStoreRejectsDuplicateCellsInSection(GameTestHelper h) {
        long p1 = new BlockPos(1, 1, 1).asLong();
        long p2 = new BlockPos(2, 2, 2).asLong();
        h.assertTrue(StormDamageStore.read(damageTag(Map.of("0,0,0", new long[]{p1, p1}))).isUnverified(),
                "Adjacent duplicate cells must be rejected");
        h.assertTrue(StormDamageStore.read(damageTag(Map.of("0,0,0", new long[]{p2, p1, p2}))).isUnverified(),
                "Non-adjacent duplicate cells must be rejected");
        StormDamageStore ok = StormDamageStore.read(damageTag(Map.of("0,0,0", new long[]{p1, p2})));
        h.assertTrue(!ok.isUnverified() && ok.snapshot().get(new Section(0, 0, 0)).length == 2,
                "Unique cells in section must load cleanly");
        LogUtils.getLogger().info("R5_P27_DUPLICATE_CELL_REJECT_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p28_budgetDeferredSweepsPastFourHeavyHeadSections(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 1, -48, 240);
        h.assertTrue(!cells.isEmpty(), "Need 1 light solid cell");
        BlockPos lightCell = cells.get(0);

        StormScarState state = new StormScarState();
        UUID id = UUID.randomUUID();
        long[] rev = {1L};
        saturateClient(state, vol, id, 1L, rev);

        // Enqueue 4 heavy (4096-edit) head sections + 1 light (1-edit) tail section.
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L, List.of(
                encodeFullUnknown(vol, new Section(390, 0, 100)),
                encodeFullUnknown(vol, new Section(391, 0, 100)),
                encodeFullUnknown(vol, new Section(392, 0, 100)),
                encodeFullUnknown(vol, new Section(393, 0, 100)))));
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L, List.of(digWire(vol, lightCell))));
        state.installPending(vol);
        h.assertTrue(state.deferredBudgetCount() == 5, "All 5 snapshots must defer while saturated");

        // Free only 2 edits (4096 -> 4094): all 4 heavy head sections still fail, but tail lightCell fits!
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L,
                List.of(encodePartialUnknown(vol, new Section(200, 0, 200), 4094))));
        state.installPending(vol);
        h.assertTrue(state.budgetRetryPending(),
                "Full-ring sweep must continue past 4 failed heavy head sections");
        state.installPending(vol);
        h.assertTrue(state.sectionHoles().containsKey(sectionOf(lightCell)),
                "Tail light section must install on second sweep pass");
        h.assertTrue(state.deferredBudgetCount() == 4, "Only 4 heavy sections should remain deferred");

        // One more zero-success sweep terminates cleanly.
        state.installPending(vol);
        h.assertTrue(!state.budgetRetryPending(), "Zero-success full sweep must terminate retry loop");
        LogUtils.getLogger().info("R5_P28_FULL_RING_BUDGET_SWEEP_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p29_holeMaskActivePagesPrunesHealedPages(GameTestHelper h) {
        StormHoleMask mask = new StormHoleMask();
        BlockPos p0 = new BlockPos(10, 20, 30);
        BlockPos p1 = new BlockPos(130, 20, 30);
        mask.replaceSection(null, new long[]{p0.asLong(), p1.asLong()});
        long pk0 = BlockPos.asLong(p0.getX() >> 6, p0.getY() >> 6, p0.getZ() >> 6);
        long pk1 = BlockPos.asLong(p1.getX() >> 6, p1.getY() >> 6, p1.getZ() >> 6);
        long far = BlockPos.asLong(10, 10, 10);
        h.assertTrue(mask.pageCount() == 2 && mask.hasPageNear(pk0) && mask.hasPageNear(pk1) && !mask.hasPageNear(far),
                "hasPageNear must match active pages and reject distant pages");

        mask.replaceSection(new long[]{p0.asLong()}, new long[0]);
        h.assertTrue(mask.pageCount() == 1 && !mask.hasPageNear(pk0) && mask.hasPageNear(pk1),
                "Healed page pk0 must prune from hasPageNear while pk1 stays active");
        mask.replaceSection(new long[]{p1.asLong()}, new long[0]);
        h.assertTrue(mask.pageCount() == 0 && !mask.hasPageNear(pk1),
                "Clearing all holes must leave 0 active pages");
        LogUtils.getLogger().info("R5_P29_HOLE_MASK_PRUNE_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p210_classifyTierChannelMaskCatchesLatchedOverlap(GameTestHelper h) {
        var rig = StormAssets.load().join();
        WoundQueue queue = new WoundQueue(rig);
        BlockPos overlapPos = null;
        int overlapHead = -1;
        int expectedMask = 0;
        int highCh = -1;
        for (int head = 0; head < StormEyeLayout.REGIONS.length && overlapPos == null; head++) {
            StormEyeLayout layout = new StormEyeLayout(rig, StormEyeLayout.REGIONS[head]);
            var r = layout.region;
            for (int slot = 0; slot < layout.material.length && overlapPos == null; slot++) {
                if (layout.material[slot] == 0) continue;
                int bit = layout.address[slot];
                int mask = 0;
                int last = -1;
                for (int ch = 0; ch < layout.core.length; ch++) {
                    if (layout.core[ch].get(bit)) {
                        mask |= 1 << ch;
                        last = ch;
                    }
                }
                if (Integer.bitCount(mask) >= 2) {
                    overlapPos = new BlockPos(r.cx(slot), r.cy(slot), r.cz(slot));
                    overlapHead = head;
                    expectedMask = mask;
                    highCh = last;
                }
            }
        }
        // Always test multi-bit headUrgency contract; also assert real layout overlap if present.
        StormEyeMask latchedHigh = new StormEyeMask(0, 1 << 2, new BitSet());
        h.assertTrue(WoundQueue.headUrgency(latchedHigh, (1 << 0) | (1 << 2)) == WoundQueue.URGENCY_LATCHED,
                "Combined channel mask must detect latched higher channel");
        h.assertTrue(WoundQueue.headUrgency(latchedHigh, 1 << 0) == WoundQueue.URGENCY_UNLATCHED,
                "Disjoint channel mask must remain unlatched");
        if (overlapPos != null) {
            int[] headOut = new int[1];
            int[] maskOut = new int[1];
            int tier = queue.classifyTier(overlapPos, headOut, maskOut);
            h.assertTrue(tier == WoundQueue.TIER_OPTICAL_CORE && headOut[0] == overlapHead
                    && maskOut[0] == expectedMask, "classifyTier must return full overlapping channel bitmask");
            StormEyeMask onlyHigh = new StormEyeMask(overlapHead, 1 << highCh, new BitSet());
            h.assertTrue(WoundQueue.headUrgency(onlyHigh, maskOut[0]) == WoundQueue.URGENCY_LATCHED,
                    "Overlapping eye voxel must report URGENCY_LATCHED when higher channel is latched");
        }
        LogUtils.getLogger().info("R5_P210_CHANNEL_MASK_PASS overlap={}", overlapPos != null);
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r5Scars", timeoutTicks = TIMEOUT)
    public static void r5_p211_multipleWoundQueuesDoNotStealDirtyUpdates(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var rig = StormAssets.load().join();
        StormVolume vol = rig.design().volume();
        BlockState[] palette = StormGenerator.states(vol);
        int minY = world.getMinBuildHeight() + 4;
        int maxY = world.getMaxBuildHeight() - 4;
        var b = vol.bounds();
        BlockPos hole = null;
        BlockPos solidNeighbor = null;
        for (int y = Math.max(b.y0() + 2, minY); y < Math.min(b.y1() - 2, maxY) && hole == null; y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2 && hole == null; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2 && hole == null; x += 4) {
                    if (vol.stateAt(x, y, z) <= 0) continue;
                    BlockPos p = new BlockPos(x, y, z);
                    for (Direction dir : Direction.values()) {
                        BlockPos n = p.relative(dir);
                        int ns = vol.stateAt(n.getX(), n.getY(), n.getZ());
                        if (ns > 0 && !palette[ns].is(Blocks.GLASS) && sectionOf(n).equals(sectionOf(p))) {
                            hole = p;
                            solidNeighbor = n;
                            break;
                        }
                    }
                }
            }
        }
        h.assertTrue(hole != null, "Need Overworld solid cell with non-glass solid neighbor");
        Section sec = sectionOf(hole);
        world.setChunkForced(sec.x(), sec.z(), true);
        world.getChunk(sec.x(), sec.z());
        BlockState origHole = world.getBlockState(hole);
        BlockState origNeighbor = world.getBlockState(solidNeighbor);
        try {
            world.setBlock(hole, Blocks.AIR.defaultBlockState(), 2);
            world.setBlock(solidNeighbor, palette[vol.stateAt(
                    solidNeighbor.getX(), solidNeighbor.getY(), solidNeighbor.getZ())], 2);
            BodyWounds wounds = new BodyWounds();
            WoundQueue q1 = new WoundQueue(rig);
            WoundQueue q2 = new WoundQueue(rig);
            wounds.recordSection(sec, new long[]{hole.asLong()});

            h.assertTrue(q1.selectNext(world, wounds, vol, hole, 100L, p -> false, p -> true)
                    .map(WoundQueue.Candidate::pos).map(hole::equals).orElse(false), "First queue must observe dirty section");
            h.assertTrue(q2.selectNext(world, wounds, vol, hole, 100L, p -> false, p -> true)
                    .map(WoundQueue.Candidate::pos).map(hole::equals).orElse(false), "Second queue must also observe dirty section (non-destructive)");

            wounds.recordSection(sec, new long[0]);
            h.assertTrue(q1.selectNext(world, wounds, vol, hole, 101L, p -> false, p -> true).isEmpty(),
                    "First queue must observe healed section");
            h.assertTrue(q2.selectNext(world, wounds, vol, hole, 101L, p -> false, p -> true).isEmpty(),
                    "Second queue must also observe healed section");
        } finally {
            world.setBlock(hole, origHole, 2);
            world.setBlock(solidNeighbor, origNeighbor, 2);
            world.setChunkForced(sec.x(), sec.z(), false);
        }
        LogUtils.getLogger().info("R5_P211_MULTI_CONSUMER_SYNC_PASS");
        h.succeed();
    }
}
