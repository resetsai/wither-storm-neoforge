package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.Arrays;
import java.util.Objects;

/** Immutable YZX projection, bounded independently of model and dimension size. */
public final class StormEditsWindow {
    public static final int MAX_CELLS=65_536;
    private final StormVolume volume;
    private final Bounds bounds;
    private final long revision;
    private final short[] cells;
    private final boolean complete;

    StormEditsWindow(StormVolume volume,Bounds bounds,long revision,short[] cells) {
        this.volume=volume;
        this.bounds=bounds;
        this.revision=revision;
        this.cells=cells;
        boolean known=true;
        for (short cell:cells) if (cell<0) { known=false; break; }
        complete=known;
    }

    static short[] baseline(StormVolume volume,Bounds box) {
        long w=(long)box.x1()-box.x0(),h=(long)box.y1()-box.y0(),d=(long)box.z1()-box.z0();
        if (w<1 || h<1 || d<1 || w>256 || h>256 || d>256 || w*h*d>MAX_CELLS)
            throw new IllegalArgumentException("Invalid body window");
        short[] cells=new short[(int)(w*h*d)];
        volume.forEach(box,(x,y,z,X,Y,Z,state,group)->
                fill(cells,box,x,y,z,X,Y,Z,(short)StormEdits.pack(state,group)));
        return cells;
    }

    static void fill(short[] cells,Bounds box,int x,int y,int z,int X,int Y,int Z,short code) {
        for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) {
            int start=index(box,x,j,k);
            Arrays.fill(cells,start,start+X-x,code);
        }
    }

    static int index(Bounds box,int x,int y,int z) {
        return ((y-box.y0())*(box.z1()-box.z0())+z-box.z0())*(box.x1()-box.x0())+x-box.x0();
    }

    private int code(int x,int y,int z) {
        if (!bounds.contains(x,y,z)) throw new IndexOutOfBoundsException("Outside captured body window");
        return cells[index(bounds,x,y,z)];
    }

    public StormVolume volume() { return volume; }
    public Bounds bounds() { return bounds; }
    public long revision() { return revision; }
    public boolean complete() { return complete; }
    public int stateAt(int x,int y,int z) { return StormEdits.state(code(x,y,z)); }
    public int groupAt(int x,int y,int z) { return StormEdits.group(code(x,y,z)); }

    /** Disjoint non-air horizontal runs. Never return an incomplete negative result. */
    public void forEach(StormVolume.BoxConsumer sink) { runs(-1,sink); }
    public void forGroup(int group,StormVolume.BoxConsumer sink) {
        runs(Objects.checkIndex(group,volume.groups().size()),sink);
    }

    private void runs(int owner,StormVolume.BoxConsumer sink) {
        if (!complete) throw new IllegalStateException("Unknown body material");
        Objects.requireNonNull(sink);
        int start=0;
        for (int y=bounds.y0();y<bounds.y1();y++) for (int z=bounds.z0();z<bounds.z1();z++) {
            int end=start+bounds.x1()-bounds.x0();
            int x=bounds.x0();
            while (start<end) {
                int value=cells[start],next=start+1;
                while (next<end && cells[next]==value) next++;
                int X=x+(next-start);
                int group=StormEdits.group(value);
                if (value>0 && (owner<0 || owner==group))
                    sink.accept(x,y,z,X,y+1,z+1,StormEdits.state(value),group);
                start=next;
                x=X;
            }
        }
    }
}
