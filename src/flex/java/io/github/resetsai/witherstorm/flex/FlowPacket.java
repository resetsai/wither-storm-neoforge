package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** A public motion anchor and changes to the set of real units (flow4). No block identity or inventory payload. */
record FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
                  List<FlowPath.Unit> added,List<UUID> removed,List<FlowPath.Unit> updated)
        implements CustomPacketPayload {
    static final int LIMIT = 8192;
    static final int FLAG_PEEL = 8;
    static final int FLAG_VISUAL = 16;
    static final int FLAG_TARGET = 32;
    private static final int KIND_HIDE = 0;
    private static final int KIND_BASIC = 1;
    private static final int KIND_UPDATED = 2;
    static final Type<FlowPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","material_flow"));
    static final StreamCodec<RegistryFriendlyByteBuf,FlowPacket> CODEC = StreamCodec.ofMember(
            FlowPacket::write,FlowPacket::read);

    FlowPacket(UUID structure,long serial,long tick,long base,long revision,Vec3 center,double radius,
               List<FlowPath.Unit> added,List<UUID> removed) {
        this(structure,serial,tick,base,revision,center,radius,added,removed,List.of());
    }

    FlowPacket {
        if (structure==null || serial<1 || tick<0 || base<-1 || revision<0 || revision>serial || base>revision
                || added.size()>LIMIT || removed.size()>LIMIT || updated.size()>LIMIT
                || (long)added.size()+removed.size()+updated.size()>LIMIT
                || base<0 && (!removed.isEmpty() || !updated.isEmpty()))
            throw new DecoderException("Invalid flow header");
        if (center==null) {
            if (base!=-1 || revision!=0 || !added.isEmpty() || !updated.isEmpty() || radius!=0)
                throw new DecoderException("Invalid flow removal");
        } else if (!FlowPath.valid(center) || !FlowPath.valid(radius) || revision==0 || base==0
                || (base==revision)!=(added.isEmpty() && removed.isEmpty() && updated.isEmpty())) {
            throw new DecoderException("Invalid flow anchor");
        }
        added = List.copyOf(added);
        removed = List.copyOf(removed);
        updated = List.copyOf(updated);
        if (!added.isEmpty() || !removed.isEmpty() || !updated.isEmpty()) {
            var ids = new HashSet<UUID>();
            for (var unit : added) {
                if (unit.born()>tick || (unit.target()!=null && unit.target().launchTick()>tick) || !ids.add(unit.id()))
                    throw new DecoderException("Duplicate or future flow unit");
            }
            for (var id : removed) if (!ids.add(id)) throw new DecoderException("Conflicting flow removal");
            for (var unit : updated) {
                if (unit.born()>tick || (unit.target()!=null && unit.target().launchTick()>tick) || !ids.add(unit.id()))
                    throw new DecoderException("Duplicate or future flow update");
            }
        }
    }

    static FlowPacket hide(UUID structure,long serial,long tick) {
        return new FlowPacket(structure,serial,tick,-1,0,null,0,List.of(),List.of(),List.of());
    }

    @Override public Type<FlowPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(structure);
        b.writeVarLong(serial);
        b.writeVarLong(tick);
        if (center==null) {
            b.writeByte(KIND_HIDE);
            return;
        }
        b.writeByte(updated.isEmpty() ? KIND_BASIC : KIND_UPDATED);
        b.writeVarLong(base+1);
        b.writeVarLong(revision);
        b.writeVec3(center);
        b.writeDouble(radius);
        b.writeVarInt(added.size());
        b.writeVarInt(removed.size());
        if (!updated.isEmpty()) b.writeVarInt(updated.size());
        for (var unit : added) writeUnit(b,unit);
        for (var id : removed) b.writeUUID(id);
        for (var unit : updated) writeUnit(b,unit);
    }

    private void writeUnit(RegistryFriendlyByteBuf b,FlowPath.Unit unit) {
        b.writeUUID(unit.id());
        b.writeVarLong(tick-unit.born());
        var p = unit.source();
        boolean voxel = centered(p.x) && centered(p.y) && centered(p.z);
        int origin = unit.origin()==null ? 0 : center.equals(unit.origin()) ? 2 : 4;
        int flags = origin | (voxel ? 1 : 0)
                | (unit.peel()==null ? 0 : FLAG_PEEL)
                | (unit.visual()==0 ? 0 : FLAG_VISUAL)
                | (unit.target()==null ? 0 : FLAG_TARGET);
        b.writeByte(flags);
        if (voxel) {
            writeOffset(b,p.x,center.x);
            writeOffset(b,p.y,center.y);
            writeOffset(b,p.z,center.z);
        } else b.writeVec3(p);
        if (origin==4) b.writeVec3(unit.origin());
        if (unit.peel()!=null) b.writeByte(unit.peel().packed());
        if (unit.visual()!=0) b.writeShort(unit.visual());
        if (unit.target()!=null) {
            var tgt = unit.target();
            writeBlockOffset(b,tgt.pos().getX(),center.x);
            writeBlockOffset(b,tgt.pos().getY(),center.y);
            writeBlockOffset(b,tgt.pos().getZ(),center.z);
            b.writeVarLong(tick-tgt.launchTick());
            b.writeVarInt(tgt.duration());
            b.writeByte(tgt.packFaceMode());
        }
    }

    // Preserve exact block centers at arbitrary build heights, including Y beyond packed BlockPos.
    private static boolean centered(double x) { return x==Math.floor(x)+.5; }

    private static void writeOffset(RegistryFriendlyByteBuf b,double source,double origin) {
        writeBlockOffset(b,(int)Math.floor(source),origin);
    }

    private static void writeBlockOffset(RegistryFriendlyByteBuf b,int coord,double origin) {
        int n = coord-(int)Math.floor(origin);
        b.writeVarInt((n<<1)^(n>>31));
    }

    private static int readBlockOffset(RegistryFriendlyByteBuf b,double origin) {
        int n = b.readVarInt();
        long v = (long)Math.floor(origin)+(long)((n>>>1)^-(n&1));
        if (v<-30_000_128L || v>30_000_128L) throw new DecoderException("Invalid flow offset");
        return (int)v;
    }

    private static double readOffset(RegistryFriendlyByteBuf b,double origin) {
        return readBlockOffset(b,origin)+.5;
    }

    private static FlowPath.Unit readUnit(RegistryFriendlyByteBuf b,long tick,Vec3 center) {
        var id = b.readUUID();
        long age = b.readVarLong();
        int flags = b.readUnsignedByte();
        boolean peel = (flags&FLAG_PEEL)!=0;
        boolean hasVisual = (flags&FLAG_VISUAL)!=0;
        boolean hasTarget = (flags&FLAG_TARGET)!=0;
        flags &= ~(FLAG_PEEL|FLAG_VISUAL|FLAG_TARGET);
        if (age<0 || age>tick || flags>5 || peel && flags!=3 && flags!=5)
            throw new DecoderException("Invalid flow birth");
        var source = (flags&1)==0 ? b.readVec3() : new Vec3(readOffset(b,center.x),
                readOffset(b,center.y),readOffset(b,center.z));
        var origin = flags>=4 ? b.readVec3() : flags>=2 ? center : null;
        var peelValue = peel ? FlowPath.Peel.unpack(b.readByte()) : null;
        short visual = hasVisual ? b.readShort() : 0;
        if (!FlowPath.validVisual(visual)) throw new DecoderException("Invalid flow visual");
        FlowPath.Target target = null;
        if (hasTarget) {
            int tx = readBlockOffset(b,center.x);
            int ty = readBlockOffset(b,center.y);
            int tz = readBlockOffset(b,center.z);
            long launchAge = b.readVarLong();
            int duration = b.readVarInt();
            byte faceMode = b.readByte();
            if (launchAge<0 || launchAge>tick || duration<=0 || duration>FlowPath.Target.MAX_DURATION
                    || !FlowPath.Target.validFaceMode(faceMode))
                throw new DecoderException("Invalid flow target");
            target = new FlowPath.Target(new BlockPos(tx,ty,tz),tick-launchAge,duration,
                    FlowPath.Target.unpackFace(faceMode),FlowPath.Target.unpackMode(faceMode));
        }
        return new FlowPath.Unit(id,tick-age,source,origin,peelValue,visual,target);
    }

    private static FlowPacket read(RegistryFriendlyByteBuf b) {
        try {
            var structure = b.readUUID();
            long serial = b.readVarLong(), tick = b.readVarLong();
            int kind = b.readUnsignedByte();
            if (kind==KIND_HIDE) return hide(structure,serial,tick);
            if (kind!=KIND_BASIC && kind!=KIND_UPDATED) throw new DecoderException("Invalid flow kind");
            long rawBase = b.readVarLong();
            if (rawBase<0) throw new DecoderException("Invalid flow header");
            long base = rawBase-1, revision = b.readVarLong();
            var center = b.readVec3();
            double radius = b.readDouble();
            if (!FlowPath.valid(center) || !FlowPath.valid(radius))
                throw new DecoderException("Invalid flow bounds");
            int n = b.readVarInt(), m = b.readVarInt();
            int u = kind==KIND_UPDATED ? b.readVarInt() : 0;
            if (n<0 || n>LIMIT || m<0 || m>LIMIT || u<0 || u>LIMIT
                    || (kind==KIND_UPDATED && u==0)
                    || (long)n+m+u>LIMIT
                    || b.readableBytes()<21L*n+16L*m+21L*u)
                throw new DecoderException("Invalid flow count");
            var added = new ArrayList<FlowPath.Unit>(n);
            var removed = new ArrayList<UUID>(m);
            var updated = new ArrayList<FlowPath.Unit>(u);
            for (int i=0;i<n;i++) added.add(readUnit(b,tick,center));
            for (int i=0;i<m;i++) removed.add(b.readUUID());
            for (int i=0;i<u;i++) updated.add(readUnit(b,tick,center));
            return new FlowPacket(structure,serial,tick,base,revision,center,radius,added,removed,updated);
        } catch (IllegalArgumentException | IndexOutOfBoundsException error) {
            throw new DecoderException("Invalid material flow",error);
        }
    }
}
