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
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RailPlacementTests {
    public static final class Hooks {
        final ServerPlayer player;
        BlockPos forbidden;
        int deniedPlace, deniedBreak, vetoes, supportAttempts;
        boolean veto;

        Hooks(ServerPlayer player) { this.player = player; }

        @SubscribeEvent public void permit(VolumeActionEvent e) {
            if (e.player != player || !e.address.equals(forbidden)) return;
            if (e.operation == VolumeActionEvent.Operation.PLACE) deniedPlace++;
            else if (e.operation == VolumeActionEvent.Operation.BREAK) deniedBreak++;
            else return;
            e.setCanceled(true);
        }

        @SubscribeEvent public void place(BlockEvent.EntityPlaceEvent e) {
            if (veto && e.getEntity() == player) {
                vetoes++;
                e.setCanceled(true);
            }
        }

        @SubscribeEvent public void floor(BlockEvent.BreakEvent e) {
            if (e.getPlayer() == player && e.getState().is(Blocks.DEEPSLATE_TILES)) supportAttempts++;
        }
    }

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void stationaryTrack(GameTestHelper h) { new Track(h, false).run(560); }

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void bendingTrack(GameTestHelper h) { new Track(h, true).run(560); }

    private static final class Track extends RigFixture {
        final ServerPlayer player = PlayerFixture.make(world, "TrackBuilder");
        final Hooks hooks = new Hooks(player);
        final BlockPos first = new BlockPos(3, 1, 3), detector = first.east(4), corner = first.east(6);
        final BlockPos lamp = detector.north(), power = first.east().north();
        final boolean moving;
        MinecartChest cart;
        int tick, crossings, mined;
        double builtYaw, startYaw, rideYaw, lastX;
        boolean lit;

        Track(GameTestHelper h, boolean moving) {
            super(h, moving ? 61 : 60);
            this.moving = moving;
        }

        BlockState state(BlockPos p) { return grid.getBlockState(origin.offset(p)); }
        void set(BlockPos p, BlockState state) { grid.setBlockAndUpdate(origin.offset(p), state); }
        RailShape shape(BlockPos p) {
            var state = state(p);
            h.assertTrue(state.getBlock() instanceof BaseRailBlock, "Missing rail " + p);
            return state.getValue(((BaseRailBlock) state.getBlock()).getShapeProperty());
        }

        boolean act(BlockPos p, boolean mine) {
            var scene = rig.projected();
            boolean underside = mine && p.getY() == 0;
            var target = Vec3.atLowerCornerOf(p).add(.5, mine ? .06 : .99, .5);
            var eye = target.add(0, underside ? -1.6 : 1.65, mine ? -.2 : -1.4);
            PlayerFixture.look(player, scene.map.project(eye), scene.map.project(target));
            player.setOnGround(true);
            var hit = Aim.pick(player, scene);
            h.assertTrue(hit != null && hit.pos().equals(p) && (mine || hit.face() == Direction.UP),
                    "Target " + p + " hit=" + hit + " tick=" + tick);
            return rig.actions.handle(access(player), new ActionPacket(rig.id(), rig.version(), rig.revision(), tick,
                    mine ? ActionPacket.Kind.MINE : ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, hit.face()));
        }

        void place(BlockPos local, Item item, boolean accepted) {
            var stack = new ItemStack(item, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            h.assertTrue(act(local.below(), false) == accepted && stack.getCount() == (accepted ? 1 : 2)
                    && (accepted ? state(local).getBlock().asItem() == item : state(local).isAir()),
                    "Wrong placement result " + local + " expected=" + accepted + " tick=" + tick);
        }

        void checkPower(boolean on) {
            for (int i = 1; i <= 3; i++)
                h.assertTrue(state(first.east(i)).getValue(PoweredRailBlock.POWERED) == on, "Powered chain at " + i);
        }

        void launch() {
            checkPower(true);
            h.assertTrue(!state(detector).getValue(DetectorRailBlock.POWERED)
                    && !state(lamp).getValue(RedstoneLampBlock.LIT), "Spurious detection");
            // Only a test load in storage. There is no player cart-placement or cart projection API.
            var start = Vec3.atLowerCornerOf(origin).add(3.35, 1.07, 3.5);
            cart = new MinecartChest(grid, start.x, start.y, start.z);
            cart.setDeltaMovement(.28, 0, 0);
            h.assertTrue(grid.addFreshEntity(cart), "Could not insert test load");
            startYaw = rig.pose().yaw();
            lastX = 3.35;
        }

        void ride() {
            var p = cart.position().subtract(Vec3.atLowerCornerOf(origin));
            h.assertTrue(cart.isOnRails() && p.x > lastX && p.x - lastX < .41 && Math.abs(p.z - 3.5) < .02,
                    "Load lost the track " + p);
            for (int x : new int[]{4, 8}) if (lastX < x && p.x >= x) crossings++;
            lastX = p.x;
            lit |= state(detector).getValue(DetectorRailBlock.POWERED) && state(lamp).getValue(RedstoneLampBlock.LIT);
            if (p.x > 8.4) {
                rideYaw = startYaw - rig.pose().yaw();
                cart.discard();
                cart = null;
                h.assertTrue(crossings == 2 && lit && (moving ? rideYaw > 4 : Math.abs(rideYaw) < .1),
                        "Missed crossing, detection or motion " + crossings + " " + lit + " " + rideYaw);
                set(power, Blocks.AIR.defaultBlockState());
            }
        }

        int drops(Item item) {
            return world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20, 120, 20)).stream()
                    .filter(e -> e.getItem().is(item)).mapToInt(e -> e.getItem().getCount()).sum();
        }

        void noStoredRails() {
            // Fixture teardown may leave unrelated ladder drops in a reused test dimension.
            var loose = grid.getEntitiesOfClass(ItemEntity.class, new AABB(origin).inflate(16),
                    e -> e.getItem().is(Items.RAIL) || e.getItem().is(Items.POWERED_RAIL)
                            || e.getItem().is(Items.DETECTOR_RAIL));
            h.assertTrue(loose.isEmpty(), "Unexpected rail drops in storage " + loose);
            for (int x = 3; x <= 8; x++) {
                var at = origin.offset(x, 1, 4);
                h.assertTrue(grid.getBlockEntity(at) instanceof Container c && c.countItem(Items.RAIL) == 0
                        && c.countItem(Items.DETECTOR_RAIL) == 0 && c.countItem(Items.POWERED_RAIL) == 0,
                        "Unaccounted rail in hopper line " + at);
            }
        }

        @Override boolean sample() {
            tick++;
            h.assertTrue(rig.obstacle() == null && rig.projected().cells.current(grid, origin), "Stale track");
            switch (tick) {
                case 1 -> {
                    NeoForge.EVENT_BUS.register(hooks);
                    noStoredRails();
                    if (moving) rig.setTarget("bend", 26);
                }
                case 3 -> {
                    place(first, Items.RAIL, true);
                    h.assertTrue(shape(first) == RailShape.NORTH_SOUTH, "Expected isolated north-south rail");
                }
                case 6, 9 -> {
                    hooks.forbidden = tick == 6 ? origin.offset(first) : null;
                    hooks.veto = tick == 9;
                    place(first.east(), Items.POWERED_RAIL, false);
                    hooks.veto = false;
                    hooks.forbidden = null;
                    h.assertTrue(shape(first) == RailShape.NORTH_SOUTH, "Denied edit rotated a neighbour");
                }
                case 12, 15, 18 -> place(first.east((tick - 9) / 3), Items.POWERED_RAIL, true);
                case 21 -> place(detector, Items.DETECTOR_RAIL, true);
                case 24 -> place(detector.east(), Items.RAIL, true);
                case 27 -> place(corner, Items.RAIL, true);
                case 30 -> {
                    for (int i = 0; i <= 6; i++)
                        h.assertTrue(shape(first.east(i)) == RailShape.EAST_WEST, "Disconnected rail " + i);
                    place(corner.north(), Items.RAIL, true);
                    builtYaw = rig.pose().yaw();
                    h.assertTrue((moving ? builtYaw > 12 : Math.abs(builtYaw) < .1)
                            && shape(corner) == RailShape.NORTH_WEST && shape(corner.north()) == RailShape.NORTH_SOUTH,
                            "Incorrect turn or pose " + builtYaw);
                    var id = rig.id();
                    var tag = rig.save(new CompoundTag(), world.registryAccess());
                    rig.release();
                    rig = FlexRig.read(tag, world.registryAccess());
                    h.assertTrue(id.equals(rig.id()) && rig.origin().equals(origin), "Rail grid lost on reload");
                }
                case 33 -> {
                    h.assertTrue(shape(corner) == RailShape.NORTH_WEST, "Lost corner after restoring the rig");
                    place(first.east(2).north(), Items.RAIL, false);
                    set(first.north(), Blocks.STONE.defaultBlockState());
                }
                case 36 -> {
                    place(first.north().above(), Items.RAIL, false);
                    h.assertTrue(shape(first) == RailShape.EAST_WEST && hooks.deniedPlace == 1 && hooks.vetoes == 1,
                            "Missing protection or accepted slope");
                    set(first.north(), Blocks.AIR.defaultBlockState());
                    checkPower(false);
                    set(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
                    set(power, Blocks.REDSTONE_BLOCK.defaultBlockState());
                    if (moving) rig.setTarget("bend", -26);
                }
                case 42 -> launch();
                case 90 -> {
                    h.assertTrue(cart == null && crossings == 2 && lit && !state(detector).getValue(DetectorRailBlock.POWERED)
                            && !state(lamp).getValue(RedstoneLampBlock.LIT), "Detector did not reset");
                    checkPower(false);
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                }
                case 120 -> {
                    h.assertTrue(hooks.supportAttempts > 0 && state(first.below()).is(Blocks.DEEPSLATE_TILES)
                            && state(first).is(Blocks.RAIL) && player.getMainHandItem().getDamageValue() == 0,
                            "Removed rail indirectly");
                    hooks.forbidden = origin.offset(detector.west());
                    if (moving) rig.setTarget("bend", 26);
                }
                case 172 -> {
                    noStoredRails();
                    h.assertTrue(hooks.deniedBreak == 1 && mined == 3 && player.getMainHandItem().getDamageValue() == 3
                            && drops(Items.RAIL) == 1 && drops(Items.POWERED_RAIL) == 1 && drops(Items.DETECTOR_RAIL) == 1,
                            "Non-unique drops or missing permissions " + hooks.deniedBreak + "/" + mined);
                    LogUtils.getLogger().info("BUILD_RAIL moving={} builtYaw={} rideDelta={} crossings={} "
                            + "corner=NW reload=ok power=off/on/off detector=off/on/off veto=ok support=protected drops=1+1+1",
                            moving, builtYaw, rideYaw, crossings);
                    return true;
                }
            }
            if (tick > 42 && cart != null) ride();
            if (tick > 90 && tick < 120) h.assertTrue(!act(first.below(), true), "Removed rail support");
            if (tick >= 120 && mined < 3) {
                var target = mined == 0 ? detector : mined == 1 ? detector.east() : detector.west();
                var drop = state(target).getBlock().asItem();
                if (act(target, true)) {
                    mined++;
                    h.assertTrue(state(target).isAir() && drops(drop) == 1, "Rail not harvested exactly once " + drop);
                    noStoredRails();
                }
                if (hooks.forbidden != null && hooks.deniedBreak > 0) {
                    h.assertTrue(state(detector).is(Blocks.DETECTOR_RAIL) && drops(Items.DETECTOR_RAIL) == 0
                            && player.getMainHandItem().getDamageValue() == 0, "Denied removal consumed tools or rails");
                    hooks.forbidden = null;
                }
            }
            return false;
        }

        @Override void cleanup() {
            NeoForge.EVENT_BUS.unregister(hooks);
            if (cart != null) cart.discard();
            for (var item : world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20, 120, 20)))
                item.discard();
        }
    }
}
