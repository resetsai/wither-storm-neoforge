package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import org.joml.Vector3d;

/** Compare the old/new face set, AO and bindings with exact uncut and damaged 3-D grids. */
public final class StormScarAudit {
    private static double translated,relative;
    private static final Bounds TEST=new Bounds(-4,-590,989,7,-577,1001);
    private static final Bounds ARM=new Bounds(-957,-340,237,-933,-326,255);
    private static final Bounds WEST=new Bounds(-316,-236,936,-313,-233,940);
    private static final Bounds EAST=new Bounds(346,-297,942,349,-294,946);
    private record Vertex(int x,int y,int z,int axis,int sign,int state,int ao,StormRig.Skin skin) {}
    private record Face(int slot,int face,Vertex[] vertices) {}

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class Recorder implements SurfacePages.Writer {
        final StormScarIndex index;
        final ArrayList<Face> selected=new ArrayList<>();
        final int[] count=new int[SurfacePages.COUNT];
        private boolean collect;
        Recorder(StormScarIndex index) { this.index=index; }
        @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,
                                     int owner,StormRig.Skin skin) {
            if (index!=null) index.vertex(batch,x,y,z,axis,sign);
            int i=count[batch]++;
            if ((i&3)==0) {
                int a=x-(axis==0 && sign>0?1:0), b=y-(axis==1 && sign>0?1:0), c=z-(axis==2 && sign>0?1:0);
                collect=TEST.contains(a,b,c) || ARM.contains(a,b,c)
                        || WEST.contains(a,b,c) || EAST.contains(a,b,c);
                if (collect) selected.add(new Face(batch,i>>2,new Vertex[4]));
            }
            if (collect) selected.getLast().vertices[i&3]=new Vertex(x,y,z,axis,sign,state,ao,skin);
        }

        void include(HashMap<Vertex,Integer> bag,BitSet[] hidden) {
            for (var face:selected) {
                if (hidden!=null && hidden[face.slot]!=null && hidden[face.slot].get(face.face)) continue;
                for (Vertex v:face.vertices) bag.merge(v,1,Integer::sum);
            }
        }
    }

    private static HashMap<Vertex,Integer> truth(StormRig rig,StormEdits edits) {
        var oracle=new Recorder(null);
        var pages=new SurfacePages(rig,oracle);
        var stats=StormPatch.bake(rig,edits.window(StormPatch.halo(TEST)),TEST,pages);
        var arm=StormPatch.bake(rig,edits.window(StormPatch.halo(ARM)),ARM,pages);
        for (var edge:new Bounds[]{WEST,EAST})
            check(StormPatch.bake(rig,edits.window(StormPatch.halo(edge)),edge,pages).complete(),"eye oracle");
        pages.finish();
        check(arm.complete() && arm.faces()>40,"empty arm");
        check(stats.complete() && stats.faces()>40,"empty sample");
        var result=new HashMap<Vertex,Integer>();
        oracle.include(result,null);
        return result;
    }

    private static void coordinates(StormFrame frame,Vertex v) {
        var ref=frame.project(v.skin,new Vector3d(v.x,v.y,v.z));
        var camera=new Vector3d(2,-579,1006);
        for (int origin:new int[]{0,1_000_000,-1_000_000,29_990_000,-29_990_000}) {
            var shifted=new Vector3d(ref).add(origin,720,-origin);
            var view=new Vector3d(camera).add(origin,720,-origin);
            var a=shifted.sub(view);
            var b=new Vector3d(ref).sub(camera);
            translated=Math.max(translated,a.distance(b));
            relative=Math.max(relative,new Vector3d((float)a.x,(float)a.y,(float)a.z).distance(b));
        }
    }

    private static void eyes(StormRig rig,VolumeSurface.Detail detail,VolumeSurface.NativeArea exact) {
        for (var region:StormEyeLayout.REGIONS) {
            var layout=new StormEyeLayout(rig,region);
            int covered=0,total=0;
            for (int k=0;k<region.size();k++) if (layout.material[k]!=0) {
                total++;
                // The same two-cell clearance required by StormScarIndex.Plan.add.
                if (exact.contains(region.cx(k),region.cy(k),region.cz(k),2)) covered++;
            }
            System.out.printf(Locale.ROOT,"SCAR_EYE detail=%s head=%d accepted=%d/%d%n",
                    detail,region.head(),covered,total);
            check(covered==total && total>0,"Missing exact eye material "+region.head());
        }
    }

    private static void run(StormRig rig,VolumeSurface.Detail detail) {
        var geometry=new VolumeSurface(rig,detail);
        var index=new StormScarIndex(geometry.nativeArea());
        var base=new Recorder(index);
        var pages=new SurfacePages(rig,base);
        var stats=geometry.bake(pages);
        pages.finish();
        var exact=geometry.nativeArea();
        eyes(rig,detail,exact);
        for (int x=-952;x<=-940;x++) for (int z=243;z<=248;z++)
            check(exact.contains(x,-334,z,9),"arm reach has coarse parents");
        var original=truth(rig,new StormEdits(rig.design().volume()));
        var shown=new HashMap<Vertex,Integer>();
        base.include(shown,null);
        check(original.equals(shown),"intact material differs");
        // The two replayed side-eye chips, then one cell deeper. Compare with
        // a fresh native bake, including exposed neighbours, AO and bindings.
        var rim=index.plan(rig,(x,y,z)->true);
        for (int depth=0;depth<2;depth++) {
            check(rim.add(-315,-235,938-depth) && rim.add(347,-296,944-depth),"oblique rim rejected");
            var newFaces=new Recorder(null);
            var target=new SurfacePages(rig,newFaces);
            int count=rim.bake(target);
            target.finish();
            shown.clear();
            base.include(shown,rim.hide());
            newFaces.include(shown,null);
            check(count>0 && truth(rig,rim.edits()).equals(shown),"damaged oblique eye differs");
        }
        long start=System.nanoTime();
        var plan=index.plan(rig,(x,y,z)->true);
        int n=0;
        var sections=new HashSet<StormEdits.Section>();
        // Straddles x=-1 / 0. Open the top, front and a deeper side of the solid enamel.
        for (int x=-2;x<=3;x++) for (int y=-584;y<=-579;y++) for (int z=996;z<=998;z++) {
            check(plan.add(x,y,z),"native edit rejected");
            sections.add(StormEdits.Section.at(x,y,z));
            n++;
        }
        check(sections.size()==2 && n==108,"cross-section test");
        // Same six real cells as in the direct 1:1 moving trench test.
        for (int x=-950;x<=-948;x++) for (int z=242;z<=243;z++) {
            check(plan.add(x,-334,z),"arm air change rejected");
            sections.add(StormEdits.Section.at(x,-334,z));
            n++;
        }
        check(sections.size()==3 && n==114,"missing arm block");
        var hidden=plan.hide();
        int removed=0;
        for (var b:hidden) if (b!=null) removed+=b.cardinality();
        var patch=new Recorder(null);
        var local=new SurfacePages(rig,patch);
        int added=plan.bake(local);
        local.finish();
        long elapsed=System.nanoTime()-start;
        shown.clear();
        base.include(shown,hidden);
        patch.include(shown,null);
        check(truth(rig,plan.edits()).equals(shown),"damaged material differs");
        check(added>0 && removed>0 && shown.values().stream().mapToInt(v->v).sum()
                ==4*(base.selected.size()+added-removed),"wrong replacement size");
        var frame=rig.frame(sample(55,new Cue(Beat.BITE,0,1,13,-8,3,179)));
        for (var v:shown.keySet()) coordinates(frame,v);
        var restored=index.plan(rig,(x,y,z)->true);
        shown.clear();
        base.include(shown,restored.hide());
        check(restored.bake(null)==0 && original.equals(shown),"restore differs");
        check(!restored.add(0,313,855),"coarse block accepted");
        System.out.printf(Locale.ROOT,"SCAR_INDEX detail=%s total=%d sections=%d holes=%d removed=%d added=%d us=%d%n",
                detail,stats.faces(),sections.size(),n,removed,added,elapsed/1000);
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (var detail:VolumeSurface.Detail.values()) run(rig,detail);
        System.out.printf(Locale.ROOT,"SCAR_COORD maxDouble=%.12f maxFloat=%.9f%n",translated,relative);
        check(translated<1e-8 && relative<2e-4,"large coordinate drift");
    }
}
