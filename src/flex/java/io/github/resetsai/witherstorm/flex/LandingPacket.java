package io.github.resetsai.witherstorm.flex;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Bounded movement hold while loading known support. No client input to the server. */
record LandingPacket(boolean waiting) implements CustomPacketPayload {
    static final Type<LandingPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_landing"));
    static final StreamCodec<RegistryFriendlyByteBuf, LandingPacket> CODEC =
            StreamCodec.of((buf,packet) -> buf.writeBoolean(packet.waiting()),buf -> new LandingPacket(buf.readBoolean()));
    @Override public Type<LandingPacket> type() { return TYPE; }
}
