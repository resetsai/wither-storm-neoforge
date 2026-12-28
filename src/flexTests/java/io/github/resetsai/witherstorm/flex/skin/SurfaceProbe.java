package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import java.nio.file.Path;
import java.util.Arrays;
import org.joml.Vector3d;

/** Standalone with the JDK, JOML and Gson on classpath. Not part of gameplay. */
public final class SurfaceProbe {
    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        for (var a:rig.arms())
            System.out.printf(java.util.Locale.ROOT,"%s stations=%d fixed=%d at=%.4f free=%.2f%n",
                    a.id(),a.size(),a.root(),a.s(a.root()),a.reach());
        var rest=rig.rest();
        var action=rig.frame(StormScore.sample(103,new StormScore.Cue(StormScore.Beat.SWEEP,0,1,-9,-18,2,47L)));
        for (var detail:VolumeSurface.Detail.values()) {
            long t=System.nanoTime();
            var mesh=new VolumeSurface(rig,detail);
            long q=System.nanoTime();
            double[] metrics=new double[4];
            Vector3d[] cameras={new Vector3d(300,-1200,9300),new Vector3d(-5100,330,-1400),
                    new Vector3d(4100,-2250,1800),new Vector3d(340,438,-70)};
            boolean[][] front=new boolean[cameras.length][SurfacePages.COUNT];
            int[] written=new int[SurfacePages.COUNT];
            var split=new SurfacePages(rig,(slot,x,y,z,axis,sign,state,ao,group,skin)->{
                if (written[slot]++%4!=0 || slot<21) return;
                // Independent half-space test using the two deformed positions of a unit face normal.
                var a=action.deform(skin,new Vector3d(x,y,z));
                var n=new Vector3d(x,y,z);
                n.setComponent(axis,n.get(axis)+sign);
                action.deform(skin,n).sub(a);
                for (int i=0;i<cameras.length;i++)
                    if (n.dot(cameras[i])>n.dot(a)+.001) front[i][slot]=true;
            });
            var summary=mesh.bake((batch,x,y,z,axis,sign,state,ao,group,skin)->{
                split.vertex(batch,x,y,z,axis,sign,state,ao,group,skin);
                var a=new Vector3d(x,y,z);
                metrics[0]=Math.max(metrics[0],rest.project(skin,new Vector3d(a)).distance(a));
                var projected=action.project(skin,new Vector3d(a));
                if (!projected.isFinite()) throw new AssertionError("Invalid vertex");
                if (skin.group()!=batch) {
                    var implicit=new StormRig.Skin(batch,0,0);
                    metrics[1]=Math.max(metrics[1],action.project(implicit,new Vector3d(a)).distance(projected));
                    metrics[3]++;
                }
                metrics[2]=Math.max(metrics[2],projected.distance(a));
            });
            var pages=split.finish();
            for (int j=0;j<cameras.length;j++) {
                long faces=0,hidden=0;
                for (int i=0;i<pages.length;i++) if (pages[i]!=null) {
                    var p=pages[i];
                    if (p.count()*4!=written[i]) throw new AssertionError("Page missing vertices");
                    faces+=p.count();
                    if (!p.visible(action,cameras[j],null)) {
                        if (i<21 || front[j][i]) throw new AssertionError("Culled a front-facing quad");
                        hidden+=p.count();
                    }
                }
                if (faces!=summary.faces() || hidden<=0) throw new AssertionError("Page count or filter");
                System.out.printf("PAGES %s camera=%d hidden=%d remaining=%d%n",detail,j,hidden,faces-hidden);
            }
            if (metrics[0]>1.e-7 || metrics[1]>1.e-7 || metrics[3]<=0 || summary.luminous()==0)
                throw new AssertionError("Lost material reference or separated vertex");
            for (var arm:rig.arms()) if (summary.batches()[arm.group()]<=0)
                throw new AssertionError("Missing branch "+arm.id());
            System.out.printf("SURFACE_%s sampled=%d filled=%d faces=%d luminous=%d buckets=%s error=%s rasterMs=%d bakeWithAuditMs=%d%n",
                    detail,summary.samples(),summary.filled(),summary.faces(),summary.luminous(),Arrays.toString(summary.batches()),
                    Arrays.toString(metrics),(q-t)/1000000,(System.nanoTime()-q)/1000000);
        }
    }
}
