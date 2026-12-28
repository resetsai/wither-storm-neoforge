package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.nio.ByteBuffer;
import java.util.HexFormat;

/**
 * Full section replacement relative to the signed SVOL baseline.
 * Only deviations travel. The owner of the stream must separately check the
 * sender, body session and subscription before accepting a packet.
 */
public final class StormEditsSnapshot {
    private static final int MAGIC=0x53454431,HEADER=59;
    public static final int MAX_BYTES=HEADER+4*4096;
    private final Section section;
    private final String sha256;
    private final long revision;
    private final boolean known;
    private final int[] entries;

    StormEditsSnapshot(Section section,String sha256,long revision,boolean known,int[] entries) {
        this.section=section;
        this.sha256=sha256;
        this.revision=revision;
        this.known=known;
        this.entries=entries;
    }

    public Section section() { return section; }
    public String sha256() { return sha256; }
    public long revision() { return revision; }
    /** False invalidates the entire section. A known section may still contain explicit UNKNOWN cells. */
    public boolean known() { return known; }
    public int size() { return entries.length; }
    public int slot(int i) { return entries[i]>>>16; }
    public Cell cell(int i) {
        int raw=(short)entries[i];
        return new Cell(StormEdits.state(raw),StormEdits.group(raw));
    }

    public byte[] encode() {
        var bytes=ByteBuffer.allocate(HEADER+4*size());
        bytes.putInt(MAGIC).put(HexFormat.of().parseHex(sha256));
        bytes.putInt(section.x()).putInt(section.y()).putInt(section.z());
        bytes.putLong(revision).put((byte)(known?1:0)).putShort((short)size());
        for (int entry:entries) bytes.putInt(entry);
        return bytes.array();
    }

    public static StormEditsSnapshot decode(byte[] wire) {
        if (wire.length<HEADER || wire.length>MAX_BYTES) throw new IllegalArgumentException("Section size");
        var data=ByteBuffer.wrap(wire);
        if (data.getInt()!=MAGIC) throw new IllegalArgumentException("Wrong section format");
        byte[] digest=new byte[32];
        data.get(digest);
        var section=new Section(data.getInt(),data.getInt(),data.getInt());
        long version=data.getLong();
        int flag=data.get(),count=Short.toUnsignedInt(data.getShort());
        if (version<0 || flag<0 || flag>1 || flag==0 && count!=0 || count*4!=data.remaining())
            throw new IllegalArgumentException("Invalid section header");
        int[] entries=new int[count];
        int previous=-1;
        for (int i=0;i<count;i++) {
            int entry=data.getInt(),index=entry>>>16,code=(short)entry;
            if (index<=previous || index>=4096 || code< -1 || code>0
                    && (StormEdits.state(code)==0 || StormEdits.state(code)>255 || StormEdits.group(code)>=21))
                throw new IllegalArgumentException("Invalid section entry");
            entries[i]=entry;
            previous=index;
        }
        return new StormEditsSnapshot(section,HexFormat.of().formatHex(digest),version,flag!=0,entries);
    }
}
