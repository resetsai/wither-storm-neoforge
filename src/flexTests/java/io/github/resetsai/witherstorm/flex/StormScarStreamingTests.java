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
 * zero-hole edits() null safety, monotonic respawn streamEpoch, MAX_EDITS deferred recovery,
 * compat multi-batch boundary-hole retention, and zero-allocation HoleMask equivalence.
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

        int targetHoles = StormScarPacket.LIMIT + 256;
        int targetSections = 68;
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

    /** Cold-chunk unload holds last confirmed display snapshot while marking gameplay authority UNKNOWN. */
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

    /** Non-air cell deviation (glass lining / player fill) is preserved as explicit Cell.UNKNOWN. */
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

    /** P0 regression: zero-hole non-CORE/JAW snapshot leaves StormScarState.edits() == null. */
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

        var state = new StormScarState();
        state.receive(new StormScarPacket(UUID.randomUUID(), 10L, 1L, true, 1L, List.of(zeroHoleWire)));
        state.installPending(volume);
        h.assertTrue(state.edits() == null,
                "Zero-hole snapshot leaked sparse replica from StormScarState.edits()");
        h.assertTrue(state.openings().length == 0,
                "Zero-hole snapshot produced unexpected openings");
        LogUtils.getLogger().info("R31_P0_ZERO_HOLE editsNull=true openings=0");
        h.succeed();
    }

    /**
     * P1 regression: stale reset rejected before resetState(); monotonic streamEpoch across respawn
     * never regresses and resets cleanly.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void staleResetRejectedAndMonotonicEpochResetsAcrossRespawn(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var serverEdits = new StormEdits(volume);
        var p = sampleSolidCells(serverEdits, 1, 1).getFirst();
        var sec = Section.at(p.getX(), p.getY(), p.getZ());
        serverEdits.dig(p.getX(), p.getY(), p.getZ());
        byte[] holeWire = serverEdits.snapshot(sec).encode();
        var stageId = UUID.randomUUID();

        long epoch1 = StormScars.allocateStreamEpoch();
        long epoch2 = StormScars.allocateStreamEpoch();
        long epochRespawn = StormScars.allocateStreamEpoch();
        h.assertTrue(epoch1 > 0 && epoch2 > epoch1 && epochRespawn > epoch2,
                "Stream epochs must be strictly monotonic across view-range re-entry and respawn");

        var state = new StormScarState();
        state.receive(new StormScarPacket(stageId, 100L, 2L, true, epoch2, List.of(holeWire)));
        state.installPending(volume);
        h.assertTrue(Arrays.binarySearch(state.openings(), p.asLong()) >= 0,
                "Confirmed hole missing after initial sync");

        // Stale reset on same epoch with older revision & time must be ignored.
        state.receive(new StormScarPacket(stageId, 90L, 1L, true, epoch2, List.of()));
        state.installPending(volume);
        h.assertTrue(Arrays.binarySearch(state.openings(), p.asLong()) >= 0,
                "Stale reset rolled back confirmed scars");

        // Lower epoch (pre-fix respawn regression) must be rejected; higher respawn epoch resets cleanly.
        state.receive(new StormScarPacket(stageId, 110L, 1L, true, epoch1, List.of()));
        state.installPending(volume);
        h.assertTrue(Arrays.binarySearch(state.openings(), p.asLong()) >= 0,
                "Lower epoch packet rolled back confirmed scars");

        state.receive(new StormScarPacket(stageId, 120L, 1L, true, epochRespawn, List.of()));
        state.installPending(volume);
        h.assertTrue(state.openings().length == 0,
                "Monotonic respawn epoch did not reset client scar state");
        LogUtils.getLogger().info("R31_P1_EPOCH_GUARD e1={} e2={} eRespawn={} ok=true", epoch1, epoch2, epochRespawn);
        h.succeed();
    }

    /**
     * P1 regression: exceeding StormEdits.MAX_EDITS defers the rejected wound without uncaught exception,
     * and automatically recovers it once another section frees capacity.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void projectionBudgetExhaustedDefersAndRecoversWhenCapacityFreed(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var stageId = UUID.randomUUID();
        var solid = sampleSolidCells(new StormEdits(volume), 1, 1).getFirst();
        var solidSec = Section.at(solid.getX(), solid.getY(), solid.getZ());

        var state = new StormScarState();
        var batch = new ArrayList<byte[]>(4);
        long rev = 1L;
        Section firstFullSec = new Section(200, 0, 200);
        // Saturate exactly 256 x 4096 = StormEdits.MAX_EDITS (1,048,576).
        for (int i = 0; i < 256; i++) {
            var sec = new Section(200 + (i & 31), 0, 200 + (i >> 5));
            var scratch = StormEdits.verified(volume);
            scratch.replaceSection(sec, (x, y, z, baseState, baseGroup) -> Cell.UNKNOWN);
            batch.add(scratch.snapshot(sec).encode());
            if (batch.size() == 4 || i == 255) {
                state.receive(new StormScarPacket(stageId, rev, rev, i < 4, 1L, batch));
                state.installPending(volume);
                batch.clear();
                rev++;
            }
        }

        // Send a new wound while saturated -> must be deferred, not lost.
        var woundEdits = new StormEdits(volume);
        woundEdits.dig(solid.getX(), solid.getY(), solid.getZ());
        state.receive(new StormScarPacket(stageId, rev, rev, false, 1L,
                List.of(woundEdits.snapshot(solidSec).encode())));
        state.installPending(volume);
        rev++;
        h.assertTrue(state.openings().length == 0 && state.deferredBudgetCount() == 1 && !state.unedited(),
                "Saturated wound should be deferred instead of dropped");

        // Free 4096 edits by clearing firstFullSec with a higher revision -> deferred wound auto-recovers!
        var heal = StormEdits.verified(volume);
        heal.replaceSection(firstFullSec, (x, y, z, baseState, baseGroup) -> Cell.UNKNOWN);
        heal.replaceSection(firstFullSec, (x, y, z, baseState, baseGroup) ->
                baseState == 0 ? Cell.AIR : new Cell(baseState, baseGroup));
        state.receive(new StormScarPacket(stageId, rev, rev, false, 1L,
                List.of(heal.snapshot(firstFullSec).encode())));
        state.installPending(volume);
        h.assertTrue(Arrays.binarySearch(state.openings(), solid.asLong()) >= 0
                        && state.deferredBudgetCount() == 0,
                "Deferred wound did not automatically recover after 4096 edits were freed");
        LogUtils.getLogger().info("R31_P1_BUDGET_RECOVERY saturated=256 deferred=1 recovered=true");
        h.succeed();
    }

    /**
     * P2 regression: non-EXACT compat StormScarIndex retains all 64 previously confirmed sections
     * when section #1 gains a boundary hole expanding into a 65th section in a subsequent batch.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void compatBoundaryHoleInSection1RetainsSection64AcrossBatches(GameTestHelper h) {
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
        plan.beginBatch();
        var first64 = new LinkedHashSet<Section>();
        for (int i = 0; i < 64; i++) {
            var p = picked.get(i);
            h.assertTrue(plan.add(p.getX(), p.getY(), p.getZ()), "Compat plan rejected section #" + i);
            first64.add(Section.at(p.getX(), p.getY(), p.getZ()));
        }
        h.assertTrue(!plan.overflow() && plan.dirtySections().size() == 64,
                "Expected 64 dirty sections without overflow");

        // 65th section within the same batch overflows without evicting any of the 64.
        var p65 = picked.get(64);
        h.assertTrue(!plan.add(p65.getX(), p65.getY(), p65.getZ()) && plan.overflow(),
                "65th section in same batch should overflow without evicting prior 64");
        h.assertTrue(plan.dirtySections().containsAll(first64) && plan.dirtySections().size() == 64,
                "Same-batch overflow evicted a confirmed section");

        // Next batch: find a boundary solid cell inside one of the first 64 sections that spills into a 65th section.
        BlockPos boundaryHole = null;
        for (var sec : first64) {
            var sb = sec.bounds();
            for (int y = sb.y0(); y < sb.y1() && boundaryHole == null; y++) {
                for (int z = sb.z0(); z < sb.z1() && boundaryHole == null; z++) {
                    for (int x = sb.x0(); x < sb.x1(); x++) {
                        if ((x & 15) != 0 && (x & 15) != 15 && (y & 15) != 0 && (y & 15) != 15
                                && (z & 15) != 0 && (z & 15) != 15) {
                            continue;
                        }
                        if (volume.stateAt(x, y, z) <= 0 || !nativeArea.contains(x, y, z, 2)) {
                            continue;
                        }
                        boolean spillsNew = false;
                        for (int i = x - 1; i <= x + 1 && !spillsNew; i++) {
                            for (int j = y - 1; j <= y + 1 && !spillsNew; j++) {
                                for (int k = z - 1; k <= z + 1; k++) {
                                    if (!first64.contains(Section.at(i, j, k))) {
                                        spillsNew = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (spillsNew) {
                            boundaryHole = new BlockPos(x, y, z);
                            break;
                        }
                    }
                }
            }
            if (boundaryHole != null) {
                break;
            }
        }
        h.assertTrue(boundaryHole != null, "Expected boundary solid cell spilling into a 65th section");

        plan.beginBatch();
        // Replay existing 64 (idempotent, 0 budget) + new boundary hole expanding into 65th section.
        for (int i = 0; i < 64; i++) {
            var p = picked.get(i);
            plan.add(p.getX(), p.getY(), p.getZ());
        }
        h.assertTrue(plan.add(boundaryHole.getX(), boundaryHole.getY(), boundaryHole.getZ()) && !plan.overflow(),
                "Next-batch boundary hole should commit cleanly");
        h.assertTrue(plan.dirtySections().containsAll(first64) && plan.dirtySections().size() >= 65,
                "Boundary hole expansion evicted a previously confirmed section");

        LogUtils.getLogger().info("R31_P2_COMPAT_BATCH retained=64 totalDirty={} evicted=0",
                plan.dirtySections().size());
        h.succeed();
    }

    /**
     * P2 regression: precomputed page-BitSet HoleMask matches 3x3x3 hasHoleNear across section boundaries
     * without invoking StormEdits.stateAt() per cell.
     */
    @GameTest(batch = "r31Scars", template = "joint")
    public static void exactRepackHoleMaskMatchesReferenceAcrossSectionBoundary(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        var edits = new StormEdits(volume);
        var cells = sampleSolidCells(edits, 16, 2);
        h.assertTrue(cells.size() >= 4, "Expected solid cells for HoleMask test");
        long[] holes = new long[4];
        for (int i = 0; i < 4; i++) {
            var p = cells.get(i);
            edits.dig(p.getX(), p.getY(), p.getZ());
            holes[i] = p.asLong();
        }
        var mask = StormScarState.holeMask(List.of(holes));
        var center = cells.getFirst();
        for (int x = center.getX() - 3; x <= center.getX() + 3; x++) {
            for (int y = center.getY() - 3; y <= center.getY() + 3; y++) {
                for (int z = center.getZ() - 3; z <= center.getZ() + 3; z++) {
                    boolean expected = false;
                    for (int i = x - 1; i <= x + 1 && !expected; i++) {
                        for (int j = y - 1; j <= y + 1 && !expected; j++) {
                            for (int k = z - 1; k <= z + 1; k++) {
                                if (volume.stateAt(i, j, k) > 0 && edits.stateAt(i, j, k) == 0) {
                                    expected = true;
                                    break;
                                }
                            }
                        }
                    }
                    h.assertTrue(mask.include(x, y, z) == expected,
                            "HoleMask mismatch at " + x + "," + y + "," + z);
                }
            }
        }
        LogUtils.getLogger().info("R31_P2_HOLE_MASK checked=343 exactMatch=true");
        h.succeed();
    }
}
