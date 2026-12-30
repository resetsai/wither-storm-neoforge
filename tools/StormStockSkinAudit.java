package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import java.nio.file.Path;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Compare the CPU stock path at every standard-detail vertex, including hinge and tip seams. */
public final class StormStockSkinAudit {
    private static double error,depth;
    private static long count;

    private static void pose(StormRig rig,Beat action,int time) {
        var frame=rig.frame(sample(time,new Cue(action,0,1,13,-8,3,179)));
        var palette=new float[21][StormRig.CAPACITY*16];
        for (int i=0;i<21;i++) frame.palette(i,palette[i]);
        var p=new Vector3f();
        var d=new Vector3d();
        var pages=new SurfacePages(rig,(batch,x,y,z,axis,sign,state,ao,owner,skin)->{
            frame.deform(skin,d.set(x,y,z));
            p.set(x,y,z);
            if (owner>=2) StormStockSkin.deform(palette[skin.group()],16*skin.first(),(float)skin.mix(),p);
            error=Math.max(error,d.distance(p.x,p.y,p.z));
            count++;
        });
        var result=new VolumeSurface(rig,VolumeSurface.Detail.STANDARD).bake(pages);
        pages.finish();
        System.out.printf("STOCK_POSE %s t=%d faces=%d error=%.9f%n",action,time,result.faces(),error);
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (int far:new int[]{160,512,1024}) {
            var proj=new Matrix4f().setPerspective((float)Math.toRadians(48),16f/9,.05f,far);
            float a=1+proj.m22(),b=proj.m32();
            float split=.50f*b/a;
            float prevZ=-2f;
            for (float w=.0625f;w<20000;w*=1.001f) {
                var in=new Vector3f(-w*.32f,w*.24f,-w);
                float expected=w>split?StormDepth.farNdc(a,b,split,w):b/w-proj.m22();
                var actual=new Vector4f(StormDepth.project(proj,in),1).mul(proj);
                float ndcZ=actual.z/actual.w;
                depth=Math.max(depth,Math.abs(expected-ndcZ));
                if (!(ndcZ>=prevZ && ndcZ<1f)) throw new AssertionError("Non-monotonic or clipped depth at w="+w);
                prevZ=ndcZ;
            }
        }
        pose(rig,Beat.SWEEP,112);
        pose(rig,Beat.BITE,52);
        pose(rig,Beat.PULL,86);
        System.out.printf("STOCK_COMPARE vertices=%d maxDelta=%.9f depthDelta=%.9f%n",count,error,depth);
        if (count<8_000_000 || !(error<.002) || !(depth<1e-6)) throw new AssertionError();
    }
}
