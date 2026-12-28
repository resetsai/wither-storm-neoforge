package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Observer-only state. Revision -1 denotes a new baseline. A null pose removes the projection. */
record FramePacket(UUID id, long version, long baseRevision, long revision, PoseSample pose, int[] changes)
        implements CustomPacketPayload {
    static final Type<FramePacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_frame"));
    static final StreamCodec<RegistryFriendlyByteBuf, FramePacket> CODEC = StreamCodec.ofMember(FramePacket::write, FramePacket::read);
    private static final int[] NONE = {};

    @Override public Type<FramePacket> type() { return TYPE; }

    static FramePacket hide(UUID id, long version) {
        return new FramePacket(id,version,-1,0,null,NONE);
    }

    static FramePacket between(FlexRig rig, CellGrid old, long previous) {
        var current = rig.projected().cells;
        if (old == current)
            return new FramePacket(rig.id(),rig.version(),previous,rig.revision(),rig.pose(),NONE);
        int[] scratch = new int[CellGrid.SIZE*2];
        int size = 0;
        var air = Blocks.AIR.defaultBlockState();
        for (int i = 0; i < CellGrid.SIZE; i++) {
            var state = current.state(i);
            if (state == (old == null ? air : old.state(i))) continue;
            scratch[size++] = i;
            scratch[size++] = Block.getId(state);
        }
        return new FramePacket(rig.id(),rig.version(),old == null ? -1 : previous,rig.revision(),
                rig.pose(),Arrays.copyOf(scratch,size));
    }

    CellGrid apply(CellGrid old) {
        if (baseRevision >= 0 && changes.length == 0) return old;
        BlockState[] states;
        if (baseRevision < 0) {
            states = new BlockState[CellGrid.SIZE];
            Arrays.fill(states,Blocks.AIR.defaultBlockState());
        } else states = old.copyStates();
        for (int j = 0; j < changes.length; j += 2)
            states[changes[j]] = Block.stateById(changes[j+1]);
        return CellGrid.workshop(states);
    }

    private static void rotation(RegistryFriendlyByteBuf b, Quaterniondc q) {
        b.writeDouble(q.x()).writeDouble(q.y()).writeDouble(q.z()).writeDouble(q.w());
    }

    private static Quaterniond rotation(RegistryFriendlyByteBuf b) {
        return new Quaterniond(b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble());
    }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(version);
        b.writeBoolean(pose != null);
        if (pose == null) return;
        b.writeVarLong(baseRevision + 1);
        b.writeVarLong(revision);
        b.writeVec3(pose.start());
        rotation(b,pose.base());
        rotation(b,pose.middle());
        rotation(b,pose.end());
        b.writeDouble(pose.stretch());
        b.writeVarInt(changes.length/2);
        for (int value : changes) b.writeVarInt(value);
    }

    private static FramePacket read(RegistryFriendlyByteBuf b) {
        var id = b.readUUID();
        long version = b.readVarLong();
        if (!b.readBoolean()) return hide(id,version);
        long old = b.readVarLong()-1, revision = b.readVarLong();
        var pose = new PoseSample(b.readVec3(),rotation(b),rotation(b),rotation(b),b.readDouble());
        int count = b.readVarInt();
        if (version < 0 || old < -1 || revision < 0 || old > revision || count < 0 || count > CellGrid.SIZE)
            throw new DecoderException("Invalid volume update");
        int[] changes = count == 0 ? NONE : new int[count*2];
        int last = -1;
        for (int j = 0; j < changes.length; j += 2) {
            int index = b.readVarInt(), state = b.readVarInt();
            if (index <= last || index >= CellGrid.SIZE || state < 0 || Block.getId(Block.stateById(state)) != state)
                throw new DecoderException("Invalid volume entry");
            changes[j] = last = index;
            changes[j+1] = state;
        }
        return new FramePacket(id,version,old,revision,pose,changes);
    }
}
