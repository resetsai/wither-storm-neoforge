package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Native baked attachments share the body's material knots. No client world reads or block entity creation. */
final class StormFixtureView {
    private static StormFixtures previous;
    private static List<Cell> mesh=List.of();
    private static final int MAX_FACES=16_384;
    private static final Direction[] DIRECTIONS=Direction.values();
    private StormFixtureView() {}

    private record Vertex(float x,float y,float z,float u,float v) {}
    private record Face(Vertex[] v,int tint,int light) {}
    private record Cell(BlockPos pos,StormRig.Skin[] skins,List<Face> faces) {}

    static void clear() {
        previous=null;
        mesh=List.of();
    }

    private static List<Cell> bake(Minecraft mc,StormFixtures grid,StormRig rig) {
        var result=new ArrayList<Cell>();
        var random=RandomSource.create(0);
        int count=0;
        for (var entry:grid.parts.entrySet()) {
            var p=entry.getKey();
            var state=entry.getValue().state();
            var model=mc.getBlockRenderer().getBlockModel(state);
            var faces=new ArrayList<Face>();
            int light=LightTexture.pack(state.getLightEmission(grid,p),15);
            for (int j=0;j<=6;j++) {
                var dir=j==6?null:DIRECTIONS[j];
                if (dir!=null && !Block.shouldRenderFace(state,grid,p,dir,p.relative(dir))) continue;
                random.setSeed(state.getSeed(p));
                for (var quad:model.getQuads(state,dir,random,ModelData.EMPTY,null)) {
                    if (++count>MAX_FACES) throw new IllegalStateException("Exceeded local model budget");
                    var raw=quad.getVertices();
                    int step=raw.length/4;
                    if (step<6) throw new IllegalArgumentException("Invalid baked model");
                    int tint=quad.isTinted()?mc.getBlockColors().getColor(state,null,null,quad.getTintIndex()):-1;
                    var corners=new Vertex[4];
                    for (int i=0;i<4;i++) {
                        int k=i*step;
                        corners[i]=new Vertex(Float.intBitsToFloat(raw[k]),Float.intBitsToFloat(raw[k+1]),
                                Float.intBitsToFloat(raw[k+2]),Float.intBitsToFloat(raw[k+4]),Float.intBitsToFloat(raw[k+5]));
                    }
                    faces.add(new Face(corners,0xff000000|tint,light));
                }
            }
            if (faces.isEmpty()) continue;
            var skins=new StormRig.Skin[8];
            for (int i=0;i<8;i++) skins[i]=grid.corner(rig,entry.getValue().owner(),
                    p.getX()+(i&1),p.getY()+(i>>1&1),p.getZ()+(i>>2));
            result.add(new Cell(p,skins,faces));
        }
        LogUtils.getLogger().info("STORM_FIXTURES cells={} faces={}",grid.parts.size(),count);
        return List.copyOf(result);
    }

    static void render(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        var scene=StormSupport.current(mc.level);
        if (scene==null) return; // Keep only the CPU cache across short packet gaps, never draw it.
        if (!scene.id().equals(stage.id()) || !scene.origin().equals(stage.origin())
                || stage.divisor()!=1 || scene.cells().parts.isEmpty()) {
            clear();
            return;
        }
        if (previous!=scene.cells()) {
            previous=scene.cells();
            try {
                mesh=bake(mc,previous,frame.rig());
            } catch (RuntimeException badModel) {
                mesh=List.of();
                LogUtils.getLogger().warn("Skipping unsupported local model batch",badModel);
            }
        }
        if (mesh.isEmpty()) return;
        var buffers=mc.renderBuffers().bufferSource();
        var layer=RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var out=buffers.getBuffer(layer);
        var eye=event.getCamera().getPosition();
        var origin=Vec3.atLowerCornerOf(stage.origin()).subtract(eye);
        var vertices=new Vector3d[8];
        var points=new Vector3f[4];
        for (int i=0;i<points.length;i++) points[i]=new Vector3f();
        var normal=new Vector3f();
        var second=new Vector3f();
        var pose=event.getPoseStack().last();
        for (var cell:mesh) {
            var p=cell.pos;
            for (int i=0;i<8;i++) vertices[i]=frame.project(cell.skins[i],new Vector3d(
                    p.getX()+(i&1),p.getY()+(i>>1&1),p.getZ()+(i>>2))).add(origin.x,origin.y,origin.z);
            for (var face:cell.faces) {
                for (int i=0;i<4;i++) {
                    var v=sample(vertices,face.v[i],points[i]);
                    pose.pose().transformPosition(v);
                }
                points[1].sub(points[0],normal).cross(points[2].sub(points[0],second));
                if (normal.lengthSquared()<1e-14f) continue;
                normal.normalize();
                for (int i=0;i<4;i++) {
                    var v=points[i];
                    out.addVertex(v.x,v.y,v.z,face.tint,face.v[i].u,face.v[i].v,OverlayTexture.NO_OVERLAY,
                            face.light,normal.x,normal.y,normal.z);
                }
            }
        }
        buffers.endBatch(layer);
    }

    // Same 000→111 tetrahedral interpolation as physical Facet cells.
    private static Vector3f sample(Vector3d[] p,Vertex v,Vector3f out) {
        double a=v.x,b=v.y,c=v.z;
        int i=1,j=2;
        if (a<b) { double t=a; a=b; b=t; i=2; j=1; }
        if (b<c) { double t=b; b=c; c=t; j=4; }
        if (a<b) { double t=a; a=b; b=t; int n=i; i=j; j=n; }
        var x=p[0]; var y=p[i]; var z=p[i+j]; var w=p[7];
        return out.set((float)((1-a)*x.x+(a-b)*y.x+(b-c)*z.x+c*w.x),
                (float)((1-a)*x.y+(a-b)*y.y+(b-c)*z.y+c*w.y),
                (float)((1-a)*x.z+(a-b)*y.z+(b-c)*z.z+c*w.z));
    }
}
