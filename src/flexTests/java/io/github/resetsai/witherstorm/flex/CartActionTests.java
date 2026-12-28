package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CartActionTests {
    public static final class Veto {
        final ServerPlayer user;
        final BlockPos rail;
        VolumeActionEvent.Operation deny;
        boolean cancel;
        int joins;
        Veto(ServerPlayer user, BlockPos rail) { this.user = user; this.rail = rail; }
        @SubscribeEvent public void permit(VolumeActionEvent event) {
            if (user == event.player && deny == event.operation) event.setCanceled(true);
        }
        @SubscribeEvent public void join(EntityJoinLevelEvent event) {
            if (cancel && event.getEntity() instanceof MinecartChest && rail.equals(event.getEntity().blockPosition())) {
                joins++;
                event.setCanceled(true);
            }
        }
    }

    private abstract static class Track extends RigFixture {
        final ServerPlayer user = PlayerFixture.make(world, "CartBuilder");
        final ServerPlayer other = PlayerFixture.make(world, "CartKeeper");
        final Veto veto = new Veto(user, origin.offset(6, 1, 2));
        MinecartChest chest;
        int tick;
        long sequence;

        Track(GameTestHelper h, int index) { super(h, index); }

        void build() {
            NeoForge.EVENT_BUS.register(veto);
            for (int x = 2; x <= 10; x++)
                grid.setBlockAndUpdate(origin.offset(x, 1, 2), Blocks.RAIL.defaultBlockState());
            user.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CHEST_MINECART));
        }

        List<AbstractMinecart> carts() {
            return grid.getEntitiesOfClass(AbstractMinecart.class, new AABB(origin).inflate(16));
        }

        void place(int x, boolean success) {
            var stack = user.getMainHandItem();
            var pos = new BlockPos(x, 1, 2);
            var map = rig.projected().map;
            PlayerFixture.look(user, map.project(x+.5, 2.62, 3.5), map.project(x+.5, 1.06, 2.5));
            var hit = Aim.pick(user, rig.projected());
            h.assertTrue(hit != null && hit.pos().equals(pos), "Unreachable track " + hit);
            var action = new ActionPacket(rig.id(), rig.version(), rig.revision(), ++sequence,
                    ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, pos, hit.face());
            int count = carts().size();
            h.assertTrue(!stack.isEmpty() && rig.actions.handle(access(user), action) == success
                    && stack.isEmpty() == success && carts().size() == count + (success ? 1 : 0)
                    && !rig.actions.handle(access(user), action), "Invalid placement or replay at " + tick);
            if (success && chest == null) chest = (MinecartChest) carts().getFirst();
        }

        void look(ServerPlayer player) {
            var map = rig.projected().map;
            var car = CartBroadcast.capture(rig, grid).cars().stream().filter(c -> c.id().equals(chest.getUUID()))
                    .findFirst().orElseThrow();
            var pose = car.project(map);
            PlayerFixture.look(player, map.project(car.point().x, 2.62, 3.5), pose.center().add(pose.up().scale(.45)));
        }

        CartIntent packet(UUID target, boolean attack) {
            var intent = new CartIntent(rig.id(), rig.version(), rig.revision(), ++sequence, target, attack);
            var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), grid.registryAccess(), ConnectionType.NEOFORGE);
            try {
                CartIntent.CODEC.encode(b, intent);
                var decoded = CartIntent.CODEC.decode(b);
                h.assertTrue(decoded.equals(intent) && !b.isReadable(), "Intent codec");
                return decoded;
            } finally { b.release(); }
        }

        ChestMenu open(ServerPlayer player) {
            look(player);
            var intent = packet(chest.getUUID(), false);
            h.assertTrue(rig.actions.cart(access(player), intent) && player.containerMenu instanceof ChestMenu menu
                    && menu.getContainer() == chest && menu.stillValid(player), "No live cart menu at " + tick);
            return (ChestMenu) player.containerMenu;
        }

        void shift(ServerPlayer player, ChestMenu menu, int slot) {
            player.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
                    slot, 0, ClickType.QUICK_MOVE, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
        }

        @Override void cleanup() {
            NeoForge.EVENT_BUS.unregister(veto);
            for (var p : List.of(user, other)) if (p.containerMenu != p.inventoryMenu) p.closeContainer();
            for (var cart : carts()) {
                if (cart instanceof MinecartChest box) box.clearContent();
                cart.discard();
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void cartMovingMenu(GameTestHelper h) {
        new Track(h, 107) {
            ChestMenu left, right;
            CartIntent old;
            double start;
            @Override boolean sample() {
                switch (++tick) {
                    case 1 -> build();
                    case 2 -> {
                        veto.deny = VolumeActionEvent.Operation.PLACE;
                        place(6, false);
                        veto.deny = null;
                    }
                    case 5 -> {
                        veto.cancel = true;
                        place(6, false);
                        veto.cancel = false;
                        h.assertTrue(veto.joins == 1, "Missing vanilla join event");
                    }
                    case 8 -> {
                        place(6, true);
                        rig.setTarget("bend", 22);
                    }
                    case 11 -> {
                        user.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MINECART));
                        place(6, false);
                    }
                    case 14 -> {
                        look(user);
                        old = packet(UUID.randomUUID(), false);
                        h.assertTrue(!rig.actions.cart(access(user), old), "Forged UUID");
                    }
                    case 17 -> {
                        left = open(user);
                        right = open(other);
                        user.getInventory().setItem(9, new ItemStack(Items.REDSTONE, 11));
                        shift(user, left, 27);
                        h.assertTrue(chest.countItem(Items.REDSTONE) == 11 && right.getSlot(0).getItem().getCount() == 11
                                && user.getInventory().countItem(Items.REDSTONE) == 0, "Shadow vehicle inventory");
                        start = chest.getX();
                        chest.setDeltaMovement(.09, 0, 0);
                    }
                    case 29 -> {
                        chest.setDeltaMovement(Vec3.ZERO);
                        h.assertTrue(chest.getX() - start > .6 && rig.pose().yaw() > 5
                                && left.stillValid(user) && right.stillValid(other), "Lost moving binding");
                        veto.deny = VolumeActionEvent.Operation.KEEP_OPEN;
                        h.assertTrue(!left.stillValid(user), "Permission revoked");
                        shift(user, left, 0);
                        h.assertTrue(user.getInventory().countItem(Items.REDSTONE) == 0, "Invalid withdrawal");
                        user.closeContainer();
                        shift(other, right, 0);
                        h.assertTrue(chest.isEmpty() && other.getInventory().countItem(Items.REDSTONE) == 11,
                                "Lost, copied or inaccessible cargo");
                        other.setPos(Vec3.atCenterOf(anchor).add(0, 20, 0));
                        h.assertTrue(!right.stillValid(other), "Retained distant menu");
                        other.closeContainer();
                        veto.deny = null;
                    }
                    case 32 -> {
                        look(user);
                        h.assertTrue(!rig.actions.cart(access(user), old), "Stale request accepted");
                        left = open(user);
                        rig.sleep();
                        h.assertTrue(!left.stillValid(user), "Menu survived sleep");
                        LogUtils.getLogger().info("CART_MENU veto=2 users=2 deposit=11 withdraw=11 travel={} sleep=closed",
                                chest.getX() - start);
                        return true;
                    }
                }
                return false;
            }
        }.run(550);
    }

    @GameTest(template = "joint", timeoutTicks = 620)
    public static void cartDismantle(GameTestHelper h) {
        new Track(h, 108) {
            ChestMenu menu;
            int broken;
            int count(net.minecraft.server.level.ServerLevel level, BlockPos center, Item item) {
                return level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(20),
                        e -> e.getItem().is(item)).stream().mapToInt(e -> e.getItem().getCount()).sum();
            }

            @Override boolean sample() {
                if (++tick == 1) {
                    build();
                    user.setNoGravity(true);
                }
                if (tick == 2) place(6, true);
                if (tick == 5) {
                    user.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MINECART));
                    place(5, true);
                    h.assertTrue(carts().size() == 2, "Missing adjacent cart");
                    user.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_AXE));
                    chest.setItem(0, new ItemStack(Items.GOLD_INGOT, 18));
                }
                if (tick == 8) menu = open(other);
                if (tick >= 6 && broken == 0) {
                    look(user);
                    user.doTick();
                }
                if (tick == 10) {
                    var adjacent = carts().stream().filter(c -> c != chest).findFirst().orElseThrow();
                    h.assertTrue(CartActions.blocks(access(user))
                            && !rig.actions.cart(access(user), packet(adjacent.getUUID(), true))
                            && adjacent.getDamage() == 0, "Hit the neighbour instead of the selected cart");
                }
                if (tick == 13) {
                    var map = rig.projected().map;
                    PlayerFixture.look(user, map.project(6.5, 2.62, 4.5), map.project(6.5, 1.52, 2.5));
                    var wall = BlockPos.containing(map.project(6.5, 2.1, 3.5));
                    h.assertTrue(world.isEmptyBlock(wall) && CartActions.blocks(access(user)), "Occlusion setup");
                    world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                    try {
                        h.assertTrue(!CartActions.blocks(access(user))
                                && !rig.actions.cart(access(user), packet(chest.getUUID(), true)), "Attack through terrain");
                    } finally { world.removeBlock(wall, false); }
                }
                if (tick == 16) {
                    var map = rig.projected().map;
                    PlayerFixture.look(user, map.project(10.95, 2.62, 2.5), map.project(6.5, 1.52, 2.5));
                    h.assertTrue(CartActions.blocks(access(user))
                            && !rig.actions.cart(access(user), packet(chest.getUUID(), true)), "Block reach used on entity");
                }
                if (tick == 19) {
                    var stale = new CartIntent(rig.id(), rig.version() - 9, rig.revision(), ++sequence, chest.getUUID(), true);
                    h.assertTrue(!rig.actions.cart(access(user), stale), "Stale pose accepted");
                }
                if (tick == 22) {
                    veto.deny = VolumeActionEvent.Operation.KEEP_OPEN;
                    h.assertTrue(!rig.actions.cart(access(user), packet(chest.getUUID(), false))
                            && user.containerMenu == user.inventoryMenu, "Invalid opening exposed cargo");
                    veto.deny = null;
                }
                if (tick == 29) {
                    veto.deny = VolumeActionEvent.Operation.BREAK;
                    h.assertTrue(!rig.actions.cart(access(user), packet(chest.getUUID(), true)) && chest.isAlive(),
                            "Bypassed break veto");
                    veto.deny = null;
                }
                if (tick == 33) {
                    look(user);
                    var intent = packet(chest.getUUID(), true);
                    h.assertTrue(rig.actions.cart(access(user), intent) && chest.isRemoved()
                            && !rig.actions.cart(access(user), intent) && !menu.stillValid(other),
                            "Cart attack failed " + user.getAttributeValue(Attributes.ATTACK_DAMAGE)
                            + " damage=" + chest.getDamage());
                    other.closeContainer();
                    h.assertTrue(count(grid, origin, Items.GOLD_INGOT) == 18 && count(grid, origin, Items.CHEST_MINECART) == 1
                            && carts().size() == 1, "Wrong destruction output");
                    broken = tick;
                }
                if (broken == 0) return false;
                LooseDrops.transfer(rig, world, grid, List.of(user));
                int gold = count(world, anchor, Items.GOLD_INGOT), cars = count(world, anchor, Items.CHEST_MINECART);
                h.assertTrue(gold + count(grid, origin, Items.GOLD_INGOT) == 18
                        && cars + count(grid, origin, Items.CHEST_MINECART) == 1, "Non-conserving drop transfer");
                if (gold != 18 || cars != 1) {
                    h.assertTrue(tick < 135, "Unrecoverable drops gold=" + gold + " carts=" + cars);
                    return false;
                }
                for (var drop : world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20),
                        e -> e.getItem().is(Items.GOLD_INGOT) || e.getItem().is(Items.CHEST_MINECART))) drop.playerTouch(user);
                h.assertTrue(user.getInventory().countItem(Items.GOLD_INGOT) == 18
                        && user.getInventory().countItem(Items.CHEST_MINECART) == 1, "Pickup failed");
                LogUtils.getLogger().info("CART_RECOVER adjacent=2 broken=1 remaining=1 gold=18 recovered=1 tick={}", tick);
                return true;
            }
        }.run(560);
    }
}
