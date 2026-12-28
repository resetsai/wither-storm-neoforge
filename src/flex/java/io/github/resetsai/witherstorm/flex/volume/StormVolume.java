package io.github.resetsai.witherstorm.flex.volume;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Immutable, thread-safe SVOL1LE snapshot. All positions are in the model's XYZ chart.
 * Box endpoints are half-open. No Minecraft state, block entities or world access are needed.
 */
public final class StormVolume {
    private final SvolMetadata meta;
    private final SvolIndex index;

    public record Point(int x,int y,int z) {}
    public record Bounds(int x0,int y0,int z0,int x1,int y1,int z1) {
        public Bounds {
            if (x1<x0 || y1<y0 || z1<z0) throw new IllegalArgumentException("Inverted query bounds");
        }
        public boolean contains(int x,int y,int z) { return x>=x0 && x<x1 && y>=y0 && y<y1 && z>=z0 && z<z1; }
        public long volume() {
            return Math.multiplyExact(Math.multiplyExact((long)x1-x0,(long)y1-y0),(long)z1-z0);
        }
    }
    public record Attachment(Point parent,Point member,long faces) {}
    public record Group(String id,String name,String parent,List<Point> path,Attachment attachment,
                        Bounds bounds,long blockCount,int boxCount,Point undersideTip,Point eye,List<Double> rotationYxzDeg) {
        public Group {
            path=List.copyOf(path);
            rotationYxzDeg=List.copyOf(rotationYxzDeg);
        }
    }
    @FunctionalInterface public interface BoxConsumer {
        void accept(int x0,int y0,int z0,int x1,int y1,int z1,int state,int group);
    }

    private StormVolume(SvolMetadata meta,byte[] data) throws IOException {
        this.meta=meta;
        index=new SvolIndex(meta,data);
        for (int i=0;i<groups().size();i++) {
            var g=groups().get(i);
            if (g.attachment()!=null) {
                member(g.attachment().parent(),groupIndex(g.parent()));
                member(g.attachment().member(),i);
            }
            if (g.eye()!=null) member(g.eye(),i);
            if (g.undersideTip()!=null) member(g.undersideTip(),i);
            for (var point : g.path()) member(point,i);
        }
    }

    private void member(Point p,int expected) throws IOException {
        if (groupAt(p.x,p.y,p.z)!=expected) throw new IOException("SVOL group anchor outside its material: "+p);
    }

    /** Read the two fixed names under a trusted data directory. No path is taken from the manifest. */
    public static StormVolume load(Path directory) throws IOException {
        try (var manifest=Files.newInputStream(directory.resolve("volume.json"),LinkOption.NOFOLLOW_LINKS);
             var gzip=Files.newInputStream(directory.resolve("blocks.svol.gz"),LinkOption.NOFOLLOW_LINKS)) {
            return load(manifest,gzip);
        }
    }

    /** Reads each stream once. Callers retain ownership of the streams. */
    public static StormVolume load(InputStream manifest,InputStream gzip) throws IOException {
        var meta=SvolMetadata.read(read(manifest,256*1024));
        return new StormVolume(meta,unpack(gzip,meta));
    }

    private static byte[] read(InputStream input,int limit) throws IOException {
        var bytes=input.readNBytes(limit+1);
        if (bytes.length>limit) throw new IOException("SVOL input exceeds size limit");
        return bytes;
    }

    private static int little(byte[] a,int i) {
        return (a[i]&255) | ((a[i+1]&255)<<8) | ((a[i+2]&255)<<16) | (a[i+3]<<24);
    }

    private static void valid(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid SVOL gzip header, size, trailer or checksum");
    }

    // One RFC 1952 member. Reject trailing bytes and concatenated streams even when the caller
    // controls both the data and the manifest checksum. Never allocate from the gzip ISIZE field.
    private static byte[] unpack(InputStream source,SvolMetadata meta) throws IOException {
        byte[] zip=read(source,24*1024*1024);
        try {
            var hash=MessageDigest.getInstance("SHA-256").digest(zip);
            if (!HexFormat.of().formatHex(hash).equalsIgnoreCase(meta.sha256()))
                throw new IOException("SVOL compressed file SHA-256 mismatch");
        } catch (NoSuchAlgorithmException e) { throw new IOException("Missing SHA-256",e); }
        valid(zip.length>=18 && (little(zip,0)&0x00ffffff)==0x088b1f);
        int flags=zip[3]&255, pos=10, footer=zip.length-8;
        valid((flags&0xe0)==0);
        if ((flags&4)!=0) {
            valid(pos+2<=footer);
            pos+=2+((zip[pos]&255) | ((zip[pos+1]&255)<<8));
        }
        for (int flag=8;flag<=16;flag*=2) if ((flags&flag)!=0) {
            while (pos<footer && pos<4096 && zip[pos]!=0) pos++;
            valid(pos<footer && pos<4096);
            pos++;
        }
        var crc=new CRC32();
        if ((flags&2)!=0) {
            valid(pos+2<=footer);
            crc.update(zip,0,pos);
            valid(((int)crc.getValue()&65535)==((zip[pos]&255)|((zip[pos+1]&255)<<8)));
            crc.reset();
            pos+=2;
        }
        int expected=8+14*meta.boxCount();
        valid(pos<=4096 && pos<footer && little(zip,footer+4)==expected);
        byte[] output=new byte[expected+1];
        var decoder=new Inflater(true);
        try {
            decoder.setInput(zip,pos,zip.length-pos);
            int n=0;
            while (!decoder.finished()) {
                int read=decoder.inflate(output,n,output.length-n);
                valid((read>0 || decoder.finished()) && n+read<=expected);
                n+=read;
            }
            valid(n==expected && decoder.getRemaining()==8);
            crc.update(output,0,n);
            valid((int)crc.getValue()==little(zip,footer));
        } catch (DataFormatException e) { throw new IOException("Invalid SVOL deflate stream",e); }
        finally { decoder.end(); }
        return output;
    }

    public long blockCount() { return meta.blockCount(); }
    public int boxCount() { return meta.boxCount(); }
    public Bounds bounds() { return meta.bounds(); }
    public Bounds coreBounds() { return meta.core(); }
    public String sha256() { return meta.sha256(); }
    public List<String> palette() { return meta.palette(); }
    public List<Long> stateCounts() { return meta.stateCounts(); }
    public List<Group> groups() { return meta.groups(); }
    public int groupIndex(String id) { return meta.ids().getOrDefault(id,-1); }
    public Point roomOffset() { return meta.roomOffset(); }
    public Point origin() { return meta.origin(); }
    public Point front() { return meta.front(); }

    /** Palette index, or zero for air and out-of-volume points. */
    public int stateAt(int x,int y,int z) { return index.find(x,y,z)&255; }
    /** Group index, or -1 for air and out-of-volume points. */
    public int groupAt(int x,int y,int z) { return (index.find(x,y,z)>>>8)-1; }

    /** All original non-air boxes in file order. Other traversals have spatial order. */
    public void forEach(BoxConsumer sink) { index.all(Objects.requireNonNull(sink)); }
    /** Only intersections with clip, clipped to its half-open boundaries. */
    public void forEach(Bounds clip,BoxConsumer sink) { index.visit(-1,Objects.requireNonNull(clip),Objects.requireNonNull(sink)); }
    public void forGroup(int group,BoxConsumer sink) {
        index.group(Objects.checkIndex(group,groups().size()),Objects.requireNonNull(sink));
    }
    public void forGroup(int group,Bounds clip,BoxConsumer sink) {
        index.visit(Objects.checkIndex(group,groups().size()),Objects.requireNonNull(clip),Objects.requireNonNull(sink));
    }

    /** Select complete boxes through the per-group tree. Rejection must be conservative
     * for the whole interval including descendants. The partial result on false must
     * be discarded. Both interior nodes and leaf box tests count towards the limit. */
    public interface Selection {
        boolean intersects(int x,int y,int z,int x1,int y1,int z1);
        boolean add(int x,int y,int z,int x1,int y1,int z1,int state);
    }

    public boolean select(int group,int limit,Selection query) {
        return index.select(Objects.checkIndex(group,groups().size()),limit,Objects.requireNonNull(query))>=0;
    }
}
