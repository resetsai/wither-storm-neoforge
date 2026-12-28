package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A single read-only view of the existing workshop vehicles for the current structural observers. */
@EventBusSubscriber(modid = "witherstorm")
public final class CartBroadcast {
    private boolean visible;

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("cart1").playToClient(CartPacket.TYPE, CartPacket.CODEC, (packet, ctx) -> {
            var view = Replica.get(ctx.player().level());
            if (view != null) CartReplica.SCREEN.accept(view.id, view.version, view.grid.cells, packet);
        });
    }

    void publish(FlexRig rig, ServerLevel world, Set<ServerPlayer> watching) {
        if (watching.isEmpty()) {
            reset();
            return;
        }
        var packet = capture(rig, world.getServer().getLevel(Workshop.KEY));
        if (!visible && packet.cars().isEmpty()) return;
        visible = !packet.cars().isEmpty();
        for (var player : watching) PacketDistributor.sendToPlayer(player, packet);
    }

    void reset() { visible = false; }

    static CartPacket capture(FlexRig rig, ServerLevel grid) {
        if (grid == null || !rig.active()) return new CartPacket(rig.id(), rig.version(), List.of());
        var bounds = AABB.encapsulatingFullBlocks(rig.origin().offset(Workshop.MIN),
                rig.origin().offset(Workshop.max(rig.arm())));
        var found = grid.getEntitiesOfClass(AbstractMinecart.class, bounds,
                cart -> (cart.getType() == EntityType.MINECART || cart.getType() == EntityType.CHEST_MINECART)
                        && cart.isAlive() && !cart.isVehicle() && !cart.isPassenger() && !cart.hasCustomDisplay()
                        && cart.isOnRails() && cart.canUseRail() && bounds.contains(cart.position()));
        found.sort(Comparator.comparing(AbstractMinecart::getUUID));
        var cars = new ArrayList<CartPacket.Car>();
        for (var cart : found) {
            var car = sample(rig, grid, cart);
            if (car != null && car.valid()) cars.add(car);
            if (cars.size() == CartPacket.LIMIT) break;
        }
        return new CartPacket(rig.id(), rig.version(), cars);
    }

    private static CartPacket.Car sample(FlexRig rig, ServerLevel grid, AbstractMinecart cart) {
        var at = cart.blockPosition();
        // Vanilla rail offsets can cross a neighbouring chunk. Don't load chunks to make a picture.
        if (!grid.isPositionEntityTicking(at)) return null;
        for (int x = (at.getX()-1) >> 4; x <= (at.getX()+1) >> 4; x++)
            for (int z = (at.getZ()-1) >> 4; z <= (at.getZ()+1) >> 4; z++)
                if (!grid.getChunkSource().hasChunk(x, z)) return null;
        var rail = BaseRailBlock.isRail(grid.getBlockState(at.below())) ? at.below() : at;
        var local = rail.subtract(rig.origin());
        if (!rig.contains(local) || !BaseRailBlock.isRail(grid.getBlockState(rail))) return null;
        double x = cart.getX(), y = cart.getY(), z = cart.getZ();
        var point = cart.getPos(x, y, z);
        if (point == null) return null;
        var front = cart.getPosOffs(x, y, z, .3);
        var back = cart.getPosOffs(x, y, z, -.3);
        if (front == null) front = point;
        if (back == null) back = point;
        var base = Vec3.atLowerCornerOf(rig.origin());
        var center = new Vec3(point.x, (front.y + back.y) * .5, point.z);
        return new CartPacket.Car(cart.getUUID(), cart.getType() == EntityType.CHEST_MINECART, local,
                center.subtract(base), front.subtract(base), back.subtract(base));
    }
}
