package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * Sparse projection of body_v1 material, never a second inventory or a world writer.
 * One instance belongs to one body and one stream lifetime. Section coordinates
 * are signed world section coordinates, not indices into the dimension's section array.
 */
public final class StormEdits {
    public static final int MAX_EDITS=1_048_576,MAX_SECTIONS=65_536;
    private static final int LIMIT=30_000_000;
    private static final int UNKNOWN=-1;
    private enum Mode { AUTHORED, VERIFIED, REPLICA }

    public record Section(int x,int y,int z) {
        public Section {
            if (x<(-LIMIT>>4) || x>=(LIMIT>>4) || z<(-LIMIT>>4) || z>=(LIMIT>>4)
                    || y<(StormColumn.LOW>>4) || y>=(StormColumn.HIGH>>4))
                throw new IllegalArgumentException("Outside body_v1");
        }
        public static Section at(int x,int y,int z) { return new Section(x>>4,y>>4,z>>4); }
        public Bounds bounds() {
            return new Bounds(x*16,y*16,z*16,x*16+16,y*16+16,z*16+16);
        }
        long column() { return ((long)z<<32) | (x&0xffffffffL); }
    }

    /** UNKNOWN includes unsupported real states. It must not be interpreted as air. */
    public record Cell(int state,int group) {
        public static final Cell AIR=new Cell(0,-1),UNKNOWN=new Cell(-1,-2);
        public Cell {
            if (!(state==0 && group==-1 || state==-1 && group==-2
                    || state>0 && state<=255 && group>=0 && group<21))
                throw new IllegalArgumentException("Invalid body cell");
        }
    }

    @FunctionalInterface public interface Source {
        /** Absolute coordinates, followed by the unedited SVOL state and group. */
        Cell read(int x,int y,int z,int baseState,int baseGroup);
    }

    public record Change(long revision,List<Section> dirty) {
        public Change { dirty=List.copyOf(dirty); }
        public boolean changed() { return !dirty.isEmpty(); }
    }

    // One sorted packed int per deviation: vanilla YZX slot, then material and owner.
    // Unknown and explicit air are both distinct from an absent entry.
    private static final class Page {
        boolean known;
        long remote=-1,token;
        int size,net,unknown;
        int[] data;
        Page(boolean known) { this.known=known; }

        int find(int slot) {
            int lo=0,hi=size;
            while (lo<hi) {
                int mid=(lo+hi)>>>1;
                if ((data[mid]>>>16)<slot) lo=mid+1; else hi=mid;
            }
            return lo;
        }

        int at(int slot,int base) {
            int i=find(slot);
            return i<size && (data[i]>>>16)==slot?(short)data[i]:base;
        }

        void set(int slot,int base,int old,int next) {
            if (old==next) return;
            int i=find(slot);
            if (next==base) {
                System.arraycopy(data,i+1,data,i,size-i-1);
                size--;
                if (size==0) data=null;
                else if (size*4<=data.length) data=Arrays.copyOf(data,size*2);
            } else {
                if (old==base) {
                    if (size==0) data=new int[1];
                    else if (size==data.length) data=Arrays.copyOf(data,size*2);
                    System.arraycopy(data,i,data,i+1,size-i);
                    size++;
                }
                data[i]=(slot<<16)|(next&65535);
            }
            net+=(next>0?1:0)-(old>0?1:0);
            unknown+=(next==UNKNOWN?1:0)-(old==UNKNOWN?1:0);
        }

        boolean same(Page other) {
            return known==other.known && size==other.size
                    && (size==0 || Arrays.equals(data,0,size,other.data,0,size));
        }
    }

    private final StormVolume volume;
    private final Mode mode;
    private final HashMap<Long,HashMap<Integer,Page>> columns=new HashMap<>();
    private long revision,net;
    private int edits,pages,unknown,missing;
    private boolean reading;

    /** Offline immutable baseline plus local edits. No assumption about a live save. */
    public StormEdits(StormVolume volume) { this(volume,Mode.AUTHORED); }
    /** Every section starts unknown. Only confirmed server reads may populate it. */
    public static StormEdits verified(StormVolume volume) { return new StormEdits(volume,Mode.VERIFIED); }
    /** New instance per trusted incoming stream. Accepts only versioned snapshots. */
    public static StormEdits replica(StormVolume volume) { return new StormEdits(volume,Mode.REPLICA); }
    private StormEdits(StormVolume volume,Mode mode) {
        this.volume=Objects.requireNonNull(volume);
        this.mode=mode;
    }

    public StormVolume volume() { return volume; }
    public synchronized long revision() { return revision; }
    /** O(1) polling. Compare for inequality only: zero means back to the default section. */
    public synchronized long sectionToken(Section section) {
        var current=page(section);
        return current==null?0:current.token;
    }
    public synchronized int editCount() { return edits; }
    public synchronized int sectionCount() { return pages; }
    /** Only an entirely known baseline has a meaningful global population. */
    public synchronized long blockCount() {
        return mode==Mode.AUTHORED && unknown==0 && missing==0?volume.blockCount()+net:-1;
    }

    static int pack(int state,int group) { return state<=0?state:(state<<5)|group; }
    static int state(int code) { return code<=0?code:code>>>5; }
    static int group(int code) { return code<=0?code-1:code&31; }
    private static int slot(int x,int y,int z) { return (y&15)<<8|(z&15)<<4|(x&15); }
    private int base(int x,int y,int z) {
        int state=volume.stateAt(x,y,z);
        return state==0?0:pack(state,volume.groupAt(x,y,z));
    }

    private int checked(Cell cell,int base) {
        if (cell.state>=volume.palette().size() || cell.state>0 && base>0 && cell.group!=group(base))
            throw new IllegalArgumentException("Unmapped state or changed authored owner");
        return pack(cell.state,cell.group);
    }

    private Page page(Section s) {
        var column=columns.get(s.column());
        return column==null?null:column.get(s.y);
    }

    private boolean known(Page page) { return page!=null?page.known:mode==Mode.AUTHORED; }
    private int code(int x,int y,int z) {
        var page=page(Section.at(x,y,z));
        if (!known(page)) return UNKNOWN;
        if (page!=null && page.size>0) {
            int slot=slot(x,y,z),i=page.find(slot);
            if (i<page.size && page.data[i]>>>16==slot) return (short)page.data[i];
        }
        return base(x,y,z);
    }

    public synchronized int stateAt(int x,int y,int z) { return state(code(x,y,z)); }
    public synchronized int groupAt(int x,int y,int z) { return group(code(x,y,z)); }
    public synchronized Cell cellAt(int x,int y,int z) {
        int value=code(x,y,z);
        return new Cell(state(value),group(value));
    }

    private void writable() {
        if (mode==Mode.REPLICA || reading) throw new IllegalStateException("Read-only projection");
    }

    private Change unchanged() { return new Change(revision,List.of()); }

    private Change dirty(int x,int y,int z,int X,int Y,int Z) {
        var result=new ArrayList<Section>();
        for (int j=Math.max(StormColumn.LOW,y-1)>>4;j<=Math.min(StormColumn.HIGH-1,Y)>>4;j++)
            for (int k=Math.max(-LIMIT,z-1)>>4;k<=Math.min(LIMIT-1,Z)>>4;k++)
                for (int i=Math.max(-LIMIT,x-1)>>4;i<=Math.min(LIMIT-1,X)>>4;i++)
                    result.add(new Section(i,j,k));
        return new Change(++revision,result);
    }

    private void reserve(int additional,boolean fresh) {
        if (edits+additional>MAX_EDITS || fresh && pages>=MAX_SECTIONS)
            throw new IllegalStateException("Projection budget exhausted");
    }

    private void store(Section s,Page old,Page next) {
        boolean keep=mode==Mode.REPLICA || next.size!=0 || next.known!=(mode==Mode.AUTHORED);
        if (keep) {
            next.token=revision+1;
            columns.computeIfAbsent(s.column(),key->new HashMap<>()).put(s.y,next);
            if (old==null) pages++;
        } else if (old!=null) {
            var column=columns.get(s.column());
            column.remove(s.y);
            if (column.isEmpty()) columns.remove(s.column());
            pages--;
        }
    }

    private Change write(int x,int y,int z,Cell cell) {
        writable();
        var section=Section.at(x,y,z);
        var page=page(section);
        if (!known(page)) throw new IllegalStateException("Reconcile section first");
        int slot=slot(x,y,z),base=base(x,y,z);
        int next=checked(cell,base),old=page==null?base:page.at(slot,base);
        if (next==old) return unchanged();
        reserve((next==base?0:1)-(old==base?0:1),page==null);
        var dest=page==null?new Page(true):page;
        edits-=dest.size; net-=dest.net; unknown-=dest.unknown;
        dest.set(slot,base,old,next);
        edits+=dest.size; net+=dest.net; unknown+=dest.unknown;
        store(section,page,dest);
        return dirty(x,y,z,x+1,y+1,z+1);
    }

    /** Local, offline edits only. Live worlds must first perform their authorized vanilla operation. */
    public synchronized Change dig(int x,int y,int z) {
        if (mode!=Mode.AUTHORED || code(x,y,z)<0) throw new IllegalStateException("Cannot simulate this cell");
        return write(x,y,z,Cell.AIR);
    }

    public synchronized Change place(int x,int y,int z,int state,int group) {
        if (mode!=Mode.AUTHORED || code(x,y,z)!=0) throw new IllegalStateException("Needs known air");
        if (state<=0) throw new IllegalArgumentException("Missing solid");
        if (volume.groupAt(x,y,z)<0) {
            boolean attached=false;
            for (int i=0;i<6;i++) {
                int d=(i&1)==0?-1:1;
                int a=x+(i<2?d:0),b=y+(i/2==1?d:0),c=z+(i>=4?d:0);
                if (inside(a,b,c) && groupAt(a,b,c)==group) attached=true;
            }
            if (!attached) throw new IllegalArgumentException("No face in requested group");
        }
        return write(x,y,z,new Cell(state,group));
    }

    /** Read back a confirmed change. For unsupported material use Cell.UNKNOWN, never air. */
    public synchronized Change observe(int x,int y,int z,int state,int group) {
        writable();
        var section=Section.at(x,y,z);
        try {
            return write(x,y,z,new Cell(state,group));
        } catch (RuntimeException failure) {
            if (mode==Mode.VERIFIED) invalidate(section);
            throw failure;
        }
    }

    private Change replace(Section s,Page next) {
        var old=page(s);
        if (old==null && next.size==0 && known(null)==next.known && mode!=Mode.REPLICA) return unchanged();
        if (old!=null && old.same(next)) {
            old.remote=next.remote;
            return unchanged();
        }
        int additional=next.size-(old==null?0:old.size);
        reserve(additional,old==null);
        edits+=additional;
        net+=next.net-(old==null?0:old.net);
        unknown+=next.unknown-(old==null?0:old.unknown);
        missing+=(next.known?0:1)-(known(old)?0:1);
        store(s,old,next);
        return dirty(s.x*16,s.y*16,s.z*16,s.x*16+16,s.y*16+16,s.z*16+16);
    }

    /** Drop all cached information for an unloaded or uncertain section. */
    public synchronized Change invalidate(Section section) {
        writable();
        return replace(section,new Page(false));
    }

    /** Read a single already available vanilla section. Publish only after all 4096 reads succeed. */
    public synchronized Change replaceSection(Section section,Source source) {
        writable();
        Objects.requireNonNull(section);
        var raw=StormEditsWindow.baseline(volume,section.bounds());
        var next=new Page(true);
        try {
            reading=true;
            try {
                for (int i=0;i<4096;i++) {
                    int x=section.x*16+(i&15),y=section.y*16+(i>>8),z=section.z*16+(i>>4&15);
                    int base=raw[i];
                    var current=source.read(x,y,z,state(base),group(base));
                    next.set(i,base,base,checked(current,base));
                }
            } finally { reading=false; }
            return replace(section,next);
        } catch (RuntimeException failure) {
            // Never keep a previously verified observation after a failed read.
            if (mode==Mode.VERIFIED) invalidate(section);
            throw failure;
        }
    }

    /** Copies only the changed slots, even for an otherwise solid 4096-cell section. */
    public synchronized StormEditsSnapshot snapshot(Section section) {
        var page=page(section);
        int[] entries=page==null || page.size==0?new int[0]:Arrays.copyOf(page.data,page.size);
        return new StormEditsSnapshot(section,volume.sha256(),revision,known(page),entries);
    }

    /** Full sparse replacement, including an explicit empty replacement. Reject stale resurrection. */
    public synchronized Change install(StormEditsSnapshot snapshot) {
        if (mode!=Mode.REPLICA || !snapshot.sha256().equals(volume.sha256()))
            throw new IllegalArgumentException("Wrong body stream");
        var section=snapshot.section();
        var previous=page(section);
        if (previous!=null && previous.remote>snapshot.revision()) return unchanged();
        var next=new Page(snapshot.known());
        next.remote=snapshot.revision();
        var baseline=snapshot.size()>64?StormEditsWindow.baseline(volume,section.bounds()):null;
        for (int i=0;i<snapshot.size();i++) {
            int slot=snapshot.slot(i);
            int base=baseline!=null?baseline[slot]
                    :base(section.x*16+(slot&15),section.y*16+(slot>>8),section.z*16+(slot>>4&15));
            int raw=checked(snapshot.cell(i),base);
            if (raw==base) throw new IllegalArgumentException("Redundant projection entry");
            next.set(slot,base,base,raw);
        }
        if (previous!=null && previous.remote==next.remote && !previous.same(next))
            throw new IllegalArgumentException("Conflicting section version");
        return replace(section,next);
    }

    private static boolean inside(int x,int y,int z) {
        return x>=-LIMIT && x<LIMIT && z>=-LIMIT && z<LIMIT && y>=StormColumn.LOW && y<StormColumn.HIGH;
    }

    /** Materialize a bounded, immutable, versioned clip with no retained world access. */
    public synchronized StormEditsWindow window(Bounds clip) {
        var result=StormEditsWindow.baseline(volume,clip);
        for (int y=clip.y0()>>4;y<=(clip.y1()-1)>>4;y++)
            for (int z=clip.z0()>>4;z<=(clip.z1()-1)>>4;z++)
                for (int x=clip.x0()>>4;x<=(clip.x1()-1)>>4;x++) {
                    if (!inside(x*16,y*16,z*16)) continue;
                    var section=new Section(x,y,z);
                    var page=page(section);
                    if (!known(page)) {
                        StormEditsWindow.fill(result,clip,Math.max(x*16,clip.x0()),Math.max(y*16,clip.y0()),
                                Math.max(z*16,clip.z0()),Math.min(x*16+16,clip.x1()),Math.min(y*16+16,clip.y1()),
                                Math.min(z*16+16,clip.z1()),(short)UNKNOWN);
                    } else if (page!=null) for (int i=0;i<page.size;i++) {
                        int slot=page.data[i]>>>16;
                        int a=x*16+(slot&15),b=y*16+(slot>>8),c=z*16+(slot>>4&15);
                        if (clip.contains(a,b,c)) result[StormEditsWindow.index(clip,a,b,c)]=(short)page.data[i];
                    }
                }
        return new StormEditsWindow(volume,clip,revision,result);
    }
}
