package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.entity.vehicle.MinecartHopper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CartProjectionTests {
    private static RegistryFriendlyByteBuf buffer(ServerLevel level) {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
    }

    private static CartPacket transmit(ServerLevel level, CartPacket packet) {
        var b = buffer(level);
        try {
            CartPacket.CODEC.encode(b, packet);
            if (b.readableBytes() > 1024) throw new AssertionError("Oversized cart frame");
            var result = CartPacket.CODEC.decode(b);
            if (b.isReadable()) throw new AssertionError("Leftover cart data");
            return result;
        } finally { b.release(); }
    }

    @GameTest(template = "joint")
    public static void cartWire(GameTestHelper h) {
        var id = UUID.randomUUID();
        var rail = new BlockPos(40, 1, 2);
        var point = Vec3.atBottomCenterOf(rail);
        var cars = new ArrayList<CartPacket.Car>();
        for (int i = 0; i < CartPacket.LIMIT; i++) cars.add(new CartPacket.Car(UUID.randomUUID(), true, rail,
                point, point.add(.25, 0, 0), point.add(-.25, 0, 0)));
        var full = new CartPacket(id, Long.MAX_VALUE, cars);
        h.assertTrue(transmit(h.getLevel(), full).equals(full), "Maximum frame roundtrip");
        var first = cars.getFirst();
        var reversed = new CartPacket.Car(first.id(), true, rail, point, first.back(), first.front());
        var motion = new CartReplica.Motion(first, reversed);
        h.assertTrue(motion.sample(.5).front().equals(first.front()), "Reversed curve collapsed the axle");
        var extra = new CartPacket.Car(UUID.randomUUID(), true, rail, point,
                point.add(Double.NaN, 0, 0), first.back());
        for (var invalid : List.of(List.of(extra), List.of(first, first), List.of(new CartPacket.Car(first.id(),
                true, rail, point, first.front(), first.front())))) {
            try {
                transmit(h.getLevel(), new CartPacket(id, 1, invalid));
                h.fail("Malformed cart data accepted");
            } catch (DecoderException expected) { }
        }
        var b = buffer(h.getLevel());
        try {
            b.writeUUID(id);
            b.writeVarLong(1);
            b.writeByte(CartPacket.LIMIT + 1);
            CartPacket.CODEC.decode(b);
            h.fail("Excessive cart count accepted");
        } catch (DecoderException expected) {
            h.succeed();
        } finally { b.release(); }
    }

    @GameTest(template = "joint", timeoutTicks = 520)
    public static void cartVisibilityLimit(GameTestHelper h) {
        new RigFixture(h, 69) {
            final List<Minecart> fleet = new ArrayList<>();
            int age;

            @Override boolean sample() {
                if (++age == 1) {
                    for (int z = 0; z <= 4; z += 2) for (int x = 2; x <= 8; x++) {
                        var rail = origin.offset(x, 7, z);
                        grid.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
                        var cart = new Minecart(grid, rail.getX()+.5, rail.getY()+.0625, rail.getZ()+.5);
                        fleet.add(cart);
                        h.assertTrue(grid.addFreshEntity(cart), "Could not add trial cart");
                    }
                    return false;
                }
                if (age < 5) return false;
                var ids = fleet.stream().map(Minecart::getUUID).sorted().limit(CartPacket.LIMIT).toList();
                var shown = CartBroadcast.capture(rig, grid).cars();
                h.assertTrue(ids.equals(shown.stream().map(CartPacket.Car::id).toList()), "Unstable vehicle limit");
                for (int i = 3; i < fleet.size(); i++) fleet.get(i).discard();
                fleet.getFirst().setDisplayBlockState(Blocks.STONE.defaultBlockState());
                h.assertTrue(fleet.get(1).startRiding(fleet.get(2), true), "Cannot create an occupied cart");
                h.assertTrue(CartBroadcast.capture(rig, grid).cars().isEmpty(), "Custom or occupied cart projected");
                return true;
            }

            @Override void cleanup() { fleet.forEach(Minecart::discard); }
        }.run(480);
    }

    @GameTest(template = "joint", timeoutTicks = 520)
    public static void cartOnBendingCorner(GameTestHelper h) {
        new RigFixture(h, 68) {
            final CartReplica monitor = new CartReplica();
            final ItemStack cargo = new ItemStack(Items.REDSTONE, 11);
            MinecartChest chest;
            Minecart plain;
            MinecartHopper hopper;
            boolean curved, straight;
            int age;

            @Override boolean sample() {
                if (++age == 1) {
                    for (int x = 2; x <= 9; x++)
                        grid.setBlockAndUpdate(origin.offset(x, 1, 2), Blocks.RAIL.defaultBlockState());
                    for (int z = 3; z <= 5; z++)
                        grid.setBlockAndUpdate(origin.offset(9, 1, z), Blocks.RAIL.defaultBlockState());
                    chest = new MinecartChest(grid, origin.getX()+4.5, origin.getY()+1.0625, origin.getZ()+2.5);
                    plain = new Minecart(grid, origin.getX()+2.5, origin.getY()+1.0625, origin.getZ()+2.5);
                    hopper = new MinecartHopper(grid, origin.getX()+9.5, origin.getY()+1.0625, origin.getZ()+5.5);
                    h.assertTrue(grid.addFreshEntity(chest) && grid.addFreshEntity(plain)
                            && grid.addFreshEntity(hopper), "Fixture carts");
                    chest.setItem(0, cargo);
                    chest.setDeltaMovement(.35, 0, 0);
                    rig.setTarget("bend", 24);
                    return false;
                }
                if (age <= 3) return false;
                var frame = transmit(grid, CartBroadcast.capture(rig, grid));
                var scene = rig.projected();
                monitor.accept(rig.id(), rig.version(), scene.cells, frame);
                var cars = monitor.at(rig.id(), rig.version());
                h.assertTrue(cars.size() == 2 && frame.cars().size() == 2, "Visible carts " + frame);
                var box = cars.stream().filter(m -> m.to().chest()).findFirst().orElseThrow();
                h.assertTrue(box.to().id().equals(chest.getUUID()) && cars.stream().anyMatch(
                        m -> !m.to().chest() && m.to().id().equals(plain.getUUID())), "Wrong cart identity");
                h.assertTrue(chest.getItem(0) == cargo && cargo.getCount() == 11
                        && world.getEntity(chest.getUUID()) == null, "Duplicated inventory or cart");
                var local = chest.position().subtract(Vec3.atLowerCornerOf(origin));
                var trackPoint = chest.getPos(chest.getX(), chest.getY(), chest.getZ());
                h.assertTrue(trackPoint != null, "Vanilla lost rail " + local);
                var car = box.sample(1);
                var pose = car.project(scene.map);
                h.assertTrue(pose != null && car.point().distanceTo(local) < .41
                        && car.point().distanceTo(trackPoint.subtract(Vec3.atLowerCornerOf(origin))) < .00001
                        && pose.center().distanceTo(scene.map.project(car.point())) < .001
                        && Math.abs(pose.forward().dot(pose.up())) < 1e-5
                        && Math.abs(pose.side().length() - 1) < 1e-5, "Invalid transformed cart " + car + " at " + local + " " + pose);
                var axis = car.front().subtract(car.back()).normalize();
                straight |= Math.abs(axis.x) > .99;
                curved |= Math.abs(axis.x) > .3 && Math.abs(axis.z) > .3;
                if (age > 55) h.fail("Cart failed to round bend " + local);
                if (local.z < 3.42) return false;
                h.assertTrue(straight && curved && Math.abs(axis.z) > .98 && rig.pose().yaw() > 3, "Missed curve");
                h.assertTrue(monitor.at(rig.id(), rig.version() + 1).isEmpty()
                        && monitor.at(UUID.randomUUID(), rig.version()).isEmpty(), "Stale cart frame");
                monitor.clear();
                h.assertTrue(monitor.at(rig.id(), rig.version()).isEmpty(), "Disconnect left cart");
                grid.removeBlock(origin.offset(car.rail()), false);
                plain.discard();
                h.assertTrue(CartBroadcast.capture(rig, grid).cars().isEmpty(), "Removed rail or cart still visible");
                LogUtils.getLogger().info("FLEX_CART age={} yaw={} plain=1 chest=1 hopper=0 curve=ok cargo=11",
                        age, rig.pose().yaw());
                return true;
            }

            @Override void cleanup() {
                if (chest != null) {
                    chest.clearContent();
                    chest.discard();
                }
                if (plain != null) plain.discard();
                if (hopper != null) hopper.discard();
            }
        }.run(480);
    }
}
