package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Check each rejected dynamic vertex against a common plane after the actual skin transform. */
public final class StormRenderAudit implements SurfacePages.Writer {
    private record Vertex(int x,int y,int z,StormRig.Skin skin) {}
    private record Camera(String name,float x,float y,float z,float a,float b,float c) {}
    private static long rejected,proofs;
    private static final Camera[] CAMERAS={
            new Camera("wide",150,-510,3300,0,-305,610),
            new Camera("mouth",2,-577,1013,2,-582,998),
            new Camera("inside",1,-581,997,1,-580,1030),
            new Camera("inward",1,-581,997,1,-580,960),
            new Camera("heart",8,389,12,8,389,5),
            new Camera("side",1570,270,115,0,320,115),
            new Camera("turn",454,-200,1243,-800,440,1280),
            new Camera("away",180,0,4500,210,0,5500),
            new Camera("above",0,2000,1,18,-200,200)
    };
    private final List<List<Vertex>> dynamic=new ArrayList<>();
    private final SurfacePages.Page[] pages;

    private StormRenderAudit(StormRig rig,VolumeSurface.Detail detail) {
        for (int i=0;i<SurfacePages.COUNT;i++) dynamic.add(new ArrayList<>());
        var partition=new SurfacePages(rig,this);
        new VolumeSurface(rig,detail).bake(StormWindows.outside(partition));
        pages=partition.finish();
    }

    @Override public void vertex(int slot,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin) {
        if (SurfacePages.dynamic(slot)) dynamic.get(slot).add(new Vertex(x,y,z,skin));
    }

    private static int outside(Vector4f q) {
        float w=q.w+.125f;
        return (q.x< -w?1:0)|(q.x>w?2:0)|(q.y< -w?4:0)|(q.y>w?8:0)|(w<0?16:0);
    }

    private void prove(StormFrame frame,int slot,Matrix4f clip) {
        var palette=new float[StormRig.CAPACITY*16];
        frame.palette(pages[slot].family(),palette);
        var p=new Vector3f();
        var scaled=new Vector3d();
        var projected=new Vector4f();
        int common=31;
        for (var v:dynamic.get(slot)) {
            p.set(v.x,v.y,v.z);
            StormStockSkin.deform(palette,16*v.skin.first(),(float)v.skin.mix(),p);
            common&=outside(projected.set(p,1f).mul(clip));
            frame.deform(v.skin,scaled.set(v.x,v.y,v.z));
            common&=outside(projected.set((float)scaled.x,(float)scaled.y,(float)scaled.z,1f).mul(clip));
            proofs++;
            if (common==0) throw new AssertionError("Page "+slot+" crosses all candidate planes");
        }
        if (dynamic.get(slot).size()!=4*pages[slot].count()) throw new AssertionError("Missing proof vertices");
        rejected++;
    }

    private void scene(StormFrame frame,Camera c,int divisor,String label,boolean log) {
        var eye=new Vector3f(c.x,c.y,c.z);
        var target=new Vector3f(c.a,c.b,c.c);
        float scale=1f/divisor;
        var clip=new Matrix4f().setPerspective((float)Math.toRadians(48),16f/9,.05f,160)
                .lookAt(eye.mul(scale),target.mul(scale),new Vector3f(0,1,0)).scale(scale);
        var viewer=new Vector3d(c.x,c.y,c.z);
        int faces=0,base=0,dynamicBase=0,dynamicNow=0,batches=0;
        for (int i=0;i<pages.length;i++) {
            var page=pages[i];
            if (page==null) continue;
            boolean visible=page.visible(frame,viewer,clip);
            if (SurfacePages.dynamic(i)) {
                if (!page.visible(frame,viewer,null)) throw new AssertionError("Missing matrix");
                dynamicBase+=page.count();
                if (visible) dynamicNow+=page.count();
                else prove(frame,i,clip);
            }
            if (visible || SurfacePages.dynamic(i)) base+=page.count();
            if (visible) {
                faces+=page.count();
                batches++;
            }
        }
        if (log) System.out.printf(Locale.ROOT,
                "STORM_FRUSTUM pose=%s camera=%s scale=%d faces=%d/%d dynamic=%d/%d batches=%d%n",
                label,c.name,divisor,faces,base,dynamicNow,dynamicBase,batches);
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (var detail:VolumeSurface.Detail.values()) {
            var audit=new StormRenderAudit(rig,detail);
            long start=proofs;
            for (var beat:new Beat[]{null,Beat.IDLE,Beat.BITE,Beat.SWEEP,Beat.HURT,Beat.PULL}) {
                int t=beat==Beat.SWEEP?123:beat==Beat.BITE?58:beat==Beat.HURT?21:76;
                var pose=beat==null?rig.rest():rig.frame(sample(t,new Cue(beat,0,1,13,-8,3,179)));
                for (var c:CAMERAS) for (int d:new int[]{1,32})
                    audit.scene(pose,c,d,beat==null?"BIND":beat.name(),detail==VolumeSurface.Detail.STANDARD
                            && (beat==null || beat==Beat.SWEEP) && d==1);
            }
            if (proofs==start) throw new AssertionError("No rejected dynamic pages checked");
            System.out.printf(Locale.ROOT,"STORM_FRUSTUM_VERIFIED detail=%s vertices=%d%n",detail,proofs-start);
        }
        System.out.printf(Locale.ROOT,"STORM_FRUSTUM_TOTAL pages=%d vertices=%d%n",rejected,proofs);
    }
}
