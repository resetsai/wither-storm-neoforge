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
                  List<FlowPath.Unit> added,List<UUID> removed,List<Vec3> lag,RingWave.Pulse pulse)
        implements CustomPacketPayload {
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
        pulse = pulse==null ? RingWave.Pulse.NONE : pulse;
        if (!added.isEmpty() || !removed.isEmpty()) {
            var ids = new HashSet<UUID>();
            for (var unit : added) if (unit.born()>tick || !ids.add(unit.id()))
                throw new DecoderException("Duplicate or future flow unit");
            for (var id : removed) if (!ids.add(id)) throw new DecoderException("Conflicting flow removal");
        }
    }

    FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
               List<FlowPath.Unit> added,List<UUID> removed) {
        this(structure,serial,tick,base,revision,center,radius,added,removed,RingDisk.lagList(),RingWave.Pulse.NONE);
    }

    FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
               List<FlowPath.Unit> added,List<UUID> removed,List<Vec3> lag) {
        this(structure,serial,tick,base,revision,center,radius,added,removed,lag,RingWave.Pulse.NONE);
    }

    static FlowPacket hide(UUID structure,long serial,long tick) {
        return new FlowPacket(structure,serial,tick,-1,0,null,0,List.of(),List.of(),RingDisk.lagList(),RingWave.Pulse.NONE);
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
        b.writeVarInt(added.size());
        b.writeVarInt(removed.size());
        for (var unit : added) {
            b.writeUUID(unit.id());
            b.writeVarLong(tick-unit.born());
            var p = unit.source();
            boolean voxel = centered(p.x) && centered(p.y) && centered(p.z);
            int origin = unit.origin()==null ? 0 : center.equals(unit.origin()) ? 2 : 4;
            // look occupies the unused high nibble so look==0 keeps the legacy byte.
            b.writeByte(origin | (voxel ? 1 : 0) | (unit.peel()==null?0:8) | ((unit.look()&0x0f)<<4));
            if (voxel) {
                writeOffset(b,p.x,center.x);
                writeOffset(b,p.y,center.y);
                writeOffset(b,p.z,center.z);
            } else b.writeVec3(p);
            if (origin==4) b.writeVec3(unit.origin());
            if (unit.peel()!=null) b.writeByte(unit.peel().packed());
        }
        for (var id : removed) b.writeUUID(id);
        pulse.write(b);
        if (lagActive(lag)) {
            b.writeByte(0xA6);
            for (var offset : lag) b.writeVec3(offset);
        }
    }

    private static boolean lagActive(List<Vec3> lag) {
        for (var offset : lag) if (offset.lengthSqr()>0) return true;
        return false;
    }

    private static List<Vec3> readLag(RegistryFriendlyByteBuf b) {
        if (!b.isReadable()) return List.of(Vec3.ZERO,Vec3.ZERO,Vec3.ZERO,Vec3.ZERO,Vec3.ZERO);
        if (b.readUnsignedByte()!=0xA6) throw new DecoderException("Invalid ring lag");
        var lag=new ArrayList<Vec3>(RingDisk.LAYERS);
        for (int i=0;i<RingDisk.LAYERS;i++) lag.add(b.readVec3());
        return lag;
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
            int n = b.readVarInt(), m = b.readVarInt();
            if (n<0 || n>LIMIT || m<0 || m>LIMIT || b.readableBytes()<21*n+16*m)
                throw new DecoderException("Invalid flow count");
            var added = new ArrayList<FlowPath.Unit>(n);
            var removed = new ArrayList<UUID>(m);
            for (int i=0;i<n;i++) {
                var id = b.readUUID();
                long age = b.readVarLong();
                int raw = b.readUnsignedByte();
                byte look = (byte)(raw>>>4);
                int flags = raw&0x0f;
                boolean peel=(flags&8)!=0;
                flags&=~8;
                if (age<0 || age>tick || flags>5 || peel && flags!=3 && flags!=5) throw new DecoderException("Invalid flow birth");
                var source = (flags&1)==0 ? b.readVec3() : new Vec3(readOffset(b,center.x),
                        readOffset(b,center.y),readOffset(b,center.z));
                var origin = flags>=4 ? b.readVec3() : flags>=2 ? center : null;
                var unit = new FlowPath.Unit(id,tick-age,source,origin,peel?FlowPath.Peel.unpack(b.readByte()):null);
                added.add(unit.withLook(look));
            }
            for (int i=0;i<m;i++) removed.add(b.readUUID());
            var pulse=!b.isReadable() || b.getUnsignedByte(b.readerIndex())!=0xA5
                    ? RingWave.Pulse.NONE : RingWave.Pulse.read(b);
            var lag=readLag(b);
            if (b.isReadable()) throw new DecoderException("Trailing flow bytes");
            return new FlowPacket(structure,serial,tick,base,revision,center,radius,added,removed,lag,pulse);
        } catch (IllegalArgumentException | IndexOutOfBoundsException error) {
            throw new DecoderException("Invalid material flow",error);
        }
    }
}
