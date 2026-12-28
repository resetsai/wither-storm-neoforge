package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** Compare the submitted grip surfaces and their corner bindings with the authoritative tip voxels. */
public final class StormGripSurface implements VolumeSurface.Sink {
    private record Face(int x,int y,int z,int axis,int sign,int state,int group) {}
    private final StormRig rig;
    private final Bounds[] regions=new Bounds[21];
    private final Set<Face> expected=new HashSet<>();
    private Set<Face> remaining;
    private int corner;
    private final int[] start=new int[3];
    private boolean check;

    StormGripSurface(StormRig rig) {
        this.rig=rig;
        var volume=rig.design().volume();
        for (var arm:rig.arms()) {
            int g=arm.group();
            var p=volume.groups().get(g).path().getLast();
            int r=(int)Math.ceil(arm.radius(arm.last()))+5;
            regions[g]=new Bounds(p.x()-r,p.y()-r,p.z()-r,p.x()+r+1,p.y()+r+1,p.z()+r+1);
            int before=expected.size();
            volume.forGroup(g,regions[g],(x,y,z,X,Y,Z,state,group)->{
                for (int a=x;a<X;a++) for (int b=y;b<Y;b++) for (int c=z;c<Z;c++) {
                    for (int k=0;k<3;k++) for (int sign=-1;sign<=1;sign+=2)
                        if (volume.stateAt(a+(k==0?sign:0),b+(k==1?sign:0),c+(k==2?sign:0))==0)
                            expected.add(new Face(a,b,c,k,sign,state,group));
                }
            });
            if (volume.groupAt(p.x(),p.y(),p.z())!=g || expected.size()==before)
                throw new AssertionError("Missing grip or air boundary in group "+g);
        }
    }

    @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int group,StormRig.Skin skin) {
        if (regions[group]==null) return;
        if (corner==0) {
            start[0]=x; start[1]=y; start[2]=z;
            int side=sign>0 ? 1:0;
            int a=x-(axis==0?side:0),b=y-(axis==1?side:0),c=z-(axis==2?side:0);
            check=regions[group].contains(a,b,c);
            if (check && !remaining.remove(new Face(a,b,c,axis,sign,state,group)))
                throw new AssertionError("Unexpected grip face in group "+group+" at "+a+","+b+","+c);
        }
        if (check) {
            int u=(axis+(sign>0?1:2))%3;
            int v=3-u-axis;
            for (int i=0;i<3;i++) {
                int d=(i==u && (corner==1 || corner==2) || i==v && corner>=2)?1:0;
                if ((i==0?x:i==1?y:z)!=start[i]+d) throw new AssertionError("Non-unit grip quad");
            }
            if (!skin.equals(rig.corner(x,y,z))) throw new AssertionError("Changed grip binding");
        }
        corner=(corner+1)&3;
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var test=new StormGripSurface(rig);
        for (var detail:VolumeSurface.Detail.values()) test.check(detail);
    }

    private void check(VolumeSurface.Detail detail) {
        remaining=new HashSet<>(expected);
        var stats=new VolumeSurface(rig,detail).bake(this);
        if (!remaining.isEmpty() || corner!=0) throw new AssertionError("Missing grip faces "+remaining.size());
        System.out.printf("GRIP_SURFACE detail=%s arms=%d exactFaces=%d totalFaces=%d samples=%d%n",
                detail,rig.arms().size(),expected.size(),stats.faces(),stats.samples());
    }
}
