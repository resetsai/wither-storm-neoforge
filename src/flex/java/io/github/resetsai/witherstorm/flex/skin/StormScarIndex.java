package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Sparse owner -> original face numbers. No material authority, world access or geometry heuristics. */
public final class StormScarIndex {
    private static final int MAX_SECTIONS=64;
    private final VolumeSurface.NativeArea nativeArea;
    private final Map<Section,Tile> tiles=new HashMap<>();
    private final int[] vertices=new int[SurfacePages.COUNT];

    /** EXACT masks the compact source pages directly. There is no global per-face tile index. */
    public StormScarIndex() { this.nativeArea=null; }

    public StormScarIndex(VolumeSurface.NativeArea nativeArea) { this.nativeArea=nativeArea; }

    private static int cell(int x,int y,int z) { return x&15 | (z&15)<<4 | (y&15)<<8; }

    private static final class Tile {
        long[] entries=new long[16];
        int size;
        void add(int page,int face,int slot) {
            if (size==entries.length) entries=Arrays.copyOf(entries,size*2);
            entries[size++]=((long)page<<44)|((long)face<<12)|slot;
        }
    }

    /** The first point on a native quad is its low corner except along the positive face axis. */
    public void vertex(int batch,int x,int y,int z,int axis,int sign) {
        int n=vertices[batch]++;
        if ((n&3)!=0) return;
        if (sign>0) {
            if (axis==0) x--;
            else if (axis==1) y--;
            else z--;
        }
        if (nativeArea==null || !nativeArea.contains(x,y,z,0)) return;
        tiles.computeIfAbsent(Section.at(x,y,z),k->new Tile()).add(batch,n>>2,cell(x,y,z));
    }

    public Plan plan(StormRig rig,StormPatch.Owners allowed) { return new Plan(rig,allowed); }

    /** Whole replacement of a small number of local tiles, not a second copy of the complete VBO. */
    public final class Plan {
        private final StormRig rig;
        private final StormEdits edits;
        private final StormPatch.Owners allowed;
        private final Map<Section,BitSet> dirty=new LinkedHashMap<>();
        private boolean overflow;

        private Plan(StormRig rig,StormPatch.Owners allowed) {
            this.rig=rig;
            this.allowed=allowed;
            edits=new StormEdits(rig.design().volume());
        }

        public boolean add(int x,int y,int z) {
            if (!edits.volume().bounds().contains(x,y,z)
                    || (nativeArea!=null && !nativeArea.contains(x,y,z,2)) || edits.stateAt(x,y,z)<=0) return false;
            if (nativeArea!=null) {
                var added=new java.util.HashSet<Section>();
                for (int i=x-1;i<=x+1;i++) for (int j=y-1;j<=y+1;j++) for (int k=z-1;k<=z+1;k++) {
                    if (!allowed.include(i,j,k)) continue;
                    var sec=Section.at(i,j,k);
                    if (!dirty.containsKey(sec)) added.add(sec);
                }
                if (dirty.size()+added.size()>MAX_SECTIONS) {
                    overflow=true;
                    return false;
                }
            }
            edits.dig(x,y,z);
            // Chebyshev radius one accounts for visibility, AO and all incident corner groups.
            for (int i=x-1;i<=x+1;i++) for (int j=y-1;j<=y+1;j++) for (int k=z-1;k<=z+1;k++) {
                if (!allowed.include(i,j,k)) continue;
                dirty.computeIfAbsent(Section.at(i,j,k),key->new BitSet()).set(cell(i,j,k));
            }
            return true;
        }

        public boolean overflow() { return overflow; }
        public Set<Section> dirtySections() { return Collections.unmodifiableSet(dirty.keySet()); }
        public StormEdits edits() { return edits; }

        public BitSet[] hide() {
            var bits=new BitSet[SurfacePages.COUNT];
            dirty.forEach((s,owners)->{
                var tile=tiles.get(s);
                if (tile!=null) for (int i=0;i<tile.size;i++) {
                    long entry=tile.entries[i];
                    if (!owners.get((int)entry&4095)) continue;
                    int page=(int)(entry>>>44);
                    if (bits[page]==null) bits[page]=new BitSet();
                    bits[page].set((int)(entry>>>12));
                }
            });
            return bits;
        }

        public int bake(VolumeSurface.Sink sink) {
            int faces=0;
            for (var entry:dirty.entrySet()) {
                var section=entry.getKey();
                var owners=entry.getValue();
                var view=edits.window(StormPatch.halo(section));
                faces+=StormPatch.bake(rig,view,section.bounds(),sink,(x,y,z)->owners.get(cell(x,y,z))).faces();
            }
            return faces;
        }
    }
}
