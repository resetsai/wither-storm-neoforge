package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BuildMechanismTests {
    public static final class Hooks {
        private final RigFixture fixture;
        private final ServerPlayer player;
        int denied, multi, strokes, stopped;
        boolean veto;
        BlockPos forbidden;

        Hooks(RigFixture fixture, ServerPlayer player) {
            this.fixture = fixture;
            this.player = player;
        }

        @SubscribeEvent public void permit(VolumeActionEvent e) {
            if (e.player == player && forbidden != null && e.address.equals(fixture.origin.offset(forbidden))) {
                denied++;
                e.setCanceled(true);
            }
        }

        @SubscribeEvent public void placed(BlockEvent.EntityMultiPlaceEvent e) {
            if (e.getEntity() == player && veto) {
                multi++;
                e.setCanceled(true);
            }
        }

        @SubscribeEvent public void stroke(PistonEvent.Pre e) {
            if (e.getLevel() == fixture.grid && fixture.rig.contains(e.getPos().subtract(fixture.origin))) {
                strokes++;
                if (!PistonLimits.allowed(e, fixture.grid, fixture.rig)) {
                    stopped++;
                    e.setCanceled(true);
                }
            }
        }
    }

    private abstract static class Builder extends RigFixture {
        final ServerPlayer player = PlayerFixture.make(world, "Builder");
        final Hooks hooks = new Hooks(this, player);
        int tick;
        Builder(GameTestHelper h, int index) { super(h, index); }

        void hold(ItemStack stack) { player.setItemInHand(InteractionHand.MAIN_HAND, stack); }
        BlockState state(BlockPos p) { return grid.getBlockState(origin.offset(p)); }
        void set(BlockPos p, BlockState value) { grid.setBlockAndUpdate(origin.offset(p), value); }
        ChestBlockEntity box(BlockPos p) { return (ChestBlockEntity)grid.getBlockEntity(origin.offset(p)); }

        boolean act(BlockPos p, boolean mine, boolean piston) {
            var scene = rig.projected();
            var center = Vec3.atCenterOf(p);
            var point = mine || p.getY() == 1 ? center : center.add(0, .49, 0);
            var eye = scene.map.project(center.x, 2.62, center.z - (piston ? 0 : 2.1));
            if (piston) {
                var east = scene.map.project(center.add(.5,0,0)).subtract(scene.map.project(center.add(-.5,0,0)));
                eye = eye.add(east.normalize().scale(2.65));
            }
            PlayerFixture.look(player, eye, scene.map.project(point));
            player.setOnGround(true);
            var hit = Aim.pick(player, scene);
            h.assertTrue(hit != null && hit.pos().equals(p) && (p.getY() != 0 || hit.face() == Direction.UP),
                    "Unexpected surface at tick " + tick + " wanted " + p + " hit=" + hit);
            return rig.actions.handle(access(player), new ActionPacket(rig.id(), rig.version(), rig.revision(), tick,
                    mine ? ActionPacket.Kind.MINE : ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, hit.face()));
        }

        int drops(Item item) {
            return world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20, 120, 20)).stream()
                    .filter(e -> e.getItem().is(item)).mapToInt(e -> e.getItem().getCount()).sum();
        }

        @Override boolean sample() {
            if (++tick == 1) {
                NeoForge.EVENT_BUS.register(hooks);
                rig.setTarget("bend", 22);
            }
            return step();
        }
        abstract boolean step();
        @Override void cleanup() {
            NeoForge.EVENT_BUS.unregister(hooks);
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            for (var item : world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20, 120, 20))) item.discard();
        }
    }

    @GameTest(template = "joint", timeoutTicks = 570)
    public static void buildAndHarvest(GameTestHelper h) {
        new Builder(h, 57) {
            final BlockPos left = new BlockPos(3, 1, 3), right = left.east(), door = new BlockPos(7, 1, 3);
            final ItemStack chests = new ItemStack(Items.CHEST, 2), doors = new ItemStack(Items.OAK_DOOR, 2);
            ChestBlockEntity original;
            int mined, doorDrops;

            @Override boolean step() {
                switch (tick) {
                    case 2 -> {
                        hold(chests);
                        h.assertTrue(act(left.below(), false, false) && chests.getCount() == 1, "First chest failed");
                        original = box(left);
                        original.setItem(0, new ItemStack(Items.DIAMOND, 3));
                    }
                    case 6, 10, 14 -> {
                        hooks.forbidden = tick == 6 ? left : null;
                        hooks.veto = tick == 10;
                        if (tick == 14) {
                            var tag = new CompoundTag();
                            tag.putString("id", "minecraft:chest");
                            var patched = chests.copy();
                            patched.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(tag));
                            hold(patched);
                        }
                        h.assertTrue(!act(right.below(), false, false) && state(right).isAir()
                                && state(left).getValue(ChestBlock.TYPE) == ChestType.SINGLE && box(left) == original
                                && original.countItem(Items.DIAMOND) == 3 && player.getMainHandItem().getCount() == 1,
                                "Rejected merge changed a chest at " + tick);
                        hooks.forbidden = null;
                        hooks.veto = false;
                    }
                    case 18 -> {
                        hold(chests);
                        h.assertTrue(act(right.below(), false, false) && chests.isEmpty() && box(left) == original
                                && state(left).getValue(ChestBlock.TYPE) == ChestType.LEFT
                                && state(right).getValue(ChestBlock.TYPE) == ChestType.RIGHT, "Failed double chest placement");
                        box(right).setItem(0, new ItemStack(Items.GOLD_INGOT, 2));
                    }
                    case 22 -> {
                        h.assertTrue(act(right, false, false) && player.containerMenu instanceof ChestMenu menu
                                && menu.getContainer().getContainerSize() == 54, "Merged inventory did not open");
                        player.closeContainer();
                        set(door.above(), Blocks.STONE.defaultBlockState());
                        hold(doors);
                    }
                    case 26, 30, 34 -> {
                        hooks.forbidden = tick == 30 ? door.above() : null;
                        hooks.veto = tick == 34;
                        h.assertTrue(!act(door.below(), false, false) && state(door).isAir() && doors.getCount() == 2
                                && (tick == 26 ? state(door.above()).is(Blocks.STONE) : state(door.above()).isAir()),
                                "Rejected door changed the grid at " + tick);
                        if (tick == 26) set(door.above(), Blocks.AIR.defaultBlockState());
                        hooks.forbidden = null;
                        hooks.veto = false;
                    }
                    case 38, 84 -> {
                        hold(doors);
                        h.assertTrue(act(door.below(), false, false) && doors.getCount() == (tick == 38 ? 1 : 0)
                                && state(door).getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                                && state(door.above()).getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER,
                                "Door placement failed at " + tick);
                        hold(new ItemStack(Items.DIAMOND_AXE));
                    }
                    case 80, 126 -> {
                        h.assertTrue(state(door).isAir() && state(door.above()).isAir()
                                && doorDrops == (tick == 80 ? 1 : 2), "Wrong door drops at " + tick);
                    }
                    case 170 -> {
                        h.assertTrue(mined == 3 && state(right).isAir() && box(left) == original
                                && state(left).getValue(ChestBlock.TYPE) == ChestType.SINGLE
                                && original.countItem(Items.DIAMOND) == 3 && drops(Items.DIAMOND) == 0
                                && drops(Items.CHEST) == 1 && drops(Items.GOLD_INGOT) == 2, "Inventory loss on split");
                        h.assertTrue(hooks.denied == 4 && hooks.multi == 2 && rig.pose().yaw() > 15,
                                "Veto or motion not exercised");
                        LogUtils.getLogger().info("BUILD_PAIR yaw={} doors=2 drops=2 chest=54->27 diamonds=3 goldDrops=2 "
                                + "nbt=denied veto={} multi={}", rig.pose().yaw(), hooks.denied, hooks.multi);
                        return true;
                    }
                }
                if (tick == 40) hooks.forbidden = door;
                if (tick == 128) hooks.forbidden = left;
                if (((tick >= 40 && tick < 80) || (tick >= 86 && tick < 126)) && !state(door).isAir()
                        && act(tick < 80 ? door.above() : door, true, false)) {
                    mined++;
                    h.assertTrue(drops(Items.OAK_DOOR) == 1, "Door drop not unique");
                    doorDrops++;
                    for (var item : world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(3, 10, 10).expandTowards(12, 0, 0)))
                        if (item.getItem().is(Items.OAK_DOOR)) item.discard();
                }
                if (tick >= 128 && tick < 170 && !state(right).isAir() && act(right, true, false)) mined++;
                if (hooks.forbidden != null && hooks.denied == (tick < 128 ? 3 : 4)) {
                    h.assertTrue(!state(hooks.forbidden).isAir() && player.getMainHandItem().getDamageValue() == (tick < 128 ? 0 : 1)
                            && (tick < 128 ? state(door.above()).is(Blocks.OAK_DOOR) : box(right).countItem(Items.GOLD_INGOT) == 2),
                            "Denied break damaged a partner");
                    hooks.forbidden = null;
                }
                return false;
            }
        }.run(550);
    }

    @GameTest(template = "joint", timeoutTicks = 440)
    public static void boundedPistons(GameTestHelper h) {
        new Builder(h, 58) {
            final BlockPos normal = new BlockPos(2, 1, 3), sticky = new BlockPos(6, 1, 3);
            final BlockPos edge = new BlockPos(11, 1, 3);

            void place(BlockPos local, Item item, boolean orient) {
                var stack = new ItemStack(item);
                hold(stack);
                h.assertTrue(act(local.below(), false, orient) && stack.isEmpty(), "Placement failed " + local);
                if (orient) h.assertTrue(state(local).getValue(PistonBaseBlock.FACING) == Direction.EAST,
                        "Wrong piston direction " + state(local));
            }

            @Override boolean step() {
                switch (tick) {
                    case 3 -> place(normal, Items.PISTON, true);
                    case 7 -> place(sticky, Items.STICKY_PISTON, true);
                    case 11 -> place(normal.east(), Items.STONE, false);
                    case 15 -> place(sticky.east(), Items.STONE, false);
                    case 17 -> {
                        set(normal.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                        set(sticky.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    }
                    case 24 -> {
                        for (var base : new BlockPos[]{normal,sticky}) {
                            h.assertTrue(state(base).getValue(PistonBaseBlock.EXTENDED)
                                    && state(base.east(2)).is(Blocks.STONE), "No extension at " + base);
                            set(base.above(), Blocks.AIR.defaultBlockState());
                        }
                    }
                    case 32 -> {
                        h.assertTrue(state(normal.east()).isAir() && state(normal.east(2)).is(Blocks.STONE)
                                && state(sticky.east()).is(Blocks.STONE) && state(sticky.east(2)).isAir()
                                && hooks.strokes >= 4 && hooks.stopped == 0, "Incorrect piston return");
                        place(edge, Items.PISTON, true);
                        for (int i = 1; i <= 3; i++) set(edge.east(i), Blocks.STONE.defaultBlockState());
                        set(edge.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    }
                    case 40 -> {
                        h.assertTrue(!state(edge).getValue(PistonBaseBlock.EXTENDED) && state(edge.east(4)).isAir()
                                && hooks.stopped > 0, "Pushed through the boundary");
                        for (int i = 1; i <= 3; i++) h.assertTrue(state(edge.east(i)).is(Blocks.STONE), "Lost payload");
                        set(edge.above(), Blocks.AIR.defaultBlockState());
                        set(edge.east().below(), Blocks.STONE.defaultBlockState());
                        set(edge.east(), Blocks.REDSTONE_WIRE.defaultBlockState());
                    }
                    case 43 -> set(edge.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    case 50 -> {
                        h.assertTrue(hooks.stopped >= 2 && state(edge.east()).is(Blocks.REDSTONE_WIRE)
                                && !state(edge).getValue(PistonBaseBlock.EXTENDED), "Piston destroyed wiring");
                        set(edge.east(3).north().below(), Blocks.STONE.defaultBlockState());
                    }
                    case 54 -> {
                        var outside = edge.east(3).north();
                        hold(new ItemStack(Items.PISTON));
                        h.assertTrue(!act(outside.below(), false, true) && state(outside).isAir()
                                && player.getMainHandItem().getCount() == 1, "Placed outward-facing piston at volume end");
                        LogUtils.getLogger().info("BUILD_PISTON yaw={} lanes=3->4,7->8 orientation=east "
                                + "sticky=pulled normal=left boundary=denied fragile=denied", rig.pose().yaw());
                        return true;
                    }
                }
                return false;
            }
        }.run(420);
    }
}
