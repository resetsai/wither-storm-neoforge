package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;

/** Conservative rejection only. Tests the natural reach of a point in the current pose before
 * spending a ray query. This class never certifies a contact or the availability of material. */
public final class StormFootprint {
    private static final double EPS=1.e-6;
    private static final int SIZE=512;
    private record Region(int group,Bounds bounds,boolean seam) {}
    private final List<Region> regions=new ArrayList<>();
    private final Vector3d local=new Vector3d();
    private final StormVolume volume;
    private final double[] boxes;
    private StormFrame pose;

    public StormFootprint(StormFrame frame) {
        volume=frame.rig().design().volume();
        var work=new StormSpatialBounds(frame);
        for (int i=0;i<volume.groups().size();i++) split(work,i,volume.groups().get(i).bounds());
        boxes=new double[6*regions.size()];
        update(frame);
    }

    private void split(StormSpatialBounds work,int owner,Bounds b) {
        if (!work.occupied(owner,b)) return;
        int x=b.x0(),y=b.y0(),z=b.z0(),X=b.x1(),Y=b.y1(),Z=b.z1();
        int dx=X-x,dy=Y-y,dz=Z-z;
        int longest=Math.max(dx,Math.max(dy,dz));
        if (longest<=SIZE) {
            regions.add(new Region(owner,b,owner>=2 && work.mixed(owner,b)));
            return;
        }
        int i=dx==longest?(x+X)>>1:X,j=dx<longest && dy==longest?(y+Y)>>1:Y;
        int k=dx<longest && dy<longest?(z+Z)>>1:Z;
        split(work,owner,new Bounds(x,y,z,i,j,k));
        split(work,owner,new Bounds(i==X?x:i,j==Y?y:j,k==Z?z:k,X,Y,Z));
    }

    public int regions() { return regions.size(); }

    public void update(StormFrame frame) {
        if (pose==frame) return;
        if (frame.rig().design().volume()!=volume) throw new IllegalArgumentException("Changed volume");
        var work=new StormSpatialBounds(frame);
        int n=0;
        for (var region:regions) {
            work.set(region.group,region.bounds);
            if (region.seam) work.includeSeams(region.group,region.bounds);
            boxes[n++]=work.min.x;
            boxes[n++]=work.min.y;
            boxes[n++]=work.min.z;
            boxes[n++]=work.max.x;
            boxes[n++]=work.max.y;
            boxes[n++]=work.max.z;
        }
        pose=frame;
    }

    /** Coordinates include the final root rotation/translation but exclude the world origin.
     * Rigid inverse preserves the sphere radius. Its AABB is conservative for any ray direction.
     * This reusable object is local to one simulation thread. */
    public boolean near(double x,double y,double z,double radius) {
        if (!Double.isFinite(radius) || radius<0) throw new IllegalArgumentException("Radius");
        pose.toLocal(local.set(x,y,z));
        double pad=radius+EPS;
        for (int i=0;i<boxes.length;i+=6) {
            if (local.x+pad<boxes[i] || local.x-pad>boxes[i+3]) continue;
            if (local.z+pad<boxes[i+2] || local.z-pad>boxes[i+5]) continue;
            if (local.y+pad<boxes[i+1] || local.y-pad>boxes[i+4]) continue;
            return true;
        }
        return false;
    }
}
