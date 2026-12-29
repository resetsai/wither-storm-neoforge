package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.BodyWoundBook.Decision;
import io.github.resetsai.witherstorm.flex.BodyWoundBook.Status;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Verifies sparse wound registration rules for the authored 3,000-block body volume (Q1=A).
 *
 * <p>GameTestServer cannot load witherstorm:body_v1, so these tests pair StormAssets /
 * StormEdits with real test-world blocks. Live body_v1 dig and reload evidence is deferred
 * to Task 10.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyWoundBookTests {
    // Verified authored solid cell inside the central lower jaw fixture region (StormFixtureTests).
    private static final int SOLID_X = 1, SOLID_Y = -583, SOLID_Z = 996;
    private static final int SOLID_X2 = 1, SOLID_Y2 = -582, SOLID_Z2 = 997;
    // Verified authored native air cell well outside the body footprint.
    private static final int AIR_X = 2, AIR_Y = -580, AIR_Z = 1005;

    private static BodyWoundBook newBook(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        h.assertTrue(volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z) > 0, "Expected authored solid at primary sample");
        h.assertTrue(volume.stateAt(SOLID_X2, SOLID_Y2, SOLID_Z2) > 0, "Expected authored solid at secondary sample");
        h.assertTrue(volume.stateAt(AIR_X, AIR_Y, AIR_Z) == 0, "Expected authored native air at air sample");
        return new BodyWoundBook(volume);
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void authoredSolidRecorded(GameTestHelper h) {
        var book = newBook(h);
        var edits = new StormEdits(book.volume());
        var probePos = new BlockPos(1, 2, 1);
        h.setBlock(probePos, Blocks.SEA_LANTERN.defaultBlockState());
        h.assertTrue(book.woundCount() == 0 && book.sectionCount() == 0, "Fresh book must be empty");
        h.assertTrue(book.query(SOLID_X, SOLID_Y, SOLID_Z, true) == Status.INTACT,
                "Authored solid must default to INTACT without per-cell allocation");

        // Real dig in test world paired with verified StormEdits dig via the direct StormEdits entrypoint.
        var unverified = StormEdits.verified(book.volume());
        h.assertTrue(book.observe(unverified, SOLID_X, SOLID_Y, SOLID_Z, true) == Decision.IGNORED_UNLOADED,
                "Unreconciled StormEdits section must be rejected as unloaded");
        h.assertTrue(book.reconcileVerified(unverified, Section.at(SOLID_X, SOLID_Y, SOLID_Z), true) == 0,
                "Unreconciled StormEdits reconcile must record nothing");

        h.setBlock(probePos, Blocks.AIR.defaultBlockState());
        var dig = edits.dig(SOLID_X, SOLID_Y, SOLID_Z);
        h.assertTrue(dig.changed(), "Expected StormEdits dig change");
        h.assertTrue(h.getBlockState(probePos).isAir() && edits.stateAt(SOLID_X, SOLID_Y, SOLID_Z) == 0,
                "Expected air after dig in both test world and StormEdits");
        var first = book.observe(edits, SOLID_X, SOLID_Y, SOLID_Z, true);
        var repeat = book.observe(edits, SOLID_X, SOLID_Y, SOLID_Z, true);
        h.assertTrue(first == Decision.RECORDED, "Expected RECORDED, got " + first);
        h.assertTrue(repeat == Decision.ALREADY_RECORDED, "Expected ALREADY_RECORDED, got " + repeat);
        h.assertTrue(book.reconcileVerified(edits, Section.at(SOLID_X, SOLID_Y, SOLID_Z), true) == 0,
                "Repeat reconcileVerified must not duplicate existing wound");
        h.assertTrue(book.woundCount() == 1 && book.sectionCount() == 1, "Expected 1 sparse wound in 1 section");
        h.assertTrue(book.isWound(SOLID_X, SOLID_Y, SOLID_Z), "Wound lookup failed");
        h.assertTrue(book.query(SOLID_X, SOLID_Y, SOLID_Z, true) == Status.WOUND, "Query status must be WOUND");
        h.assertTrue(book.query(SOLID_X2, SOLID_Y2, SOLID_Z2, true) == Status.INTACT,
                "Unmodified neighbor must remain INTACT");
        h.assertTrue(book.sectionWounds(Section.at(SOLID_X, SOLID_Y, SOLID_Z)).length == 1,
                "Section snapshot must list exactly 1 slot");

        LogUtils.getLogger().info("FLEX_BODY_WOUND authoredSolid=recorded count={} sections={} repeat=ALREADY_RECORDED",
                book.woundCount(), book.sectionCount());
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void nativeAirAndPlayerPlacedRejected(GameTestHelper h) {
        var book = newBook(h);
        var probePos = new BlockPos(2, 2, 1);
        h.assertTrue(book.query(AIR_X, AIR_Y, AIR_Z, true) == Status.NATIVE_AIR,
                "Native air must classify as NATIVE_AIR");

        // Player places stone in authored air, then digs it back out. It must never become tissue or wound.
        h.setBlock(probePos, Blocks.STONE.defaultBlockState());
        var placed = book.observe(AIR_X, AIR_Y, AIR_Z, true, true,
                h.getBlockState(probePos).isAir(), false);
        h.assertTrue(placed == Decision.IGNORED_NATIVE_AIR, "Player-placed block in native air accepted: " + placed);

        h.setBlock(probePos, Blocks.AIR.defaultBlockState());
        var dugAir = book.observe(AIR_X, AIR_Y, AIR_Z, true, true,
                h.getBlockState(probePos).isAir(), false);
        h.assertTrue(dugAir == Decision.IGNORED_NATIVE_AIR, "Dug native air registered as wound: " + dugAir);
        h.assertTrue(book.woundCount() == 0 && book.sectionCount() == 0, "Native air mutated sparse ledger");
        h.assertTrue(!book.isWound(AIR_X, AIR_Y, AIR_Z), "Native air reported as wound");

        LogUtils.getLogger().info("FLEX_BODY_WOUND nativeAir=rejected playerPlace=rejected count={}",
                book.woundCount());
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void unloadedAndUnknownPreserveState(GameTestHelper h) {
        var book = newBook(h);
        // First record one verified wound while loaded.
        h.assertTrue(book.observe(SOLID_X, SOLID_Y, SOLID_Z, true, true, true, false) == Decision.RECORDED,
                "Failed to seed verified wound");

        // Unloaded cells must be UNKNOWN and must neither create new wounds nor erase verified wounds.
        h.assertTrue(book.query(SOLID_X2, SOLID_Y2, SOLID_Z2, false) == Status.UNKNOWN,
                "Unloaded solid must be UNKNOWN");
        h.assertTrue(book.query(AIR_X, AIR_Y, AIR_Z, false) == Status.UNKNOWN,
                "Unloaded air must be UNKNOWN");
        h.assertTrue(book.query(SOLID_X, SOLID_Y, SOLID_Z, false) == Status.WOUND,
                "Verified wound must stay WOUND while unloaded");

        var attemptNew = book.observe(SOLID_X2, SOLID_Y2, SOLID_Z2, false, true, true, false);
        var attemptExisting = book.observe(SOLID_X, SOLID_Y, SOLID_Z, false, true, true, false);
        h.assertTrue(attemptNew == Decision.IGNORED_UNLOADED, "Unloaded new wound accepted: " + attemptNew);
        h.assertTrue(attemptExisting == Decision.IGNORED_UNLOADED, "Unloaded existing cell accepted: " + attemptExisting);
        h.assertTrue(book.woundCount() == 1 && book.isWound(SOLID_X, SOLID_Y, SOLID_Z)
                && !book.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2), "Unloaded observation mutated wound ledger");

        // Out-of-bounds must be UNKNOWN and rejected.
        h.assertTrue(book.query(0, -3000, 0, true) == Status.UNKNOWN, "Out-of-bounds query must be UNKNOWN");
        h.assertTrue(book.observe(0, -3000, 0, true, true, true, false) == Decision.IGNORED_OUT_OF_BOUNDS,
                "Out-of-bounds cell accepted");

        LogUtils.getLogger().info("FLEX_BODY_WOUND unloaded=unknown newRejected=true existingPreserved=true count={}",
                book.woundCount());
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void nonAuthorityAndFailedDigRejected(GameTestHelper h) {
        var book = newBook(h);
        // Display/projection-only change must never register a wound.
        var nonAuth = book.observe(SOLID_X, SOLID_Y, SOLID_Z, true, false, true, false);
        h.assertTrue(nonAuth == Decision.IGNORED_NON_AUTHORITY, "Non-authoritative change accepted: " + nonAuth);

        // Failed dig / canceled break event leaves a solid block or block entity in place.
        var notAir = book.observe(SOLID_X, SOLID_Y, SOLID_Z, true, true, false, false);
        h.assertTrue(notAir == Decision.IGNORED_NOT_AIR, "Solid cell registered as wound: " + notAir);
        var withEntity = book.observe(SOLID_X, SOLID_Y, SOLID_Z, true, true, true, true);
        h.assertTrue(withEntity == Decision.IGNORED_NOT_AIR, "Block entity cell registered as wound: " + withEntity);
        h.assertTrue(book.woundCount() == 0 && book.sectionCount() == 0,
                "Rejected observations mutated sparse ledger");

        LogUtils.getLogger().info("FLEX_BODY_WOUND nonAuthority=rejected failedDig=rejected blockEntity=rejected");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void saveAndReloadRoundTrip(GameTestHelper h) {
        var book = newBook(h);
        h.assertTrue(book.observe(SOLID_X, SOLID_Y, SOLID_Z, true, true, true, false) == Decision.RECORDED,
                "Failed to record first wound");
        h.assertTrue(book.observe(SOLID_X2, SOLID_Y2, SOLID_Z2, true, true, true, false) == Decision.RECORDED,
                "Failed to record second wound");

        CompoundTag saved = book.save();
        var reloaded = new BookHolder(newBook(h));
        reloaded.book.read(saved);
        h.assertTrue(reloaded.book.woundCount() == 2 && reloaded.book.sectionCount() == 1,
                "Reloaded wound counts mismatch");
        h.assertTrue(reloaded.book.isWound(SOLID_X, SOLID_Y, SOLID_Z)
                && reloaded.book.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2),
                "Reloaded wounds missing");
        h.assertTrue(reloaded.book.query(SOLID_X, SOLID_Y, SOLID_Z, false) == Status.WOUND,
                "Reloaded wound lost while chunk unloaded");

        // Reject tampered digest and preserve existing wounds.
        var badHash = saved.copy();
        badHash.putString("Sha256", "0000000000000000000000000000000000000000000000000000000000000000");
        assertRejectedPreserves(h, reloaded.book, badHash, "Tampered Sha256");

        // Reject native air slot injected into save tag and preserve existing wounds.
        var badSlot = new CompoundTag();
        badSlot.putInt("Format", BodyWoundBook.FORMAT);
        badSlot.putString("Sha256", book.volume().sha256());
        var sections = new net.minecraft.nbt.ListTag();
        var entry = new CompoundTag();
        var airSec = Section.at(AIR_X, AIR_Y, AIR_Z);
        entry.putInt("X", airSec.x());
        entry.putInt("Y", airSec.y());
        entry.putInt("Z", airSec.z());
        entry.putIntArray("Slots", new int[]{BodyWoundBook.slot(AIR_X, AIR_Y, AIR_Z)});
        sections.add(entry);
        badSlot.put("Sections", sections);
        assertRejectedPreserves(h, reloaded.book, badSlot, "Native air coordinate in NBT");

        // Reject wrong ListTag element type (MC getList silently returns empty list and would clear wounds).
        var wrongListType = new CompoundTag();
        wrongListType.putInt("Format", BodyWoundBook.FORMAT);
        wrongListType.putString("Sha256", book.volume().sha256());
        var stringList = new net.minecraft.nbt.ListTag();
        stringList.add(net.minecraft.nbt.StringTag.valueOf("not-a-section"));
        wrongListType.put("Sections", stringList);
        assertRejectedPreserves(h, reloaded.book, wrongListType, "Wrong Sections ListTag element type");

        // Reject malformed section entry missing Slots.
        var malformedSection = new CompoundTag();
        malformedSection.putInt("Format", BodyWoundBook.FORMAT);
        malformedSection.putString("Sha256", book.volume().sha256());
        var badList = new net.minecraft.nbt.ListTag();
        var incomplete = new CompoundTag();
        var solidSec = Section.at(SOLID_X, SOLID_Y, SOLID_Z);
        incomplete.putInt("X", solidSec.x());
        incomplete.putInt("Y", solidSec.y());
        incomplete.putInt("Z", solidSec.z());
        badList.add(incomplete);
        malformedSection.put("Sections", badList);
        assertRejectedPreserves(h, reloaded.book, malformedSection, "Malformed section entry");

        // Reject out-of-order slots inside an otherwise valid authored solid section.
        int slotA = BodyWoundBook.slot(SOLID_X, SOLID_Y, SOLID_Z);
        int slotB = BodyWoundBook.slot(SOLID_X2, SOLID_Y2, SOLID_Z2);
        int high = Math.max(slotA, slotB), low = Math.min(slotA, slotB);
        h.assertTrue(high > low, "Test slots must be distinct");
        var outOfOrder = new CompoundTag();
        outOfOrder.putInt("Format", BodyWoundBook.FORMAT);
        outOfOrder.putString("Sha256", book.volume().sha256());
        var unorderedList = new net.minecraft.nbt.ListTag();
        var unorderedEntry = new CompoundTag();
        unorderedEntry.putInt("X", solidSec.x());
        unorderedEntry.putInt("Y", solidSec.y());
        unorderedEntry.putInt("Z", solidSec.z());
        unorderedEntry.putIntArray("Slots", new int[]{high, low});
        unorderedList.add(unorderedEntry);
        outOfOrder.put("Sections", unorderedList);
        assertRejectedPreserves(h, reloaded.book, outOfOrder, "Out-of-order slots");

        LogUtils.getLogger().info("FLEX_BODY_WOUND reload=ok count={} badHash=rejected nativeAirNbt=rejected "
                + "wrongListType=rejected malformedSection=rejected outOfOrder=rejected",
                reloaded.book.woundCount());
        h.succeed();
    }

    private static void assertRejectedPreserves(
            GameTestHelper h, BodyWoundBook book, CompoundTag invalid, String label) {
        boolean rejected = false;
        try {
            book.read(invalid);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        h.assertTrue(rejected, label + " was accepted");
        h.assertTrue(book.woundCount() == 2 && book.sectionCount() == 1,
                label + " altered wound count: " + book.woundCount());
        h.assertTrue(book.isWound(SOLID_X, SOLID_Y, SOLID_Z)
                && book.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2),
                label + " lost existing verified wounds");
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void sectionReconcileAtomic(GameTestHelper h) {
        var book = newBook(h);
        var section = Section.at(SOLID_X, SOLID_Y, SOLID_Z);

        // Unloaded or non-authoritative reconcile must do nothing.
        h.assertTrue(book.reconcileSection(section, false, true, (x, y, z, s, g) -> Cell.AIR) == 0,
                "Unloaded section reconcile recorded wounds");
        h.assertTrue(book.reconcileSection(section, true, false, (x, y, z, s, g) -> Cell.AIR) == 0,
                "Non-authoritative section reconcile recorded wounds");

        // Atomic failure: exception mid-scan leaves the book unchanged.
        boolean threw = false;
        try {
            book.reconcileSection(section, true, true, (x, y, z, s, g) -> {
                if (x == SOLID_X && y == SOLID_Y && z == SOLID_Z) return Cell.AIR;
                if (x == SOLID_X2 && y == SOLID_Y2 && z == SOLID_Z2) throw new IllegalStateException("simulated read failure");
                return Cell.UNKNOWN;
            });
        } catch (IllegalStateException expected) {
            threw = true;
        }
        h.assertTrue(threw && book.woundCount() == 0, "Failed section reconcile leaked partial wound");

        // Mixed reconcile: only authored solid read back as Cell.AIR is recorded; UNKNOWN and native air are ignored.
        int added = book.reconcileSection(section, true, true, (x, y, z, s, g) -> {
            if (x == SOLID_X && y == SOLID_Y && z == SOLID_Z) return Cell.AIR;
            if (x == SOLID_X2 && y == SOLID_Y2 && z == SOLID_Z2) return Cell.UNKNOWN;
            return s == 0 ? Cell.AIR : new Cell(s, g);
        });
        h.assertTrue(added == 1 && book.woundCount() == 1, "Expected exactly 1 wound from mixed reconcile, got " + added);
        h.assertTrue(book.isWound(SOLID_X, SOLID_Y, SOLID_Z) && !book.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2),
                "Mixed reconcile misclassified solid or unknown cell");

        LogUtils.getLogger().info("FLEX_BODY_WOUND reconcileAtomic=ok added={} unknownIgnored=true", added);
        h.succeed();
    }

    private record BookHolder(BodyWoundBook book) {}
}
