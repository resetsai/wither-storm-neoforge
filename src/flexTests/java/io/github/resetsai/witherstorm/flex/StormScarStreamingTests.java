package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * R3-1 Dedicated GameTests: scar1 per-section StormEditsSnapshot streaming, tampered/stale negative tests,
 * >2,048-hole / >64-section stress without wipe cliff, cold-chunk display hold, and non-air cell deviations.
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
        var pkt = new StormScarPacket(UUID.randomUUID(), 42L, snap.revision(), true, List.of(wire));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            StormScarPacket.CODEC.encode(buf, pkt);
            var decodedPkt = StormScarPacket.CODEC.decode(buf);
            h.assertTrue(decodedPkt.id().equals(pkt.id())
                            && decodedPkt.time() == 42L
                            && decodedPkt.revision() == snap.revision()
                            && decodedPkt.reset()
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
                UUID.randomUUID(), 1L, 1L, false, List.of(wire, wire, wire, wire, wire)));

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
}
