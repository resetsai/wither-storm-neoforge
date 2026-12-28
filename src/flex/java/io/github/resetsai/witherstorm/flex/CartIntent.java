package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Propose a vehicle only. The client cannot choose a location, damage value, contents or drop. */
@EventBusSubscriber(modid = "witherstorm")
public record CartIntent(UUID id, long version, long revision, long sequence, UUID vehicle, boolean attack)
        implements CustomPacketPayload {
    static final Type<CartIntent> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "flex_cart_action"));
    static final StreamCodec<RegistryFriendlyByteBuf, CartIntent> CODEC =
            StreamCodec.ofMember(CartIntent::write, CartIntent::read);

    @Override public Type<CartIntent> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(version);
        b.writeVarLong(revision);
        b.writeVarLong(sequence);
        b.writeUUID(vehicle);
        b.writeBoolean(attack);
    }

    private static CartIntent read(RegistryFriendlyByteBuf b) {
        return new CartIntent(b.readUUID(), b.readVarLong(), b.readVarLong(), b.readVarLong(), b.readUUID(), b.readBoolean());
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("cart_action1").playToServer(TYPE, CODEC, (packet, ctx) -> {
            var player = (ServerPlayer) ctx.player();
            var world = player.getServer().overworld();
            var rig = FlexRig.find(world);
            if (player.serverLevel() != world || rig == null || !rig.active()) return;
            var grid = world.getServer().getLevel(Workshop.KEY);
            rig.actions.cart(new VolumeAccess(rig, world, grid, player), packet);
        });
    }
}
