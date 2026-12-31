package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client-to-server melee knockdown intent for an orbiting ring-flow block (ADR 012). */
record RingKnockdownPacket(UUID stageId, long sequence, UUID unitId) implements CustomPacketPayload {
    static final Type<RingKnockdownPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "ring_knockdown"));

    static final StreamCodec<RegistryFriendlyByteBuf, RingKnockdownPacket> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, RingKnockdownPacket::stageId,
            ByteBufCodecs.VAR_LONG, RingKnockdownPacket::sequence,
            UUIDUtil.STREAM_CODEC, RingKnockdownPacket::unitId,
            RingKnockdownPacket::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
