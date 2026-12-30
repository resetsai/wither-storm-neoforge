package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyWoundBoundaryTests {
    private static final BlockPos JAW = new BlockPos(1, -583, 996);
    private static final BlockPos OTHER = new BlockPos(1, -582, 997);

    private static BodyWoundBook seeded() {
        var book = new BodyWoundBook(StormAssets.load().join().design().volume());
        book.observe(JAW.getX(), JAW.getY(), JAW.getZ(), true, true, true, false);
        return book;
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void missingWoundPayload(GameTestHelper h) {
        var book = seeded();
        var before = book.save();
        long revision = book.revision();
        boolean refused = false;
        try { book.read(new CompoundTag()); }
        catch (IllegalStateException expected) { refused = true; }
        h.assertTrue(refused && book.woundCount() == 1 && book.revision() == revision
                && before.equals(book.save()), "Empty NBT silently cleared a verified wound");
        LogUtils.getLogger().info("FLEX_BODY_WOUND slot=700 missingPayload=rejected count=1");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 200)
    public static void onlyVanillaAir(GameTestHelper h) {
        var volume = seeded().volume();
        var palette = StormGenerator.states(volume);
        var probe = new BlockPos(1, 2, 1);
        var at = h.absolutePos(probe);
        var chunk = h.getLevel().getChunkAt(at);
        int state = volume.stateAt(JAW.getX(), JAW.getY(), JAW.getZ());
        int group = volume.groupAt(JAW.getX(), JAW.getY(), JAW.getZ());
        for (var block : new net.minecraft.world.level.block.Block[]{Blocks.CAVE_AIR, Blocks.VOID_AIR, Blocks.GLASS, Blocks.CHEST, Blocks.AIR}) {
            h.setBlock(probe, block.defaultBlockState());
            var live = BodyWoundWatch.classify(volume, palette, chunk, at, state, group);
            h.assertTrue(Cell.AIR.equals(live) == (block == Blocks.AIR), "Classified " + block + " as ordinary air");
        }
        LogUtils.getLogger().info("FLEX_BODY_WOUND slot=701 cave=unknown void=unknown vanilla=air");
        h.succeed();
    }
}
