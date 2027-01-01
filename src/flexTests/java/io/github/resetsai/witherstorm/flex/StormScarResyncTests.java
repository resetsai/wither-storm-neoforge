package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Round-4 hardening Dedicated GameTests for PR #73 (P1-1..P1-2, P2-3..P2-9). */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormScarResyncTests {
    private static final int TIMEOUT = 200;

    private StormScarResyncTests() {}

    private static Section sectionOf(BlockPos p) {
        return Section.at(p.getX(), p.getY(), p.getZ());
    }

    private static List<BlockPos> sampleDistinctSectionCells(StormVolume volume, int count) {
        var b = volume.bounds();
        return sampleDistinctSectionCells(volume, count, b.y0(), b.y1());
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

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p11_nonResetHigherEpochAndDifferentIdDoNotWipe(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 3);
        h.assertTrue(cells.size() == 3, "Need 3 distinct section cells");

        StormScarState state = new StormScarState();
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        state.receive(new StormScarPacket(id1, 10L, 1L, true, 1L, List.of(digWire(vol, cells.get(0)))));
        state.installPending(vol);
        h.assertTrue(state.totalHoles() == 1 && !state.needsResync(), "Base epoch=1 should install 1 hole");

        // Non-reset different stage id must be ignored without wiping active display or flagging resync.
        state.receive(new StormScarPacket(id2, 20L, 2L, false, 2L, List.of(digWire(vol, cells.get(1)))));
        state.installPending(vol);
        h.assertTrue(state.totalHoles() == 1 && !state.needsResync(),
                "Non-reset different id must not wipe or flag resync");
        h.assertTrue(state.sectionHoles().containsKey(sectionOf(cells.get(0))),
                "Original section must remain intact after wrong-id delta");

        // Non-reset higher epoch for same id must NOT wipe display, and MUST flag resyncRequired.
        state.receive(new StormScarPacket(id1, 30L, 3L, false, 2L, List.of(digWire(vol, cells.get(2)))));
        state.installPending(vol);
        h.assertTrue(state.needsResync(), "Non-reset higher epoch must set resyncRequired=true");
        h.assertTrue(state.totalHoles() == 1 && state.sectionHoles().containsKey(sectionOf(cells.get(0))),
                "Non-reset higher epoch must preserve existing display until valid reset arrives");
        h.assertTrue(state.edits() == null, "edits() must return null while resyncRequired=true");

        // Valid higher-epoch reset recovers cleanly and clears resyncRequired.
        state.receive(new StormScarPacket(id1, 40L, 4L, true, 2L, List.of(digWire(vol, cells.get(2)))));
        state.installPending(vol);
        h.assertTrue(!state.needsResync() && state.totalHoles() == 1
                && state.sectionHoles().containsKey(sectionOf(cells.get(2))),
                "Valid higher-epoch reset must clear resyncRequired and switch cleanly");

        LogUtils.getLogger().info("R4_P11_NON_RESET_EPOCH_GUARD_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p12_resyncPacketCodecAndServerCooldown(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormAssets.load().join();
        UUID stageId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();

        // 1. Codec roundtrip for StormScarPacket.Resync.
        var original = new StormScarPacket.Resync(stageId);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), world.registryAccess(), ConnectionType.NEOFORGE);
        StormScarPacket.Resync.CODEC.encode(buf, original);
        var decoded = StormScarPacket.Resync.CODEC.decode(buf);
        h.assertTrue(stageId.equals(decoded.id()), "Resync packet UUID must roundtrip cleanly");

        // 2. Server-side requestResync: rejects non-watching player, enforces cooldown, advances epoch.
        StormScars scars = StormScars.get(world);
        scars.drain();
        ServerPlayer player = PlayerFixture.make(world, "r4_resync_tester");
        try {
            h.assertTrue(!StormScars.requestResync(player, stageId, 100L),
                    "Non-watching player resync request must be rejected");
            StormPacket live = new StormPacket(stageId, 100L, BlockPos.ZERO, 1, StormPacket.Mode.LIVE, 1L, null, null);
            StormScars.publish(player, live, true);
            long epoch1 = StormScars.playerStreamEpoch(player);
            h.assertTrue(epoch1 > 0, "Initial publish must allocate streamEpoch");

            h.assertTrue(!StormScars.requestResync(player, otherId, 101L),
                    "Mismatched stageId resync request must be rejected");
            h.assertTrue(StormScars.requestResync(player, stageId, 102L),
                    "Watching player resync request must succeed");
            long epoch2 = StormScars.playerStreamEpoch(player);
            h.assertTrue(epoch2 > epoch1, "Accepted resync must allocate strictly higher streamEpoch");

            h.assertTrue(!StormScars.requestResync(player, stageId, 120L),
                    "Immediate repeat resync within cooldown must be rate-limited");
            h.assertTrue(StormScars.requestResync(player, stageId, 162L),
                    "Resync after cooldown expiry must succeed");
            long epoch3 = StormScars.playerStreamEpoch(player);
            h.assertTrue(epoch3 > epoch2, "Post-cooldown resync must advance streamEpoch again");
        } finally {
            StormScars.unwatch(player);
        }

        LogUtils.getLogger().info("R4_P12_RESYNC_CHANNEL_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p23_budgetDeferredPartialSuccessContinuesNextPass(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 5);
        h.assertTrue(cells.size() == 5, "Need 5 distinct section cells");

        StormScarState state = new StormScarState();
        UUID id = UUID.randomUUID();
        long[] rev = {1L};
        saturateClient(state, vol, id, 1L, rev);

        // Defer 5 snapshots: A(1 edit), B(1 edit), C_heavy(4096 edits), D(1 edit), E(1 edit).
        Section heavy = new Section(390, 0, 100);
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L, List.of(
                digWire(vol, cells.get(0)),
                digWire(vol, cells.get(1)),
                encodeFullUnknown(vol, heavy),
                digWire(vol, cells.get(3)))));
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L, List.of(
                digWire(vol, cells.get(4)))));
        state.installPending(vol);
        h.assertTrue(state.deferredBudgetCount() == 5, "All 5 snapshots should defer when saturated");

        // Free 1 section (4096 edits): A(1), B(1), D(1) fit (3 edits), while C_heavy(4096) fails!
        // Because A/B/D succeeded (anySucceeded=true), budgetRetryPending MUST remain true so E installs next pass.
        rev[0]++;
        state.receive(new StormScarPacket(id, rev[0], rev[0], false, 1L,
                List.of(encodeCleared(vol, new Section(200, 0, 200)))));
        state.installPending(vol);
        h.assertTrue(state.budgetRetryPending(),
                "Partial success in retry batch must keep budgetRetryPending=true for E");
        h.assertTrue(state.deferredBudgetCount() == 2,
                "A, B, D installed (3), leaving C_heavy and E (2) deferred");

        // Next pass with NO new capacity release must still install E!
        state.installPending(vol);
        h.assertTrue(state.sectionHoles().containsKey(sectionOf(cells.get(4))),
                "Section E must install on follow-up pass without additional capacity release");
        h.assertTrue(state.deferredBudgetCount() == 1,
                "Only C_heavy should remain deferred");

        LogUtils.getLogger().info("R4_P23_PARTIAL_RETRY_CONTINUATION_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p24_stagedResetDedupBoundAndInvalidContinuationIsolation(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 3);
        h.assertTrue(cells.size() == 3, "Need 3 distinct section cells");

        StormScarState state = new StormScarState();
        UUID id = UUID.randomUUID();
        // Before replica is created (replica == null), stage a valid base reset with cell 0.
        state.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(digWire(vol, cells.get(0)))));

        // Send duplicate continuation updates for cell 1's section -> must deduplicate to 1 entry.
        byte[] snap1 = digWire(vol, cells.get(1));
        state.receive(new StormScarPacket(id, 11L, 2L, false, 1L, List.of(snap1)));
        state.receive(new StormScarPacket(id, 12L, 3L, false, 1L, List.of(snap1)));
        h.assertTrue(state.stagedContinuationCount() == 1,
                "Duplicate continuation section must deduplicate in stagedReset");

        // Send corrupt continuation bytes -> dropped individually without rolling back base reset.
        byte[] corrupt = new byte[]{1, 2, 3, 4, 5};
        state.receive(new StormScarPacket(id, 13L, 4L, false, 1L, List.of(corrupt)));
        h.assertTrue(state.stagedContinuationCount() == 1,
                "Corrupt continuation must not corrupt stagedReset");

        // Now installPending(vol): base cell 0 AND valid continuation cell 1 must both commit!
        state.installPending(vol);
        h.assertTrue(state.totalHoles() == 2
                && state.sectionHoles().containsKey(sectionOf(cells.get(0)))
                && state.sectionHoles().containsKey(sectionOf(cells.get(1))),
                "Base reset and valid continuation must both commit despite corrupt continuation");

        // Verify continuation cap (512) sets resyncRequired without losing base reset.
        StormScarState bounded = new StormScarState();
        bounded.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(digWire(vol, cells.get(0)))));
        List<byte[]> batch = new ArrayList<>(4);
        for (int i = 0; i < 514; i++) {
            batch.add(encodeCleared(vol, new Section(500 + i, 0, 500)));
            if (batch.size() == 4 || i == 513) {
                bounded.receive(new StormScarPacket(id, 20L + i, 2L + i, false, 1L, List.copyOf(batch)));
                batch.clear();
            }
        }
        h.assertTrue(bounded.stagedContinuationCount() == 512,
                "Staged continuations must cap strictly at 512");
        bounded.installPending(vol);
        h.assertTrue(bounded.needsResync(),
                "Staged continuation overflow must survive resetState() and flag resyncRequired");
        h.assertTrue(bounded.sectionHoles().containsKey(sectionOf(cells.get(0))),
                "Base reset section must still commit when continuation overflows");

        LogUtils.getLogger().info("R4_P24_STAGED_RESET_BOUND_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p25_retryRebuildStateSurvivesFailureUntilSuccess(GameTestHelper h) {
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(vol, 1);
        h.assertTrue(!cells.isEmpty(), "Need 1 solid cell");

        StormScarState state = new StormScarState();
        UUID id = UUID.randomUUID();
        state.receive(new StormScarPacket(id, 10L, 1L, true, 1L, List.of(digWire(vol, cells.get(0)))));
        state.installPending(vol);

        // Simulate StormScarView.update() throwing before finishFrame(): retryRebuild must stay set.
        state.markRebuildFailed();
        h.assertTrue(state.retryRebuild(), "markRebuildFailed must set retryRebuild=true");
        h.assertTrue(state.hasUpdates(), "Dirty sections remain un-cleared after failed frame");

        // After retry frame succeeds, finishFrame() + clearRetryRebuild() clears the flag.
        state.finishFrame();
        state.clearRetryRebuild();
        h.assertTrue(!state.retryRebuild(), "clearRetryRebuild must clear retryRebuild after success");

        LogUtils.getLogger().info("R4_P25_RETRY_REBUILD_FLAG_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p26_unwatchStopsSampleAccumulatingOutgoing(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormVolume vol = StormAssets.load().join().design().volume();
        StormScars scars = StormScars.get(world);
        scars.drain();

        ServerPlayer player = PlayerFixture.make(world, "r4_unwatch_tester");
        UUID stageId = UUID.randomUUID();
        StormPacket live = new StormPacket(stageId, 100L, BlockPos.ZERO, 1, StormPacket.Mode.LIVE, 1L, null, null);
        StormScars.publish(player, live, true);
        h.assertTrue(StormScars.isWatching(player), "Player should be tracked after publish");

        StormScars.unwatch(player);
        h.assertTrue(!StormScars.isWatching(player), "unwatch() must remove player from queues");
        h.assertTrue(StormScars.outgoingCount(player) == 0, "Unwatched player outgoing count must be 0");

        // Even after queueing and draining a section, unwatched player must not reappear or accumulate.
        List<BlockPos> cells = sampleDistinctSectionCells(
                vol, 1, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        h.assertTrue(!cells.isEmpty(), "Need 1 Overworld-in-bounds solid cell");
        Section sec = sectionOf(cells.get(0));
        world.setChunkForced(sec.x(), sec.z(), true);
        world.getChunk(sec.x(), sec.z());
        try {
            scars.enqueue(sec);
            scars.drain();
            h.assertTrue(!StormScars.isWatching(player) && StormScars.outgoingCount(player) == 0,
                    "Draining after unwatch must not re-add or accumulate outgoing sections");
        } finally {
            world.setChunkForced(sec.x(), sec.z(), false);
        }

        LogUtils.getLogger().info("R4_P26_UNWATCH_CLEANUP_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p27_isColdFailClosedForUnsampledAndPersistedUnknown(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormVolume vol = StormAssets.load().join().design().volume();
        StormScars scars = StormScars.get(world);
        scars.drain();

        Section unsampled = new Section(420, 4, 420);
        h.assertTrue(StormScars.isCold(null), "isCold(null) must fail closed (true)");
        h.assertTrue(StormScars.isCold(unsampled), "Unsampled section must be cold (true)");

        // Restore persisted damaged cell into wounds (marks unknownSections without adding to active.cold).
        List<BlockPos> cells = sampleDistinctSectionCells(
                vol, 1, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        h.assertTrue(!cells.isEmpty(), "Need 1 Overworld-in-bounds solid cell");
        BlockPos pos = cells.get(0);
        Section sec = sectionOf(pos);
        scars.bodyWounds().restoreDamagedCells(Map.of(sec, new long[]{pos.asLong()}));
        h.assertTrue(scars.bodyWounds().isUnknown(sec), "Restored section should be unknown before sampling");
        h.assertTrue(StormScars.isCold(sec),
                "Persisted-damaged unsampled section must report isCold=true");

        LogUtils.getLogger().info("R4_P27_ISCOLD_FAIL_CLOSED_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p28_damageStoreRejectsNonCanonicalAndDuplicateKeys(GameTestHelper h) {
        long validCell = new BlockPos(1, 1, 1).asLong();
        String[] badKeys = {"0,0,0,", "+0,0,0", "00,0,0", "-0,0,0", "0,0,0,,"};
        for (String bad : badKeys) {
            StormDamageStore store = StormDamageStore.read(damageTag(Map.of(bad, new long[]{validCell})));
            h.assertTrue(store.isUnverified(), "StormDamageStore must reject non-canonical key: " + bad);
        }

        // Duplicate canonical keys ("0,0,0" + "00,0,0") must be rejected rather than silently overwritten.
        Map<String, long[]> dup = new LinkedHashMap<>();
        dup.put("0,0,0", new long[]{validCell});
        dup.put("00,0,0", new long[]{new BlockPos(2, 2, 2).asLong()});
        h.assertTrue(StormDamageStore.read(damageTag(dup)).isUnverified(),
                "StormDamageStore must reject duplicate canonical keys");

        // Control: valid canonical key succeeds.
        StormDamageStore ok = StormDamageStore.read(damageTag(Map.of("0,0,0", new long[]{validCell})));
        h.assertTrue(!ok.isUnverified() && ok.snapshot().size() == 1,
                "Canonical section key must load cleanly");

        LogUtils.getLogger().info("R4_P28_DAMAGE_STORE_CANONICAL_KEYS_PASS");
        h.succeed();
    }

    @GameTest(template = "joint", batch = "r4Scars", timeoutTicks = TIMEOUT)
    public static void p29_bodyWoundsRecordSectionDeduplicatesHoles(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        StormVolume vol = StormAssets.load().join().design().volume();
        List<BlockPos> cells = sampleDistinctSectionCells(
                vol, 1, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        h.assertTrue(!cells.isEmpty(), "Need 1 Overworld-in-bounds solid cell");
        BlockPos pos = cells.get(0);
        Section sec = sectionOf(pos);
        long packed = pos.asLong();

        BodyWounds wounds = new BodyWounds();
        wounds.recordSection(sec, new long[]{packed, packed, packed});
        h.assertTrue(wounds.woundCount() == 1,
                "Duplicate holes in recordSection must deduplicate to woundCount=1, got " + wounds.woundCount());
        h.assertTrue(wounds.holesIn(sec).length == 1,
                "holesIn(sec) must contain exactly 1 unique hole");

        // Place expected authored block state in Overworld so commitRepair succeeds cleanly.
        var palette = StormGenerator.states(vol);
        var expected = palette[vol.stateAt(pos.getX(), pos.getY(), pos.getZ())];
        world.setChunkForced(sec.x(), sec.z(), true);
        world.getChunk(sec.x(), sec.z());
        var prev = world.getBlockState(pos);
        try {
            world.setBlock(pos, expected, 2);
            boolean repaired = wounds.commitRepair(world, vol, pos);
            h.assertTrue(repaired, "commitRepair should succeed when authored state is restored");
            h.assertTrue(wounds.woundCount() == 0 && wounds.holesIn(sec).length == 0,
                    "commitRepair must leave 0 wounds and 0 residual duplicate entries");
        } finally {
            world.setBlock(pos, prev, 2);
            world.setChunkForced(sec.x(), sec.z(), false);
        }

        LogUtils.getLogger().info("R4_P29_BODY_WOUNDS_DEDUP_PASS");
        h.succeed();
    }
}
