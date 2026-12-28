package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Lab-only complete visual roster. No state keys, items, NBT or authority to commit transfers. */
record TransitAnchor(UUID structure, UUID batch, long epoch, long sequence, long tick, long phase, long seed,
                     int base, int units, Kind kind, List<Range> far, List<Group> groups, List<Local> local)
        implements CustomPacketPayload {
    static final Type<TransitAnchor> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","transit_lab"));
    static final StreamCodec<RegistryFriendlyByteBuf,TransitAnchor> CODEC = StreamCodec.ofMember(
            TransitAnchor::write,TransitAnchor::read);
    static final int LIMIT = 1024;
    enum Kind { LIVE, PAUSE, HIDE }
    record Range(int first,int count) {}
    record Local(int slot,int entity,UUID identity) {}

    // A group shares one translation and a visual palette index. Its display slots in a 2x2x2
    // cube are ordered by xyz bits. The source must really move those units together.
    record Group(int first,int count,int color,short x,short y,short z,short vx,short vy,short vz) {
        Group {
            if (first<1 || first>1_000_000 || count<1 || count>8 || color<0 || color>15)
                throw new IllegalArgumentException("Invalid group");
        }
        static Group of(int first,int count,int color,Vec3 p,Vec3 v) {
            return new Group(first,count,color,q(p.x,256),q(p.y,256),q(p.z,256),
                    q(v.x,8192),q(v.y,8192),q(v.z,8192));
        }
        private static short q(double v,int scale) {
            long n = Math.round(v*scale);
            if (!Double.isFinite(v) || n<Short.MIN_VALUE || n>Short.MAX_VALUE)
                throw new IllegalArgumentException("Unrepresentable transit coordinate");
            return (short)n;
        }
        Vec3 position() { return new Vec3(x,y,z).scale(1.0/256); }
        Vec3 velocity() { return new Vec3(vx,vy,vz).scale(1.0/8192); }
        boolean sameGroup(Group other) {
            return other!=null && first==other.first && count==other.count && color==other.color;
        }
    }

    TransitAnchor {
        if (structure==null || batch==null || epoch<1 || sequence<1 || tick<0 || phase<0 || kind==null
                || base<1 || base>1_000_000-LIMIT || units<1 || units>LIMIT
                || far.size()>units || groups.size()>units || local.size()>units
                || kind==Kind.HIDE && !(groups.isEmpty() && far.isEmpty() && local.isEmpty()))
            throw new IllegalArgumentException("Invalid transit header");
        far = List.copyOf(far);
        groups = List.copyOf(groups);
        local = List.copyOf(local);
        var used = new BitSet(units);
        int last = -1;
        for (var run : far) last = claim(used,base,units,last,run.first,run.count);
        last = -1;
        for (var group : groups) last = claim(used,base,units,last,group.first,group.count);
        last = -1;
        var ids = new HashSet<Integer>();
        var entities = new HashSet<UUID>();
        for (var unit : local) {
            last = claim(used,base,units,last,unit.slot,1);
            if (unit.entity<1 || unit.identity==null || !ids.add(unit.entity) || !entities.add(unit.identity))
                throw new IllegalArgumentException("Duplicate local contact");
        }
    }

    private static int claim(BitSet used,int base,int units,int last,int first,int count) {
        if (count<1 || count>units || first<base || first>base+units-count || first<last)
            throw new IllegalArgumentException("Invalid transit range");
        int offset = first-base, next = used.nextSetBit(offset);
        if (next>=0 && next<offset+count) throw new IllegalArgumentException("Duplicate transit material");
        used.set(offset,offset+count);
        return first+count;
    }

    boolean far(int slot) {
        int lo=0, hi=far.size()-1;
        while (lo<=hi) {
            int k = (lo+hi)>>>1;
            var run = far.get(k);
            if (slot<run.first) hi = k-1;
            else if (slot>=run.first+run.count) lo = k+1;
            else return true;
        }
        return false;
    }

    boolean local(int slot,int entity,UUID identity) {
        for (var unit : local)
            if (unit.slot==slot) return unit.entity==entity && unit.identity.equals(identity);
        return false;
    }

    @Override public Type<TransitAnchor> type() { return TYPE; }

    Group find(int slot) {
        int lo = 0, hi = groups.size()-1;
        while (lo<=hi) {
            int k = (lo+hi)>>>1;
            var group = groups.get(k);
            if (slot<group.first) hi = k-1;
            else if (slot>=group.first+group.count) lo = k+1;
            else return group;
        }
        return null;
    }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(structure);
        b.writeUUID(batch);
        b.writeVarLong(epoch);
        b.writeVarLong(sequence);
        b.writeVarLong(tick);
        b.writeVarLong(phase);
        b.writeLong(seed);
        b.writeVarInt(base);
        b.writeVarInt(units);
        b.writeByte(kind.ordinal());
        b.writeVarInt(far.size());
        for (var run : far) {
            b.writeVarInt(run.first-base);
            b.writeVarInt(run.count);
        }
        b.writeVarInt(groups.size());
        for (var g : groups) {
            b.writeVarInt(g.first-base);
            b.writeByte(g.color<<4 | (g.count-1));
            b.writeShort(g.x).writeShort(g.y).writeShort(g.z);
            b.writeShort(g.vx).writeShort(g.vy).writeShort(g.vz);
        }
        b.writeVarInt(local.size());
        for (var unit : local) {
            b.writeVarInt(unit.slot-base);
            b.writeVarInt(unit.entity);
            b.writeUUID(unit.identity);
        }
    }

    private static int size(RegistryFriendlyByteBuf b,int bytes) {
        int n = b.readVarInt();
        if (n<0 || n>LIMIT || b.readableBytes()<n*bytes) throw new DecoderException("Invalid transit span");
        return n;
    }

    private static TransitAnchor read(RegistryFriendlyByteBuf b) {
        try {
            UUID id = b.readUUID(), batch = b.readUUID();
            long epoch = b.readVarLong(), sequence = b.readVarLong(), tick = b.readVarLong();
            long phase = b.readVarLong(), seed = b.readLong();
            int base = b.readVarInt(), units = b.readVarInt(), kind = b.readUnsignedByte();
            if (kind>=Kind.values().length) throw new DecoderException("Invalid transit mode");
            int runs = size(b,2);
            var far = new ArrayList<Range>(runs);
            for (int i=0;i<runs;i++) far.add(new Range(base+b.readVarInt(),b.readVarInt()));
            int n = size(b,14);
            var list = new ArrayList<Group>(n);
            for (int i=0;i<n;i++) {
                int first = base+b.readVarInt(), bits = b.readUnsignedByte();
                list.add(new Group(first,(bits&15)+1,bits>>>4,b.readShort(),b.readShort(),b.readShort(),
                        b.readShort(),b.readShort(),b.readShort()));
            }
            int locals = size(b,18);
            var local = new ArrayList<Local>(locals);
            for (int i=0;i<locals;i++) local.add(new Local(base+b.readVarInt(),b.readVarInt(),b.readUUID()));
            return new TransitAnchor(id,batch,epoch,sequence,tick,phase,seed,base,units,Kind.values()[kind],far,list,local);
        } catch (IllegalArgumentException | IndexOutOfBoundsException bad) {
            throw new DecoderException("Invalid transit packet",bad);
        }
    }
}
