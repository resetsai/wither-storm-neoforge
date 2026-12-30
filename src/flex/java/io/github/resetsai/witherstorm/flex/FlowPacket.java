package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** A public motion anchor and changes to the set of real units. No block identity or inventory payload. */
record FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
                  List<FlowPath.Unit> added,List<UUID> removed,List<Vec3> lag) implements CustomPacketPayload {
    static final int LIMIT = 8192;
    static final Type<FlowPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","material_flow"));
    static final StreamCodec<RegistryFriendlyByteBuf,FlowPacket> CODEC = StreamCodec.ofMember(
            FlowPacket::write,FlowPacket::read);

    FlowPacket {
        if (structure==null || serial<1 || tick<0 || base< -1 || revision<0 || revision>serial || base>revision
                || added.size()>LIMIT || removed.size()>LIMIT || base<0 && !removed.isEmpty())
            throw new DecoderException("Invalid flow header");
        if (center==null) {
            if (base!=-1 || revision!=0 || !added.isEmpty() || radius!=0)
                throw new DecoderException("Invalid flow removal");
        } else if (!FlowPath.valid(center) || !FlowPath.valid(radius) || revision==0 || base==0
                || (base==revision)!=(added.isEmpty() && removed.isEmpty())) {
            throw new DecoderException("Invalid flow anchor");
        }
        added = List.copyOf(added);
        removed = List.copyOf(removed);
        lag = lag==null ? RingDisk.lagList() : List.copyOf(lag);
        if (lag.size()!=RingDisk.LAYERS) throw new DecoderException("Invalid ring lag");
        if (!added.isEmpty() || !removed.isEmpty()) {
            var ids = new HashSet<UUID>();
            for (var unit : added) if (unit.born()>tick || !ids.add(unit.id()))
                throw new DecoderException("Duplicate or future flow unit");
            for (var id : removed) if (!ids.add(id)) throw new DecoderException("Conflicting flow removal");
        }
    }

    FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
               List<FlowPath.Unit> added,List<UUID> removed) {
        this(structure,serial,tick,base,revision,center,radius,added,removed,RingDisk.lagList());
    }

    static FlowPacket hide(UUID structure,long serial,long tick) {
        return new FlowPacket(structure,serial,tick,-1,0,null,0,List.of(),List.of(),RingDisk.lagList());
    }

    @Override public Type<FlowPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(structure);
        b.writeVarLong(serial);
        b.writeVarLong(tick);
        b.writeBoolean(center!=null);
        if (center==null) return;
        b.writeVarLong(base+1);
        b.writeVarLong(revision);
        b.writeVec3(center);
        b.writeDouble(radius);
        for (var offset : lag) b.writeVec3(offset);
        b.writeVarInt(added.size());
        b.writeVarInt(removed.size());
        for (var unit : added) {
            b.writeUUID(unit.id());
            b.writeVarLong(tick-unit.born());
            var p = unit.source();
            boolean voxel = centered(p.x) && centered(p.y) && centered(p.z);
            int origin = unit.origin()==null ? 0 : center.equals(unit.origin()) ? 2 : 4;
            b.writeByte(origin | (voxel ? 1 : 0) | (unit.peel()==null?0:8));
            if (voxel) {
                writeOffset(b,p.x,center.x);
                writeOffset(b,p.y,center.y);
                writeOffset(b,p.z,center.z);
            } else b.writeVec3(p);
            if (origin==4) b.writeVec3(unit.origin());
            if (unit.peel()!=null) b.writeByte(unit.peel().packed());
            b.writeByte(unit.look());
        }
        for (var id : removed) b.writeUUID(id);
    }

    // Preserve exact block centers at arbitrary build heights, including Y beyond packed BlockPos.
    private static boolean centered(double x) { return x==Math.floor(x)+.5; }

    private static void writeOffset(RegistryFriendlyByteBuf b,double source,double origin) {
        int n = (int)Math.floor(source)-(int)Math.floor(origin);
        b.writeVarInt((n<<1)^(n>>31));
    }

    private static double readOffset(RegistryFriendlyByteBuf b,double origin) {
        int n = b.readVarInt();
        return Math.floor(origin)+((n>>>1)^-(n&1))+.5;
    }

    private static FlowPacket read(RegistryFriendlyByteBuf b) {
        try {
            var structure = b.readUUID();
            long serial = b.readVarLong(), tick = b.readVarLong();
            if (!b.readBoolean()) return hide(structure,serial,tick);
            long base = b.readVarLong()-1, revision = b.readVarLong();
            var center = b.readVec3();
            double radius = b.readDouble();
            var lag = new Vec3[RingDisk.LAYERS];
            for (int i=0;i<lag.length;i++) lag[i]=b.readVec3();
            var offsets = List.of(lag[0],lag[1],lag[2],lag[3],lag[4]);
            int n = b.readVarInt(), m = b.readVarInt();
            if (n<0 || n>LIMIT || m<0 || m>LIMIT || b.readableBytes()<22*n+16*m)
                throw new DecoderException("Invalid flow count");
            var added = new ArrayList<FlowPath.Unit>(n);
            var removed = new ArrayList<UUID>(m);
            for (int i=0;i<n;i++) {
                var id = b.readUUID();
                long age = b.readVarLong();
                int flags = b.readUnsignedByte();
                boolean peel=(flags&8)!=0;
                flags&=~8;
                if (age<0 || age>tick || flags>5 || peel && flags!=3 && flags!=5) throw new DecoderException("Invalid flow birth");
                var source = (flags&1)==0 ? b.readVec3() : new Vec3(readOffset(b,center.x),
                        readOffset(b,center.y),readOffset(b,center.z));
                var origin = flags>=4 ? b.readVec3() : flags>=2 ? center : null;
                var unit = new FlowPath.Unit(id,tick-age,source,origin,peel?FlowPath.Peel.unpack(b.readByte()):null);
                added.add(unit.withLook(b.readByte()));
            }
            for (int i=0;i<m;i++) removed.add(b.readUUID());
            return new FlowPacket(structure,serial,tick,base,revision,center,radius,added,removed,offsets);
        } catch (IllegalArgumentException | IndexOutOfBoundsException error) {
            throw new DecoderException("Invalid material flow",error);
        }
    }
}
