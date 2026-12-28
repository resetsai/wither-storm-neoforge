package io.github.resetsai.witherstorm.lab;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class GridTests {
    @GameTest(template = "grid")
    public static void chestValidity(GameTestHelper h) {
        var p = h.absolutePos(new BlockPos(3, 2, 3));
        var level = h.getLevel();
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var state = Blocks.CHEST.defaultBlockState();
        level.setBlockAndUpdate(p, state);
        var chest = (ChestBlockEntity) level.getBlockEntity(p);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 3));
        var near = Vec3.atCenterOf(p.south(2));
        player.setPos(near);
        h.assertTrue(chest.stillValid(player), "Near player rejected");
        player.setPos(near.add(20,0,0));
        h.assertTrue(!chest.stillValid(player), "Far player accepted");
        player.setPos(near);
        level.removeBlock(p, false);
        level.setBlockAndUpdate(p, state);
        var replacement = (ChestBlockEntity) level.getBlockEntity(p);
        h.assertTrue(!chest.stillValid(player) && replacement.stillValid(player), "Stale block entity check");
        h.assertTrue(replacement.isEmpty(), "Unexpected inventory transfer");
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void repeaterOnStableGrid(GameTestHelper h) {
        var level = h.getLevel();
        var p = h.absolutePos(new BlockPos(3, 2, 3));
        var lamp = p.east();
        level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(p, Blocks.REPEATER.defaultBlockState()
            .setValue(RepeaterBlock.FACING, Direction.WEST).setValue(RepeaterBlock.DELAY, 4));
        level.setBlockAndUpdate(p.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        h.runAfterDelay(6, () -> h.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Early signal"));
        h.runAfterDelay(10, () -> {
            h.assertTrue(level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Signal lost");
            level.removeBlock(p.west(), false);
        });
        h.runAfterDelay(24, () -> {
            h.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Lamp stayed on");
            h.succeed();
        });
    }
}
