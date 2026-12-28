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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Sparse visual state for one material and pose frame. No contents, menu IDs or player IDs. */
record LidPacket(UUID id, long version, long revision, Map<BlockPos, Step> steps) implements CustomPacketPayload {
    static final Type<LidPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "flex_lid"));
    static final StreamCodec<RegistryFriendlyByteBuf, LidPacket> CODEC =
            StreamCodec.ofMember(LidPacket::write, LidPacket::read);

    record Step(int before, int after) {
        Step {
            if (before < 0 || before > 10 || after < 0 || after > 10 || Math.abs(before-after) > 1
                    || before == after && after != 10) throw new DecoderException("Invalid chest step");
        }

        double radians(double partial) {
            double remaining = 1 - (before + (after - before) * Math.clamp(partial, 0, 1)) * .1;
            return (1 - remaining * remaining * remaining) * (Math.PI * .5);
        }
    }

    LidPacket {
        steps = Map.copyOf(steps);
        if (version < 0 || revision < 0 || steps.isEmpty() || steps.size() > CellGrid.size(true))
            throw new DecoderException("Invalid chest frame");
    }

    @Override public Type<LidPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(version);
        b.writeVarLong(revision);
        b.writeVarInt(steps.size());
        steps.forEach((p, step) -> {
            b.writeBlockPos(p);
            b.writeByte(step.before << 4 | step.after);
        });
    }

    private static LidPacket read(RegistryFriendlyByteBuf b) {
        var id = b.readUUID();
        long version = b.readVarLong(), revision = b.readVarLong();
        int count = b.readVarInt();
        if (count < 1 || count > CellGrid.size(true)) throw new DecoderException("Invalid lid count");
        var steps = new HashMap<BlockPos, Step>();
        for (int i = 0; i < count; i++) {
            var p = b.readBlockPos();
            int packed = b.readUnsignedByte();
            if (!Workshop.contains(p, true) || steps.put(p, new Step(packed >> 4, packed & 15)) != null)
                throw new DecoderException("Invalid lid position");
        }
        return new LidPacket(id, version, revision, steps);
    }

    boolean matches(UUID owner, long pose, long material, CellGrid cells) {
        if (!id.equals(owner) || version != pose || revision != material) return false;
        for (var entry : steps.entrySet()) {
            var p = entry.getKey();
            var state = cells.getBlockState(p);
            if (!state.is(Blocks.CHEST)) return false;
            if (state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) continue;
            var mate = p.relative(ChestBlock.getConnectedDirection(state));
            var other = cells.getBlockState(mate);
            if (!entry.getValue().equals(steps.get(mate)) || !other.is(Blocks.CHEST)
                    || other.getValue(ChestBlock.TYPE) != state.getValue(ChestBlock.TYPE).getOpposite()
                    || other.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING)) return false;
        }
        return true;
    }

    // Only the client payload handler and renderer use this slot. Never retain a Level or inventory.
    private static LidPacket latest;

    static void receive(Replica view, LidPacket packet) {
        if (view != null && packet.matches(view.id, view.version, view.revision, view.grid.cells)) latest = packet;
    }

    static Map<BlockPos, Step> visible(Replica view) {
        if (latest != null && (!latest.id.equals(view.id) || latest.version != view.version
                || latest.revision != view.revision)) clear();
        return latest == null ? Map.of() : latest.steps;
    }

    static void clear() { latest = null; }
}
