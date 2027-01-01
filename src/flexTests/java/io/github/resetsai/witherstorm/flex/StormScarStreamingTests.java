package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/**
 * R3-1 Dedicated GameTests: scar1 per-section StormEditsSnapshot streaming, tampered/stale negative tests,
 * >2,048-hole / >64-section stress without wipe cliff, cold-chunk display hold, non-air cell deviations,
 * zero-hole edits() null safety, stale-reset epoch protection, MAX_EDITS fail-closed, and compat 64-section retention.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormScarStreamingTests {
    private static void expectReject(GameTestHelper h, String label, Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException expected) {
            return;
        }
        h.fail("Expected rejection for: " + label);
    }

    private static List<BlockPos> sampleSolidCells(StormEdits base, int minHoles, int minSections) {
        var volume = base.volume();
        var picked = new ArrayList<BlockPos>(minHoles);
        var sections = new HashSet<Section>();
        var bounds = volume.bounds();
        for (int y = bounds.y0(); y < bounds.y1()
                && (picked.size() < minHoles || sections.size() < minSections); y += 2) {
            for (int z = bounds.z0(); z < bounds.z1()
                    && (picked.size() < minHoles || sections.size() < minSections); z += 2) {
                for (int x = bounds.x0(); x < bounds.x1()
                        && (picked.size() < minHoles || sections.size() < minSections); x += 2) {
                    if (volume.stateAt(x, y, z) > 0) {
                        var sec = Section.at(x, y, z);
                        if (sections.size() < minSections && sections.contains(sec)) {
                            continue;
                        }
                        sections.add(sec);
                        picked.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        return picked;
    }

    /**
     * Per-section StormEditsSnapshot + StormScarPacket (scar1) wire round-trip
     * and strong negative tests (bad magic, truncated, invalid flag, stale rev, conflict, wrong sha256, >4 sections).
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void snapshotAndPacketRoundTripWithTamperNegatives(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverEdits = new StormEdits(volume);
        var replica = StormEdits.replica(volume);

        var targets = sampleSolidCells(serverEdits, 1, 1);
        h.assertTrue(!targets.isEmpty(), "No solid SVOL cell found");
        var p = targets.getFirst();
        var sec = Section.at(p.getX(), p.getY(), p.getZ());

        var change = serverEdits.dig(p.getX(), p.getY(), p.getZ());
        h.assertTrue(change.changed(), "Dig did not produce dirty section");
        var snap = serverEdits.snapshot(sec);
        byte[] wire = snap.encode();

        // Round-trip via StormScarPacket.CODEC on RegistryFriendlyByteBuf.
        var pkt = new StormScarPacket(UUID.randomUUID(), 42L, snap.revision(), true, 1L, List.of(wire));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            StormScarPacket.CODEC.encode(buf, pkt);
            var decodedPkt = StormScarPacket.CODEC.decode(buf);
            h.assertTrue(decodedPkt.id().equals(pkt.id())
                            && decodedPkt.time() == 42L
                            && decodedPkt.revision() == snap.revision()
                            && decodedPkt.reset()
                            && decodedPkt.streamEpoch() == 1L
                            && decodedPkt.sections().size() == 1,
                    "StormScarPacket wire round-trip mismatch");
            var decoded = StormEditsSnapshot.decode(decodedPkt.sections().getFirst());
            h.assertTrue(replica.install(decoded).changed(), "Replica ignored initial snapshot");
            h.assertTrue(replica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.AIR),
                    "Replica did not apply AIR cell");
        } finally {
            buf.release();
        }

        // Strong negative tests.
        byte[] badMagic = wire.clone();
        badMagic[0] ^= 0xFF;
        expectReject(h, "bad magic", () -> StormEditsSnapshot.decode(badMagic));

        byte[] truncated = Arrays.copyOf(wire, wire.length - 1);
        expectReject(h, "truncated", () -> StormEditsSnapshot.decode(truncated));

        byte[] badFlag = wire.clone();
        badFlag[56] = 0;
        expectReject(h, "known=false with entries", () -> StormEditsSnapshot.decode(badFlag));

        var staleBytes = wire.clone();
        ByteBuffer.wrap(staleBytes).putLong(48, 0L);
        var stale = StormEditsSnapshot.decode(staleBytes);
        h.assertTrue(!replica.install(stale).changed()
                        && replica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.AIR),
                "Stale revision was applied or altered replica");

        var fresh = new StormEdits(volume);
        var conflictBytes = fresh.snapshot(sec).encode();
        ByteBuffer.wrap(conflictBytes).putLong(48, snap.revision());
        var conflict = StormEditsSnapshot.decode(conflictBytes);
        expectReject(h, "conflicting same revision", () -> replica.install(conflict));

        var wrongSha = wire.clone();
        wrongSha[4] ^= 0x01;
        var foreign = StormEditsSnapshot.decode(wrongSha);
        expectReject(h, "wrong sha256", () -> replica.install(foreign));

        // > MAX_SECTIONS_PER_PACKET (4) rejected.
        expectReject(h, "too many sections", () -> new StormScarPacket(
                UUID.randomUUID(), 1L, 1L, false, 1L, List.of(wire, wire, wire, wire, wire)));

        LogUtils.getLogger().info("R31_SCAR_WIRE bytes={} negatives=7 allRejected=true", wire.length);
        h.succeed();
    }

    /**
     * High-damage stress (>2,048 holes across >64 sections):
     * ZERO all-or-nothing wipe in StormEdits streaming AND in EXACT StormScarIndex.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void highDamageStressNoAllOrNothingWipe(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var serverEdits = new StormEdits(volume);
        var replica = StormEdits.replica(volume);

        int targetHoles = StormScarPacket.LIMIT + 256; // 2,304 > 2,048
        int targetSections = 68;                       // > 64
        var cells = sampleSolidCells(serverEdits, targetHoles, targetSections);
        h.assertTrue(cells.size() >= targetHoles,
                "Insufficient solid SVOL cells sampled: " + cells.size());

        var dirtySections = new HashSet<Section>();
        var exactIndex = new StormScarIndex();
        var plan = exactIndex.plan(rig, (x, y, z) -> true);
        for (var p : cells) {
            serverEdits.dig(p.getX(), p.getY(), p.getZ());
            dirtySections.add(Section.at(p.getX(), p.getY(), p.getZ()));
            h.assertTrue(plan.add(p.getX(), p.getY(), p.getZ()),
                    "EXACT StormScarIndex rejected cell at " + p.toShortString());
        }
        h.assertTrue(dirtySections.size() >= targetSections,
                "Expected >64 dirty sections, got " + dirtySections.size());
        h.assertTrue(!plan.overflow() && plan.dirtySections().size() >= targetSections,
                "EXACT StormScarIndex wiped or overflowed at >64 sections");

        long totalBytes = 0;
        for (var sec : dirtySections) {
            var wire = serverEdits.snapshot(sec).encode();
            totalBytes += wire.length;
            replica.install(StormEditsSnapshot.decode(wire));
        }

        h.assertTrue(replica.editCount() == cells.size(),
                "Replica dropped holes: " + replica.editCount() + " vs " + cells.size());
        h.assertTrue(replica.sectionCount() >= dirtySections.size(),
                "Replica lost tracked sections: " + replica.sectionCount() + " vs " + dirtySections.size());
        for (var p : cells) {
            h.assertTrue(replica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.AIR),
                    "Wiped/missing hole at " + p.toShortString());
        }
        LogUtils.getLogger().info("R31_SCAR_STRESS holes={} sections={} exactDirty={} wireBytes={} wipe=false",
                cells.size(), dirtySections.size(), plan.dirtySections().size(), totalBytes);
        h.succeed();
    }

    /**
     * Cold-chunk unload holds last confirmed display snapshot while marking gameplay authority UNKNOWN.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void coldChunkHoldsDisplayAndMarksAuthorityUnknown(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverVerified = StormEdits.verified(volume);
        var displayReplica = StormEdits.replica(volume);

        var p = sampleSolidCells(new StormEdits(volume), 1, 1).getFirst();
        var sec = Section.at(p.getX(), p.getY(), p.getZ());

        serverVerified.replaceSection(sec, (x, y, z, baseState, baseGroup) ->
                x == p.getX() && y == p.getY() && z == p.getZ() ? Cell.AIR : new Cell(baseState, baseGroup));
        var confirmedSnap = serverVerified.snapshot(sec);
        h.assertTrue(confirmedSnap.known(), "Confirmed snapshot should be known");
        displayReplica.install(StormEditsSnapshot.decode(confirmedSnap.encode()));
        h.assertTrue(displayReplica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.AIR),
                "Display replica missing confirmed AIR");

        serverVerified.invalidate(sec);
        var coldSnap = serverVerified.snapshot(sec);
        h.assertTrue(!coldSnap.known()
                        && serverVerified.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.UNKNOWN),
                "Server authority must be UNKNOWN after unload");
        h.assertTrue(displayReplica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.AIR),
                "Display snapshot must remain held while authority is UNKNOWN");

        LogUtils.getLogger().info("R31_SCAR_COLD authority=UNKNOWN displayHeld=AIR");
        h.succeed();
    }

    /**
     * Non-air cell deviation (glass lining / player fill) is preserved as explicit Cell.UNKNOWN
     * inside a known section instead of silently dropped.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void nonAirCellDeviationPreserved(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverEdits = StormEdits.verified(volume);
        var replica = StormEdits.replica(volume);

        var p = sampleSolidCells(new StormEdits(volume), 1, 1).getFirst();
        var sec = Section.at(p.getX(), p.getY(), p.getZ());

        serverEdits.replaceSection(sec, (x, y, z, baseState, baseGroup) ->
                x == p.getX() && y == p.getY() && z == p.getZ() ? Cell.UNKNOWN : new Cell(baseState, baseGroup));
        var snap = serverEdits.snapshot(sec);
        h.assertTrue(snap.known() && snap.size() == 1,
                "Expected known section with 1 explicit UNKNOWN cell, got size=" + snap.size());

        replica.install(StormEditsSnapshot.decode(snap.encode()));
        h.assertTrue(replica.cellAt(p.getX(), p.getY(), p.getZ()).equals(Cell.UNKNOWN),
                "Replica lost non-air UNKNOWN cell deviation");

        LogUtils.getLogger().info("R31_SCAR_NONAIR pos={} cell=UNKNOWN preserved=true", p.toShortString());
        h.succeed();
    }

    /**
     * P0 regression: receiving a zero-hole non-CORE/JAW snapshot must leave StormScarView.edits() == null
     * (never leaking the sparse replica into StormWindowView -> StormSpatialOpening).
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void zeroHoleNonCoreJawSnapshotLeavesEditsNull(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverEdits = StormEdits.verified(volume);
        BlockPos nonWindow = null;
        for (var candidate : sampleSolidCells(new StormEdits(volume), 32, 8)) {
            if (!StormWindows.CORE.owners.contains(candidate.getX(), candidate.getY(), candidate.getZ())
                    && !StormWindows.JAW.owners.contains(candidate.getX(), candidate.getY(), candidate.getZ())) {
                nonWindow = candidate;
                break;
            }
        }
        h.assertTrue(nonWindow != null, "Expected non-CORE/JAW solid cell");
        var sec = Section.at(nonWindow.getX(), nonWindow.getY(), nonWindow.getZ());
        serverEdits.replaceSection(sec, (x, y, z, baseState, baseGroup) ->
                baseState == 0 ? Cell.AIR : new Cell(baseState, baseGroup));
        byte[] zeroHoleWire = serverEdits.snapshot(sec).encode();

        StormScarView.clear();
        try {
            StormScarView.receive(new StormScarPacket(
                    UUID.randomUUID(), 10L, 1L, true, 1L, List.of(zeroHoleWire)));
            StormScarView.installPending(volume);
            h.assertTrue(StormScarView.edits() == null,
                    "Zero-hole snapshot leaked sparse replica from StormScarView.edits()");
            h.assertTrue(StormScarView.openings().length == 0,
                    "Zero-hole snapshot produced unexpected openings");
            LogUtils.getLogger().info("R31_P0_ZERO_HOLE editsNull=true openings=0");
        } finally {
            StormScarView.clear();
        }
        h.succeed();
    }

    /**
     * P1 regression: stale reset=true, revision=1 packet on same stage/epoch must be rejected
     * before resetState(), while a higher streamEpoch resets cleanly.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void staleResetRejectedAndHigherEpochResetsCleanly(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverEdits = new StormEdits(volume);
        var p = sampleSolidCells(serverEdits, 1, 1).getFirst();
        var sec = Section.at(p.getX(), p.getY(), p.getZ());
        serverEdits.dig(p.getX(), p.getY(), p.getZ());
        byte[] holeWire = serverEdits.snapshot(sec).encode();
        var stageId = UUID.randomUUID();

        StormScarView.clear();
        try {
            StormScarView.receive(new StormScarPacket(stageId, 100L, 2L, true, 1L, List.of(holeWire)));
            StormScarView.installPending(volume);
            h.assertTrue(Arrays.binarySearch(StormScarView.openings(), p.asLong()) >= 0,
                    "Confirmed hole missing after initial sync");

            // Stale reset on same epoch with older revision & time must be ignored.
            StormScarView.receive(new StormScarPacket(stageId, 90L, 1L, true, 1L, List.of()));
            StormScarView.installPending(volume);
            h.assertTrue(Arrays.binarySearch(StormScarView.openings(), p.asLong()) >= 0,
                    "Stale reset rolled back confirmed scars");

            // Legitimate resubscribe increments streamEpoch and resets cleanly.
            StormScarView.receive(new StormScarPacket(stageId, 120L, 1L, true, 2L, List.of()));
            StormScarView.installPending(volume);
            h.assertTrue(StormScarView.openings().length == 0,
                    "Higher streamEpoch did not reset client scar state");
            LogUtils.getLogger().info("R31_P1_STALE_RESET rejected=true higherEpochReset=true");
        } finally {
            StormScarView.clear();
        }
        h.succeed();
    }

    /**
     * P1 regression: exceeding StormEdits.MAX_EDITS (257 x 4096 cells) fails closed in StormScarView.installPending
     * without escaping IllegalStateException and preserves all previously confirmed holes.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void projectionBudgetExhaustedFailsClosedWithoutUncaughtException(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var stageId = UUID.randomUUID();
        var solid = sampleSolidCells(new StormEdits(volume), 1, 1).getFirst();
        var solidSec = Section.at(solid.getX(), solid.getY(), solid.getZ());

        var baseEdits = new StormEdits(volume);
        baseEdits.dig(solid.getX(), solid.getY(), solid.getZ());
        byte[] confirmedWire = baseEdits.snapshot(solidSec).encode();

        StormScarView.clear();
        try {
            StormScarView.receive(new StormScarPacket(stageId, 1L, 1L, true, 1L, List.of(confirmedWire)));
            StormScarView.installPending(volume);

            // Install 257 full 4096-cell sections (> StormEdits.MAX_EDITS = 1_048_576).
            var batch = new ArrayList<byte[]>(4);
            long rev = 2L;
            for (int i = 0; i < 257; i++) {
                var sec = new Section(200 + (i & 31), 0, 200 + (i >> 5));
                var scratch = StormEdits.verified(volume);
                scratch.replaceSection(sec, (x, y, z, baseState, baseGroup) -> Cell.UNKNOWN);
                batch.add(scratch.snapshot(sec).encode());
                if (batch.size() == 4 || i == 256) {
                    StormScarView.receive(new StormScarPacket(stageId, rev, rev, false, 1L, batch));
                    StormScarView.installPending(volume);
                    batch.clear();
                    rev++;
                }
            }
            h.assertTrue(Arrays.binarySearch(StormScarView.openings(), solid.asLong()) >= 0,
                    "Previously confirmed hole lost after projection budget exhaustion");
            LogUtils.getLogger().info("R31_P1_BUDGET_GUARD sections=257 uncaught=false priorConfirmed=kept");
        } finally {
            StormScarView.clear();
        }
        h.succeed();
    }

    /**
     * P2 regression: non-EXACT compat StormScarIndex with 65 disjoint native sections retains all 64
     * previously confirmed sections deterministically (zero eviction of earlier sections).
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void compatScarIndex65DisjointNativeSectionsRetainsAll64(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var nativeArea = new VolumeSurface(rig, VolumeSurface.Detail.FINE).nativeArea();
        var bounds = volume.bounds();
        var picked = new ArrayList<BlockPos>(65);
        var seenSections = new LinkedHashSet<Section>();
        for (int y = bounds.y0(); y < bounds.y1() && picked.size() < 65; y++) {
            int ly = y & 15;
            if (ly == 0 || ly == 15) {
                continue;
            }
            for (int z = bounds.z0(); z < bounds.z1() && picked.size() < 65; z++) {
                int lz = z & 15;
                if (lz == 0 || lz == 15) {
                    continue;
                }
                for (int x = bounds.x0(); x < bounds.x1() && picked.size() < 65; x++) {
                    int lx = x & 15;
                    if (lx == 0 || lx == 15) {
                        continue;
                    }
                    if (volume.stateAt(x, y, z) <= 0 || !nativeArea.contains(x, y, z, 2)) {
                        continue;
                    }
                    var sec = Section.at(x, y, z);
                    if (seenSections.add(sec)) {
                        picked.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        h.assertTrue(picked.size() == 65,
                "Expected 65 disjoint interior native sections, found " + picked.size());

        var index = new StormScarIndex(nativeArea);
        var plan = index.plan(rig, (x, y, z) -> true);
        var first64 = new LinkedHashSet<Section>();
        for (int i = 0; i < 64; i++) {
            var p = picked.get(i);
            h.assertTrue(plan.add(p.getX(), p.getY(), p.getZ()),
                    "Compat plan rejected section #" + i);
            first64.add(Section.at(p.getX(), p.getY(), p.getZ()));
        }
        h.assertTrue(!plan.overflow() && plan.dirtySections().size() == 64,
                "Expected 64 dirty sections without overflow");

        var p65 = picked.get(64);
        h.assertTrue(!plan.add(p65.getX(), p65.getY(), p65.getZ()) && plan.overflow(),
                "65th disjoint native section should set overflow without evicting prior 64");
        h.assertTrue(plan.dirtySections().containsAll(first64) && plan.dirtySections().size() == 64,
                "Previously confirmed compat section was evicted by 65th section");

        LogUtils.getLogger().info("R31_P2_COMPAT_64 retained=64 overflowAt65=true evicted=0");
        h.succeed();
    }
}
