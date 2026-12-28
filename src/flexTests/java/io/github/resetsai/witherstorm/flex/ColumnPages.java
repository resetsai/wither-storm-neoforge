package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Development-only stream of bounded windows of static material. X is longitudinal, in the
 * original chart. A 64-ring page owns faces. Its four 16-ring slices and two read-only neighbours
 * supply geometry and lighting. No state in the stream owns a block entity or a chunk ticket.
 */
record ColumnPages(int length, int y0, int y1, int z0, int z1) {
    private static final int PAGE = 64, SLICE = 16, MAX_WINDOW = 256;

    ColumnPages {
        if (length <= 0 || length > 30_000_000 || y0 < -128 || y1 > 128 || y0 > y1
                || z0 < -128 || z1 > 128 || z0 > z1 || (y1-y0+1)*(z1-z0+1) > 128)
            throw new IllegalArgumentException("Invalid column bounds");
    }

    private boolean valid(int first, int last) {
        return first >= 0 && first <= last && last < length && last-first < MAX_WINDOW;
    }
    private int begin(int first) { return Math.max(0,first/PAGE*(PAGE/SLICE)-1); }
    private int end(int last) { return Math.min((length-1)/SLICE,(last/PAGE+1)*(PAGE/SLICE)); }
    private int size(int index) { return Math.min(SLICE,length-index*SLICE)*(y1-y0+1)*(z1-z0+1); }
    private int offset(BlockPos p) {
        return ((p.getX()%SLICE)*(y1-y0+1)+p.getY()-y0)*(z1-z0+1)+p.getZ()-z0;
    }

    private record Slice(int index, BlockState[] states) {}
    record Frame(ColumnPages layout, UUID id, long serial, long base, long revision,
                 int first, int last, List<Slice> updates) {
        Frame { updates = List.copyOf(updates); }
        int count() { return updates.size(); }
    }

    record Page(int first, int last, CellGrid cells) {
        /** Clip ownership to the request. The backing cells retain the whole page and its halo. */
        boolean contains(BlockPos p) { return p.getX() >= first && p.getX() <= last; }
    }

    private static boolean supported(BlockState state) {
        // Moving parts also need a PistonSample. This probe cannot silently approximate one.
        return state != null && !state.is(Blocks.MOVING_PISTON);
    }

    /** One stream per activation of one observer. All reads occur on the source's owning thread. */
    final class Writer {
        private final UUID id = UUID.randomUUID();
        private long serial, revision = -1;
        private boolean closed;
        private Map<Integer,Slice> sent = Map.of();

        UUID id() { return id; }
        int resident() { return sent.size(); }

        /** A revision denotes one immutable material snapshot, independently of camera movement. */
        Frame capture(long nextRevision, int first, int last, boolean full, Function<BlockPos,BlockState> read) {
            return capture(nextRevision,first,last,full,i -> false,read);
        }

        /** Shared is relative to the last successfully captured snapshot. New slices are always read. */
        Frame capture(long nextRevision, int first, int last, boolean full, IntPredicate shared,
                      Function<BlockPos,BlockState> read) {
            if (closed) throw new IllegalStateException("Closed page stream");
            if (!valid(first,last) || nextRevision < 0 || nextRevision < revision)
                throw new IllegalArgumentException("Invalid window or old material");
            var next = new HashMap<Integer,Slice>();
            var updates = new ArrayList<Slice>();
            var pos = new BlockPos.MutableBlockPos();
            for (int i = begin(first); i <= end(last); i++) {
                Slice old = sent.get(i);
                Slice sample = old!=null && (nextRevision==revision || shared.test(i))
                        ? old : capture(i,old,pos,read);
                if (full || sample != old) updates.add(sample);
                next.put(i,sample);
            }
            // Commit only after every requested cell has been read successfully.
            var result = new Frame(ColumnPages.this,id,Math.incrementExact(serial),full ? 0 : serial,
                    nextRevision,first,last,updates);
            sent = next;
            revision = nextRevision;
            serial = result.serial;
            return result;
        }

        private Slice capture(int i, Slice old, BlockPos.MutableBlockPos pos, Function<BlockPos,BlockState> read) {
            BlockState[] states = old == null ? new BlockState[size(i)] : old.states;
            int k = 0;
            for (int x = i*SLICE; x < Math.min(length,(i+1)*SLICE); x++) {
                for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
                    var value = read.apply(pos.set(x,y,z));
                    if (!supported(value)) throw new IllegalStateException("Unavailable or moving material at "+pos);
                    if (value != states[k]) {
                        if (old != null && states == old.states) states = states.clone();
                        states[k] = value;
                    }
                    k++;
                }
            }
            return old != null && states == old.states ? old : new Slice(i,states);
        }

        Frame leave() {
            if (closed) throw new IllegalStateException("Closed page stream");
            closed = true;
            sent = Map.of();
            return new Frame(ColumnPages.this,id,Math.incrementExact(serial),0,0,-1,-1,List.of());
        }
    }

    /** A gap hides stale material until a new full window arrives. Leaving ends this UUID forever. */
    final class Reader {
        private final UUID id;
        private long serial, revision = -1;
        private boolean closed;
        private Map<Integer,Slice> resident = Map.of();
        private List<Page> pages = List.of();

        Reader(UUID id) { this.id = id; }
        List<Page> pages() { return pages; }
        int resident() { return resident.size(); }
        boolean needsBaseline() { return !closed && pages.isEmpty(); }

        boolean accept(Frame frame) {
            if (closed || !id.equals(frame.id) || !ColumnPages.this.equals(frame.layout) || frame.serial <= serial)
                return false;
            if (frame.first == -1) {
                closed = true;
                discard(frame.serial);
                return true;
            }
            if (!valid(frame.first,frame.last) || frame.revision < revision
                    || frame.base != 0 && (frame.base != serial || needsBaseline())) return discard(frame.serial);
            var next = new HashMap<Integer,Slice>();
            int cursor = 0;
            for (int i = begin(frame.first); i <= end(frame.last); i++) {
                var old = resident.get(i);
                Slice part = cursor < frame.count() ? frame.updates.get(cursor) : null;
                if (part != null && part.index == i) {
                    cursor++;
                    if (old != null) {
                        if (Arrays.equals(old.states,part.states)) part = old;
                        else if (frame.revision == revision) return discard(frame.serial);
                    }
                } else if (frame.base == 0 || old == null) return discard(frame.serial);
                else part = old;
                next.put(i,part);
            }
            if (cursor != frame.count()) return discard(frame.serial);
            var visible = new ArrayList<Page>();
            for (int i = frame.first/PAGE; i <= frame.last/PAGE; i++)
                visible.add(page(i,frame.first,frame.last,next));
            pages = List.copyOf(visible);
            resident = next;
            revision = frame.revision;
            serial = frame.serial;
            return true;
        }

        private Page page(int i, int first, int last, Map<Integer,Slice> next) {
            int from = Math.max(first,i*PAGE), to = Math.min(last,(i+1)*PAGE-1);
            int a = begin(from), b = end(to);
            boolean same = true;
            for (int n = a; n <= b; n++) if (resident.get(n) != next.get(n)) same = false;
            if (same) for (var old : pages) if (old.first/PAGE == i)
                return old.first == from && old.last == to ? old : new Page(from,to,old.cells);
            var low = new BlockPos(a*SLICE,y0,z0);
            var high = new BlockPos(Math.min((b+1)*SLICE,length)-1,y1,z1);
            var cells = CellGrid.of(low,high,p -> next.get(p.getX()/SLICE).states[offset(p)]);
            return new Page(from,to,cells);
        }

        private boolean discard(long fence) {
            pages = List.of();
            resident = Map.of();
            serial = fence;
            return false;
        }
    }

    // One bounded, atomic message. A slice replaces all of its states, including explicit air.
    void write(RegistryFriendlyByteBuf b, Frame f) {
        if (!equals(f.layout)) throw new IllegalArgumentException("Wrong column");
        b.writeUUID(f.id);
        b.writeVarLong(f.serial);
        b.writeBoolean(f.first != -1);
        if (f.first == -1) return;
        for (int v : new int[]{length,y0,y1,z0,z1}) b.writeVarInt(v);
        b.writeVarLong(f.base);
        b.writeVarLong(f.revision);
        b.writeVarInt(f.first);
        b.writeVarInt(f.last);
        b.writeVarInt(f.count());
        for (var part : f.updates) {
            b.writeVarInt(part.index);
            for (var state : part.states) b.writeVarInt(Block.getId(state));
        }
    }

    Frame read(RegistryFriendlyByteBuf b) {
        UUID id = b.readUUID();
        long serial = b.readVarLong();
        if (serial <= 0) throw new DecoderException("Invalid stream serial");
        if (!b.readBoolean()) return new Frame(this,id,serial,0,0,-1,-1,List.of());
        for (int v : new int[]{length,y0,y1,z0,z1})
            if (b.readVarInt() != v) throw new DecoderException("Wrong page layout");
        long base = b.readVarLong(), revision = b.readVarLong();
        int first = b.readVarInt(), last = b.readVarInt(), count = b.readVarInt();
        if (!valid(first,last) || revision < 0 || base != 0 && base != serial-1)
            throw new DecoderException("Invalid page window");
        int capacity = end(last)-begin(first)+1;
        if (count < 0 || count > capacity || base == 0 && count != capacity)
            throw new DecoderException("Invalid slice count");
        var parts = new ArrayList<Slice>(count);
        int prior = begin(first)-1;
        for (int n = 0; n < count; n++) {
            int index = b.readVarInt();
            if (index <= prior || index > end(last)) throw new DecoderException("Invalid slice index");
            var states = new BlockState[size(index)];
            for (int i = 0; i < states.length; i++) {
                int state = b.readVarInt();
                if (state < 0) throw new DecoderException("Negative material ID");
                states[i] = Block.stateById(state);
                if (!supported(states[i]) || Block.getId(states[i]) != state)
                    throw new DecoderException("Invalid column material");
            }
            parts.add(new Slice(index,states));
            prior = index;
        }
        return new Frame(this,id,serial,base,revision,first,last,parts);
    }
}
