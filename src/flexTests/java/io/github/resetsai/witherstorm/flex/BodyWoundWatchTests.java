package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.BodyWoundBook.Decision;
import io.github.resetsai.witherstorm.flex.BodyWoundBook.Status;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Source;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Wires a verified test-world break through StormEdits into BodyWoundBook.
 *
 * <p>GameTestServer cannot load witherstorm:body_v1. These tests keep authored
 * addresses for the ledger and read real fixture blocks for the live cell.
 * Reserved fixture slots 540-547 stay isolated from 560-569. Live body_v1
 * evidence remains Task 10.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyWoundWatchTests {
    private static final int SOLID_X = 1, SOLID_Y = -583, SOLID_Z = 996;
    private static final int SOLID_X2 = 1, SOLID_Y2 = -582, SOLID_Z2 = 997;
    private static final int AIR_X = 2, AIR_Y = -580, AIR_Z = 1005;
    private static final BlockPos SOLID_PROBE = new BlockPos(1, 2, 1);
    private static final BlockPos AIR_PROBE = new BlockPos(2, 2, 1);

    private record Fixture(BodyWoundBook book, StormEdits edits, StormVolume volume, BlockState[] palette) {}

    private static Fixture fixture(GameTestHelper h) {
        var volume = StormAssets.load().join().design().volume();
        h.assertTrue(volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z) > 0, "Expected authored solid at primary sample");
        h.assertTrue(volume.stateAt(SOLID_X2, SOLID_Y2, SOLID_Z2) > 0, "Expected authored solid at secondary sample");
        h.assertTrue(volume.stateAt(AIR_X, AIR_Y, AIR_Z) == 0, "Expected authored native air at air sample");
        return new Fixture(new BodyWoundBook(volume), StormEdits.verified(volume), volume, StormGenerator.states(volume));
    }

    private static Source mapped(GameTestHelper h, Fixture fixture, BlockPos probe, int ax, int ay, int az) {
        ServerLevel level = h.getLevel();
        BlockPos world = h.absolutePos(probe);
        return (x, y, z, baseState, baseGroup) -> {
            if (x == ax && y == ay && z == az) {
                var chunk = level.getChunkSource().getChunkNow(world.getX() >> 4, world.getZ() >> 4);
                if (chunk == null) throw new IllegalStateException("fixture chunk unloaded");
                return BodyWoundWatch.classify(fixture.volume, fixture.palette, chunk, world, baseState, baseGroup);
            }
            return baseState == 0 ? Cell.AIR : new Cell(baseState, baseGroup);
        };
    }

    private static Decision record(GameTestHelper h, Fixture fixture, BlockPos probe,
                                   int x, int y, int z, boolean loaded, boolean authoritative,
                                   CompoundTag[] saved) {
        return BodyWoundWatch.recordVerifiedBreak(
                fixture.book, fixture.edits, x, y, z, loaded, authoritative,
                mapped(h, fixture, probe, x, y, z),
                saved == null ? null : tag -> saved[0] = tag.copy());
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void verifiedBreakRecordsWound(GameTestHelper h) {
        var fixture = fixture(h);
        int state = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        h.assertTrue(fixture.book.woundCount() == 0, "Fresh watch book must be empty");
        h.assertTrue(fixture.book.query(SOLID_X, SOLID_Y, SOLID_Z, true) == Status.INTACT,
                "Authored solid must start INTACT");

        // Control: a verified projection dig that never goes through BodyWoundWatch leaves the book empty.
        var orphan = new BodyWoundBook(fixture.volume);
        var orphanEdits = new StormEdits(fixture.volume);
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        orphanEdits.dig(SOLID_X, SOLID_Y, SOLID_Z);
        h.assertTrue(orphan.woundCount() == 0 && !orphan.isWound(SOLID_X, SOLID_Y, SOLID_Z),
                "StormEdits dig alone must not register a sparse wound");

        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        var saved = new CompoundTag[1];
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        var first = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, saved);
        var repeat = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, saved);
        h.assertTrue(first == Decision.RECORDED, "Expected RECORDED, got " + first);
        h.assertTrue(repeat == Decision.ALREADY_RECORDED, "Expected ALREADY_RECORDED, got " + repeat);
        h.assertTrue(fixture.edits.stateAt(SOLID_X, SOLID_Y, SOLID_Z) == 0, "StormEdits must observe verified air");
        h.assertTrue(fixture.book.woundCount() == 1 && fixture.book.isWound(SOLID_X, SOLID_Y, SOLID_Z),
                "Verified authored-solid break must enter BodyWoundBook");
        h.assertTrue(saved[0] != null && saved[0].getInt("Format") == BodyWoundBook.FORMAT,
                "Recorded wound must persist NBT");
        var reloaded = new BodyWoundBook(fixture.volume);
        reloaded.read(saved[0]);
        h.assertTrue(reloaded.isWound(SOLID_X, SOLID_Y, SOLID_Z) && reloaded.woundCount() == 1,
                "Persisted wound missing after NBT reload");

        LogUtils.getLogger().info(
                "FLEX_BODY_WOUND watch=recorded count={} persist=ok slot=540 orphan=unregistered",
                fixture.book.woundCount());
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void playerPlacedBreakRejected(GameTestHelper h) {
        var fixture = fixture(h);
        h.setBlock(AIR_PROBE, Blocks.STONE.defaultBlockState());
        var placed = record(h, fixture, AIR_PROBE, AIR_X, AIR_Y, AIR_Z, true, true, null);
        h.assertTrue(placed == Decision.IGNORED_NOT_AIR || placed == Decision.IGNORED_NATIVE_AIR,
                "Player-placed block in native air accepted: " + placed);
        h.setBlock(AIR_PROBE, Blocks.AIR.defaultBlockState());
        var dug = record(h, fixture, AIR_PROBE, AIR_X, AIR_Y, AIR_Z, true, true, null);
        h.assertTrue(dug == Decision.IGNORED_NATIVE_AIR, "Dug player-placed native air registered: " + dug);
        h.assertTrue(fixture.book.woundCount() == 0 && !fixture.book.isWound(AIR_X, AIR_Y, AIR_Z),
                "Player-placed block gained tissue identity");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=playerPlaceRejected count=0 slot=541");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void nativeAirBreakRejected(GameTestHelper h) {
        var fixture = fixture(h);
        h.setBlock(AIR_PROBE, Blocks.AIR.defaultBlockState());
        var decision = record(h, fixture, AIR_PROBE, AIR_X, AIR_Y, AIR_Z, true, true, null);
        h.assertTrue(decision == Decision.IGNORED_NATIVE_AIR, "Native air registered as wound: " + decision);
        h.assertTrue(fixture.book.woundCount() == 0 && fixture.book.query(AIR_X, AIR_Y, AIR_Z, true) == Status.NATIVE_AIR,
                "Native air mutated sparse ledger");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=nativeAirRejected count=0 slot=542");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void unloadedBreakPreservesWounds(GameTestHelper h) {
        var fixture = fixture(h);
        int state = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        h.assertTrue(record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, null) == Decision.RECORDED,
                "Failed to seed verified wound");

        h.setBlock(new BlockPos(1, 3, 1), Blocks.AIR.defaultBlockState());
        var attemptNew = record(h, fixture, new BlockPos(1, 3, 1), SOLID_X2, SOLID_Y2, SOLID_Z2, false, true, null);
        var attemptExisting = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, false, true, null);
        h.assertTrue(attemptNew == Decision.IGNORED_UNLOADED, "Unloaded new wound accepted: " + attemptNew);
        h.assertTrue(attemptExisting == Decision.IGNORED_UNLOADED, "Unloaded existing cell accepted: " + attemptExisting);
        h.assertTrue(fixture.book.woundCount() == 1 && fixture.book.isWound(SOLID_X, SOLID_Y, SOLID_Z)
                        && !fixture.book.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2),
                "Unloaded observation mutated wound ledger");
        h.assertTrue(fixture.book.query(SOLID_X, SOLID_Y, SOLID_Z, false) == Status.WOUND,
                "Verified wound must stay WOUND while unloaded");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=unloadedPreserved count=1 slot=543");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void nonAuthorityBreakRejected(GameTestHelper h) {
        var fixture = fixture(h);
        int state = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        var decision = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, false, null);
        h.assertTrue(decision == Decision.IGNORED_NON_AUTHORITY, "Non-authoritative break accepted: " + decision);
        h.assertTrue(fixture.book.woundCount() == 0 && fixture.edits.stateAt(SOLID_X, SOLID_Y, SOLID_Z) < 0,
                "Non-authoritative path mutated StormEdits or BodyWoundBook");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=nonAuthorityRejected slot=544");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void cancelledBreakRejected(GameTestHelper h) {
        var fixture = fixture(h);
        int state = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        var decision = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, null);
        h.assertTrue(decision == Decision.IGNORED_NOT_AIR, "Cancelled or failed break registered: " + decision);
        h.assertTrue(fixture.book.woundCount() == 0 && !h.getBlockState(SOLID_PROBE).isAir(),
                "Cancelled break mutated wound ledger or fixture");

        h.setBlock(SOLID_PROBE, Blocks.CHEST.defaultBlockState());
        var entity = record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, null);
        h.assertTrue(entity == Decision.IGNORED_NOT_AIR, "Block entity cell registered: " + entity);
        h.assertTrue(fixture.book.woundCount() == 0, "Block entity mutated wound ledger");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=cancelledRejected blockEntity=rejected slot=545");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void persistRoundTripAfterBreak(GameTestHelper h) {
        var fixture = fixture(h);
        int firstState = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        int secondState = fixture.volume.stateAt(SOLID_X2, SOLID_Y2, SOLID_Z2);
        var saved = new CompoundTag[1];
        h.setBlock(SOLID_PROBE, fixture.palette[firstState]);
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        h.assertTrue(record(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z, true, true, saved) == Decision.RECORDED,
                "First verified break was not recorded");
        var secondProbe = new BlockPos(1, 3, 1);
        h.setBlock(secondProbe, fixture.palette[secondState]);
        h.setBlock(secondProbe, Blocks.AIR.defaultBlockState());
        h.assertTrue(record(h, fixture, secondProbe, SOLID_X2, SOLID_Y2, SOLID_Z2, true, true, saved) == Decision.RECORDED,
                "Second verified break was not recorded");

        var reloaded = new BodyWoundBook(fixture.volume);
        reloaded.read(saved[0]);
        h.assertTrue(reloaded.woundCount() == 2 && reloaded.isWound(SOLID_X, SOLID_Y, SOLID_Z)
                        && reloaded.isWound(SOLID_X2, SOLID_Y2, SOLID_Z2),
                "Persisted wounds missing after reload");

        var bad = saved[0].copy();
        bad.putString("Sha256", "0000000000000000000000000000000000000000000000000000000000000000");
        boolean rejected = false;
        try {
            reloaded.read(bad);
        } catch (RuntimeException expected) {
            rejected = true;
        }
        h.assertTrue(rejected && reloaded.woundCount() == 2, "Malformed NBT cleared persisted wounds");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=persistRoundTrip count=2 badHash=rejected slot=546");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void persistFailureRollsBack(GameTestHelper h) {
        var fixture = fixture(h);
        int state = fixture.volume.stateAt(SOLID_X, SOLID_Y, SOLID_Z);
        h.setBlock(SOLID_PROBE, fixture.palette[state]);
        h.setBlock(SOLID_PROBE, Blocks.AIR.defaultBlockState());
        boolean thrown = false;
        try {
            BodyWoundWatch.recordVerifiedBreak(
                    fixture.book, fixture.edits, SOLID_X, SOLID_Y, SOLID_Z, true, true,
                    mapped(h, fixture, SOLID_PROBE, SOLID_X, SOLID_Y, SOLID_Z),
                    tag -> { throw new IllegalStateException("persist failed"); });
        } catch (IllegalStateException expected) {
            thrown = true;
        }
        h.assertTrue(thrown, "Persist failure must surface");
        h.assertTrue(fixture.book.woundCount() == 0 && !fixture.book.isWound(SOLID_X, SOLID_Y, SOLID_Z),
                "Persist failure left a wound in memory");

        Source exploding = (x, y, z, baseState, baseGroup) -> {
            throw new IllegalStateException("section read failed");
        };
        var unread = BodyWoundWatch.recordVerifiedBreak(
                fixture.book, fixture.edits, SOLID_X, SOLID_Y, SOLID_Z, true, true, exploding, null);
        h.assertTrue(unread == Decision.IGNORED_UNLOADED, "Failed section read accepted: " + unread);
        h.assertTrue(fixture.book.woundCount() == 0, "Failed section read mutated wound ledger");

        LogUtils.getLogger().info("FLEX_BODY_WOUND watch=persistRollback count=0 readFail=unloaded slot=547");
        h.succeed();
    }
}
