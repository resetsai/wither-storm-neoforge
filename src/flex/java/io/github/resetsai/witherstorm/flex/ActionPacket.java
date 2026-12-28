package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

/** Only an intent and a proposed target. No item, drop, progress, eye, world or distance supplied. */
record ActionPacket(UUID id, long version, long revision, long sequence, Kind action, InteractionHand hand,
                    BlockPos local, Direction face) implements CustomPacketPayload {
    enum Kind { USE, MINE, RELEASE }
    static final Type<ActionPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_action"));
    static final StreamCodec<RegistryFriendlyByteBuf, ActionPacket> CODEC = StreamCodec.ofMember(ActionPacket::write, ActionPacket::read);

    @Override public Type<ActionPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(version);
        b.writeVarLong(revision);
        b.writeVarLong(sequence);
        b.writeEnum(action);
        b.writeEnum(hand);
        b.writeBlockPos(local);
        b.writeEnum(face);
    }

    private static ActionPacket read(RegistryFriendlyByteBuf b) {
        return new ActionPacket(b.readUUID(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readEnum(Kind.class),
                b.readEnum(InteractionHand.class),b.readBlockPos(),b.readEnum(Direction.class));
    }

    boolean matches(UUID owner, long current, long blocks, ProjectedGrid.Hit hit) {
        return owner.equals(id) && version > 0 && current >= version && current-version <= 8 && revision == blocks
                && hit != null && hit.pos().equals(local) && hit.face() == face;
    }
}
