package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;

/** These two small tiles are native at every supported detail. Coordinates never depend on the pose. */
enum StormWindows {
    CORE(8,389,5,1),JAW(-59,-491,873,13);

    final int x,y,z,group;
    final Bounds owners,halo;
    final StormEdits.Section section;

    StormWindows(int x,int y,int z,int group) {
        this.x=x;this.y=y;this.z=z;this.group=group;
        owners=new Bounds(x-1,y-1,z-1,x+2,y+2,z+2);
        halo=StormPatch.halo(owners);
        section=StormEdits.Section.at(x,y,z);
        var b=section.bounds();
        if (!b.contains(x-2,y-2,z-2) || !b.contains(x+2,y+2,z+2))
            throw new IllegalStateException("Split verification window");
    }

    // The first native vertex is the low corner except along the positive face axis.
    // Split before page grouping: no old face remains in the immutable VBO.
    static VolumeSurface.Sink outside(VolumeSurface.Sink sink) {
        return new VolumeSurface.Sink() {
            int index;
            boolean omit;
            @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,
                                         int group,io.github.resetsai.witherstorm.flex.motion.StormRig.Skin skin) {
                if (index==0) {
                    int i=x-(axis==0 && sign>0?1:0),j=y-(axis==1 && sign>0?1:0),k=z-(axis==2 && sign>0?1:0);
                    omit=CORE.owners.contains(i,j,k) || JAW.owners.contains(i,j,k);
                }
                if (!omit) sink.vertex(batch,x,y,z,axis,sign,state,ao,group,skin);
                index=(index+1)&3;
            }
        };
    }
}
