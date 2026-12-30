package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Discrete voxel cubes for each server-approved unit, using world lighting, StormDepth, and StormShadow. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class FlowRenderer {
    private static final int[][] SIDES = {{0,4,6,2},{1,3,7,5},{0,1,5,4},{2,6,7,3},{0,2,3,1},{4,5,7,6}};
    private static final int[] SHADE = {171,171,134,255,207,207};
    private static final float[][] NORMALS = {{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
    private static final double LOD_TUMBLE_SQ = 260.0*260.0;
    private static final ResourceLocation[] STORM = {
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block"),
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block_2"),
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block_3")
    };

    private static final Draw REUSABLE = new Draw();

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { FlowReplica.clear(); }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level && level.isClientSide) FlowReplica.clear();
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || StormPipeline.shadow()) return;
        var mc = Minecraft.getInstance();
        var view = FlowReplica.view(mc.level);
        if (view==null) return;
        REUSABLE.begin(event,mc,false);
        view.draw(mc.level.getGameTime(),event.getPartialTick().getGameTimeDeltaPartialTick(false),REUSABLE);
        REUSABLE.finish();
    }

    /** Invoked inside StormShadow.render(...) for Moving Voxel Eclipse under Iris shadow passes. */
    static void renderShadow(RenderLevelStageEvent event,Minecraft mc) {
        var view = FlowReplica.view(mc.level);
        if (view==null) return;
        REUSABLE.begin(event,mc,true);
        view.draw(mc.level.getGameTime(),event.getPartialTick().getGameTimeDeltaPartialTick(false),REUSABLE);
        REUSABLE.finish();
    }

    private static final class Draw implements FlowReplica.Sink {
        private final RenderType flow = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        private final RenderType paid = RenderType.entityCutoutNoCullZOffset(TextureAtlas.LOCATION_BLOCKS);
        private final TextureAtlasSprite[] icons = new TextureAtlasSprite[STORM.length];
        private final Vector3f[] corner = new Vector3f[8];
        private final Vector3f localCorner = new Vector3f();
        private final Vector3f rotNormal = new Vector3f();
        private final Quaternionf tumbleRot = new Quaternionf();
        private final BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();

        private MultiBufferSource.BufferSource buffers;
        private Level level;
        private RenderType layer;
        private VertexConsumer out;
        private Matrix4f matrix;
        private Matrix4fc projection;
        private Frustum frustum;
        private Vec3 eye;
        private boolean shadowPass;

        Draw() {
            for (int i=0;i<8;i++) corner[i] = new Vector3f();
        }

        void begin(RenderLevelStageEvent event,Minecraft mc,boolean shadow) {
            buffers = mc.renderBuffers().bufferSource();
            level = mc.level;
            layer = null;
            out = null;
            matrix = event.getPoseStack().last().pose();
            projection = event.getProjectionMatrix();
            frustum = event.getFrustum();
            eye = event.getCamera().getPosition();
            shadowPass = shadow;
            var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            for (int i=0;i<icons.length;i++) icons[i] = atlas.apply(STORM[i]);
        }

        @Override public void cube(UUID id,Vec3 center) { draw(id,center,0,0,flow); }

        @Override public void cube(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            double tumble = shadowPass ? 0 : FlowPath.tumble(unit,ringCenter,radius,tick);
            draw(unit.id(),center,tumble,tick,flow);
        }

        // A paid block can remain in vanilla's compiled chunk for a few frames.
        // Use the stock depth bias while exactly coplanar. No extra geometry,
        // prediction of future debits, or change to the cube or picking centre.
        @Override public void handoff(UUID id,Vec3 center) { draw(id,center,0,0,paid); }

        @Override public void handoff(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            draw(unit.id(),center,0,0,paid);
        }

        void finish() {
            if (layer!=null) {
                buffers.endBatch(layer);
                layer = null;
                out = null;
            }
            level = null;
            buffers = null;
        }

        private void draw(UUID id,Vec3 center,double tumble,double tick,RenderType type) {
            if (!shadowPass && frustum!=null && !frustum.isVisible(AABB.ofSize(center,1.2,1.2,1.2))) return;
            if (layer!=type) {
                if (layer!=null) buffers.endBatch(layer);
                layer = type;
                out = buffers.getBuffer(layer);
            }
            var icon = icons[Math.floorMod(id.hashCode(),icons.length)];
            double dx = center.x-eye.x, dy = center.y-eye.y, dz = center.z-eye.z;
            double distSq = dx*dx+dy*dy+dz*dz;
            float x = (float)dx, y = (float)dy, z = (float)dz;
            int light = shadowPass || level==null
                    ? LightTexture.FULL_BRIGHT
                    : LevelRenderer.getLightColor(level,lightPos.set(Mth.floor(center.x),Mth.floor(center.y),Mth.floor(center.z)));

            boolean rotate = tumble>1e-3 && distSq<LOD_TUMBLE_SQ;
            if (rotate) {
                long bits = FlowPath.seed(id);
                float rateX = (float)(((bits&31)-15.5)*0.0028);
                float rateY = (float)((((bits>>>5)&31)-15.5)*0.0034);
                float rateZ = (float)((((bits>>>10)&31)-15.5)*0.0024);
                float phase = (float)(tick*tumble);
                tumbleRot.rotationXYZ(phase*rateX,phase*rateY,phase*rateZ);
                for (int i=0;i<8;i++) {
                    localCorner.set((i&1)==0 ? -.5f:.5f,(i&2)==0 ? -.5f:.5f,(i&4)==0 ? -.5f:.5f);
                    tumbleRot.transform(localCorner);
                    matrix.transformPosition(x+localCorner.x,y+localCorner.y,z+localCorner.z,corner[i]);
                    if (!shadowPass) StormDepth.project(projection,corner[i]);
                }
                for (int side=0;side<6;side++) {
                    float[] n = NORMALS[side];
                    rotNormal.set(n[0],n[1],n[2]);
                    tumbleRot.transform(rotNormal);
                    if (rotNormal.x*x+rotNormal.y*y+rotNormal.z*z<0.6f) {
                        face(icon,side,rotNormal.x,rotNormal.y,rotNormal.z,light);
                    }
                }
            } else {
                for (int i=0;i<8;i++) {
                    matrix.transformPosition(x+((i&1)==0 ? -.5f:.5f),
                            y+((i&2)==0 ? -.5f:.5f),z+((i&4)==0 ? -.5f:.5f),corner[i]);
                    if (!shadowPass) StormDepth.project(projection,corner[i]);
                }
                if (shadowPass || Math.abs(x)>.5f) {
                    if (shadowPass || x>0) face(icon,0,-1,0,0,light);
                    if (shadowPass || x<0) face(icon,1,1,0,0,light);
                }
                if (shadowPass || Math.abs(y)>.5f) {
                    if (shadowPass || y>0) face(icon,2,0,-1,0,light);
                    if (shadowPass || y<0) face(icon,3,0,1,0,light);
                }
                if (shadowPass || Math.abs(z)>.5f) {
                    if (shadowPass || z>0) face(icon,4,0,0,-1,light);
                    if (shadowPass || z<0) face(icon,5,0,0,1,light);
                }
            }
        }

        private void face(TextureAtlasSprite icon,int side,float nx,float ny,float nz,int light) {
            int color = 0xff000000|SHADE[side]*0x010101;
            int[] verts = SIDES[side];
            for (int k=0;k<4;k++) {
                int i = verts[k];
                var p = corner[i];
                float u = (i&(side<2 ? 4:1))==0 ? icon.getU0():icon.getU1();
                float v = (i&(side==2 || side==3 ? 4:2))==0 ? icon.getV1():icon.getV0();
                out.addVertex(p.x,p.y,p.z,color,u,v,OverlayTexture.NO_OVERLAY,light,nx,ny,nz);
            }
        }
    }

    private FlowRenderer() {}
}
