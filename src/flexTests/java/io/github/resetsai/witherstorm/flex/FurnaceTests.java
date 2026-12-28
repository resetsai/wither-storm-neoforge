package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.LockCode;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class FurnaceTests {
    public static final class Veto {
        final ServerPlayer player;
        VolumeActionEvent.Operation deny;
        int denied;

        Veto(ServerPlayer player) { this.player = player; }

        @SubscribeEvent public void permit(VolumeActionEvent event) {
            if (event.player == player && event.operation == deny) {
                event.setCanceled(true);
                denied++;
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 780)
    public static void takeFurnaceResult(GameTestHelper h) { new Trial(h, 90, false, true).run(740); }

    @GameTest(template = "joint", timeoutTicks = 780)
    public static void dismantleFullFurnace(GameTestHelper h) { new Trial(h, 91, false, false).run(740); }

    @GameTest(template = "joint", timeoutTicks = 780)
    public static void takeMovingFurnaceResult(GameTestHelper h) { new Trial(h, 92, true, true).run(740); }

    @GameTest(template = "joint", timeoutTicks = 780)
    public static void dismantleMovingFurnace(GameTestHelper h) { new Trial(h, 93, true, false).run(740); }

    private static final class Trial extends RigFixture {
        final BlockPos oven = new BlockPos(4, 1, 3), top = oven.above(), ore = top.west(), fuel = oven.east();
        final ServerPlayer a = PlayerFixture.make(world, "SmelterA"), b = PlayerFixture.make(world, "SmelterB");
        // Unlike chest menus, furnace counters require NeoForge's channel attribute lookup.
        final EmbeddedChannel channelA = new EmbeddedChannel(a.connection.getConnection());
        final EmbeddedChannel channelB = new EmbeddedChannel(b.connection.getConnection());
        final Veto hook = new Veto(a);
        final boolean moving, take;
        final AABB room = new AABB(anchor).inflate(20, 40, 20);
        final AABB storage = new AABB(origin).inflate(16);
        FurnaceBlockEntity original;
        FurnaceMenu first, second;
        int tick, done, burning;
        long sequence;
        double minYaw, maxYaw;
        float previous;

        Trial(GameTestHelper h, int index, boolean moving, boolean take) {
            super(h, index);
            this.moving = moving;
            this.take = take;
        }

        boolean act(ServerPlayer actor, BlockPos p, Vec3 eye, Vec3 point, Direction face, boolean dig) {
            var scene = rig.projected();
            PlayerFixture.look(actor, scene.map.project(eye), scene.map.project(point));
            actor.setOnGround(true);
            var hit = Aim.pick(actor, scene);
            h.assertTrue(hit != null && hit.pos().equals(p) && hit.face() == face,
                    "Bad aim " + p + " expected=" + face + " hit=" + hit + " tick=" + tick);
            return rig.actions.handle(access(actor), new ActionPacket(rig.id(), rig.version(), rig.revision(), ++sequence,
                    dig ? ActionPacket.Kind.MINE : ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, face));
        }

        boolean front(ServerPlayer actor, BlockPos p, boolean dig) {
            var target = Vec3.atCenterOf(p);
            return act(actor, p, new Vec3(target.x, 2.62, 1.65), target, Direction.NORTH, dig);
        }

        void place(BlockPos p, Direction face, Vec3 eye) {
            var stack = a.getMainHandItem();
            int before = stack.getCount();
            a.setShiftKeyDown(true);
            try {
                h.assertTrue(act(a, p, eye, Vec3.atCenterOf(p).add(Vec3.atLowerCornerOf(face.getNormal()).scale(.49)),
                        face, false) && stack.getCount() == before - 1, "Placement failed at " + p + " face=" + face);
            } finally { a.setShiftKeyDown(false); }
        }

        void shift(ServerPlayer actor, AbstractContainerMenu menu, int slot) {
            actor.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
                    slot, 0, ClickType.QUICK_MOVE, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
        }

        Container at(BlockPos p) { return (Container) grid.getBlockEntity(origin.offset(p)); }

        void load(BlockPos p, Item item, int count) {
            h.assertTrue(front(a, p, false) && a.containerMenu instanceof HopperMenu, "No feed menu " + p);
            a.getInventory().setItem(9, new ItemStack(item, count));
            var slot = a.containerMenu.findSlot(a.getInventory(), 9).orElseThrow();
            shift(a, a.containerMenu, slot);
            h.assertTrue(a.getInventory().countItem(item) == 0 && at(p).countItem(item) == count, "Transfer failed " + p);
            a.closeContainer();
        }

        FurnaceMenu open(ServerPlayer actor) {
            h.assertTrue(front(actor, oven, false) && actor.containerMenu instanceof FurnaceMenu, "No furnace menu");
            var menu = (FurnaceMenu) actor.containerMenu;
            h.assertTrue(menu.stillValid(actor) && !original.stillValid(actor) && menu.getSlot(2) instanceof FurnaceResultSlot,
                    "Unexpected menu or distance check");
            for (int i = 0; i < 3; i++)
                h.assertTrue(menu.getSlot(i).container == original, "Copied furnace container");
            return menu;
        }

        int drops(Item item) {
            return world.getEntitiesOfClass(ItemEntity.class, room).stream()
                    .filter(e -> e.getItem().is(item)).mapToInt(e -> e.getItem().getCount()).sum();
        }

        int xp(boolean source) {
            int amount = 0;
            for (var orb : (source ? grid : world).getEntitiesOfClass(ExperienceOrb.class, source ? storage : room)) {
                var tag = new CompoundTag();
                orb.addAdditionalSaveData(tag);
                amount += orb.getValue() * Math.max(1, tag.getInt("Count"));
            }
            return amount;
        }

        void unclaimed() {
            h.assertTrue(original.countItem(Items.GOLD_INGOT) == 1 && a.getInventory().countItem(Items.GOLD_INGOT) == 0
                    && b.getInventory().countItem(Items.GOLD_INGOT) == 0 && xp(true) == 0 && xp(false) == 0,
                    "Unclaimed output leaked");
        }

        void output() {
            h.assertTrue(first.stillValid(a) && second.stillValid(b) && !first.stillValid(b) && !second.stillValid(a)
                    && first.getSlot(2).getItem().is(Items.GOLD_INGOT) && second.getSlot(2).getItem().is(Items.GOLD_INGOT),
                    "Lost shared furnace");
            unclaimed();
            var reconnected = PlayerFixture.connect(world, a.getGameProfile());
            PlayerFixture.look(reconnected, a.getEyePosition(), rig.projected().map.project(Vec3.atCenterOf(oven)));
            h.assertTrue(!first.stillValid(reconnected), "Same UUID reused a different connection's menu");
            hook.deny = VolumeActionEvent.Operation.KEEP_OPEN;
            h.assertTrue(!first.stillValid(a), "Ignored permission change");
            shift(a, first, 2);
            unclaimed();
            hook.deny = null;
            var eye = a.getEyePosition();
            var target = rig.projected().map.project(Vec3.atCenterOf(oven));
            PlayerFixture.look(a, target.add(0, 0, -9), target);
            h.assertTrue(!first.stillValid(a), "Accepted remote transfer");
            shift(a, first, 2);
            unclaimed();
            PlayerFixture.look(a, eye, target);
            h.assertTrue(first.stillValid(a), "No recovery after returning");
            var wall = BlockPos.containing(eye.lerp(target, .38));
            h.assertTrue(world.isEmptyBlock(wall), "Fixture sightline was already blocked");
            world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            try {
                h.assertTrue(!first.stillValid(a), "Kept through wall");
                shift(a, first, 2);
                unclaimed();
            } finally { world.removeBlock(wall, false); }
            h.assertTrue(first.stillValid(a) && second.stillValid(b), "Removed wall still blocking");
            if (take) {
                shift(a, first, 2);
                shift(b, second, 2);
                h.assertTrue(original.getItem(2).isEmpty() && a.getInventory().countItem(Items.GOLD_INGOT) == 1
                        && b.getInventory().countItem(Items.GOLD_INGOT) == 0 && xp(true) == 0 && xp(false) == 1,
                        "Non-unique shift-click or XP");
            }
            a.closeContainer();
            h.assertTrue(a.getMainHandItem().isEmpty(), "Unexpected held item");
            a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
            done = tick;
        }

        boolean dismantle() {
            if (!front(a, oven, true)) return false;
            h.assertTrue(original.isRemoved() && !second.stillValid(b) && grid.isEmptyBlock(origin.offset(oven)),
                    "Stale furnace stayed active");
            shift(b, second, 2);
            b.closeContainer();
            h.assertTrue(drops(Items.FURNACE) == 1 && drops(Items.COAL) == 1 && drops(Items.RAW_GOLD) == 0
                    && drops(Items.GOLD_INGOT) == (take ? 0 : 1) && a.getInventory().countItem(Items.GOLD_INGOT) == (take ? 1 : 0)
                    && b.getInventory().countItem(Items.GOLD_INGOT) == 0 && a.getMainHandItem().getDamageValue() == 1
                    && xp(true) == 0 && xp(false) == 1 && at(ore).isEmpty() && at(top).isEmpty() && at(fuel).isEmpty(),
                    "Wrong dismantle totals coal=" + drops(Items.COAL) + " furnace=" + drops(Items.FURNACE)
                            + " gold=" + drops(Items.GOLD_INGOT) + " gridXP=" + xp(true) + " worldXP=" + xp(false));
            h.assertTrue(grid.getEntitiesOfClass(ItemEntity.class, storage,
                    e -> e.getItem().is(Items.COAL) || e.getItem().is(Items.GOLD_INGOT)
                            || e.getItem().is(Items.RAW_GOLD) || e.getItem().is(Items.FURNACE)).isEmpty(),
                    "Unaccounted storage loot");
            h.assertTrue(burning >= 190 && hook.denied >= 2 && (moving ? maxYaw - minYaw > 12 : maxYaw - minYaw < .1),
                    "Incomplete furnace run or incorrect motion");
            LogUtils.getLogger().info("FURNACE moving={} source=3->4 samples={} ready={} yawRange={} users=2 "
                    + "reload=ok stale=denied output={} worldXP=1 gridXP=0 coal=1 furnace=1", moving,
                    burning, done, maxYaw - minYaw, take ? "slot" : "break");
            return true;
        }

        @Override boolean sample() {
            tick++;
            if (done != 0) return dismantle();
            switch (tick) {
                case 1 -> {
                    NeoForge.EVENT_BUS.register(hook);
                    h.assertTrue((origin.getX() + 4) % 16 == 0 && xp(false) == 0 && xp(true) == 0, "Invalid initial test area");
                    a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FURNACE));
                }
                case 2 -> {
                    place(oven.below(), Direction.UP, new Vec3(4.5, 2.62, 1.65));
                    original = (FurnaceBlockEntity) at(oven);
                    h.assertTrue(original.getBlockState().is(Blocks.FURNACE)
                            && original.getBlockState().getValue(AbstractFurnaceBlock.FACING) == Direction.NORTH, "Furnace facing");
                    a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.HOPPER, 3));
                }
                case 6 -> place(oven, Direction.UP, new Vec3(4.5, 3.8, 2.15));
                case 10 -> place(top, Direction.WEST, new Vec3(2.1, 2.62, 3.5));
                case 14 -> place(oven, Direction.EAST, new Vec3(7.1, 2.62, 3.5));
                case 18 -> {
                    h.assertTrue(grid.getBlockState(origin.offset(ore)).getValue(HopperBlock.FACING) == Direction.EAST
                            && grid.getBlockState(origin.offset(top)).getValue(HopperBlock.FACING) == Direction.DOWN
                            && grid.getBlockState(origin.offset(fuel)).getValue(HopperBlock.FACING) == Direction.WEST,
                            "Incorrect hopper layout");
                    hook.deny = VolumeActionEvent.Operation.OPEN;
                    h.assertTrue(!front(a, oven, false), "Ignored OPEN veto");
                    hook.deny = null;
                }
                case 22 -> {
                    var before = original.saveCustomOnly(grid.registryAccess());
                    var locked = before.copy();
                    new LockCode("furnace-test").addToTag(locked);
                    original.loadCustomOnly(locked, grid.registryAccess());
                    try {
                        h.assertTrue(!original.canOpen(a) && !front(a, oven, false), "Bypassed furnace lock");
                    } finally { original.loadCustomOnly(before, grid.registryAccess()); }
                }
                case 26 -> {
                    second = open(b);
                    h.assertTrue(!second.isLit() && original.isEmpty(), "Already burning");
                }
                case 30 -> load(fuel, Items.COAL, 2);
                case 34 -> {
                    load(ore, Items.RAW_GOLD, 1);
                    if (moving) rig.setTarget("sway", 18);
                }
                case 45 -> first = open(a);
                case 85 -> {
                    var id = rig.id();
                    var tag = rig.save(new CompoundTag(), world.registryAccess());
                    rig.release();
                    h.assertTrue(!first.stillValid(a) && !second.stillValid(b), "Retained released menu");
                    rig = FlexRig.read(tag, world.registryAccess());
                    h.assertTrue(id.equals(rig.id()) && rig.origin().equals(origin), "Changed furnace address");
                    return false;
                }
                case 86 -> {
                    h.assertTrue(!first.stillValid(a) && !second.stillValid(b), "Stale menu revived");
                    a.closeContainer();
                    b.closeContainer();
                    original = (FurnaceBlockEntity) at(oven);
                    first = open(a);
                    second = open(b);
                }
            }
            if (tick >= 45) {
                double yaw = rig.pose().yaw();
                minYaw = Math.min(minYaw, yaw);
                maxYaw = Math.max(maxYaw, yaw);
                h.assertTrue(first.stillValid(a) && second.stillValid(b) && first.isLit() && second.isLit()
                        && first.getLitProgress() > 0 && first.getBurnProgress() == second.getBurnProgress()
                        && original == at(oven) && original.countItem(Items.COAL) == 1
                        && rig.projected().cells.getBlockState(oven).getValue(AbstractFurnaceBlock.LIT),
                        "Lost menu, fuel or state at " + tick);
                if (original.getItem(2).isEmpty()) {
                    h.assertTrue(original.countItem(Items.RAW_GOLD) == 1 && first.getBurnProgress() >= previous
                            && first.getBurnProgress() > 0 && xp(true) == 0 && xp(false) == 0, "Broken cook progress");
                    previous = first.getBurnProgress();
                    burning++;
                } else output();
            }
            return false;
        }

        @Override void cleanup() {
            NeoForge.EVENT_BUS.unregister(hook);
            for (var player : new ServerPlayer[]{a, b})
                if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            channelA.finishAndReleaseAll();
            channelB.finishAndReleaseAll();
            for (var orb : world.getEntitiesOfClass(ExperienceOrb.class, room)) orb.discard();
            for (var item : world.getEntitiesOfClass(ItemEntity.class, room)) item.discard();
        }
    }
}
