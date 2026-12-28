package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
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
record FramePacket(UUID id, long version, long baseRevision, long revision, boolean arm, PoseSample pose, Cargo cargo, int[] changes, List<PistonSample> motion)
        implements CustomPacketPayload {
    // Only the identity and contact of an existing vanilla item. Never replicate its inventory.
    record Cargo(int entity, UUID id, net.minecraft.world.phys.Vec3 feet) {}

    static final Type<FramePacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_frame"));
    static final StreamCodec<RegistryFriendlyByteBuf, FramePacket> CODEC = StreamCodec.ofMember(FramePacket::write, FramePacket::read);
    private static final int[] NONE = {};

    @Override public Type<FramePacket> type() { return TYPE; }

    static FramePacket hide(UUID id, long version) {
        return new FramePacket(id,version,-1,0,false,null,null,NONE,List.of());
    }

    static FramePacket between(FlexRig rig, CellGrid old, long previous) {
        var current = rig.projected().cells;
        if (old == current)
            return new FramePacket(rig.id(),rig.version(),previous,rig.revision(),rig.arm(),rig.pose(),rig.grip.cargo(),NONE,List.of());
        int[] scratch = new int[CellGrid.size(rig.arm())*2];
        int size = 0;
        var air = Blocks.AIR.defaultBlockState();
        for (int i = 0; i < CellGrid.size(rig.arm()); i++) {
            var state = current.state(i);
            if (state == (old == null ? air : old.state(i))) continue;
            scratch[size++] = i;
            scratch[size++] = Block.getId(state);
        }
        return new FramePacket(rig.id(),rig.version(),old == null ? -1 : previous,rig.revision(),rig.arm(),
                rig.pose(),rig.grip.cargo(),Arrays.copyOf(scratch,size),current.motion);
    }

    CellGrid apply(CellGrid old) {
        if (baseRevision == revision && changes.length == 0 && motion.isEmpty()) return old;
        BlockState[] states;
        if (baseRevision < 0) {
            states = new BlockState[CellGrid.size(arm)];
            Arrays.fill(states,Blocks.AIR.defaultBlockState());
        } else states = old.copyStates();
        for (int j = 0; j < changes.length; j += 2)
            states[changes[j]] = Block.stateById(changes[j+1]);
        return CellGrid.workshop(states,arm,motion);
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
        b.writeBoolean(arm);
        b.writeVec3(pose.start());
        b.writeByte(pose.controls().size());
        for (var q : pose.controls()) rotation(b,q);
        b.writeDouble(pose.stretch());
        b.writeBoolean(cargo != null);
        if (cargo != null) {
            b.writeVarInt(cargo.entity);
            b.writeUUID(cargo.id);
            b.writeVec3(cargo.feet);
        }
        b.writeVarInt(changes.length/2);
        for (int value : changes) b.writeVarInt(value);
        b.writeVarInt(motion.size());
        for (var m : motion) m.write(b);
    }

    private static FramePacket read(RegistryFriendlyByteBuf b) {
        var id = b.readUUID();
        long version = b.readVarLong();
        if (!b.readBoolean()) return hide(id,version);
        long old = b.readVarLong()-1, revision = b.readVarLong();
        boolean arm = b.readBoolean();
        var start = b.readVec3();
        int n = b.readUnsignedByte();
        if (!PoseSample.validCount(n) || !arm && n != 3) throw new DecoderException("Invalid control count");
        var controls = new ArrayList<Quaterniondc>(n);
        for (int i = 0; i < n; i++) controls.add(rotation(b));
        var pose = new PoseSample(start,controls,b.readDouble());
        Cargo cargo = null;
        if (b.readBoolean()) {
            cargo = new Cargo(b.readVarInt(),b.readUUID(),b.readVec3());
            if (!arm || !Double.isFinite(cargo.feet.lengthSqr()) || cargo.feet.distanceToSqr(pose.start()) > 64*64)
                throw new DecoderException("Invalid item contact");
        }
        int count = b.readVarInt();
        if (version < 0 || old < -1 || revision < 0 || old > revision || count < 0 || count > CellGrid.size(arm))
            throw new DecoderException("Invalid volume update");
        int[] changes = count == 0 ? NONE : new int[count*2];
        int last = -1;
        for (int j = 0; j < changes.length; j += 2) {
            int index = b.readVarInt(), state = b.readVarInt();
            if (index <= last || index >= CellGrid.size(arm) || state < 0 || Block.getId(Block.stateById(state)) != state)
                throw new DecoderException("Invalid volume entry");
            changes[j] = last = index;
            changes[j+1] = state;
        }
        int parts = b.readVarInt();
        if (parts < 0 || parts > CellGrid.size(arm) || old == revision && (parts != 0 || count != 0))
            throw new DecoderException("Invalid piston count or revision");
        List<PistonSample> motion = List.of();
        if (parts > 0) {
            var unique = new HashSet<BlockPos>();
            var samples = new ArrayList<PistonSample>(parts);
            for (int i = 0; i < parts; i++) {
                var m = PistonSample.read(b,arm);
                if (!unique.add(m.pos())) throw new DecoderException("Duplicate piston position");
                samples.add(m);
            }
            motion = List.copyOf(samples);
        }
        return new FramePacket(id,version,old,revision,arm,pose,cargo,changes,motion);
    }
}
