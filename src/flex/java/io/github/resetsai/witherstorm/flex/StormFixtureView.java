package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Native baked attachments share the body's material knots. No material reads from the host or live block entities. */
final class StormFixtureView {
    private static StormFixtures previous;
    private static List<Cell> mesh=List.of();
    private static List<AnimatedCell> animated=List.of();
    private static final int MAX_FACES=16_384;
    private static final Direction[] DIRECTIONS=Direction.values();
    private static ByteBufferBuilder scratch;
    private static VertexBuffer shadow;
    private static boolean failed,checkingSun;
    private StormFixtureView() {}

    private record Vertex(float x,float y,float z,float u,float v) {}
    private record Face(Vertex[] v,int tint,int light) {}
    private record Cell(BlockPos pos,StormRig.Skin[] skins,List<Face> faces,boolean chest,boolean solid) {}
    private record AnimatedCell(BlockPos pos,StormRig.Skin[] skins,BlockEntity entity,int light) {}
    private record Batch(List<Cell> mesh,List<AnimatedCell> animated) {}

    static void clear() {
        previous=null;
        mesh=List.of();
        animated=List.of();
        if (scratch!=null) scratch.close();
        if (shadow!=null) shadow.close();
        scratch=null;
        shadow=null;
        failed=checkingSun=false;
    }

    // The active resource pack owns both model and sprite. The current native
    // support stream carries no opener count, so bake only the closed pose.
    private static void chest(Minecraft mc,BlockState state,int light,List<Face> out,int remaining) {
        var type=state.getValue(ChestBlock.TYPE);
        var layer=switch (type) {
            case LEFT -> ModelLayers.DOUBLE_CHEST_LEFT;
            case RIGHT -> ModelLayers.DOUBLE_CHEST_RIGHT;
            case SINGLE -> ModelLayers.CHEST;
        };
        var material=switch (type) {
            case LEFT -> Sheets.CHEST_LOCATION_LEFT;
            case RIGHT -> Sheets.CHEST_LOCATION_RIGHT;
            case SINGLE -> Sheets.CHEST_LOCATION;
        };
        var model=mc.getEntityModels().bakeLayer(layer);
        var pose=new PoseStack();
        pose.translate(.5,.5,.5);
        pose.mulPose(Axis.YP.rotationDegrees(-state.getValue(ChestBlock.FACING).toYRot()));
        pose.translate(-.5,-.5,-.5);
        var sink=new VertexConsumer() {
            private final Vertex[] quad=new Vertex[4];
            private int n;
            private float x,y,z;
            @Override public VertexConsumer addVertex(float x,float y,float z) {
                this.x=x; this.y=y; this.z=z;
                return this;
            }
            @Override public VertexConsumer setUv(float u,float v) {
                quad[n++]=new Vertex(x,y,z,u,v);
                if (n==4) {
                    if (out.size()>=remaining) throw new IllegalStateException("Exceeded local model budget");
                    out.add(new Face(quad.clone(),-1,light));
                    n=0;
                }
                return this;
            }
            @Override public VertexConsumer setColor(int r,int g,int b,int a) { return this; }
            @Override public VertexConsumer setUv1(int u,int v) { return this; }
            @Override public VertexConsumer setUv2(int u,int v) { return this; }
            @Override public VertexConsumer setNormal(float nx,float ny,float nz) { return this; }
        };
        model.render(pose,material.sprite().wrap(sink),light,OverlayTexture.NO_OVERLAY);
        if (sink.n!=0 || out.isEmpty()) throw new IllegalArgumentException("Invalid chest model");
    }

    private static StormRig.Skin[] cellSkins(StormFixtures grid,StormRig rig,BlockPos p,int owner) {
        var skins=new StormRig.Skin[8];
        for (int i=0;i<8;i++) skins[i]=grid.corner(rig,owner,p.getX()+(i&1),p.getY()+(i>>1&1),p.getZ()+(i>>2));
        return skins;
    }

    private static Batch bake(Minecraft mc,StormFixtures grid,StormRig rig) {
        var result=new ArrayList<Cell>();
        var animatedOut=new ArrayList<AnimatedCell>();
        var random=RandomSource.create(0);
        int count=0;
        for (var entry:grid.parts.entrySet()) {
            var p=entry.getKey();
            var state=entry.getValue().state();
            int light=LightTexture.pack(state.getLightEmission(grid,p),15);
            boolean box=state.is(Blocks.CHEST);
            if (!box && state.getRenderShape()!=RenderShape.MODEL) {
                if (state.getBlock() instanceof EntityBlock eb) {
                    var dummy=eb.newBlockEntity(p,state);
                    if (dummy!=null) {
                        if (mc.level!=null) dummy.setLevel(mc.level);
                        animatedOut.add(new AnimatedCell(p,cellSkins(grid,rig,p,entry.getValue().owner()),dummy,light));
                    }
                }
                continue;
            }
            var model=mc.getBlockRenderer().getBlockModel(state);
            var faces=new ArrayList<Face>();
            if (box) {
                chest(mc,state,light,faces,MAX_FACES-count);
                count+=faces.size();
            } else for (int j=0;j<=6;j++) {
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
            var skins=cellSkins(grid,rig,p,entry.getValue().owner());
            // Only unambiguous opaque surfaces can cast via POSITION_COLOR.
            // Sampling a cutout as opaque would cover its holes in the map.
            boolean solid=false;
            try {
                if (checkingSun && !box && state.isSolidRender(grid,p)) {
                    random.setSeed(state.getSeed(p));
                    var layers=model.getRenderTypes(state,random,ModelData.EMPTY);
                    solid=layers.contains(RenderType.solid()) && layers.asList().size()==1;
                }
            } catch (RuntimeException unsupported) {
                // The main pass can still draw this model.
            }
            result.add(new Cell(p,skins,faces,box,solid));
        }
        LogUtils.getLogger().info("STORM_FIXTURES cells={} faces={}",grid.parts.size(),count);
        return new Batch(List.copyOf(result),List.copyOf(animatedOut));
    }

    private static boolean ready(Minecraft mc,StormPacket stage,StormFrame frame) {
        var scene=StormSupport.appearance(mc.level,stage);
        if (scene==null) return false; // Keep buffers across short packet gaps, never draw stale faces.
        if (scene.parts.isEmpty()) {
            clear();
            return false;
        }
        boolean active="EXACT".equals(System.getProperty("witherstorm.detail")) && StormPipeline.active();
        if (previous!=scene || checkingSun!=active) {
            previous=scene;
            checkingSun=active;
            try {
                var batch=bake(mc,previous,frame.rig());
                mesh=batch.mesh();
                animated=batch.animated();
            } catch (RuntimeException badModel) {
                mesh=List.of();
                animated=List.of();
                LogUtils.getLogger().warn("Skipping unsupported local model batch",badModel);
            }
        }
        return !mesh.isEmpty() || !animated.isEmpty();
    }

    static void render(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        if (!ready(mc,stage,frame)) return;
        boolean local=StormView.nativeTiles(stage);
        try {
            if (local) StormTileLight.ACTIVE.begin(mc.level,event.getCamera().getPosition(),event.getPoseStack().last().pose());
            draw(mc,event,stage,frame,false);
            draw(mc,event,stage,frame,true);
            drawAnimated(mc,event,stage,frame);
        } finally {
            if (local) StormTileLight.ACTIVE.end();
        }
    }

    private static void drawAnimated(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        if (animated.isEmpty()) return;
        var dispatcher=mc.getBlockEntityRenderDispatcher();
        var buffers=mc.renderBuffers().bufferSource();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var origin=Vec3.atLowerCornerOf(stage.origin()).subtract(event.getCamera().getPosition());
        var poseStack=event.getPoseStack();
        var vertices=new Vector3d[8];
        for (var cell:animated) {
            @SuppressWarnings("unchecked")
            var renderer=(BlockEntityRenderer<BlockEntity>)dispatcher.getRenderer(cell.entity);
            if (renderer==null) continue;
            project(cell.pos,cell.skins,vertices,frame,origin);
            var affine=StormChart.affineBasis(vertices);
            if (affine==null) continue;
            poseStack.pushPose();
            try {
                poseStack.mulPose(affine);
                renderer.render(cell.entity,partial,poseStack,buffers,cell.light,OverlayTexture.NO_OVERLAY);
            } catch (RuntimeException badBer) {
                LogUtils.getLogger().debug("Skipping unsupported local BER {}",cell.entity.getType(),badBer);
            } finally {
                poseStack.popPose();
            }
        }
        buffers.endBatch();
    }

    private static void draw(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame,boolean chest) {
        if (mesh.stream().noneMatch(c->c.chest==chest)) return;
        var buffers=mc.renderBuffers().bufferSource();
        var layer=RenderType.entityCutoutNoCull(chest?Sheets.CHEST_SHEET:TextureAtlas.LOCATION_BLOCKS);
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
            if (chest!=cell.chest) continue;
            project(cell,vertices,frame,origin);
            for (var face:cell.faces) {
                for (int i=0;i<4;i++) {
                    var v=sample(vertices,face.v[i],points[i]);
                    pose.pose().transformPosition(v);
                }
                points[1].sub(points[0],normal).cross(points[2].sub(points[0],second));
                if (normal.lengthSquared()<1e-14f) continue;
                normal.normalize();
                int light=StormTileLight.ACTIVE.sample(points,normal,face.light);
                for (int i=0;i<4;i++) {
                    var v=points[i];
                    out.addVertex(v.x,v.y,v.z,face.tint,face.v[i].u,face.v[i].v,OverlayTexture.NO_OVERLAY,
                            light,normal.x,normal.y,normal.z);
                }
            }
        }
        buffers.endBatch(layer);
    }

    private static void project(Cell cell,Vector3d[] vertices,StormFrame frame,Vec3 origin) {
        project(cell.pos,cell.skins,vertices,frame,origin);
    }

    private static void project(BlockPos p,StormRig.Skin[] skins,Vector3d[] vertices,StormFrame frame,Vec3 origin) {
        for (int i=0;i<8;i++) vertices[i]=frame.project(skins[i],new Vector3d(
                p.getX()+(i&1),p.getY()+(i>>1&1),p.getZ()+(i>>2))).add(origin.x,origin.y,origin.z);
    }

    // Called only inside StormShadow.render. The count is bounded by the
    // attached cell mesh; never truncate at the main camera's frustum.
    static void cast(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        if (failed || stage.divisor()!=1 || !"EXACT".equals(System.getProperty("witherstorm.detail"))
                || Boolean.getBoolean("witherstorm.noFixtureSun")) return;
        try {
            var shader=net.minecraft.client.renderer.GameRenderer.getPositionColorShader();
            if (shader==null || !ready(mc,stage,frame) || mesh.stream().noneMatch(Cell::solid)) return;
            if (scratch==null) scratch=new ByteBufferBuilder(4096);
            if (shadow==null) shadow=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            var origin=Vec3.atLowerCornerOf(stage.origin()).subtract(event.getCamera().getPosition());
            var out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            var vertices=new Vector3d[8];
            var point=new Vector3f();
            int faces=0;
            for (var cell:mesh) {
                if (!cell.solid) continue;
                project(cell,vertices,frame,origin);
                for (var face:cell.faces) {
                    for (var vertex:face.v) {
                        sample(vertices,vertex,point);
                        out.addVertex(point.x,point.y,point.z).setColor(0xff17151f);
                    }
                    faces++;
                }
            }
            shadow.bind();
            try {
                shadow.upload(out.buildOrThrow());
                shadow.drawWithShader(event.getModelViewMatrix(),event.getProjectionMatrix(),shader);
                StormShadow.submitted+=faces;
                StormShadow.draws++;
            } finally {
                VertexBuffer.unbind();
            }
        } catch (RuntimeException badShader) {
            failed=true;
            LogUtils.getLogger().warn("Skipping local opaque shadows until reload",badShader);
        }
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
