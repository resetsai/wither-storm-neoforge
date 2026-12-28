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
record FramePacket(UUID id, long version, long baseRevision, long revision, GridLayout layout, PoseSample pose,
                   double leftStretch, Cargo cargo, int[] changes, List<PistonSample> motion)
        implements CustomPacketPayload {
    // Only the identity and contact of an existing vanilla item. Never replicate its inventory.
    record Cargo(int entity, UUID id, net.minecraft.world.phys.Vec3 feet) {}

    static final Type<FramePacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_frame"));
    static final StreamCodec<RegistryFriendlyByteBuf, FramePacket> CODEC = StreamCodec.ofMember(FramePacket::write, FramePacket::read);
    private static final int[] NONE = {};
    // 0/1 and 3/5/9 keep their exact flex7 wire values. An old reader rejects 0x89
    // before consuming any rotations, rather than treating a two-sided chart as one long arm.
    private static final int TWIN_CONTROLS = 0x89;
    // BODY has nine controls, one unit scale and five angles. Existing headers stay byte-exact.
    private static final int BODY_CONTROLS = 0xc9;
    // Keep ownership independent of the block type, including mask-only deltas.
    private static final int COVER = 1 << 29;

    FramePacket(UUID id,long version,long baseRevision,long revision,boolean arm,PoseSample pose,
                Cargo cargo,int[] changes,List<PistonSample> motion) {
        this(id,version,baseRevision,revision,GridLayout.of(arm),pose,pose==null ? 1 : pose.stretch(),
                cargo,changes,motion);
    }

    FramePacket {
        if (pose!=null && !layout.accepts(pose,leftStretch)) throw new IllegalArgumentException("Invalid volume pose");
        if (cargo!=null && layout!=GridLayout.ARM) throw new IllegalArgumentException("Unexpected item contact");
    }

    boolean arm() { return layout==GridLayout.ARM; }
    Lattice map() { return layout.map(pose,leftStretch); }

    @Override public Type<FramePacket> type() { return TYPE; }

    static FramePacket hide(UUID id, long version) {
        return new FramePacket(id,version,-1,0,false,null,null,NONE,List.of());
    }

    static FramePacket between(FlexRig rig, CellGrid old, long previous) {
        return between(rig.id(),rig.version(),previous,rig.revision(),rig.layout(),rig.pose(),
                rig.pose().stretch(),rig.grip.cargo(),old,rig.projected().cells);
    }

    static FramePacket between(UUID id,long version,long previous,long revision,GridLayout layout,
                               PoseSample pose,double leftStretch,Cargo cargo,CellGrid old,CellGrid current) {
        if (!current.matches(layout) || pose==null) throw new IllegalArgumentException("Incompatible volume");
        if ((previous<0 || old!=current) && !layout.validMaterials(current)) throw new IllegalArgumentException("Material outside body");
        if (previous<0 || old!=null && !old.matches(layout)) old = null; // A layout change always requires a full baseline.
        if (old == current)
            return new FramePacket(id,version,previous,revision,layout,pose,leftStretch,cargo,NONE,List.of());
        int[] scratch = new int[layout.size()*2];
        int size = 0;
        var air = Blocks.AIR.defaultBlockState();
        for (int i = 0; i < layout.size(); i++) {
            var state = current.state(i);
            boolean coated = current.coated(i);
            if (state == (old == null ? air : old.state(i)) && coated == (old != null && old.coated(i))) continue;
            // Some dimensions use noncanonical air in the empty part of the rectangular chart.
            if (layout==GridLayout.BODY && state.isAir() && !layout.containsIndex(i)) continue;
            scratch[size++] = i;
            scratch[size++] = Block.getId(state) | (coated ? COVER : 0);
        }
        return new FramePacket(id,version,old == null ? -1 : previous,revision,layout,
                pose,leftStretch,cargo,Arrays.copyOf(scratch,size),current.motion);
    }

    CellGrid apply(CellGrid old) {
        if (baseRevision>=0 && (old==null || !old.matches(layout)))
            throw new IllegalArgumentException("Missing volume baseline");
        if (baseRevision == revision && changes.length == 0 && motion.isEmpty()) return old;
        BlockState[] states;
        if (baseRevision < 0) {
            states = new BlockState[layout.size()];
            Arrays.fill(states,Blocks.AIR.defaultBlockState());
        } else states = old.copyStates();
        var coat = baseRevision < 0 ? new java.util.BitSet() : old.copyCover();
        for (int j = 0; j < changes.length; j += 2) {
            if (!layout.containsIndex(changes[j])) throw new IllegalArgumentException("Invalid material address");
            states[changes[j]] = Block.stateById(changes[j+1] & ~COVER);
            coat.set(changes[j], (changes[j+1] & COVER) != 0);
        }
        return CellGrid.workshop(states,layout,motion).cover(coat);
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
        b.writeBoolean(layout!=GridLayout.ROOM);
        b.writeVec3(pose.start());
        b.writeByte(layout==GridLayout.BODY ? BODY_CONTROLS :
                layout==GridLayout.TWIN ? TWIN_CONTROLS : pose.controls().size());
        for (var q : pose.controls()) rotation(b,q);
        b.writeDouble(pose.stretch());
        if (layout==GridLayout.TWIN) b.writeDouble(leftStretch);
        if (layout==GridLayout.BODY) {
            var a=pose.angles();
            b.writeDouble(a.yaw()).writeDouble(a.pitch()).writeDouble(a.roll()).writeDouble(a.upper()).writeDouble(a.lower());
        }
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
        int kind = b.readUnsignedByte();
        if (kind>1) throw new DecoderException("Invalid volume header");
        var start = b.readVec3();
        int n = b.readUnsignedByte();
        var layout = kind==0 ? GridLayout.ROOM : n==TWIN_CONTROLS ? GridLayout.TWIN :
                n==BODY_CONTROLS ? GridLayout.BODY : GridLayout.ARM;
        if (layout==GridLayout.TWIN || layout==GridLayout.BODY) n = 9;
        if (!PoseSample.validCount(n) || layout==GridLayout.ROOM && n!=3)
            throw new DecoderException("Invalid control count");
        if (layout==GridLayout.BODY && b.readableBytes()<n*32+48+3) throw new DecoderException("Truncated body frame");
        var controls = new ArrayList<Quaterniondc>(n);
        for (int i = 0; i < n; i++) controls.add(rotation(b));
        PoseSample pose;
        try {
            double stretch=b.readDouble();
            var angles=layout==GridLayout.BODY ? new BodyAngles(b.readDouble(),b.readDouble(),b.readDouble(),
                    b.readDouble(),b.readDouble()) : BodyAngles.REST;
            pose = new PoseSample(start,controls,stretch,angles);
        } catch (IllegalArgumentException ex) {
            throw new DecoderException("Invalid volume pose",ex);
        }
        double leftStretch = layout==GridLayout.TWIN ? b.readDouble() : pose.stretch();
        if (!layout.accepts(pose,leftStretch)) throw new DecoderException("Invalid volume stretch");
        Cargo cargo = null;
        if (b.readBoolean()) {
            cargo = new Cargo(b.readVarInt(),b.readUUID(),b.readVec3());
            if (layout!=GridLayout.ARM || !Double.isFinite(cargo.feet.lengthSqr()) || cargo.feet.distanceToSqr(pose.start()) > 64*64)
                throw new DecoderException("Invalid item contact");
        }
        int count = b.readVarInt();
        if (version < 0 || old < -1 || revision < 0 || old > revision || count < 0 || count > layout.size())
            throw new DecoderException("Invalid volume update");
        int[] changes = count == 0 ? NONE : new int[count*2];
        int last = -1;
        for (int j = 0; j < changes.length; j += 2) {
            int index = b.readVarInt(), state = b.readVarInt();
            int raw = state & ~COVER;
            var block = Block.stateById(raw);
            if (index <= last || !layout.containsIndex(index) || raw < 0 || raw >= COVER || Block.getId(block) != raw
                    || raw != state && (!BlockCargo.supports(block.getBlock()) || !block.getFluidState().isEmpty()))
                throw new DecoderException("Invalid volume entry");
            changes[j] = last = index;
            changes[j+1] = state;
        }
        int parts = b.readVarInt();
        if (parts < 0 || parts > layout.size() || old == revision && (parts != 0 || count != 0))
            throw new DecoderException("Invalid piston count or revision");
        List<PistonSample> motion = List.of();
        if (parts > 0) {
            var unique = new HashSet<BlockPos>();
            var samples = new ArrayList<PistonSample>(parts);
            for (int i = 0; i < parts; i++) {
                var m = PistonSample.read(b,layout);
                if (!unique.add(m.pos())) throw new DecoderException("Duplicate piston position");
                samples.add(m);
            }
            motion = List.copyOf(samples);
        }
        return new FramePacket(id,version,old,revision,layout,pose,leftStretch,cargo,changes,motion);
    }
}
