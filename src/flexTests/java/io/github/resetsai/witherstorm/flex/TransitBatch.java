package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Isolated server fixture. One actual plain stone stack per slot, in exactly one of three containers. */
final class TransitBatch {
    record Ticket(UUID batch,int serial,long operation) {}
    private static final int FLIGHT = 0, RETURNED = 1, STORED = 2;
    final UUID batch;
    final int base;
    private final long[] pending;
    private final SimpleContainer[] bins;
    private long next;
    private boolean closed;

    TransitBatch(UUID batch,int base,int count) {
        this.batch = batch;
        this.base = base;
        pending = new long[count];
        bins = new SimpleContainer[]{new SimpleContainer(count),new SimpleContainer(count),new SimpleContainer(count)};
    }

    void loadStone() {
        for (int i=0;i<pending.length;i++) {
            if (closed || owner(i)!=-1) throw new IllegalStateException("Duplicate source");
            bins[FLIGHT].setItem(i,new ItemStack(Items.STONE));
        }
    }

    private int owner(int i) {
        int found = -1;
        for (int k=0;k<bins.length;k++) {
            var stack = bins[k].getItem(i);
            if (stack.isEmpty()) continue;
            if (found!=-1 || !stack.is(Items.STONE) || stack.getCount()!=1 || !stack.isComponentsPatchEmpty())
                throw new IllegalStateException("Bad source or double allocation");
            found = k;
        }
        return found;
    }

    boolean visible(int serial) {
        int i = serial-base;
        return !closed && i>=0 && i<pending.length && pending[i]==0 && owner(i)==FLIGHT;
    }

    List<TransitAnchor.Range> manifest() {
        var ranges = new ArrayList<TransitAnchor.Range>();
        for (int i=0;i<pending.length;) {
            if (!visible(base+i)) { i++; continue; }
            int start = i++;
            while (i<pending.length && visible(base+i)) i++;
            ranges.add(new TransitAnchor.Range(base+start,i-start));
        }
        return ranges;
    }

    Ticket reserve(int serial,boolean store) {
        if (!visible(serial) || next==Long.MAX_VALUE) return null;
        long key = ++next;
        pending[serial-base] = store ? key : -key;
        return new Ticket(batch,serial,pending[serial-base]);
    }

    boolean settle(Ticket ticket,boolean commit) {
        if (closed || ticket==null || !batch.equals(ticket.batch) || ticket.operation==0) return false;
        int i = ticket.serial-base;
        if (i<0 || i>=pending.length || pending[i]!=ticket.operation || owner(i)!=FLIGHT) return false;
        if (commit) bins[ticket.operation>0 ? STORED : RETURNED].setItem(i,bins[FLIGHT].removeItemNoUpdate(i));
        pending[i] = 0;
        return true;
    }

    int flight() { return bins[FLIGHT].countItem(Items.STONE); }
    int returned() { return bins[RETURNED].countItem(Items.STONE); }
    int stored() { return bins[STORED].countItem(Items.STONE); }

    // Private checkpoint, never passed to a packet codec. The old instance relinquishes all stacks.
    TransitBatch reopen(RegistryFriendlyByteBuf b) {
        if (closed) throw new IllegalStateException("Already retired");
        b.clear();
        b.writeUUID(batch);
        b.writeVarInt(base);
        b.writeVarInt(pending.length);
        b.writeVarLong(next);
        for (int i=0;i<pending.length;i++) {
            int k = owner(i);
            if (k<0) throw new IllegalStateException("Missing source");
            b.writeByte(k);
            b.writeLong(pending[i]);
            ItemStack.STREAM_CODEC.encode(b,bins[k].getItem(i));
        }
        var copy = new TransitBatch(b.readUUID(),b.readVarInt(),b.readVarInt());
        copy.next = b.readVarLong();
        for (int i=0;i<pending.length;i++) {
            int k = b.readUnsignedByte();
            copy.pending[i] = b.readLong();
            copy.bins[k].setItem(i,ItemStack.STREAM_CODEC.decode(b));
            if (copy.owner(i)!=owner(i) || copy.pending[i]!=pending[i]) throw new IllegalStateException("Changed claim");
        }
        if (b.isReadable() || !copy.batch.equals(batch) || copy.base!=base || copy.next!=next)
            throw new IllegalStateException("Changed batch");
        closed = true;
        for (var bin : bins) bin.clearContent();
        return copy;
    }
}
