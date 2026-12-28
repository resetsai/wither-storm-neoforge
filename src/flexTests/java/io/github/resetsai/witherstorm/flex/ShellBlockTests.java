package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ShellBlockTests {
    @GameTest(template = "joint", timeoutTicks = 400)
    public static void harvestShell(GameTestHelper h) {
        new RigFixture(h, 64) {
            final ServerPlayer player = PlayerFixture.make(world, "ShellMiner");
            final BlockPos local = new BlockPos(10, 1, 2);
            final BlockPos at = origin.offset(local);
            final int[] levels = {0, 6, 14, 0};
            final List<Block> materials = List.of(ShellBlocks.PLATE.get(), ShellBlocks.VEIN.get(), ShellBlocks.NODE.get(), ShellBlocks.STORM.get());
            int step;

            private ProjectedGrid.Hit look(BlockPos target) {
                var point = access(player).center(target);
                PlayerFixture.look(player, point.add(0, 3, 0), point);
                var hit = Aim.pick(player, rig.projected());
                h.assertTrue(hit != null && hit.pos().equals(target) && hit.face() == Direction.UP, "wrong visible face");
                return hit;
            }

            private List<ItemEntity> drops() {
                return world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor.offset(local)).inflate(3));
            }

            @Override boolean sample() {
                int index = step / 4;
                var block = materials.get(index);
                var state = block.defaultBlockState();
                var ctx = access(player);
                switch (step++ % 4) {
                    case 0 -> {
                        h.assertTrue(grid.isEmptyBlock(at) && grid.setBlockAndUpdate(at, state), "failed to seed shell");
                        h.assertTrue(ShellBlocks.isShell(block) && !ShellBlocks.isShell(Blocks.STONE)
                                && block.asItem() instanceof BlockItem item && item.getBlock() == block
                                && state.getLightEmission(grid, at) == levels[index] && !state.hasBlockEntity()
                                && state.isCollisionShapeFullBlock(grid, at), "wrong material " + block);
                    }
                    case 1 -> {
                        h.assertTrue(rig.connectivity().controlled(local), "shell failed load path " + block);
                        var pick = new ItemStack(Items.STONE_PICKAXE);
                        player.setItemInHand(InteractionHand.MAIN_HAND, pick);
                        h.assertTrue(state.canHarvestBlock(grid, at, player)
                                && BlockEdits.destroy(ctx, look(local), state), "harvest failed " + block);
                        var drops = drops();
                        h.assertTrue(pick.getDamageValue() == 1 && grid.isEmptyBlock(at) && drops.size() == 1
                                && drops.getFirst().getItem().is(block.asItem()) && drops.getFirst().getItem().getCount() == 1
                                && grid.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(2)).isEmpty(),
                                "wrong drop, tool damage or duplicate " + block);
                        var drop = drops.getFirst();
                        drop.setNoPickUpDelay();
                        drop.playerTouch(player);
                        var inventory = player.getInventory();
                        h.assertTrue(drop.isRemoved() && inventory.countItem(block.asItem()) == 1, "failed pickup");
                        inventory.pickSlot(inventory.findSlotMatchingItem(new ItemStack(block)));
                    }
                    case 2 -> {
                        h.assertTrue(BlockEdits.place(ctx, look(local.below()), InteractionHand.MAIN_HAND)
                                && grid.getBlockState(at) == state && player.getInventory().countItem(block.asItem()) == 0,
                                "replant failed " + block);
                    }
                    case 3 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(local) == state && rig.connectivity().controlled(local),
                                "replaced material missing from projection");
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WOODEN_PICKAXE));
                        h.assertTrue(!state.canHarvestBlock(grid, at, player) && BlockEdits.destroy(ctx, look(local), state)
                                && grid.isEmptyBlock(at) && drops().isEmpty(), "wrong tool received loot " + block);
                    }
                }
                if (step < materials.size() * 4) return false;
                LogUtils.getLogger().info("FLEX_SHELL blocks=4 light=0/6/14/0 stoneDrops=4 placed=4 woodDrops=0");
                return true;
            }

            @Override void cleanup() {
                for (var item : drops()) item.discard();
            }
        }.run(380);
    }
}
