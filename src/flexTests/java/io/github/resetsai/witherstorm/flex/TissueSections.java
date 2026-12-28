package io.github.resetsai.witherstorm.flex;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;

/**
 * Test-only ownership index. Positive IDs refer to a caller's immutable material dictionary.
 * No inventories, world references, transforms, permission decisions or material credits.
 * All edits and queries run serially; an external observer must report every changed support.
 */
final class TissueSections {
    static final int AIR = 0, UNAVAILABLE = -1;
    private static final int DAMAGED=0, COVERED=1, RESERVED=2, BLOCKED=3, UNSUPPORTED=4, READY=5;
    private static final int CELLS=4096, LIMIT=30_000_000;
    private static final int[] DX={0,0,0,0,-1,1}, DY={-1,1,0,0,0,0}, DZ={0,0,-1,1,0,0};
    private final HashMap<Long,Page> pages = new HashMap<>();
    private final LinkedHashSet<Page> frontier = new LinkedHashSet<>();
    private int size, wounds, ready;
    private long checks;

    interface Probe {
        int material(int x,int y,int z);
        default boolean supported(int x,int y,int z) { return true; }
    }

    interface Distance {
        double squared(int x,int y,int z);
        // Lower bound over ALL projected cell centres of this section. Zero disables pruning.
        default double lower(int minX,int minY,int minZ) { return 0; }
    }

    /** Only for untransformed grid-space comparisons. A curved mapping needs its own bound. */
    record Point(double x,double y,double z) implements Distance {
        private static double sq(double x) { return x*x; }
        private static double gap(double x,int low) { return x-Math.clamp(x,low+.5,low+15.5); }
        @Override public double squared(int a,int b,int c) { return sq(x-(a+.5))+sq(y-(b+.5))+sq(z-(c+.5)); }
        @Override public double lower(int a,int b,int c) { return sq(gap(x,a))+sq(gap(y,b))+sq(gap(z,c)); }
    }

    record Cell(int x,int y,int z) {}

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid tissue probe operation or image");
    }

    private static boolean inside(int x,int y,int z) {
        return x>=-LIMIT && x<LIMIT && z>=-LIMIT && z<LIMIT && y>=-2048 && y<2048;
    }

    // Same signed sections and in-section XZY slots as SectionPos.
    static long key(int x,int y,int z) {
        require(inside(x,y,z));
        return ((long)(x>>4)<<42) | ((long)((z>>4)&0x3fffff)<<20) | ((y>>4)&0xfffff);
    }

    static int slot(int x,int y,int z) { return ((x&15)<<8) | ((z&15)<<4) | (y&15); }

    private static final class Page {
        final int x,y,z;
        final BitSet[] masks = new BitSet[6];
        int uniform, count, bits;
        int[] palette;
        long[] indices;

        Page(long key) {
            x = ((int)(key>>42))<<4;
            y = ((int)(key<<44>>44))<<4;
            z = ((int)(key<<22>>42))<<4;
            require(key(x,y,z)==key);
        }

        int x(int i) { return x+(i>>8); }
        int y(int i) { return y+(i&15); }
        int z(int i) { return z+((i>>4)&15); }

        boolean bit(int type,int i) { return masks[type]!=null && masks[type].get(i); }
        boolean set(int type,int i,boolean value) {
            if (value==bit(type,i)) return false;
            if (masks[type]==null) masks[type]=new BitSet();
            masks[type].set(i,value);
            return true;
        }

        private int index(int i) {
            int offset=i*bits;
            return (int)(indices[offset>>6] >>> (offset&63)) & ((1<<bits)-1);
        }

        private void write(int i,int id) {
            int offset=i*bits;
            long mask=((1L<<bits)-1)<<(offset&63);
            indices[offset>>6] = (indices[offset>>6] & ~mask) | ((long)id<<(offset&63));
        }

        int get(int i) { return bits==0 ? uniform : palette[index(i)]; }

        void put(int i,int material) {
            if (get(i)==material) return;
            if (bits==0) {
                palette=new int[]{uniform,material};
                count=2;
                bits=1;
                indices=new long[64];
                write(i,1);
                return;
            }
            int id=0;
            while (id<count && palette[id]!=material) id++;
            if (id==count) {
                if (count==CELLS) {
                    // Historic IDs can outnumber live ones. Repack with the replacement applied.
                    int[] copy = new int[CELLS];
                    for (int j=0;j<CELLS;j++) copy[j]=get(j);
                    copy[i]=material;
                    bits=count=0;
                    uniform=copy[0];
                    indices=null;
                    palette=null;
                    for (int j=1;j<CELLS;j++) put(j,copy[j]);
                    return;
                }
                if (count==1<<bits) {
                    long[] data=new long[128*bits];
                    for (int j=0;j<CELLS;j++) {
                        int offset=j*bits*2;
                        data[offset>>6] |= (long)index(j)<<(offset&63);
                    }
                    bits*=2;
                    indices=data;
                }
                if (count==palette.length) palette=Arrays.copyOf(palette,2*count);
                palette[count++]=material;
            }
            write(i,id);
        }
    }

    int size() { return size; }
    int pages() { return pages.size(); }
    int readyCount() { return ready; }
    long checks() { return checks; }

    int expected(int x,int y,int z) {
        var p=pages.get(key(x,y,z));
        return p==null ? 0 : p.get(slot(x,y,z));
    }

    private boolean bit(int x,int y,int z,int type) {
        var p=pages.get(key(x,y,z));
        return p!=null && p.bit(type,slot(x,y,z));
    }

    boolean damaged(int x,int y,int z) { return bit(x,y,z,DAMAGED); }
    boolean covered(int x,int y,int z) { return bit(x,y,z,COVERED); }
    boolean reserved(int x,int y,int z) { return bit(x,y,z,RESERVED); }
    boolean ready(int x,int y,int z) { return bit(x,y,z,READY); }

    /** One inclusive box of already-installed native tissue. Preflight every page before mutation. */
    void fill(int x0,int y0,int z0,int x1,int y1,int z1,int material) {
        require(inside(x0,y0,z0) && inside(x1,y1,z1) && x0<=x1 && y0<=y1 && z0<=z1 && material>0);
        long volume=(long)(x1-x0+1)*(y1-y0+1)*(z1-z0+1);
        require(volume<=Integer.MAX_VALUE-size);
        for (int pass=0;pass<2;pass++)
            for (int a=x0&~15;a<=x1;a+=16) for (int b=y0&~15;b<=y1;b+=16) for (int c=z0&~15;c<=z1;c+=16) {
                long k=key(a,b,c);
                var p=pages.get(k);
                if (p==null) {
                    if (pass==0) continue;
                    p=new Page(k);
                    pages.put(k,p);
                }
                if (x0<=a && y0<=b && z0<=c && a+15<=x1 && b+15<=y1 && c+15<=z1) {
                    if (pass==0) throw new IllegalArgumentException("Overlapping registration");
                    p.uniform=material;
                    continue;
                }
                for (int x=Math.max(x0,a);x<=Math.min(x1,a+15);x++)
                    for (int z=Math.max(z0,c);z<=Math.min(z1,c+15);z++)
                        for (int y=Math.max(y0,b);y<=Math.min(y1,b+15);y++) {
                            int i=slot(x,y,z);
                            if (pass==0) require(p.get(i)==0);
                            else p.put(i,material);
                        }
            }
        size+=(int)volume;
        // A newly attached box can expose only the surrounding six faces to old wounds.
        if (wounds>0) {
            for (int y=y0;y<=y1;y++) for (int z=z0;z<=z1;z++) { refresh(x0-1,y,z); refresh(x1+1,y,z); }
            for (int x=x0;x<=x1;x++) for (int z=z0;z<=z1;z++) { refresh(x,y0-1,z); refresh(x,y1+1,z); }
            for (int x=x0;x<=x1;x++) for (int y=y0;y<=y1;y++) { refresh(x,y,z0-1); refresh(x,y,z1+1); }
        }
    }

    int source(int x,int y,int z) {
        var p=pages.get(key(x,y,z));
        int i=slot(x,y,z);
        if (p==null || !p.bit(DAMAGED,i) || p.bit(BLOCKED,i) || p.bit(RESERVED,i)) return -1;
        for (int f=0;f<6;f++) {
            int a=x+DX[f],b=y+DY[f],c=z+DZ[f];
            if (!inside(a,b,c)) continue;
            var q=pages.get(key(a,b,c));
            int j=slot(a,b,c);
            if (q!=null && q.get(j)!=0 && !q.bit(DAMAGED,j) && !q.bit(UNSUPPORTED,j) && !q.bit(RESERVED,j)) return f;
        }
        return -1;
    }

    private void refresh(int x,int y,int z) {
        if (!inside(x,y,z)) return;
        checks++;
        var p=pages.get(key(x,y,z));
        int i=slot(x,y,z);
        if (p==null || !p.bit(DAMAGED,i) && !p.bit(READY,i)) return;
        boolean next=source(x,y,z)>=0;
        if (!p.set(READY,i,next)) return;
        if (next) { frontier.add(p); ready++; }
        else { if (p.masks[READY].isEmpty()) frontier.remove(p); ready--; }
    }

    private void changed(int x,int y,int z) {
        refresh(x,y,z);
        for (int f=0;f<6;f++) refresh(x+DX[f],y+DY[f],z+DZ[f]);
    }

    void reserve(int x,int y,int z,boolean value) {
        var p=pages.get(key(x,y,z));
        int i=slot(x,y,z);
        require(p!=null && p.get(i)!=0);
        if (p.set(RESERVED,i,value)) changed(x,y,z);
    }

    /** A player edit invalidates ownership even on same-state replacement. Unknown cells never seed or accept. */
    void observe(int x,int y,int z,int material,boolean supported,boolean edited) {
        var p=pages.get(key(x,y,z));
        if (p!=null) observe(p,slot(x,y,z),material,supported,edited);
    }

    private void observe(Page p,int i,int actual,boolean supported,boolean edited) {
        int expected=p.get(i);
        if (expected==0) return;
        require(actual>=UNAVAILABLE);
        boolean update=false;
        if ((edited || actual!=UNAVAILABLE && actual!=expected) && p.set(DAMAGED,i,true)) {
            p.set(COVERED,i,false);
            wounds++;
            update=true;
        }
        update |= p.set(BLOCKED,i,p.bit(DAMAGED,i) && actual!=AIR);
        update |= p.set(UNSUPPORTED,i,!p.bit(DAMAGED,i) && (!supported || actual==UNAVAILABLE));
        if (update) changed(p.x(i),p.y(i),p.z(i));
    }

    /** Fallback for a dirty section without exact deltas. A missing section must return UNAVAILABLE. */
    int reconcile(int x,int y,int z,Probe probe) {
        var p=pages.get(key(x,y,z));
        if (p==null) return 0;
        int visited=0;
        for (int i=0;i<CELLS;i++) if (p.get(i)!=0) {
            int a=p.x(i), b=p.y(i), c=p.z(i);
            int actual=probe.material(a,b,c);
            observe(p,i,actual,actual!=UNAVAILABLE && actual!=AIR && probe.supported(a,b,c),false);
            visited++;
        }
        return visited;
    }

    /** Call only after a real authorized installation. This index neither chooses nor consumes material. */
    void commit(int x,int y,int z,int material,boolean supported) {
        var p=pages.get(key(x,y,z));
        int i=slot(x,y,z);
        require(material>0 && p!=null && p.bit(READY,i));
        p.put(i,material);
        p.set(DAMAGED,i,false);
        p.set(COVERED,i,true);
        p.set(UNSUPPORTED,i,!supported);
        wounds--;
        changed(x,y,z);
    }

    Cell nearest(Distance metric) {
        double best=Double.POSITIVE_INFINITY;
        int bx=0,by=0,bz=0;
        for (var p : frontier) {
            if (metric.lower(p.x,p.y,p.z)>best) continue;
            var bits=p.masks[READY];
            for (int i=bits.nextSetBit(0);i>=0;i=bits.nextSetBit(i+1)) {
                int x=p.x(i),y=p.y(i),z=p.z(i);
                double distance=metric.squared(x,y,z);
                if (distance<best || distance==best && (y<by || y==by && (z<bz || z==bz && x<bx))) {
                    bx=x;
                    by=y;
                    bz=z;
                    best=distance;
                }
            }
        }
        return Double.isFinite(best) ? new Cell(bx,by,bz) : null;
    }

    // Private experiment image. Not a replacement for the production save format.
    byte[] save() {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.writeInt(0x54535031);
            out.writeInt(pages.size());
            for (var k : pages.keySet().stream().sorted().toList()) {
                var p=pages.get(k);
                out.writeLong(k);
                for (int i=0;i<CELLS;) {
                    int start=i, material=p.get(i++);
                    while (i<CELLS && p.get(i)==material) i++;
                    out.writeShort(i-start);
                    out.writeInt(material);
                }
                for (int type=0;type<=RESERVED;type++) {
                    var words=p.masks[type]==null ? new long[0] : p.masks[type].toLongArray();
                    out.writeByte(words.length);
                    for (long word : words) out.writeLong(word);
                }
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
        return buffer.toByteArray();
    }

    static TissueSections load(byte[] image,Probe world) {
        var book=new TissueSections();
        try (var in=new DataInputStream(new ByteArrayInputStream(image))) {
            require(in.readInt()==0x54535031);
            int count=in.readInt();
            require(count>=0 && count<=in.available()/17);
            for (int n=0;n<count;n++) {
                long key=in.readLong();
                var p=new Page(key);
                require(book.pages.putIfAbsent(key,p)==null);
                int added=0;
                for (int i=0;i<CELLS;) {
                    int end=i+in.readUnsignedShort(), material=in.readInt();
                    require(i<end && end<=CELLS && material>=0);
                    if (material>0) added+=end-i;
                    if (end-i==CELLS) p.uniform=material;
                    else for (int j=i;j<end;j++) p.put(j,material);
                    i=end;
                }
                require(added>0);
                book.size=Math.addExact(book.size,added);
                for (int type=0;type<=RESERVED;type++) {
                    int len=in.readUnsignedByte();
                    require(len<=64);
                    if (len==0) continue;
                    var words=new long[len];
                    for (int j=0;j<len;j++) words[j]=in.readLong();
                    var mask=BitSet.valueOf(words);
                    p.masks[type]=mask;
                    for (int i=mask.nextSetBit(0);i>=0;i=mask.nextSetBit(i+1)) {
                        require(p.get(i)!=0 && (type!=COVERED || !p.bit(DAMAGED,i)));
                        if (type==DAMAGED) book.wounds++;
                    }
                }
            }
            require(in.read()==-1);
        } catch (IOException e) { throw new IllegalArgumentException(e); }
        // Never trust a saved frontier, glass cover or support graph. Reconcile with the live observer.
        for (var p : book.pages.values()) book.reconcile(p.x,p.y,p.z,world);
        for (var p : book.pages.values()) {
            var mask=p.masks[DAMAGED];
            if (mask==null) continue;
            for (int i=mask.nextSetBit(0);i>=0;i=mask.nextSetBit(i+1)) book.refresh(p.x(i),p.y(i),p.z(i));
        }
        return book;
    }
}
