package io.github.resetsai.witherstorm.flex.volume;

import java.util.Arrays;

/**
 * Scratch space for a single requested XZ column, in canonical signed coordinates.
 * Empty sections cost one null reference, solid sections can share a single palette entry.
 */
public final class StormColumn {
    public static final int LOW=-2032, HIGH=2032, COUNT=(HIGH-LOW)/16;
    private static final byte[] NO_DETAIL=new byte[0];
    private final int originX,originZ;
    private final byte[][] rows=new byte[COUNT][];
    private final byte[] solid=new byte[COUNT];
    private final short[] top=new short[256];
    private long blocks;

    public StormColumn(StormVolume volume,int chunkX,int chunkZ) {
        originX=Math.multiplyExact(chunkX,16);
        originZ=Math.multiplyExact(chunkZ,16);
        Arrays.fill(top,(short)LOW);
        var bounds=new StormVolume.Bounds(originX,LOW,originZ,Math.addExact(originX,16),HIGH,Math.addExact(originZ,16));
        volume.forEach(bounds,this::paint);
    }

    private void paint(int x,int y,int z,int X,int Y,int Z,int state,int group) {
        int x0=x-originX,x1=X-originX,z0=z-originZ,z1=Z-originZ;
        blocks+=(long)(x1-x0)*(Y-y)*(z1-z0);
        for (int k=z0;k<z1;k++) for (int i=(k<<4)+x0;i<(k<<4)+x1;i++) top[i]=(short)Math.max(top[i],Y);
        for (int at=y;at<Y;) {
            int section=(at-LOW)>>>4;
            int first=at&15,stop=Math.min(Y-at+first,16);
            boolean full=x0==0 && x1==16 && z0==0 && z1==16;
            if (full && first==0 && stop==16) {
                solid[section]=(byte)state;
                rows[section]=NO_DETAIL;
            } else {
                if (rows[section]==null) rows[section]=new byte[4096];
                byte[] data=rows[section];
                if (full) Arrays.fill(data,first<<8,stop<<8,(byte)state);
                else for (int j=first;j<stop;j++) for (int k=z0;k<z1;k++) {
                    int start=(j<<8)+(k<<4);
                    Arrays.fill(data,start+x0,start+x1,(byte)state);
                }
            }
            at+=stop-first;
        }
    }

    public long blockCount() { return blocks; }
    public int firstFree(int x,int z) { return top[(z&15)*16+(x&15)]; }
    /** A zero is an empty section, -1 is mixed, a positive value is a uniform solid section. */
    public int common(int section) {
        if (rows[section]==null) return 0;
        if (rows[section]==NO_DETAIL) return Byte.toUnsignedInt(solid[section]);
        return -1;
    }
    public int get(int section,int packed) {
        byte[] data=rows[section];
        if (data==null) return 0;
        return Byte.toUnsignedInt(data==NO_DETAIL?solid[section]:data[packed]);
    }
}
