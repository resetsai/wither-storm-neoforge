package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;

/** Exact unit faces owned by one signed section. Replace its old native mesh as a whole. */
public final class StormPatch {
    @FunctionalInterface public interface Owners { boolean include(int x,int y,int z); }
    public record Summary(long revision,boolean complete,int filled,int faces,int luminous) {}
    private final StormRig rig;
    private final StormEditsWindow view;
    private final VolumeSurface.Sink sink;
    private final int[] cell=new int[3],outside=new int[3],vertex=new int[3];
    private int filled,faces,luminous;

    private StormPatch(StormRig rig,StormEditsWindow view,VolumeSurface.Sink sink) {
        this.rig=rig;
        this.view=view;
        this.sink=sink;
    }

    /** The same 18 cubed clip covers face visibility, vertex binding and ambient occlusion. */
    public static Bounds halo(Section section) { return halo(section.bounds()); }

    public static Bounds halo(Bounds b) {
        return new Bounds(b.x0()-1,b.y0()-1,b.z0()-1,b.x1()+1,b.y1()+1,b.z1()+1);
    }

    public static Summary bake(StormRig rig,StormEdits edits,Section section,VolumeSurface.Sink sink) {
        return bake(rig,edits.window(halo(section)),section,sink);
    }

    /** The window may be captured on the server thread and baked on a worker. */
    public static Summary bake(StormRig rig,StormEditsWindow view,Section section,VolumeSurface.Sink sink) {
        return bake(rig,view,section.bounds(),sink);
    }

    /** Exact native tile with a one-cell halo. Only these owners may be omitted from the parent mesh. */
    public static Summary bake(StormRig rig,StormEditsWindow view,Bounds owners,VolumeSurface.Sink sink) {
        return bake(rig,view,owners,sink,null);
    }

    static Summary bake(StormRig rig,StormEditsWindow view,Bounds owners,VolumeSurface.Sink sink,Owners subset) {
        if (rig.design().volume()!=view.volume() || !halo(owners).equals(view.bounds()))
            throw new IllegalArgumentException("Wrong volume or section window");
        if (!view.complete()) return new Summary(view.revision(),false,0,0,0);
        return new StormPatch(rig,view,sink).emit(owners,subset);
    }

    /** Use this same owner-specific binding for a future edited-cell spatial query. */
    public static StormRig.Skin corner(StormRig rig,StormEditsWindow view,int owner,int x,int y,int z) {
        if (rig.design().volume()!=view.volume() || !view.complete() || owner<0 || owner>=21)
            throw new IllegalArgumentException("Missing body corner material");
        int common=owner;
        for (int i=0;i<8 && common!=0;i++)
            common=StormRig.common(common,view.groupAt(x-(i&1),y-(i>>1&1),z-(i>>2)));
        return rig.surface(owner,common,x,y,z);
    }

    private Summary emit(Bounds b,Owners subset) {
        for (int y=b.y0();y<b.y1();y++) for (int z=b.z0();z<b.z1();z++) for (int x=b.x0();x<b.x1();x++) {
            if (subset!=null && !subset.include(x,y,z)) continue;
            int state=view.stateAt(x,y,z);
            if (state==0) continue;
            filled++;
            int owner=view.groupAt(x,y,z);
            cell[0]=outside[0]=x;
            cell[1]=outside[1]=y;
            cell[2]=outside[2]=z;
            for (int axis=0;axis<3;axis++) {
                for (int sign=-1;sign<=1;sign+=2) {
                    outside[axis]=cell[axis]+sign;
                    if (!solid()) face(state,owner,axis,sign);
                }
                outside[axis]=cell[axis];
            }
        }
        return new Summary(view.revision(),true,filled,faces,luminous);
    }

    private boolean solid() { return view.stateAt(outside[0],outside[1],outside[2])!=0; }

    private void face(int state,int owner,int axis,int sign) {
        faces++;
        if (state>=14 && state<=17) luminous++;
        if (sink==null) return;
        int u=(axis+(sign>0?1:2))%3,v=3-u-axis;
        vertex[axis]=cell[axis]+(sign>0?1:0);
        for (int k=0;k<4;k++) {
            int a=k==1 || k==2?1:0,b=k>=2?1:0;
            vertex[u]=cell[u]+a;
            vertex[v]=cell[v]+b;
            outside[u]=cell[u]+2*a-1;
            int side=solid()?1:0;
            outside[v]=cell[v]+2*b-1;
            boolean diagonal=solid();
            outside[u]=cell[u];
            if (solid()) side++;
            outside[v]=cell[v];
            int ao=255-39*(side+(side==2 || diagonal?1:0));
            int x=vertex[0],y=vertex[1],z=vertex[2];
            sink.vertex(StormRig.family(owner),x,y,z,axis,sign,state,ao,owner,corner(rig,view,owner,x,y,z));
        }
    }
}
