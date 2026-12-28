package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.LockCode;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MechanismAccessTests {
    private static final BlockPos LEFT = new BlockPos(3, 1, 3), RIGHT = LEFT.east();
    private static final BlockPos WOOD = new BlockPos(7, 1, 3), IRON = new BlockPos(9, 1, 3);
    private static final int DIRECT = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    public static final class Veto {
        private final UUID id;
        private BlockPos deny;
        private VolumeActionEvent.Operation operation;
        private int count;

        Veto(UUID id) { this.id = id; }

        @SubscribeEvent public void onAction(VolumeActionEvent event) {
            if (id.equals(event.structure) && event.address.equals(deny) && event.operation == operation) {
                event.setCanceled(true);
                count++;
            }
        }
    }

    private static void shift(ServerPlayer actor, ChestMenu menu, int slot) {
        actor.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
                slot, 0, ClickType.QUICK_MOVE, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
    }

    private static int slot(ChestMenu menu, Item item, boolean deposit) {
        for (var slot : menu.slots) if ((slot.index >= 54) == deposit && slot.getItem().is(item)) return slot.index;
        throw new AssertionError("Missing " + item + " deposit=" + deposit);
    }

    @GameTest(template = "joint", timeoutTicks = 460)
    public static void coupledAccess(GameTestHelper h) {
        new RigFixture(h, 54) {
            final ServerPlayer a = PlayerFixture.make(world, "PairA");
            ServerPlayer b = PlayerFixture.make(world, "PairB");
            int frame;
            long sequence;
            ChestMenu first, second;
            Vec3 selected;

            ChestBlockEntity box(BlockPos p) { return (ChestBlockEntity) grid.getBlockEntity(origin.offset(p)); }

            void install() {
                var north = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
                grid.setBlock(origin.offset(LEFT), north.setValue(ChestBlock.TYPE, ChestType.LEFT), DIRECT);
                grid.setBlock(origin.offset(RIGHT), north.setValue(ChestBlock.TYPE, ChestType.RIGHT), DIRECT);
                box(LEFT).setItem(0, new ItemStack(Items.DIAMOND, 3));
                box(RIGHT).setItem(0, new ItemStack(Items.GOLD_INGOT, 5));
                for (var door : new BlockPos[]{WOOD, IRON}) {
                    var east = (door.equals(IRON) ? Blocks.IRON_DOOR : Blocks.OAK_DOOR).defaultBlockState()
                            .setValue(DoorBlock.FACING, Direction.EAST);
                    grid.setBlock(origin.offset(door), east.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), DIRECT);
                    grid.setBlock(origin.offset(door.above()), east.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), DIRECT);
                }
            }

            boolean click(ServerPlayer actor, BlockPos p) {
                var scene = rig.projected();
                boolean door = p.getX() >= WOOD.getX();
                var center = Vec3.atCenterOf(p);
                var eye = door ? new Vec3(p.getX() + 1.5, 2.62, 3.5) : center.add(0, 1.12, -1.35);
                var aim = door ? center.add(-.4, 0, 0) : center.add(0, -.2, 0);
                PlayerFixture.look(actor, scene.map.project(eye), scene.map.project(aim));
                var hit = Aim.pick(actor, scene);
                h.assertTrue(hit != null && hit.pos().equals(p) && actor.containerMenu == actor.inventoryMenu
                        && scene.cells.current(grid, origin), "Invalid target " + p + " at " + frame + " hit=" + hit);
                selected = hit.world();
                return rig.actions.handle(access(actor), new ActionPacket(rig.id(), rig.version(), rig.revision(),
                        ++sequence, ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, hit.face()));
            }

            ChestMenu open(ServerPlayer actor, BlockPos p) {
                h.assertTrue(click(actor, p) && actor.containerMenu instanceof ChestMenu menu && menu.stillValid(actor)
                        && menu.getContainer() instanceof CompoundContainer pair && pair.getContainerSize() == 54
                        && pair.contains(box(LEFT)) && pair.contains(box(RIGHT)), "Wrong inventory at " + frame);
                return (ChestMenu)actor.containerMenu;
            }

            void veto(BlockPos other, VolumeActionEvent.Operation op, Runnable attempt) {
                var listener = new Veto(rig.id());
                listener.deny = origin.offset(other);
                listener.operation = op;
                NeoForge.EVENT_BUS.register(listener);
                try { attempt.run(); } finally { NeoForge.EVENT_BUS.unregister(listener); }
                h.assertTrue(listener.count > 0, "Protection not consulted for " + other + " " + op);
            }

            void replaceEmpty(BlockPos p) {
                var old = box(p);
                h.assertTrue(old.isEmpty(), "Test replacement would scatter items");
                var state = old.getBlockState();
                grid.setBlock(origin.offset(p), Blocks.AIR.defaultBlockState(), DIRECT);
                grid.setBlock(origin.offset(p), state, DIRECT);
                h.assertTrue(old.isRemoved() && old != box(p), "Replacement fixture failed");
            }

            int count(Item item) {
                return box(LEFT).countItem(item) + box(RIGHT).countItem(item)
                        + a.getInventory().countItem(item) + b.getInventory().countItem(item);
            }

            @Override boolean sample() {
                switch (++frame) {
                    case 1 -> install();
                    case 3 -> {
                        first = open(a, LEFT);
                        second = open(b, RIGHT);
                        rig.setTarget("bend", 14);
                    }
                    case 8 -> {
                        h.assertTrue(first.stillValid(a) && second.stillValid(b) && !first.stillValid(b)
                                && rig.pose().yaw() > 1, "Broken user binding in motion");
                        int diamond = slot(first, Items.DIAMOND, false);
                        h.assertTrue(diamond == slot(second, Items.DIAMOND, false), "Slot order depended on clicked half");
                        shift(a, first, diamond);
                        shift(b, second, diamond);
                        h.assertTrue(a.getInventory().countItem(Items.DIAMOND) == 3 && box(LEFT).isEmpty(),
                                "Duplicate or lost withdrawal");
                        veto(RIGHT, VolumeActionEvent.Operation.KEEP_OPEN, () -> {
                            h.assertTrue(!first.stillValid(a), "Ignored partner veto");
                            shift(a, first, slot(first, Items.GOLD_INGOT, false));
                            h.assertTrue(box(RIGHT).countItem(Items.GOLD_INGOT) == 5, "Expired transfer succeeded");
                        });
                        a.closeContainer();
                        b.closeContainer();
                    }
                    case 12 -> {
                        veto(RIGHT, VolumeActionEvent.Operation.OPEN, () -> h.assertTrue(!click(a, LEFT), "Partner OPEN"));
                        veto(LEFT, VolumeActionEvent.Operation.USE, () -> h.assertTrue(!click(b, RIGHT), "Partner USE"));
                    }
                    case 16 -> {
                        first = open(a, LEFT);
                        grid.setBlockAndUpdate(origin.offset(RIGHT.above()), Blocks.STONE.defaultBlockState());
                        h.assertTrue(!first.stillValid(a), "Covered partner left the menu valid");
                        a.closeContainer();
                    }
                    case 20 -> {
                        h.assertTrue(!click(a, LEFT), "Partner lid was blocked");
                        grid.removeBlock(origin.offset(RIGHT.above()), false);
                    }
                    case 21 -> {
                        var original = box(RIGHT).saveCustomOnly(grid.registryAccess());
                        var locked = original.copy();
                        new LockCode("paired-access-test").addToTag(locked);
                        box(RIGHT).loadCustomOnly(locked, grid.registryAccess());
                        try {
                            h.assertTrue(!box(RIGHT).canOpen(b) && !click(b, LEFT), "Ignored opposite lock");
                        } finally {
                            box(RIGHT).loadCustomOnly(original, grid.registryAccess());
                        }
                    }
                    case 24 -> {
                        second = open(b, RIGHT);
                        replaceEmpty(LEFT);
                        h.assertTrue(!second.stillValid(b), "Left identity was ignored");
                        shift(b, second, slot(second, Items.GOLD_INGOT, false));
                        h.assertTrue(box(RIGHT).countItem(Items.GOLD_INGOT) == 5, "Replaced partner allowed transfer");
                        b.closeContainer();
                    }
                    case 28 -> {
                        first = open(a, LEFT);
                        shift(a, first, slot(first, Items.GOLD_INGOT, false));
                        replaceEmpty(RIGHT);
                        h.assertTrue(!first.stillValid(a), "Right identity was ignored");
                        a.closeContainer();
                    }
                    case 32 -> {
                        first = open(a, LEFT);
                        var scene = rig.projected();
                        Vec3 north = scene.map.project(3.5, 1.7, 2).subtract(scene.map.project(3.5, 1.7, 3)).normalize();
                        Vec3 eye = selected.add(north.scale(5.1)).add(0, .88, 0);
                        PlayerFixture.look(a, eye, selected);
                        double limit = a.blockInteractionRange() + 1;
                        h.assertTrue(eye.distanceTo(selected) < limit && eye.distanceTo(access(a).center(RIGHT)) > limit
                                && !first.stillValid(a), "Partner-only range guard");
                        a.closeContainer();
                        second = open(b, RIGHT);
                        b.disconnect();
                        h.assertTrue(!second.stillValid(b), "Disconnected player retained menu");
                        b.closeContainer();
                        b = PlayerFixture.connect(world, b.getGameProfile());
                        h.assertTrue(!second.stillValid(b), "Same UUID inherited stale menu");
                    }
                    case 36 -> {
                        second = open(b, RIGHT);
                        rig.sleep();
                        h.assertTrue(!second.stillValid(b), "Released lease remained valid");
                        rig.resume();
                    }
                    case 37 -> {
                        h.assertTrue(!second.stillValid(b), "Old lease was revived");
                        b.closeContainer();
                    }
                    case 41 -> {
                        first = open(a, LEFT);
                        second = open(b, RIGHT);
                        shift(a, first, slot(first, Items.DIAMOND, true));
                        shift(a, first, slot(first, Items.GOLD_INGOT, true));
                        h.assertTrue(second.getContainer().countItem(Items.DIAMOND) == 3
                                && second.getContainer().countItem(Items.GOLD_INGOT) == 5, "Fresh menu did not share slots");
                        a.closeContainer();
                        b.closeContainer();
                    }
                    case 45 -> {
                        veto(WOOD.above(), VolumeActionEvent.Operation.USE, () -> h.assertTrue(!click(a, WOOD), "Upper veto"));
                        veto(WOOD, VolumeActionEvent.Operation.USE, () -> h.assertTrue(!click(b, WOOD.above()), "Lower veto"));
                    }
                    case 49 -> {
                        h.assertTrue(!click(a, IRON) && !grid.getBlockState(origin.offset(IRON)).getValue(DoorBlock.OPEN)
                                && !grid.getBlockState(origin.offset(WOOD)).getValue(DoorBlock.OPEN), "Door bypass");
                        grid.setBlock(origin.offset(WOOD.above()), Blocks.AIR.defaultBlockState(), DIRECT);
                        grid.setBlock(origin.offset(RIGHT), box(RIGHT).getBlockState()
                                .setValue(ChestBlock.FACING, Direction.SOUTH), DIRECT);
                    }
                    case 53 -> {
                        h.assertTrue(!click(a, LEFT) && !click(b, WOOD), "Malformed pair accepted");
                        LogUtils.getLogger().info("MECH_ACCESS slots=54 users=2 sameSlot=once veto=USE/OPEN/KEEP_OPEN "
                                + "range=partner covered=denied lock=denied replaced=both sameUUID=denied lease=expired "
                                + "items=3+5 doorVeto=both iron=denied malformed=denied");
                        return true;
                    }
                }
                h.assertTrue(count(Items.DIAMOND) == 3 && count(Items.GOLD_INGOT) == 5, "Inventory mismatch at " + frame);
                return false;
            }

            @Override void cleanup() {
                if (a.containerMenu != a.inventoryMenu) a.closeContainer();
                if (b.containerMenu != b.inventoryMenu) b.closeContainer();
            }
        }.run(435);
    }
}
