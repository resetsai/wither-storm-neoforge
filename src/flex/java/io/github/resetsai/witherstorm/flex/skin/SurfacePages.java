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
    private static final int BASE=21*4,BANDS=2;
    public static final int COUNT=BASE+7*6*BANDS;
    public static boolean dynamic(int slot) { return slot<BASE; }
    @FunctionalInterface public interface Writer {
        void vertex(int slot,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin);
    }
    private final Writer sink;
    private final StormRig rig;
    private StormFrame rest;
    private final Page[] pages=new Page[COUNT];
    private final int[][] coords=new int[4][3];
    private final int[] light=new int[4];
    private final StormRig.Skin[] skins=new StormRig.Skin[4];
    private int index;
    private final int[][] pivot=new int[7][3];

    public SurfacePages(StormRig rig,Writer sink) {
        this.sink=sink;
        this.rig=rig;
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
        int band=family>=2 && family<=9 ? skins[0].first()/12 : 0;
        int slot=rigid<0 ? family*4+band : BASE+((rigid*3+axis)*2+(sign>0 ? 1:0))*BANDS+(plane<pivot[rigid][axis]?0:1);
        var page=pages[slot];
        if (page==null) page=pages[slot]=new Page(family,rigid<0?null:skin,axis,sign);
        page.count++;
        for (int i=0;i<4;i++) {
            var pos=coords[i];
            if (page.skin==null) {
                if (rest==null) rest=rig.rest();
                page.reach.include(rest,family,skins[i],pos);
            } else page.extend(pos);
            if (sink!=null) sink.vertex(slot,pos[0],pos[1],pos[2],axis,sign,state,light[i],owner,skins[i]);
        }
    }

    // One ball per used knot. Any skinned vertex is the sum of an interpolated
    // knot and a rotated residual of fixed length. Updating the knots therefore
    // bounds all poses, including rigid crossovers within an otherwise flexing page.
    public static final class Reach {
        private final double[] radii=new double[StormRig.CAPACITY];
        private int last=-1;

        public void include(StormFrame bind,int family,StormRig.Skin k,int[] xyz) {
            int i=k.first();
            double w=(float)k.mix();
            var a=bind.station(family,i);
            var b=bind.station(family,i+1);
            double x=xyz[0]-a.x()-(b.x()-a.x())*w;
            double y=xyz[1]-a.y()-(b.y()-a.y())*w;
            double z=xyz[2]-a.z()-(b.z()-a.z())*w;
            double radius=1+Math.sqrt(x*x+y*y+z*z);
            if (w!=1) radii[i]=Math.max(radii[i],radius);
            if (w!=0) radii[i+1]=Math.max(radii[i+1],radius);
            last=Math.max(last,w==0?i:i+1);
        }

        public int classify(StormFrame frame,int family,Matrix4fc m) {
            if (m==null || last<0) return 0;
            // Each radius is in pre-model-view units. Bound the changes in
            // w +/- x and w +/- y by |rowW| + max(|rowX|, |rowY|).
            double extent=length(m.m03(),m.m13(),m.m23())+
                    Math.max(length(m.m00(),m.m10(),m.m20()),length(m.m01(),m.m11(),m.m21()));
            if (!Double.isFinite(extent) || extent>256 || Math.abs(m.m30())>65536
                    || Math.abs(m.m31())>65536 || Math.abs(m.m33())>65536) return 0;
            int common=31;
            boolean inside=true;
            for (int j=0;j<=last;j++) if (radii[j]!=0) {
                var p=frame.station(family,j);
                double x=m.m00()*p.x()+m.m10()*p.y()+m.m20()*p.z()+m.m30();
                double y=m.m01()*p.x()+m.m11()*p.y()+m.m21()*p.z()+m.m31();
                double w0=m.m03()*p.x()+m.m13()*p.y()+m.m23()*p.z()+m.m33();
                double pad=radii[j]*extent;
                double w=w0+1+pad;
                common&=(x< -w?1:0)|(x>w?2:0)|(y< -w?4:0)|(y>w?8:0)|(w<0?16:0);
                double wIn=w0-1-pad;
                if (inside && !(wIn>0 && x>=-wIn && x<=wIn && y>=-wIn && y<=wIn)) inside=false;
                if (common==0 && !inside) return 0;
            }
            return common!=0?-1:inside?1:0;
        }
        public boolean visible(StormFrame frame,int family,Matrix4fc m) {
            return classify(frame,family,m)>=0;
        }
        private static double length(double x,double y,double z) {
            return Math.sqrt(x*x+y*y+z*z);
        }
    }

    public static final class Page {
        private final int family,axis,sign;
        private final StormRig.Skin skin;
        private final Reach reach;
        private final int[] lo={Integer.MAX_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE};
        private final int[] hi={Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE};
        private int count;
        Page(int family,StormRig.Skin skin,int axis,int sign) {
            this.family=family;this.skin=skin;this.axis=axis;this.sign=sign;
            reach=skin==null ? new Reach():null;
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
            if (skin==null) return reach.visible(frame,family,clip);
            var anchor=frame.deform(skin,new Vector3d());
            var rotation=frame.orientation(family,skin.first()+1);
            var local=rotation.transformInverse(new Vector3d(camera).sub(anchor));
            if (sign>0 ? local.get(axis)<lo[axis]-.25 : local.get(axis)>hi[axis]+.25) return false;
            return boundsVisible(clip,rotation,anchor);
        }

        /** Camera-independent solar view. Use neither camera-facing tests nor any world Z cutoff. */
        public boolean lightVisible(StormFrame frame,Matrix4fc clip) {
            if (skin==null) return reach.visible(frame,family,clip);
            return boundsVisible(clip,frame.orientation(family,skin.first()+1),frame.deform(skin,new Vector3d()));
        }

        private boolean boundsVisible(Matrix4fc clip,org.joml.Quaterniondc rotation,Vector3dc anchor) {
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
