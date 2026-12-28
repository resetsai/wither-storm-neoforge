package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.motion.StormSpatialOpening;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import org.joml.Vector3d;

/** Compare every removed native vertex, per detail level, against the replacement stream. */
public final class StormEditsSurfaceAudit {
    private record Vertex(int family,int x,int y,int z,int axis,int sign,int state,int ao,int owner,
                          StormRig.Skin skin) {}

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void checkSite(StormRig rig,StormWindows site) {
        var edits=new StormEdits(rig.design().volume());
        int x=site.x,y=site.y,z=site.z;
        var p=new Vector3d(x+.5,y+.5,z+.5);
        var normal=site==StormWindows.CORE?new Vector3d(1,0,0):new Vector3d(0,0,1);
        var a=new Vector3d(p).fma(4,normal);
        var b=new Vector3d(p).fma(-1,normal);
        var rest=rig.rest();
        var original=StormSpatial.ray(rest,a,b).hit();
        check(original!=null && original.group()==site.group && Math.abs(original.distance()-3.5)<1.e-6,"bind aim");
        int faces=StormPatch.bake(rig,edits.window(site.halo),site.owners,null).faces();
        edits.dig(x,y,z);
        var open=new StormSpatialOpening(edits.window(site.halo));
        var after=StormSpatial.ray(rest,a,b,open).hit();
        check(after!=null && after.group()==site.group && Math.abs(after.distance()-4.5)<1.e-6,"inside wall");
        int increased=StormPatch.bake(rig,edits.window(site.halo),site.owners,null).faces();
        check(increased==faces+4,"front aperture");
        var cue=new StormScore.Cue(StormScore.Beat.PULL,0,1,25,-20,1,683);
        var pose=rig.frame(StormScore.sample(74,cue));
        var moved=pose.project(rig.bind(site.group,p.x,p.y,p.z),new Vector3d(p));
        check(StormSpatial.box(pose,moved,moved,open).clear()
                && StormSpatial.box(pose,moved,moved).hit()!=null,"moving cavity");
        check(site!=StormWindows.JAW || moved.distance(p)>40,"jaw travel");
        check(StormSpatial.beam(rest,a,new Vector3d(a).fma(-1000,normal),open).hit()!=null,"beam");
        edits.dig((int)Math.floor(b.x),(int)Math.floor(b.y),(int)Math.floor(b.z));
        try {
            new StormSpatialOpening(edits.window(site.halo));
            throw new AssertionError("an unsupported second hole was accepted");
        } catch (IllegalArgumentException expected) { }
        System.out.printf(Locale.ROOT,"EDITS_SITE %s faces=%d/%d depth=%.1f/%.1f moved=%.2f%n",site,
                faces,increased,original.distance(),after.distance(),moved.distance(p));
    }

    private static void detail(StormRig rig,VolumeSurface.Detail detail) {
        var expected=new HashMap<Vertex,Integer>();
        var base=new StormEdits(rig.design().volume());
        for (var site:StormWindows.values()) StormPatch.bake(rig,base.window(site.halo),site.owners,
                (f,x,y,z,a,d,s,l,g,k)->expected.merge(new Vertex(f,x,y,z,a,d,s,l,g,k),1,Integer::sum));
        int[] counts=new int[2];
        var rest=StormWindows.outside((f,x,y,z,a,d,s,l,g,k)->counts[0]++);
        new VolumeSurface(rig,detail).bake((f,x,y,z,a,d,s,l,g,k)->{
            int old=counts[0];
            rest.vertex(f,x,y,z,a,d,s,l,g,k);
            if (old!=counts[0]) return;
            counts[1]++;
            var vertex=new Vertex(f,x,y,z,a,d,s,l,g,k);
            var n=expected.remove(vertex);
            check(n!=null,"unexpected original vertex "+vertex);
            if (n>1) expected.put(vertex,n-1);
        });
        check(expected.isEmpty(),"missing original faces");
        System.out.println("EDITS_NATIVE detail="+detail+" replaced="+counts[1]+" remaining="+counts[0]);
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (var site:StormWindows.values()) checkSite(rig,site);
        var p=new Vector3d(0,8192,0);
        check(StormSpatial.beam(rig.rest(),p,new Vector3d(0,8192,6144*128)).clear(),"full beam");
        check(StormSpatial.beam(rig.rest(),p,new Vector3d(0,8192,6144*128+1)).status()==StormSpatial.Status.UNKNOWN,
                "beam limit");
        if (args.length==1) for (var tier:VolumeSurface.Detail.values()) detail(rig,tier);
    }
}
