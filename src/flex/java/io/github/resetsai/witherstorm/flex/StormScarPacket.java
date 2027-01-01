package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded per-section StormEditsSnapshot stream on protocol "scar1".
 * Contains no block entity data. Never wipes existing scars on overflow.
 */
public record StormScarPacket(
        UUID id,
        long time,
        long revision,
        boolean reset,
        long streamEpoch,
        List<byte[]> sections) implements CustomPacketPayload {
    /** Retained for StormSupport / StormSupportPacket bounds checks. */
    static final int LIMIT = 2048;
    static final int MAX_SECTIONS_PER_PACKET = 4;

    static final Type<StormScarPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "body_scars_v2"));
    static final StreamCodec<RegistryFriendlyByteBuf, StormScarPacket> CODEC =
            StreamCodec.ofMember(StormScarPacket::write, StormScarPacket::read);

    public StormScarPacket {
        if (id == null || time < 0 || revision < 0 || streamEpoch < 0 || sections == null
                || sections.size() > MAX_SECTIONS_PER_PACKET) {
            throw new IllegalArgumentException("Invalid body scar packet");
        }
        var copy = new ArrayList<byte[]>(sections.size());
        for (byte[] entry : sections) {
            if (entry == null || entry.length == 0 || entry.length > StormEditsSnapshot.MAX_BYTES) {
                throw new IllegalArgumentException("Invalid section snapshot payload");
            }
            copy.add(entry.clone());
        }
        sections = List.copyOf(copy);
    }

    @Override
    public Type<StormScarPacket> type() {
        return TYPE;
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUUID(id);
        buf.writeVarLong(time);
        buf.writeVarLong(revision);
        buf.writeBoolean(reset);
        buf.writeVarLong(streamEpoch);
        buf.writeVarInt(sections.size());
        for (byte[] entry : sections) {
            buf.writeByteArray(entry);
        }
    }

    private static StormScarPacket read(RegistryFriendlyByteBuf buf) {
        var id = buf.readUUID();
        long time = buf.readVarLong();
        long revision = buf.readVarLong();
        boolean reset = buf.readBoolean();
        long streamEpoch = buf.readVarLong();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_SECTIONS_PER_PACKET) {
            throw new IllegalArgumentException("Too many scar sections in packet: " + count);
        }
        var list = new ArrayList<byte[]>(count);
        for (int i = 0; i < count; i++) {
            list.add(buf.readByteArray(StormEditsSnapshot.MAX_BYTES));
        }
        return new StormScarPacket(id, time, revision, reset, streamEpoch, list);
    }

    public record Resync(UUID id) implements CustomPacketPayload {
        static final Type<Resync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "body_scars_resync_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, Resync> CODEC =
                StreamCodec.composite(UUIDUtil.STREAM_CODEC, Resync::id, Resync::new);

        public Resync {
            if (id == null) {
                throw new IllegalArgumentException("Invalid body scar resync packet");
            }
        }

        @Override
        public Type<Resync> type() {
            return TYPE;
        }
    }
}
