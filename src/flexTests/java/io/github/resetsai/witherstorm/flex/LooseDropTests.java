package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LooseDropTests {
    public static final class Veto {
        private final UUID item;
        private final ServerLevel destination;
        int mode, offers, joins;

        Veto(ItemEntity item, ServerLevel destination) {
            this.item = item.getUUID();
            this.destination = destination;
        }

        @SubscribeEvent public void offer(LooseDrops.Offer e) {
            if (!item.equals(e.item)) return;
            offers++;
            if (mode == 0) e.setCanceled(true);
        }

        @SubscribeEvent public void join(EntityJoinLevelEvent e) {
            if (e.getLevel() != destination || !item.equals(e.getEntity().getUUID())) return;
            joins++;
            if (mode == 1) e.setCanceled(true);
            if (mode == 2) e.getEntity().setPos(e.getEntity().position().add(0, 1, 0));
        }
    }

    @GameTest(template = "joint", timeoutTicks = 440)
    public static void passiveLever(GameTestHelper h) {
        new RigFixture(h, 66) {
            final ServerPlayer player = PlayerFixture.make(world, "LooseObserver");
            final BlockPos local = new BlockPos(10, 1, 2), at = origin.offset(local);
            final BlockPos hopper = origin.offset(10, 1, 3);
            ItemEntity drop, intake;
            ItemStack stack;
            int steps;

            private int transfer() {
                return LooseDrops.transfer(rig, world, grid, List.of(player));
            }

            private void retained(String reason) {
                // A reused test End can also contain ladder drops from a previous fixture teardown.
                // Assert this drop's identity rather than the number of unrelated eligible entities.
                transfer();
                h.assertTrue(world.getEntity(drop.getUUID()) == null
                        && grid.getEntity(drop.getUUID()) == drop && drop.getItem() == stack && stack.getCount() == 1,
                        "lost or copied drop on " + reason);
            }

            private void seed() {
                grid.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
                grid.setBlockAndUpdate(at.above(), Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
                grid.removeBlock(at, false);
                var found = grid.getEntitiesOfClass(ItemEntity.class, new AABB(at.above()).inflate(1));
                h.assertTrue(found.size() == 1 && found.getFirst().getItem().is(Items.LEVER), "no passive vanilla drop");
                drop = found.getFirst();
                stack = drop.getItem();
                // Remove random scatter from the fixture, preserving vanilla pickup delay and age.
                drop.setPos(Vec3.atBottomCenterOf(at).add(0, .85, 0));
                drop.setDeltaMovement(Vec3.ZERO);
                player.setPos(access(player).center(local).add(0, 2, 0));
                retained("pickup delay");
            }

            private void exercise() {
                h.assertTrue(drop.onGround() && drop.getAge() >= 12, "fixture did not settle");
                h.assertTrue(LooseDrops.transfer(rig, world, grid, List.of()) == 0, "transfer without observer");
                var eye = player.position();
                player.setPos(eye.add(160, 0, 0));
                retained("distant observer");
                player.setPos(eye);
                player.getAbilities().mayBuild = false;
                retained("permission");
                player.getAbilities().mayBuild = true;
                var start = drop.position();
                drop.setPos(Vec3.atBottomCenterOf(origin.offset(15, 1, 2)));
                retained("outside volume");
                drop.setPos(start);
                var wall = BlockPos.containing(access(player).center(local));
                h.assertTrue(world.isEmptyBlock(wall), "unexpected world obstruction");
                world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                try { retained("terrain"); } finally { world.removeBlock(wall, false); }

                var veto = new Veto(drop, world);
                NeoForge.EVENT_BUS.register(veto);
                try {
                    retained("offer veto");
                    veto.mode = 1;
                    retained("join veto");
                    veto.mode = 2;
                    retained("redirected join");
                    h.assertTrue(veto.offers == 3 && veto.joins == 2, "missing veto callbacks " + veto.offers + "/" + veto.joins);
                } finally {
                    NeoForge.EVENT_BUS.unregister(veto);
                }
                int remaining = drop.lifespan - drop.getAge();
                transfer();
                transfer();
                h.assertTrue(grid.getEntity(drop.getUUID()) == null && drop.isRemoved() && drop.getItem().isEmpty(),
                        "failed or repeated transfer");
                var moved = (ItemEntity) world.getEntity(drop.getUUID());
                h.assertTrue(moved != null && moved.getItem() == stack && moved.lifespan - moved.getAge() == remaining
                        && moved.position().distanceTo(rig.projected().map.project(10.5, 1, 2.5)) < .001,
                        "wrong stack, lifetime or destination");
                player.setPos(moved.position());
                moved.playerTouch(player);
                h.assertTrue(moved.isRemoved() && player.getInventory().countItem(Items.LEVER) == 1, "failed pickup");
            }

            @Override boolean sample() {
                switch (++steps) {
                    case 1 -> seed();
                    case 18 -> {
                        exercise();
                        grid.setBlockAndUpdate(hopper.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                        grid.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState());
                        var p = Vec3.atBottomCenterOf(hopper.above());
                        intake = new ItemEntity(grid, p.x, p.y, p.z, new ItemStack(Items.APPLE, 3), 0, 0, 0);
                        h.assertTrue(grid.addFreshEntity(intake), "missing hopper input");
                    }
                    case 37 -> {
                        transfer();
                        h.assertTrue(!grid.getBlockState(hopper).getValue(HopperBlock.ENABLED) && intake.onGround()
                                && intake.isAlive() && world.getEntity(intake.getUUID()) == null, "stole locked hopper input");
                        grid.removeBlock(hopper.east(), false);
                    }
                    case 49 -> {
                        h.assertTrue(intake.isRemoved() && world.getEntity(intake.getUUID()) == null
                                && ((Container) grid.getBlockEntity(hopper)).countItem(Items.APPLE) == 3,
                                "hopper did not receive intact input");
                        LogUtils.getLogger().info("FLEX_LOOSE_OK lever=1 veto=offer,join,redirect hopper=3 duplicates=0");
                        return true;
                    }
                }
                return false;
            }

            @Override void cleanup() {
                for (var item : new ItemEntity[]{drop, intake}) if (item != null) {
                    if (world.getEntity(item.getUUID()) instanceof ItemEntity moved) moved.discard();
                    if (item.isAlive()) item.discard();
                }
            }
        }.run(420);
    }
}
