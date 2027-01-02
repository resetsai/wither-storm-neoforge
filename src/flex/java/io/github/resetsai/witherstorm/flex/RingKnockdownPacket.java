package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Client-to-server melee knockdown intent for an orbiting ring-flow block (ADR 012, R4-D3). */
record RingKnockdownPacket(
        UUID stageId,
        long sequence,
        UUID unitId,
        long sampleTick,
        float samplePartial,
        double eyeX,
        double eyeY,
        double eyeZ,
        double dirX,
        double dirY,
        double dirZ) implements CustomPacketPayload {

    static final Type<RingKnockdownPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "ring_knockdown"));

    static final StreamCodec<RegistryFriendlyByteBuf, RingKnockdownPacket> CODEC =
            StreamCodec.of(RingKnockdownPacket::encode, RingKnockdownPacket::decode);

    /** Compatibility constructor for legacy tests that do not supply a client aim sample. */
    RingKnockdownPacket(UUID stageId, long sequence, UUID unitId) {
        this(stageId, sequence, unitId, 0L, 1.0F, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0);
    }

    RingKnockdownPacket(UUID stageId, long sequence, UUID unitId, long sampleTick, Vec3 eye, Vec3 dir) {
        this(stageId, sequence, unitId, sampleTick, 1.0F, eye.x, eye.y, eye.z, dir.x, dir.y, dir.z);
    }

    RingKnockdownPacket(UUID stageId, long sequence, UUID unitId, long sampleTick, float samplePartial, Vec3 eye, Vec3 dir) {
        this(stageId, sequence, unitId, sampleTick, samplePartial, eye.x, eye.y, eye.z, dir.x, dir.y, dir.z);
    }

    Vec3 eye() {
        return new Vec3(eyeX, eyeY, eyeZ);
    }

    Vec3 dir() {
        return new Vec3(dirX, dirY, dirZ);
    }

    private static void encode(RegistryFriendlyByteBuf buf, RingKnockdownPacket pkt) {
        UUIDUtil.STREAM_CODEC.encode(buf, pkt.stageId);
        ByteBufCodecs.VAR_LONG.encode(buf, pkt.sequence);
        UUIDUtil.STREAM_CODEC.encode(buf, pkt.unitId);
        ByteBufCodecs.VAR_LONG.encode(buf, pkt.sampleTick);
        buf.writeFloat(pkt.samplePartial);
        buf.writeDouble(pkt.eyeX);
        buf.writeDouble(pkt.eyeY);
        buf.writeDouble(pkt.eyeZ);
        buf.writeDouble(pkt.dirX);
        buf.writeDouble(pkt.dirY);
        buf.writeDouble(pkt.dirZ);
    }

    private static RingKnockdownPacket decode(RegistryFriendlyByteBuf buf) {
        UUID stageId = UUIDUtil.STREAM_CODEC.decode(buf);
        long sequence = ByteBufCodecs.VAR_LONG.decode(buf);
        UUID unitId = UUIDUtil.STREAM_CODEC.decode(buf);
        long sampleTick = ByteBufCodecs.VAR_LONG.decode(buf);
        float samplePartial = buf.readFloat();
        double eyeX = buf.readDouble();
        double eyeY = buf.readDouble();
        double eyeZ = buf.readDouble();
        double dirX = buf.readDouble();
        double dirY = buf.readDouble();
        double dirZ = buf.readDouble();
        return new RingKnockdownPacket(stageId, sequence, unitId, sampleTick, samplePartial,
                eyeX, eyeY, eyeZ, dirX, dirY, dirZ);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
