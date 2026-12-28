package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class PulseCoreTests {
    private static final BlockPos SOCKET = new BlockPos(16, 4, 4);
    private static final BlockPos CHEST = new BlockPos(8, 1, 4);

    @GameTest(template = "joint")
    public static void pulseCorePolicy(GameTestHelper h) {
        var option = new PulseCore();
        var tag = new CompoundTag();
        option.read(tag, true);
        h.assertTrue(!option.enabled(), "Old saves must not require a core");
        option.configure(true, true);
        option.save(tag);
        var copy = new PulseCore();
        copy.read(tag, false);
        h.assertTrue(!copy.enabled(), "Unexpected short rig option");
        try {
            copy.configure(false, true);
            h.fail("Short rig accepted a missing socket");
        } catch (IllegalStateException expected) { }
        copy.read(tag, true);
        h.assertTrue(copy.enabled(), "Core option lost");
        var node = ShellBlocks.NODE.get().defaultBlockState();
        // Keep a second crystal, a full drive path and the same socket position in every case.
        for (int i = 0; i < 4; i++) {
            int variant = i;
            var cells = CellGrid.of(Workshop.MIN, Workshop.ARM_MAX, p -> {
                if (p.equals(SOCKET)) return switch (variant) {
                    case 0 -> Blocks.AIR.defaultBlockState();
                    case 1 -> Blocks.AMETHYST_BLOCK.defaultBlockState();
                    default -> node;
                };
                if (p.equals(new BlockPos(22, -1, 1))) return node;
                if (p.getY() == 0 && p.getZ() == 2 || p.getX() == 16 && p.getY() == 0 && p.getZ() == 3
                        || variant != 2 && p.getX() == 16 && p.getZ() == 4 && p.getY() >= 0 && p.getY() < 4)
                    return Blocks.STONE.defaultBlockState();
                return Blocks.AIR.defaultBlockState();
            });
            var links = Connectivity.analyze(cells, true);
            h.assertTrue(links.driveable() && (copy.denial(cells, links) == null) == (variant == 3),
                    "Unexpected vote for core variant " + variant);
        }
        copy.configure(true, false);
        copy.save(tag);
        option.read(tag, true);
        h.assertTrue(!option.enabled(), "Disabling must survive reload");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 630)
    public static void pulseCoreRepair(GameTestHelper h) {
        new RigFixture(h, 72, true) {
            final ServerPlayer miner = PlayerFixture.make(world, "CoreRepair");
            final ServerPlayer keeper = PlayerFixture.make(world, "CoreOperator");
            final BlockPos at = origin.offset(SOCKET);
            final BlockPos box = origin.offset(CHEST);
            final ItemStack pick = new ItemStack(Items.STONE_PICKAXE);
            ItemEntity held;
            Vec3 stopped;
            Lattice previous;
            int age, broken, resumed;
            long sequence;
            Object lease;

            private boolean act(ServerPlayer player, BlockPos p, Direction side, ActionPacket.Kind action) {
                var hit = Aim.pick(player, rig.projected());
                h.assertTrue(hit != null && hit.pos().equals(p) && hit.face() == side,
                        "Unreachable surface " + p + " expected " + side + ", got " + hit);
                return rig.actions.handle(access(player), new ActionPacket(rig.id(), rig.version(), rig.revision(),
                        ++sequence, action, InteractionHand.MAIN_HAND, p, side));
            }

            private void look(ServerPlayer player, double x, double y, double z) {
                var map = rig.projected().map;
                PlayerFixture.look(player, map.project(x, 2.62, 2.5), map.project(x, y, z));
                player.setOnGround(true);
            }

            private void grip() {
                var scene = rig.projected();
                var seat = new GripSeat(new BlockPos(42, 0, 3), new BlockPos(42, 1, 4), .5);
                var site = scene.map.project(42.5, 1, 3.875);
                held = new ItemEntity(world, site.x, site.y, site.z, new ItemStack(Items.COAL, 4), 0, 0, 0);
                var correction = seat.displacement(scene, held.getBoundingBox());
                h.assertTrue(correction != null, "Could not seat the held item");
                held.setPos(site.add(correction));
                h.assertTrue(world.addFreshEntity(held), "Missing item");
                rig.grip.take(rig, world);
            }

            private void harvest() {
                var node = ShellBlocks.NODE.get();
                var center = access(miner).center(SOCKET);
                var drops = world.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(center, 4, 4, 4),
                        e -> e.getItem().is(node.asItem()));
                h.assertTrue(grid.isEmptyBlock(at) && pick.getDamageValue() == 1 && drops.size() == 1
                        && drops.getFirst().getItem().getCount() == 1, "Core yield");
                var drop = drops.getFirst();
                drop.setNoPickUpDelay();
                drop.playerTouch(miner);
                var inventory = miner.getInventory();
                h.assertTrue(drop.isRemoved() && inventory.countItem(node.asItem()) == 1, "Missing pickup");
                inventory.pickSlot(inventory.findSlotMatchingItem(new ItemStack(node)));
            }

            private void checkStopped(Vec3 tip) {
                h.assertTrue(rig.active() && rig.obstacle() != null && rig.controlCount() == 0
                        && rig.connectivity().driveable() && !rig.grip.holding() && tip.distanceTo(stopped) < 1e-6,
                        "Unsafe or moving shutdown " + rig.status());
                h.assertTrue(rig.core.enabled() && rig.projected().cells.getBlockState(SOCKET).isAir()
                        && !new SurfaceMotion(rig.projected()).intersects(AABB.ofSize(access(miner).center(SOCKET),
                        .35, .35, .35)), "Missing socket still collides");
            }

            @Override boolean sample() {
                age++;
                var node = ShellBlocks.NODE.get();
                var map = rig.projected().map;
                var tip = map.project(42.5, 1, 3.875);
                if (age == 1) {
                    h.assertTrue(!rig.core.enabled() && grid.getBlockState(at).is(node), "Initial core changed");
                    // Occupy the first slot deliberately. Delivery must work with a nonempty destination.
                    ((Container) grid.getBlockEntity(box)).setItem(0, new ItemStack(Items.COPPER_INGOT));
                    rig.setCore(true);
                    rig.setTarget("bend", 32);
                    miner.setItemInHand(InteractionHand.MAIN_HAND, pick);
                }
                if (age < 18) return false;
                if (age == 18) {
                    look(keeper, 8.5, 1.4, 4.5);
                    h.assertTrue(act(keeper, CHEST, Direction.NORTH, ActionPacket.Kind.USE), "Opening workshop chest");
                    lease = rig.activation();
                    grip();
                }
                if (broken == 0) {
                    h.assertTrue(age < 46 && rig.obstacle() == null && rig.grip.holding(),
                            "Core could not be mined in motion " + rig.status());
                    look(miner, 16.5, 4.5, 4.02);
                    if (act(miner, SOCKET, Direction.NORTH, ActionPacket.Kind.MINE)) {
                        harvest();
                        stopped = tip;
                        broken = age;
                    }
                    return false;
                }
                int pause = age - broken;
                if (resumed == 0) {
                    checkStopped(tip);
                    if (pause == 1) {
                        h.assertTrue(held.isAlive() && held.getItem().getCount() == 4 && !held.isNoGravity(),
                                "Lost item on release");
                        try { rig.setTarget("bend", -12); h.fail("Unpowered drive accepted"); }
                        catch (IllegalStateException expected) { }
                        try { rig.grip.take(rig, world); h.fail("Unpowered grip accepted"); }
                        catch (IllegalStateException expected) { }
                        ((Container) grid.getBlockEntity(origin.offset(3, 1, 4))).setItem(0, new ItemStack(Items.DIAMOND));
                    }
                    if (pause <= 48) {
                        h.assertTrue(lease == rig.activation() && keeper.containerMenu instanceof ChestMenu
                                && keeper.containerMenu.stillValid(keeper), "Core loss invalidated an open menu");
                        if (pause < 48) return false;
                        var output = ((ChestMenu) keeper.containerMenu).getContainer();
                        h.assertTrue(output == grid.getBlockEntity(box) && output.countItem(Items.DIAMOND) == 1
                                && output.countItem(Items.COPPER_INGOT) == 1, "Missing delivery or overwritten cargo");
                        for (int x = 3; x <= 7; x++) {
                            var hopper = (Container) grid.getBlockEntity(origin.offset(x, 1, 4));
                            h.assertTrue(hopper.countItem(Items.DIAMOND) == 0, "Diamond left in hopper " + x);
                        }
                        keeper.closeContainer();
                        var saved = rig.save(new CompoundTag(), world.registryAccess());
                        rig.release();
                        rig = FlexRig.read(saved, world.registryAccess());
                        return false;
                    }
                    h.assertTrue(lease != rig.activation() && grid.isEmptyBlock(at)
                            && ((Container)grid.getBlockEntity(box)).countItem(Items.DIAMOND) == 1, "Bad reload");
                    look(miner, 16.5, 5.01, 4.5);
                    h.assertTrue(act(miner, SOCKET.above(), Direction.DOWN, ActionPacket.Kind.USE)
                            && grid.getBlockState(at).is(node) && miner.getInventory().countItem(node.asItem()) == 0,
                            "Could not restore the harvested core");
                    previous = map;
                    resumed = age;
                    return false;
                }
                h.assertTrue(previous.withinStep(map, .221), "Pose jumped on recovery");
                previous = map;
                int after = age - resumed;
                if (after == 14) {
                    h.assertTrue(rig.obstacle() == null && rig.controlCount() > 0 && tip.distanceTo(stopped) > .3,
                            "No motion after repair");
                    grid.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
                }
                if (after == 15) {
                    h.assertTrue(rig.obstacle() != null && rig.controlCount() == 0, "Wrong material powered the arm");
                    rig.setCore(false);
                }
                if (after == 16) {
                    h.assertTrue(rig.obstacle() == null && rig.controlCount() > 0, "Override did not restore drive");
                    rig.setCore(true);
                }
                if (after < 17) return false;
                h.assertTrue(rig.controlCount() == 0 && rig.obstacle() != null, "Unchanged snapshot ignored core toggle");
                LogUtils.getLogger().info("FLEX_PULSE_CORE socket=16,4,4 mined={} pause=48 reload=ok "
                        + "grip=released hopper=1 menu=valid restored=1 off=ok on=stopped", broken);
                return true;
            }

            @Override void cleanup() {
                if (keeper.containerMenu != keeper.inventoryMenu) keeper.closeContainer();
                if (held != null) held.discard();
                // Remove the test ladders before their supporting wall can shed drops into the next run.
                if (age > 0) for (int y = 1; y <= 6; y++) for (int z = 2; z <= 3; z++)
                    grid.removeBlock(origin.offset(1, y, z), false);
            }
        }.run(590);
    }
}
