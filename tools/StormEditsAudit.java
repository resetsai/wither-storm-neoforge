package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.joml.Vector3d;

/** Real SVOL geometry and the same StormColumn data used by the vanilla chunk generator. */
public final class StormEditsAudit {
    private final StormRig rig;
    private final StormVolume volume;
    private record Face(int x,int y,int z,int axis,int sign) {}

    private StormEditsAudit(Path path) throws Exception {
        rig=new StormRig(StormDesign.from(path));
        volume=rig.design().volume();
    }

    private static void check(boolean ok,String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static void refused(Runnable op) {
        try {
            op.run();
            throw new AssertionError("Unexpected acceptance");
        } catch (IllegalArgumentException | IllegalStateException expected) {
            // Expected fail-closed paths.
        }
    }

    private HashSet<Face> faces(StormEdits edits,Iterable<Section> sections) {
        var result=new HashSet<Face>();
        for (var section:sections) {
            var pages=new SurfacePages(rig,null);
            int[] vertices={0};
            var summary=StormPatch.bake(rig,edits,section,(family,x,y,z,axis,sign,state,ao,g,skin)->{
                pages.vertex(family,x,y,z,axis,sign,state,ao,g,skin);
                int common=g;
                for (int i=0;i<8;i++)
                    common=StormRig.common(common,edits.groupAt(x-(i&1),y-(i>>1&1),z-(i>>2)));
                check(family==StormRig.family(g) && skin.equals(rig.surface(g,common,x,y,z)),"corner binding");
                if (vertices[0]++%4!=0) return;
                int[] cell={x,y,z};
                if (sign>0) cell[axis]--;
                var f=new Face(cell[0],cell[1],cell[2],axis,sign);
                check(section.equals(Section.at(f.x,f.y,f.z)) && result.add(f),"duplicate or misplaced face");
                check(edits.stateAt(f.x,f.y,f.z)==state && edits.groupAt(f.x,f.y,f.z)==g,"face material");
                cell[axis]+=sign;
                check(edits.stateAt(cell[0],cell[1],cell[2])==0,"internal face");
            });
            int count=0;
            for (var page:pages.finish()) if (page!=null) count+=page.count();
            check(summary.complete() && count==summary.faces() && count*4==vertices[0],"page count");
        }
        return result;
    }

    private int ao(StormEdits edits) {
        int[] value={-1};
        var section=new Section(-2,-2,-2);
        StormPatch.bake(rig,edits,section,(family,x,y,z,axis,sign,state,light,g,skin)->{
            if (axis==1 && sign==1 && x==-16 && y==-16 && z==-16) value[0]=light;
        });
        return value[0];
    }

    private void excavate() {
        var edits=new StormEdits(volume);
        var section=Section.at(-16,0,-16);
        int original=volume.stateAt(-16,0,-16);
        check(original!=0 && section.equals(new Section(-1,0,-1)),"negative section");
        check(Section.at(-17,-17,-17).equals(new Section(-2,-2,-2)),"negative floor division");
        var change=edits.dig(-16,0,-16);
        check(change.dirty().size()==8 && change.dirty().contains(new Section(-2,-1,-2)),"cross-section corner");
        check(!edits.dig(-16,0,-16).changed() && edits.revision()==1,"repeat removal");
        check(edits.stateAt(-16,0,-16)==0 && volume.stateAt(-16,0,-16)==original,"explicit air");
        check(edits.blockCount()==4_293_537_654L && faces(edits,change.dirty()).size()==6,"six cavity walls");
        var window=edits.window(StormPatch.halo(section));
        long token=edits.sectionToken(section);
        var other=edits.dig(-17,0,-16);
        check(edits.sectionToken(section)==token && other.dirty().contains(section),"sparse change token");
        check(faces(edits,other.dirty()).size()==10,"internal face between holes");
        check(window.stateAt(-17,0,-16)!=0 && window.revision()<edits.revision(),"old window changed");
        var view=edits.window(window.bounds());
        int[] blocks={0};
        view.forGroup(0,(x,y,z,X,Y,Z,s,g)->blocks[0]+=(X-x)*(Y-y)*(Z-z));
        check(blocks[0]==18*18*18-2,"local runs");
        refused(()->edits.place(-16,0,-16,original,2));
        refused(()->edits.place(-16,0,-16,volume.palette().size(),0));
        refused(()->edits.window(volume.bounds()));
        check(edits.editCount()==2,"failed write changed data");
        edits.place(-17,0,-16,volume.stateAt(-17,0,-16),0);
        edits.place(-16,0,-16,original,0);
        check(edits.editCount()==0 && edits.sectionCount()==0 && edits.sectionToken(section)==0
                && edits.blockCount()==volume.blockCount(),"exact restoration");

        // A diagonal occluder across three negative section boundaries.
        edits.dig(-17,-16,-17);
        edits.dig(-17,-16,-16);
        edits.dig(-16,-16,-17);
        check(ao(edits)==216,"diagonal AO");
        var diagonal=edits.dig(-16,-16,-16);
        check(diagonal.dirty().contains(new Section(-2,-2,-2)) && ao(edits)==255,"missing diagonal rebuild");
        edits.place(-17,-16,-16,volume.stateAt(-17,-16,-16),0);
        edits.place(-16,-16,-17,volume.stateAt(-16,-16,-17),0);
        check(ao(edits)==138,"both side occluders");
        System.out.println("EDITS negative=-16 dirty=8 exposed=6 paired=10 restored=0 ao=216/255/138");
    }

    private void motion() {
        var edits=new StormEdits(volume);
        int x=1575,y=561,z=512,g=3;
        var section=Section.at(x,y,z);
        var frame=rig.frame(StormScore.sample(160,StormScore.idle()));
        var face=new Face(x-1,y,z,0,1);
        check(faces(edits,List.of(section)).contains(face),"missing arm face");
        refused(()->edits.place(x,y,z,1,16));
        var change=edits.place(x,y,z,17,g);
        check(change.dirty().size()==2,"positive z edge");
        var now=faces(edits,change.dirty());
        check(!now.contains(face) && now.contains(new Face(x,y,z,0,1)),"covered face");
        var view=edits.window(StormPatch.halo(section));
        var skin=StormPatch.corner(rig,view,g,x+1,y,z);
        var p=new Vector3d(x+1,y,z);
        double move=frame.project(skin,new Vector3d(p)).distance(p);
        check(move>1000 && skin.group()==g,"new arm material did not move");
        check(edits.dig(x,y,z).changed() && faces(edits,change.dirty()).contains(face),"uncovered face");
        check(edits.editCount()==0 && view.stateAt(x,y,z)==17,"lost captured frame");
        System.out.printf(Locale.ROOT,"EDITS moving_group=3 placement=1575/561/512 displaced=%.2f restored=true%n",move);
    }

    private static StormEditsSnapshot wire(StormEditsSnapshot frame) {
        var bytes=frame.encode();
        check(bytes.length==59+4*frame.size(),"snapshot size");
        return StormEditsSnapshot.decode(bytes);
    }

    private void transport() {
        var live=StormEdits.verified(volume);
        var client=StormEdits.replica(volume);
        int x=-16,y=-16,z=-16;
        var section=Section.at(x,y,z);
        refused(()->live.dig(x,y,z));
        refused(()->client.observe(x,y,z,0,-1));
        check(live.stateAt(x,y,z)==-1 && live.blockCount()==-1,"unseen treated as pristine");
        int[] vanilla=new int[4096];
        var column=new StormColumn(volume,section.x(),section.z());
        for (int i=0;i<4096;i++) vanilla[i]=column.get(section.y()-(StormColumn.LOW>>4),i);
        StormEdits.Source read=(a,b,c,base,owner)->{
            int material=vanilla[(b&15)<<8|(c&15)<<4|(a&15)];
            return material<0?Cell.UNKNOWN:material==0?Cell.AIR:new Cell(material,owner);
        };
        for (int i=-2;i<=0;i++) for (int j=-2;j<=0;j++) for (int k=-2;k<=0;k++) {
            var current=new Section(i,j,k);
            live.replaceSection(current,current.equals(section)?read:(a,b,c,s,g)->new Cell(s,g));
            client.install(wire(live.snapshot(current)));
        }
        var original=wire(live.snapshot(section));
        check(original.known() && original.size()==0,"clean body generated changes");
        check(StormPatch.bake(rig,client,section,null).complete(),"incomplete clean halo");
        vanilla[0]=0;
        live.observe(x,y,z,0,-1);
        var mined=wire(live.snapshot(section));
        check(mined.size()==1 && mined.slot(0)==0 && mined.cell(0).equals(Cell.AIR),"missing air record");
        check(client.install(mined).changed() && !client.install(mined).changed() && !client.install(original).changed()
                && client.stateAt(x,y,z)==0,"replay resurrected material");
        check(!live.replaceSection(section,read).changed(),"reconciliation changed equal data");
        var reload=StormEdits.verified(volume);
        reload.replaceSection(section,read);
        check(reload.stateAt(x,y,z)==0 && reload.snapshot(section).size()==1,"lost air on reload");
        vanilla[1]=-1;
        live.replaceSection(section,read);
        var unknown=wire(live.snapshot(section));
        client.install(unknown);
        check(client.stateAt(x+1,y,z)==-1 && client.groupAt(x+1,y,z)==-2,"unmapped real machine");
        VolumeSurface.Sink never=(q,a,b,c,ax,d,s,light,g,skin)->{ throw new AssertionError("partial mesh"); };
        check(!StormPatch.bake(rig,client,section,never).complete(),"unknown became transparent");
        refused(()->client.window(section.bounds()).forEach((a,b,c,A,B,C,s,g)->{}));
        live.invalidate(section);
        var unloaded=wire(live.snapshot(section));
        client.install(unloaded);
        check(!unloaded.known() && !client.install(unknown).changed() && client.stateAt(x,y,z)<0,"old unloaded section");
        vanilla[0]=volume.stateAt(x,y,z);
        vanilla[1]=volume.stateAt(x+1,y,z);
        live.replaceSection(section,read);
        var restored=wire(live.snapshot(section));
        client.install(restored);
        check(restored.size()==0 && client.editCount()==0 && client.stateAt(x,y,z)==vanilla[0],"empty reset");
        var old=client.revision();
        byte[] badDigest=mined.encode();
        badDigest[4]^=1;
        refused(()->client.install(StormEditsSnapshot.decode(badDigest)));
        byte[] duplicate=unknown.encode();
        System.arraycopy(duplicate,59,duplicate,63,4);
        refused(()->StormEditsSnapshot.decode(duplicate));
        refused(()->StormEditsSnapshot.decode(Arrays.copyOf(duplicate,duplicate.length-1)));
        refused(()->StormEditsSnapshot.decode(new byte[StormEditsSnapshot.MAX_BYTES+1]));
        byte[] conflict=restored.encode();
        conflict[56]=0;
        refused(()->client.install(StormEditsSnapshot.decode(conflict)));
        check(client.revision()==old,"malformed snapshot changed replica");
        refused(()->live.replaceSection(section,(a,b,c,s,g)->{
            if (b==y+12) throw new IllegalStateException("interrupted read");
            return Cell.AIR;
        }));
        check(!live.snapshot(section).known() && live.stateAt(x,y,z)==-1,"stale section after interrupted read");
        System.out.println("EDITS replica=27 clean_bytes=59 air_bytes=63 unload=unknown replay=ignored reload=air");
    }

    private void budget(boolean quick) {
        var edits=new StormEdits(volume);
        int n=quick?8:256;
        var solid=new Cell(2,0);
        long bytes=0,start=System.nanoTime();
        for (int i=0;i<n;i++) {
            var s=new Section(i&15,100,i>>4);
            edits.replaceSection(s,(x,y,z,material,g)->solid);
            var shot=wire(edits.snapshot(s));
            check(shot.size()==4096 && shot.slot(4095)==4095,"dense page");
            bytes+=shot.encode().length;
        }
        long elapsed=System.nanoTime()-start;
        check(edits.editCount()==4096*n && edits.sectionCount()==n
                && edits.blockCount()==volume.blockCount()+4096L*n,"dense count");
        if (!quick) {
            refused(()->edits.place(256,1600,0,2,0));
            check(edits.stateAt(256,1600,0)==0 && edits.editCount()==StormEdits.MAX_EDITS,"budget");
        }
        for (int i=0;i<n;i++) edits.replaceSection(new Section(i&15,100,i>>4),(x,y,z,s,g)->Cell.AIR);
        check(edits.sectionCount()==0 && edits.editCount()==0,"empty pages retained");
        System.out.printf(Locale.ROOT,"EDITS stress=%d sections=%d wire_bytes=%d reconcile_and_codec_ms=%.2f%n",
                4096*n,n,bytes,elapsed*1.e-6);
    }

    private void bench(boolean quick) {
        var edits=new StormEdits(volume);
        int n=quick?96:1024;
        long[] point=new long[n],mesh=new long[n];
        long[] emitted={0};
        var section=Section.at(-16,0,-16);
        for (int i=-100;i<n;i++) {
            long t=System.nanoTime();
            if ((i&1)==0) edits.dig(-16,0,-16);
            else edits.place(-16,0,-16,volume.stateAt(-16,0,-16),0);
            long token=edits.sectionToken(section);
            var snapshot=edits.snapshot(section).encode();
            long u=System.nanoTime();
            var summary=StormPatch.bake(rig,edits,section,(f,x,y,z,a,d,s,l,g,k)->emitted[0]+=l);
            long v=System.nanoTime();
            check(summary.complete() && snapshot.length==(token==0?59:63),"sparse benchmark");
            if (i>=0) {
                point[i]=u-t;
                mesh[i]=v-u;
            }
        }
        Arrays.sort(point);
        Arrays.sort(mesh);
        check(emitted[0]>0,"benchmark mesh");
        System.out.printf(Locale.ROOT,"EDITS n=%d update_snapshot_us_p50=%.2f p95=%.2f section_mesh_us_p50=%.2f p95=%.2f%n",
                n,point[n/2]*.001,point[n*95/100]*.001,mesh[n/2]*.001,mesh[n*95/100]*.001);
    }

    public static void main(String[] args) throws Exception {
        var audit=new StormEditsAudit(Path.of(args[0]));
        boolean quick=args.length>1 && args[1].equals("--quick");
        audit.excavate();
        audit.motion();
        audit.transport();
        audit.budget(quick);
        audit.bench(quick);
    }
}
