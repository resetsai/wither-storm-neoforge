package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Head/jaw ownership from SVOL vs the vertices that actually go to both pipelines. */
final class StormMouth implements VolumeSurface.Sink {
    private final StormRig rig;
    private final int enamel,root;
    private final int[] quads=new int[6],corners=new int[6];
    private final int[] wrong=new int[6],dental=new int[6];
    private final double[] rigidGap=new double[6],pathGap=new double[6];
    private final StormFrame[] poses;
    private final float[][][] uniforms;
    private final List<Chart> jaws=List.of(new Chart(),new Chart(),new Chart());

    private record Point(int x,int y,int z,StormRig.Skin skin) {}
    private record Edge(int p,int q,double length) {}
    private static final class Chart {
        final HashMap<Point,Integer> ids=new HashMap<>();
        final ArrayList<Point> corners=new ArrayList<>();
        final ArrayList<Edge> edges=new ArrayList<>();
        final int[] indices=new int[4];
        int fill;
        void vertex(Point p) {
            indices[fill++]=ids.computeIfAbsent(p,key->{ corners.add(key);return corners.size()-1; });
            if (fill!=4) return;
            fill=0;
            for (int j=0;j<4;j++) {
                int a=indices[j],b=indices[(j+1)&3];
                Point u=corners.get(a),v=corners.get(b);
                // Equal transforms preserve length for the entire animation.
                if (u.skin.equals(v.skin)) continue;
                double length=Vector3d.distance(u.x,u.y,u.z,v.x,v.y,v.z);
                if (length==0) throw new AssertionError("Mismatched binding "+u+" / "+v);
                edges.add(new Edge(a,b,length));
            }
        }

        double sweep(StormRig rig,int lead) {
            var q=new StormScore.Cue(StormScore.Beat.BITE,834,lead,6,9,2,824);
            int start=834,end=start+StormScore.duration(q.beat());
            var projected=new Vector3d[corners.size()];
            boolean[] active=new boolean[corners.size()];
            for (var edge:edges) active[edge.p]=active[edge.q]=true;
            for (int j=0;j<active.length;j++) if (active[j]) projected[j]=new Vector3d();
            int worst=0;
            double max=1,maxLength=0,gape=0;
            for (int t=start;t<=end;t++) {
                var f=rig.frame(StormScore.sample(t,q));
                gape=Math.max(gape,f.action().head(lead).gape());
                for (int j=0;j<active.length;j++) if (active[j]) {
                    var v=corners.get(j);
                    f.deform(v.skin,projected[j].set(v.x,v.y,v.z));
                }
                for (var edge:edges) {
                    double d=projected[edge.p].distance(projected[edge.q]);
                    double ratio=d/edge.length;
                    if (ratio>max) { max=ratio; worst=t; }
                    maxLength=Math.max(maxLength,d);
                }
            }
            if (corners.isEmpty() || fill!=0 || gape<.4) throw new AssertionError("Incomplete bite");
            System.out.printf(Locale.ROOT,"SWEEP jaw=%d poses=%d corners=%d edges=%d ratio=%.4f at=%d longestDynamic=%.4f gape=%.3f%n",
                    11+lead*2,end-start+1,corners.size(),edges.size(),max,worst,maxLength,gape);
            return max;
        }
    }

    private record Top(int x,int y,int z,int group,int state) {}
    private final java.util.Set<Top> floor=new java.util.HashSet<>();
    private int total;
    private Top pending;

    // Central area of each narrow mouth, measured in the author's own
    // head coordinates. Keep the actual voxel step, including dark material.
    private void sampleFloor(int group) {
        var vol=rig.design().volume();
        var head=rig.head((group-11)/2);
        var inv=head.basis().conjugate(new org.joml.Quaterniond());
        var p=new Vector3d();
        vol.forGroup(group,(x,y,z,X,Y,Z,s,g)->{
            for (int i=x;i<X;i++) for (int k=z;k<Z;k++) {
                inv.transform(p.set(i+.5,Y,k+.5).sub(head.eye()));
                if (Math.abs(p.x)>54 || p.y< -84 || p.y> -60 || p.z< -152 || p.z> -37) continue;
                if (vol.stateAt(i,Y,k)==0) floor.add(new Top(i,Y,k,g,s));
            }
        });
        total=floor.size();
    }

    private boolean floorVertex;
    private void checkTop(int group,int state,int x,int y,int z,int axis,int sign,int n) {
        if (n==0) {
            pending=new Top(x,y,z,group,state);
            floorVertex=axis==1 && sign>0 && floor.contains(pending);
        }
        if (!floorVertex) return;
        // +Y winding is +Z then +X.
        if (y!=pending.y || x!=pending.x+(n>=2?1:0) || z!=pending.z+(n==1 || n==2?1:0)) floorVertex=false;
        if (n==3 && floorVertex) floor.remove(pending);
    }

    private StormMouth(StormRig r) {
        rig=r;
        sampleFloor(11);sampleFloor(15);
        var colors=rig.design().volume().palette();
        enamel=colors.indexOf("minecraft:sea_lantern");
        root=colors.indexOf("minecraft:calcite");
        poses=new StormFrame[6];
        uniforms=new float[poses.length][3][StormRig.CAPACITY*16];
        for (int i=0;i<poses.length;i++) {
            var cue=new StormScore.Cue(StormScore.Beat.BITE,834,i/2,6,9,2,824);
            poses[i]=rig.frame(StormScore.sample(i%2==0?889:947,cue));
            for (int j=0;j<3;j++) poses[i].palette(10+j*2,uniforms[i][j]);
        }
    }

    private StormRig.Skin expected(int group,int x,int y,int z) {
        var vol=rig.design().volume();
        int common=group;
        for (int d=0;d<8;d++) common=StormRig.common(common,vol.groupAt(x-(d&1),y-(d>>1&1),z-(d>>2)));
        return rig.surface(group,common,x,y,z);
    }

    @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int group,StormRig.Skin skin) {
        if (group<10 || group>15) return;
        int idx=group-10,lead=idx/2;
        if (group==11 || group==15) checkTop(group,state,x,y,z,axis,sign,corners[idx]&3);
        if ((corners[idx]++&3)==0) quads[idx]++;
        boolean tooth=state==enamel || state==root;
        boolean lower=(group&1)!=0;
        if (lower) jaws.get(lead).vertex(new Point(x,y,z,skin));
        if (tooth || lower && !skin.equals(rig.surface(group,group,x,y,z))) {
            var expected=expected(group,x,y,z);
            if (!skin.equals(expected)) {
                if (wrong[idx]++==0)
                    System.out.printf("BAD_CORNER g=%d p=%d,%d,%d expected=%s actual=%s%n",group,x,y,z,expected,skin);
            }
        }
        if (!tooth) return;
        dental[idx]++;
        for (int i=lead*2;i<lead*2+2;i++) {
            var pose=poses[i];
            var real=pose.deform(skin,new Vector3d(x,y,z));
            var rigid=pose.deform(new StormRig.Skin(batch,lower?2:0,1),new Vector3d(x,y,z));
            rigidGap[idx]=Math.max(rigidGap[idx],real.distance(rigid));
            var stock=new Vector3f(x,y,z);
            var shader=new Vector3f(x,y,z);
            if (skin.group()!=0) {
                var palette=uniforms[i][lead];
                StormStockSkin.deform(palette,skin.first()*16,(float)skin.mix(),stock);
                StormHinge.shader(palette,skin.first()*16,(float)skin.mix(),shader);
            }
            double d=Math.max(real.distance(new Vector3d(stock)),real.distance(new Vector3d(shader)));
            pathGap[idx]=Math.max(pathGap[idx],d);
        }
    }

    private boolean check(VolumeSurface.Detail detail) {
        long t=System.nanoTime();
        var mesh=new VolumeSurface(rig,detail);
        long idx=System.nanoTime();
        var sum=mesh.bake(this);
        long ready=System.nanoTime();
        System.out.printf(Locale.ROOT,"MESH detail=%s samples=%d occupied=%d faces=%d prepareMs=%.1f auditMs=%.1f%n",
                detail,sum.samples(),sum.filled(),sum.faces(),(idx-t)*1e-6,(ready-idx)*1e-6);
        System.out.printf("FLOOR total=%d missing=%d example=%s%n",total,floor.size(),floor.stream().findFirst());
        boolean ok=total>10000 && floor.isEmpty();
        for (int i=0;i<6;i++) {
            System.out.printf(Locale.ROOT,"CORNERS owner=%d faces=%d wrong=%d teeth=%d maxRigidGap=%.6f pathError=%.6f%n",
                    i+10,quads[i],wrong[i],dental[i],rigidGap[i],pathGap[i]);
            ok&=wrong[i]==0 && dental[i]>0 && pathGap[i]<.001;
            if (i<2 || i>=4) ok&=rigidGap[i]<.001;
        }
        for (int j=0;j<3;j++) ok&=jaws.get(j).sweep(rig,j)<2;
        return ok;
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        boolean ok=true;
        for (var detail:VolumeSurface.Detail.values()) ok&=new StormMouth(rig).check(detail);
        if (!ok) throw new AssertionError("Mouth ownership, skinning or stretch check failed");
    }
}
