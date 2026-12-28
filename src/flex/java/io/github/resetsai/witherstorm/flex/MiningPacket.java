package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Optional visual data for exactly one server frame. No player identities or storage addresses. */
record MiningPacket(UUID id, long version, long revision, Map<BlockPos, Integer> stages) implements CustomPacketPayload {
    static final Type<MiningPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "flex_mining"));
    static final StreamCodec<RegistryFriendlyByteBuf, MiningPacket> CODEC =
            StreamCodec.ofMember(MiningPacket::write, MiningPacket::read);

    MiningPacket {
        stages = Map.copyOf(stages);
    }

    @Override public Type<MiningPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUUID(id);
        buf.writeVarLong(version);
        buf.writeVarLong(revision);
        buf.writeVarInt(stages.size());
        stages.forEach((p, stage) -> {
            buf.writeBlockPos(p);
            buf.writeByte(stage);
        });
    }

    private static MiningPacket read(RegistryFriendlyByteBuf buf) {
        var id = buf.readUUID();
        long version = buf.readVarLong(), revision = buf.readVarLong();
        int count = buf.readVarInt();
        if (count < 1 || count > CellGrid.size(true)) throw new DecoderException("Invalid mining count");
        var stages = new HashMap<BlockPos, Integer>();
        for (int i = 0; i < count; i++) {
            var p = buf.readBlockPos();
            int stage = buf.readUnsignedByte();
            if (!Workshop.contains(p, true) || stage > 9 || stages.put(p, stage) != null)
                throw new DecoderException("Invalid mining stage");
        }
        return new MiningPacket(id, version, revision, stages);
    }

    boolean matches(UUID owner, long pose, long material, CellGrid cells) {
        return id.equals(owner) && version == pose && revision == material
                && stages.keySet().stream().noneMatch(p -> cells.getBlockState(p).isAir());
    }

    // Only the client payload handler and client events touch this cache, including in single player.
    private static Replica frame;
    private static Map<BlockPos, Integer> current = Map.of();
    private static int age;

    static void receive(Level world, MiningPacket packet) {
        if (!world.isClientSide || world.dimension() != Level.OVERWORLD) return;
        var view = Replica.get(world);
        if (view == null || !packet.matches(view.id, view.version, view.revision, view.grid.cells)) return;
        frame = view;
        current = packet.stages;
        age = 0;
    }

    static Map<BlockPos, Integer> visible(Replica view) {
        return frame == view ? current : Map.of();
    }

    static void tick(Replica view) {
        if (frame != null && (frame != view || ++age > 8)) clear();
    }

    static void clear() {
        frame = null;
        current = Map.of();
    }
}
