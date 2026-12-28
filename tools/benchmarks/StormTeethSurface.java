package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Point;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

/** Compare the actual pre-GPU quads with the exact source air/material boundary, for each detail tier. */
public final class StormTeethSurface implements VolumeSurface.Sink {
    private record Face(int x,int y,int z,int axis,int sign,int state,int group) {}
    private final Set<Face> expected=new HashSet<>();
    private final HashMap<Point,Integer> anchors=new HashMap<>();
    private final int enamel,calcite;
    private HashSet<Face> remaining;
    private final int[] start=new int[3];
    private final int[] totals=new int[6];
    private int corner;

    StormTeethSurface(StormRig rig) {
        var volume=rig.design().volume();
        enamel=volume.palette().indexOf("minecraft:sea_lantern");
        calcite=volume.palette().indexOf("minecraft:calcite");
        for (int i=10;i<16;i++) volume.forGroup(i,(x,y,z,X,Y,Z,s,g)->{
            if (s!=enamel && s!=calcite) return;
            for (int a=x;a<X;a++) for (int b=y;b<Y;b++) for (int c=z;c<Z;c++) {
                for (int k=0;k<3;k++) for (int sign=-1;sign<=1;sign+=2)
                    if (volume.stateAt(a+(k==0?sign:0),b+(k==1?sign:0),c+(k==2?sign:0))==0)
                        expected.add(new Face(a,b,c,k,sign,s,g));
                if (g==11 || g==15) for (int n=0;n<8;n++) {
                    int u=a+(n&1),v=b+(n>>1&1),w=c+(n>>2);
                    for (int k=0;k<8;k++) if (volume.groupAt(u-(k&1),v-(k>>1&1),w-(k>>2))==g-1)
                        anchors.put(new Point(u,v,w),0);
                }
            }
        });
        if (anchors.size()!=47) throw new AssertionError("Wrong number of molar corners");
    }

    @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int group,StormRig.Skin skin) {
        if (group<10 || group>15) return;
        if ((group==10 || group==11 || group==14 || group==15) && z<=830) {
            var point=new Point(x,y,z);
            var prior=anchors.get(point);
            if (prior!=null) {
                if (skin.first()!=((group&1)==0?0:2) || skin.mix()!=1 || skin.group()!=batch)
                    throw new AssertionError("Welded socket at "+point);
                anchors.put(point,prior | (1<<(group&1)));
            }
        }
        if (state!=enamel && state!=calcite) return;
        if (corner==0) {
            int side=sign>0?1:0;
            var face=new Face(x-(axis==0?side:0),y-(axis==1?side:0),z-(axis==2?side:0),axis,sign,state,group);
            if (!remaining.remove(face)) throw new AssertionError("Extra or repeated surface "+face);
            start[0]=x; start[1]=y; start[2]=z;
            totals[group-10]++;
        }
        int u=(axis+(sign>0?1:2))%3;
        int v=3-u-axis;
        for (int i=0;i<3;i++) {
            int d=(i==u && (corner==1 || corner==2) || i==v && corner>=2)?1:0;
            if ((i==0?x:i==1?y:z)!=start[i]+d) throw new AssertionError("Non-unit dental quad");
        }
        corner=(corner+1)&3;
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var test=new StormTeethSurface(rig);
        for (var detail:VolumeSurface.Detail.values()) test.check(rig,detail);
    }

    private void check(StormRig rig,VolumeSurface.Detail detail) {
        remaining=new HashSet<>(expected);
        Arrays.fill(totals,0);
        anchors.replaceAll((point,mask)->0);
        new VolumeSurface(rig,detail).bake(this);
        if (!remaining.isEmpty() || corner!=0 || anchors.containsValue(0)
                || anchors.containsValue(1) || anchors.containsValue(2)) throw new AssertionError("Missing dental face or skin");
        System.out.printf("DENTAL_SURFACE detail=%s exactFaces=%d groups=%s splitVertices=%d%n",
                detail,expected.size(),Arrays.toString(totals),anchors.size());
    }
}
