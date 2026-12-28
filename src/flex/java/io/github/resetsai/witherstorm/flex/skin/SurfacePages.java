package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector4f;

/**
 * Partition the display mesh without changing a single vertex. Faces with four identical rigid
 * weights admit exact back-face tests. A page crossing a hinge or a fan boundary stays dynamic.
 */
public final class SurfacePages implements VolumeSurface.Sink {
    // Deforming families + (static, three heads and three jaws) x directions x plane bands.
    private static final int BASE=21,BANDS=2;
    public static final int COUNT=BASE+7*6*BANDS;
    @FunctionalInterface public interface Writer {
        void vertex(int slot,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin);
    }
    private final Writer sink;
    private final Page[] pages=new Page[COUNT];
    private final int[][] coords=new int[4][3];
    private final int[] light=new int[4];
    private final StormRig.Skin[] skins=new StormRig.Skin[4];
    private int index;
    private final int[][] pivot=new int[7][3];

    public SurfacePages(StormRig rig,Writer sink) {
        this.sink=sink;
        for (int i=0;i<3;i++) {
            var eye=rig.head(i).eye();
            for (int j=1+2*i;j<=2+2*i;j++) {
                pivot[j][0]=(int)eye.x();
                pivot[j][1]=(int)eye.y()-(j%2==1?34:88);
                pivot[j][2]=(int)eye.z()-80;
            }
        }
    }

    public Page[] finish() {
        if (index!=0) throw new IllegalStateException("Incomplete face");
        return pages.clone();
    }

    @Override public void vertex(int family,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin) {
        coords[index][0]=x;
        coords[index][1]=y;
        coords[index][2]=z;
        skins[index]=skin;
        light[index++]=ao;
        if (index!=4) return;
        index=0;
        int plane=coords[0][axis];
        int rigid=-1;
        if (family==0) rigid=0;
        else if ((family==10 || family==12 || family==14) && skin.group()==family && skin.mix()==1
                && (skin.first()==0 || skin.first()==2) && skin.equals(skins[0]) && skin.equals(skins[1])
                && skin.equals(skins[2])) rigid=family-9+skin.first()/2;
        int slot=rigid<0 ? family : BASE+((rigid*3+axis)*2+(sign>0 ? 1:0))*BANDS+(plane<pivot[rigid][axis]?0:1);
        var page=pages[slot];
        if (page==null) page=pages[slot]=new Page(family,rigid<0?null:skin,axis,sign);
        page.count++;
        for (int i=0;i<4;i++) {
            var pos=coords[i];
            page.extend(pos);
            if (sink!=null) sink.vertex(slot,pos[0],pos[1],pos[2],axis,sign,state,light[i],owner,skins[i]);
        }
    }

    public static final class Page {
        private final int family,axis,sign;
        private final StormRig.Skin skin;
        private final int[] lo={Integer.MAX_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE};
        private final int[] hi={Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE};
        private int count;
        Page(int family,StormRig.Skin skin,int axis,int sign) {
            this.family=family;this.skin=skin;this.axis=axis;this.sign=sign;
        }
        public int family() { return family; }
        public int count() { return count; }
        private void extend(int[] pos) {
            if (skin==null) return;
            for (int i=0;i<3;i++) {
                lo[i]=Math.min(lo[i],pos[i]);
                hi[i]=Math.max(hi[i],pos[i]);
            }
        }

        /** Camera in model space after undoing the global transform. Omits vanilla's far plane. */
        public boolean visible(StormFrame frame,Vector3dc camera,Matrix4fc clip) {
            if (skin==null) return true;
            var anchor=frame.deform(skin,new Vector3d());
            var rotation=frame.orientation(family,skin.first()+1);
            var local=rotation.transformInverse(new Vector3d(camera).sub(anchor));
            if (sign>0 ? local.get(axis)<lo[axis]-.25 : local.get(axis)>hi[axis]+.25) return false;
            if (clip==null) return true;
            // Each culled AABB must lie entirely outside a single side or behind the viewer.
            int common=31;
            var p=new Vector3d();
            var q=new Vector4f();
            for (int i=0;i<8;i++) {
                p.set((i&1)==0?lo[0]:hi[0],(i&2)==0?lo[1]:hi[1],(i&4)==0?lo[2]:hi[2]);
                rotation.transform(p).add(anchor);
                q.set((float)p.x,(float)p.y,(float)p.z,1f).mul(clip);
                float w=q.w+1f;
                common&=(q.x< -w?1:0)|(q.x>w?2:0)|(q.y< -w?4:0)|(q.y>w?8:0)|(w<0?16:0);
                if (common==0) return true;
            }
            return false;
        }
    }
}
