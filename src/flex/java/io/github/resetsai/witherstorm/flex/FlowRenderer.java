package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.UUID;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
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
import org.joml.Vector3f;

/** One axis-aligned STORM cube for each server-approved unit, using the same centers as client picking. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class FlowRenderer {
    private static final int[][] SIDES = {{0,4,6,2},{1,3,7,5},{0,1,5,4},{2,6,7,3},{0,2,3,1},{4,5,7,6}};
    private static final int[] SHADE = {171,171,134,255,207,207};
    private static final ResourceLocation[] STORM = {
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block"),
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block_2"),
            ResourceLocation.fromNamespaceAndPath("witherstorm","block/storm_block_3")
    };

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { FlowReplica.clear(); }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level && level.isClientSide) FlowReplica.clear();
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var view = FlowReplica.view(mc.level);
        if (view==null) return;
        float fogStart=RenderSystem.getShaderFogStart(), fogEnd=RenderSystem.getShaderFogEnd();
        var fogShape=RenderSystem.getShaderFogShape();
        RenderSystem.backupProjectionMatrix();
        try {
            // Keep world fog and user render distance. Only these cubes ignore the current fog
            // and may draw out to the tunable see-distance.
            FogRenderer.setupNoFog();
            var extended=RingSight.extendFar(event.getProjectionMatrix(),(float)RingTune.seeDistance()+8);
            if (extended!=null) RenderSystem.setProjectionMatrix(extended,com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);
            var draw = new Draw(event,mc);
            view.draw(mc.level.getGameTime(),event.getPartialTick().getGameTimeDeltaPartialTick(false),draw);
            draw.finish();
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderFogShape(fogShape);
            RenderSystem.restoreProjectionMatrix();
        }
    }

    private static final class Draw implements FlowReplica.Sink {
        final MultiBufferSource.BufferSource buffers;
        final RenderType flow = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        final RenderType paid = RenderType.entityCutoutNoCullZOffset(TextureAtlas.LOCATION_BLOCKS);
        RenderType layer;
        VertexConsumer out;
        final Matrix4f matrix;
        final Frustum frustum;
        final Vec3 eye;
        final Vec3 look;
        final TextureAtlasSprite[] icons = new TextureAtlasSprite[STORM.length];
        final Vector3f[] corner = new Vector3f[8];
        final int light = LightTexture.pack(4,15);

        Draw(RenderLevelStageEvent event,Minecraft mc) {
            buffers = mc.renderBuffers().bufferSource();
            matrix = event.getPoseStack().last().pose();
            frustum = event.getFrustum();
            eye = event.getCamera().getPosition();
            var facing=event.getCamera().getLookVector();
            look = new Vec3(facing.x,facing.y,facing.z);
            var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            for (int i=0;i<icons.length;i++) icons[i] = atlas.apply(STORM[i]);
            for (int i=0;i<8;i++) corner[i] = new Vector3f();
        }

        @Override public void cube(UUID id,Vec3 center) { draw(id,center,flow,1f,0xffffffff); }

        @Override public void cube(UUID id,Vec3 center,byte look,long age) {
            draw(id,center,flow,RingDisk.drawScale(look),RingDisk.tint(look,age));
        }

        // A paid block can remain in vanilla's compiled chunk for a few frames.
        // Use the stock depth bias while exactly coplanar. No extra geometry,
        // prediction of future debits, or change to the cube or picking centre.
        @Override public void handoff(UUID id,Vec3 center) { draw(id,center,paid,1f,0xffffffff); }

        void finish() { if (layer!=null) buffers.endBatch(layer); }

        private void draw(UUID id,Vec3 center,RenderType type,float scale,int tint) {
            double distance=center.distanceTo(eye);
            if (!RingSight.visible(distance,0,RingTune.seeDistance())) return;
            if (!frustum.isVisible(AABB.ofSize(center,scale,scale,scale))
                    && !RingSight.inFront(eye,look,center))
                return;
            if (layer!=type) {
                finish();
                layer=type;
                out=buffers.getBuffer(layer);
            }
            var icon = icons[Math.floorMod(id.hashCode(),icons.length)];
            float x = (float)(center.x-eye.x), y = (float)(center.y-eye.y), z = (float)(center.z-eye.z);
            float half=.5f*scale;
            for (int i=0;i<8;i++) matrix.transformPosition(x+((i&1)==0 ? -half:half),
                    y+((i&2)==0 ? -half:half),z+((i&4)==0 ? -half:half),corner[i]);
            this.tint=tint;
            if (Math.abs(x)>.5f) face(icon,x>0 ? 0:1,x>0 ? -1:1,0,0);
            if (Math.abs(y)>.5f) face(icon,y>0 ? 2:3,0,y>0 ? -1:1,0);
            if (Math.abs(z)>.5f) face(icon,z>0 ? 4:5,0,0,z>0 ? -1:1);
        }

        int tint=0xffffffff;

        private void face(TextureAtlasSprite icon,int side,float nx,float ny,float nz) {
            int shade=SHADE[side];
            int color = 0xff000000
                    | ((tint>>16)&255)*shade/255<<16
                    | ((tint>>8)&255)*shade/255<<8
                    | (tint&255)*shade/255;
            for (int i : SIDES[side]) {
                var p = corner[i];
                float u = (i&(nx==0 ? 1:4))==0 ? icon.getU0():icon.getU1();
                float v = (i&(ny==0 ? 2:4))==0 ? icon.getV1():icon.getV0();
                out.addVertex(p.x,p.y,p.z,color,u,v,OverlayTexture.NO_OVERLAY,light,nx,ny,nz);
            }
        }
    }

    private FlowRenderer() {}
}
