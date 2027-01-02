package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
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

/** Discrete voxel cubes with Three-Stage Albedo Corruption, world lighting, smooth atmospheric perspective, StormDepth, and StormShadow. */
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
    private static final ResourceLocation[] TERRAIN_SIDE = {
            STORM[0],
            ResourceLocation.withDefaultNamespace("block/grass_block_side"),
            ResourceLocation.withDefaultNamespace("block/dirt"),
            ResourceLocation.withDefaultNamespace("block/stone"),
            ResourceLocation.withDefaultNamespace("block/cobblestone"),
            ResourceLocation.withDefaultNamespace("block/andesite"),
            ResourceLocation.withDefaultNamespace("block/deepslate"),
            ResourceLocation.withDefaultNamespace("block/oak_log"),
            ResourceLocation.withDefaultNamespace("block/sand"),
            ResourceLocation.withDefaultNamespace("block/gravel"),
            ResourceLocation.withDefaultNamespace("block/obsidian")
    };
    private static final ResourceLocation GRASS_TOP = ResourceLocation.withDefaultNamespace("block/grass_block_top");
    private static final ResourceLocation OAK_LOG_TOP = ResourceLocation.withDefaultNamespace("block/oak_log_top");
    private static final ResourceLocation COMBAT_BRIGHT = ResourceLocation.withDefaultNamespace("block/white_concrete");

    // Main world pass uses POSITION_TEX_COLOR so far-side and 1:1 kilometre-scale rings are never
    // hard-clipped by vanilla's 12-chunk linear entity fog; live world fog color is blended smoothly instead.
    private static final RenderType FLOW_WORLD = RenderType.create(
            "witherstorm_ring_flow_world",
            DefaultVertexFormat.POSITION_TEX_COLOR,
            VertexFormat.Mode.QUADS,
            65536,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(GameRenderer::getPositionTexColorShader))
                    .setTextureState(new RenderStateShard.TextureStateShard(TextureAtlas.LOCATION_BLOCKS,false,true))
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                    .createCompositeState(false));

    private static final Draw REUSABLE = new Draw();
    static {
        FlowReplica.setWakePoseLookup(StormView::wakePose);
        FlowReplica.setResyncSink((id,lastSerial,lastRevision,reason) ->
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        new FlowPacket.Resync(id,lastSerial,lastRevision,reason)));
    }

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { FlowReplica.clear(); }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level && level.isClientSide) FlowReplica.clear();
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || StormPipeline.shadow()) return;
        var mc = Minecraft.getInstance();
        var view = FlowReplica.view(mc.level);
        if (view==null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var stageId = FlowReplica.stageId(mc.level);
        var projector = StormView.targetProjector(event,stageId);
        var wakePose = StormView.wakePose(stageId,view.flowTick());
        REUSABLE.begin(event,mc,false,partial);
        view.draw(mc.level.getGameTime(),partial,REUSABLE,projector,wakePose);
        REUSABLE.drawSparks(view.sparks());
        REUSABLE.finish();
    }

    /** Invoked inside StormShadow.render(...) for Moving Voxel Eclipse under Iris shadow passes. */
    static void renderShadow(RenderLevelStageEvent event,Minecraft mc) {
        var view = FlowReplica.view(mc.level);
        if (view==null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var stageId = FlowReplica.stageId(mc.level);
        var projector = StormView.targetProjector(event,stageId);
        var wakePose = StormView.wakePose(stageId,view.flowTick());
        REUSABLE.begin(event,mc,true,partial);
        view.draw(mc.level.getGameTime(),partial,REUSABLE,projector,wakePose);
        REUSABLE.finish();
    }

    private static final class Draw implements FlowReplica.Sink {
        private final RenderType shadowType = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        private final RenderType paid = RenderType.entityCutoutNoCullZOffset(TextureAtlas.LOCATION_BLOCKS);
        private final TextureAtlasSprite[] stormIcons = new TextureAtlasSprite[STORM.length];
        private final TextureAtlasSprite[] terrainIcons = new TextureAtlasSprite[TERRAIN_SIDE.length];
        private TextureAtlasSprite grassTopIcon, oakLogTopIcon, combatBrightIcon;
        private final Vector3f[] corner = new Vector3f[8];
        private final Vector3f localCorner = new Vector3f();
        private final Vector3f eyeScratch = new Vector3f();
        private final Vector3f rotNormal = new Vector3f();
        private final Quaternionf tumbleRot = new Quaternionf();
        private final BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();
        private final FlowSparks.Visitor sparkVisitor = this::drawSpark;

        private MultiBufferSource.BufferSource buffers;
        private Level level;
        private RenderType layer;
        private VertexConsumer out;
        private Matrix4f matrix;
        private Matrix4fc modelView;
        private Matrix4fc projection;
        private Frustum frustum;
        private Vec3 eye;
        private boolean shadowPass;
        private float skyBrightness;
        private float rainLevel;
        private float fogR, fogG, fogB;
        private float fogStart, fogEnd;

        Draw() {
            for (int i=0;i<8;i++) corner[i] = new Vector3f();
        }

        void begin(RenderLevelStageEvent event,Minecraft mc,boolean shadow,float partialTick) {
            buffers = mc.renderBuffers().bufferSource();
            level = mc.level;
            layer = null;
            out = null;
            matrix = event.getPoseStack().last().pose();
            modelView = event.getModelViewMatrix();
            projection = event.getProjectionMatrix();
            frustum = event.getFrustum();
            eye = event.getCamera().getPosition();
            shadowPass = shadow;
            if (level!=null) {
                rainLevel = Mth.clamp(level.getRainLevel(partialTick),0.0f,1.0f);
                float sky = Mth.clamp(1.0f-level.getSkyDarken()/11.6f,0.09f,1.0f);
                skyBrightness = sky*(1.0f-0.16f*rainLevel);
            } else {
                rainLevel = 0.0f;
                skyBrightness = 1.0f;
            }
            float[] fog = RenderSystem.getShaderFogColor();
            fogR = fog!=null && fog.length>=3 ? fog[0] : 0.6f;
            fogG = fog!=null && fog.length>=3 ? fog[1] : 0.7f;
            fogB = fog!=null && fog.length>=3 ? fog[2] : 0.85f;
            fogStart = RenderSystem.getShaderFogStart();
            fogEnd = RenderSystem.getShaderFogEnd();

            var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            for (int i=0;i<stormIcons.length;i++) stormIcons[i] = atlas.apply(STORM[i]);
            for (int i=0;i<terrainIcons.length;i++) terrainIcons[i] = atlas.apply(TERRAIN_SIDE[i]);
            grassTopIcon = atlas.apply(GRASS_TOP);
            oakLogTopIcon = atlas.apply(OAK_LOG_TOP);
            combatBrightIcon = atlas.apply(COMBAT_BRIGHT);
        }

        @Override public void cube(UUID id,Vec3 center) {
            draw(null,id,center,0,0,FlowPath.DEFAULT_RADIUS,shadowPass ? shadowType : FLOW_WORLD);
        }

        @Override public void cube(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            double tumble = FlowPath.tumble(unit,ringCenter,radius,tick);
            draw(unit,unit.id(),center,tumble,tick,radius,shadowPass ? shadowType : FLOW_WORLD);
        }

        @Override public void handoff(UUID id,Vec3 center) { draw(null,id,center,0,0,FlowPath.DEFAULT_RADIUS,paid); }

        @Override public void handoff(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            draw(unit,unit.id(),center,0,tick,radius,paid);
        }

        private void projectCorner(Vector3f c) {
            eyeScratch.set(c);
            modelView.transformPosition(eyeScratch);
            float ez = eyeScratch.z;
            if (ez >= -1e-4f) return;
            StormDepth.project(projection, eyeScratch);
            float scale = eyeScratch.z / ez;
            if (scale > 0.0f && scale < 0.9999f) c.mul(scale);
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

        private TextureAtlasSprite iconFor(FlowPath.Unit unit,UUID id,int palette,int side) {
            if (unit!=null && (FlowPath.isCombatMagenta(unit)
                    || FlowPath.visualPhase(unit.visual())==FlowPath.PHASE_LINED_DEFLECT)) {
                return combatBrightIcon;
            }
            if (palette==FlowPath.PALETTE_STORM) return stormIcons[Math.floorMod(id.hashCode(),stormIcons.length)];
            if (palette==FlowPath.PALETTE_GRASS) {
                if (side==3) return grassTopIcon;
                if (side==2) return terrainIcons[FlowPath.PALETTE_DIRT];
                return terrainIcons[FlowPath.PALETTE_GRASS];
            }
            if (palette==FlowPath.PALETTE_OAK_LOG && (side==2 || side==3)) return oakLogTopIcon;
            return terrainIcons[palette];
        }

        private int colorFor(FlowPath.Unit unit,double radius,double tick,int side,float lightScale,float haze) {
            int rgb = unit==null || shadowPass ? 0xFFFFFF : FlowPath.albedoRgb(unit,radius,tick,side);
            int shade = SHADE[side];
            float rf = ((((rgb>>>16)&255)*shade)/255.0f)*lightScale;
            float gf = ((((rgb>>>8)&255)*shade)/255.0f)*lightScale;
            float bf = (((rgb&255)*shade)/255.0f)*lightScale;
            if (!shadowPass && haze>1e-3f) {
                rf = rf+(fogR*255.0f-rf)*haze;
                gf = gf+(fogG*255.0f-gf)*haze;
                bf = bf+(fogB*255.0f-bf)*haze;
            }
            int r = Mth.clamp(Math.round(rf),0,255);
            int g = Mth.clamp(Math.round(gf),0,255);
            int b = Mth.clamp(Math.round(bf),0,255);
            return 0xff000000|(r<<16)|(g<<8)|b;
        }

        private void draw(FlowPath.Unit unit,UUID id,Vec3 center,double tumble,double tick,double radius,RenderType type) {
            double dx = center.x-eye.x, dy = center.y-eye.y, dz = center.z-eye.z;
            double distSq = dx*dx+dy*dy+dz*dz;
            if (!shadowPass && distSq<256.0*256.0 && frustum!=null && !frustum.isVisible(AABB.ofSize(center,1.6,1.6,1.6))) return;
            if (layer!=type) {
                if (layer!=null) buffers.endBatch(layer);
                layer = type;
                out = buffers.getBuffer(layer);
            }
            boolean worldPass = (type==FLOW_WORLD);
            double dist = Math.sqrt(distSq);
            float half = unit==null ? 0.5f : 0.5f*FlowPath.visualScale(unit);
            if (!shadowPass && dist>240.0) {
                // Kilometre-scale discrete voxel-cluster LOD so 1:1 full-scale far views remain legible.
                half *= (float)Math.min(22.0,dist/220.0);
            }
            int palette = unit==null ? FlowPath.PALETTE_STORM : FlowPath.effectivePalette(unit);
            float x = (float)dx, y = (float)dy, z = (float)dz;
            int light = LightTexture.FULL_BRIGHT;
            float lightScale = 1.0f;
            float haze = 0.0f;

            if (!shadowPass) {
                boolean combatGlow = unit!=null && (FlowPath.isCombatMagenta(unit)
                        || FlowPath.visualPhase(unit.visual())==FlowPath.PHASE_LINED_DEFLECT);
                if (!worldPass) {
                    light = level==null
                            ? LightTexture.FULL_BRIGHT
                            : LevelRenderer.getLightColor(level,lightPos.set(Mth.floor(center.x),Mth.floor(center.y),Mth.floor(center.z)));
                    if (combatGlow) light = LightTexture.pack(15,LightTexture.sky(light));
                } else {
                    if (combatGlow) {
                        lightScale = 1.0f;
                    } else if (level!=null && dist<220.0 && level.isLoaded(lightPos.set(Mth.floor(center.x),Mth.floor(center.y),Mth.floor(center.z)))) {
                        int packed = LevelRenderer.getLightColor(level,lightPos);
                        float skyL = (LightTexture.sky(packed)/15.0f)*skyBrightness;
                        float blkL = LightTexture.block(packed)/15.0f;
                        lightScale = Mth.clamp(Math.max(skyL,blkL),0.08f,1.0f);
                    } else {
                        lightScale = skyBrightness;
                    }
                    if (dist>110.0) {
                        double hazeScale = Math.max(420.0,radius*3.8);
                        float cap = combatGlow ? 0.14f : (0.32f+0.14f*rainLevel);
                        haze = (float)(cap*(1.0-Math.exp(-(dist-110.0)/hazeScale)));
                    }
                    if (fogEnd>fogStart && fogEnd<96.0f) {
                        float closeFog = Mth.clamp((float)((dist-fogStart)/(fogEnd-fogStart)),0.0f,1.0f);
                        haze = Math.max(haze,closeFog);
                    }
                }
            }

            boolean rotate = tumble>1e-3 && distSq<LOD_TUMBLE_SQ;
            if (rotate) {
                long bits = FlowPath.seed(id);
                float rateX = (float)(((bits&31)-15.5)*0.0028);
                float rateY = (float)((((bits>>>5)&31)-15.5)*0.0034);
                float rateZ = (float)((((bits>>>10)&31)-15.5)*0.0024);
                float phase = (float)(tick*tumble);
                tumbleRot.rotationXYZ(phase*rateX,phase*rateY,phase*rateZ);
                for (int i=0;i<8;i++) {
                    localCorner.set((i&1)==0 ? -half:half,(i&2)==0 ? -half:half,(i&4)==0 ? -half:half);
                    tumbleRot.transform(localCorner);
                    matrix.transformPosition(x+localCorner.x,y+localCorner.y,z+localCorner.z,corner[i]);
                    if (!shadowPass) projectCorner(corner[i]);
                }
                for (int side=0;side<6;side++) {
                    float[] n = NORMALS[side];
                    rotNormal.set(n[0],n[1],n[2]);
                    tumbleRot.transform(rotNormal);
                    if (shadowPass || rotNormal.x*x+rotNormal.y*y+rotNormal.z*z<half+0.1f) {
                        face(worldPass,iconFor(unit,id,palette,side),side,rotNormal.x,rotNormal.y,rotNormal.z,
                                colorFor(unit,radius,tick,side,lightScale,haze),light);
                    }
                }
            } else {
                for (int i=0;i<8;i++) {
                    matrix.transformPosition(x+((i&1)==0 ? -half:half),
                            y+((i&2)==0 ? -half:half),z+((i&4)==0 ? -half:half),corner[i]);
                    if (!shadowPass) projectCorner(corner[i]);
                }
                if (shadowPass || Math.abs(x)>half) {
                    if (shadowPass || x>0) face(worldPass,iconFor(unit,id,palette,0),0,-1,0,0,colorFor(unit,radius,tick,0,lightScale,haze),light);
                    if (shadowPass || x<0) face(worldPass,iconFor(unit,id,palette,1),1,1,0,0,colorFor(unit,radius,tick,1,lightScale,haze),light);
                }
                if (shadowPass || Math.abs(y)>half) {
                    if (shadowPass || y>0) face(worldPass,iconFor(unit,id,palette,2),2,0,-1,0,colorFor(unit,radius,tick,2,lightScale,haze),light);
                    if (shadowPass || y<0) face(worldPass,iconFor(unit,id,palette,3),3,0,1,0,colorFor(unit,radius,tick,3,lightScale,haze),light);
                }
                if (shadowPass || Math.abs(z)>half) {
                    if (shadowPass || z>0) face(worldPass,iconFor(unit,id,palette,4),4,0,0,-1,colorFor(unit,radius,tick,4,lightScale,haze),light);
                    if (shadowPass || z<0) face(worldPass,iconFor(unit,id,palette,5),5,0,0,1,colorFor(unit,radius,tick,5,lightScale,haze),light);
                }
            }
        }

        private void face(boolean worldPass,TextureAtlasSprite icon,int side,float nx,float ny,float nz,int color,int light) {
            int[] verts = SIDES[side];
            for (int k=0;k<4;k++) {
                int i = verts[k];
                var p = corner[i];
                float u = (i&(side<2 ? 4:1))==0 ? icon.getU0():icon.getU1();
                float v = (i&(side==2 || side==3 ? 4:2))==0 ? icon.getV1():icon.getV0();
                if (worldPass) {
                    out.addVertex(p.x,p.y,p.z).setUv(u,v).setColor(color);
                } else {
                    out.addVertex(p.x,p.y,p.z,color,u,v,OverlayTexture.NO_OVERLAY,light,nx,ny,nz);
                }
            }
        }

        void drawSparks(FlowSparks sparks) {
            if (shadowPass || sparks==null || sparks.activeCount()==0) return;
            if (layer!=FLOW_WORLD) {
                if (layer!=null) buffers.endBatch(layer);
                layer = FLOW_WORLD;
                out = buffers.getBuffer(layer);
            }
            sparks.forEachActive(sparkVisitor);
        }

        private void drawSpark(float wx,float wy,float wz,float half,int rgb) {
            float x = (float)(wx-eye.x), y = (float)(wy-eye.y), z = (float)(wz-eye.z);
            float distSq = x*x+y*y+z*z;
            if (distSq>384.0f*384.0f) return;
            float dist = (float)Math.sqrt(distSq);
            float haze = dist>110.0f ? (float)(1.0-Math.exp(-(dist-110.0)/2200.0)) : 0.0f;
            haze = Math.min(haze,0.14f);
            if (fogEnd>fogStart && fogEnd<96.0f) {
                float closeFog = Mth.clamp((dist-fogStart)/(fogEnd-fogStart),0.0f,1.0f);
                haze = Math.max(haze,closeFog);
            }
            for (int i=0;i<8;i++) {
                matrix.transformPosition(x+((i&1)==0 ? -half:half),
                        y+((i&2)==0 ? -half:half),z+((i&4)==0 ? -half:half),corner[i]);
                projectCorner(corner[i]);
            }
            float br = ((rgb>>16)&255)/255.0f;
            float bg = ((rgb>>8)&255)/255.0f;
            float bb = (rgb&255)/255.0f;
            if (Math.abs(x)>half) {
                if (x>0) face(true,combatBrightIcon,0,-1,0,0,sparkColor(br,bg,bb,0,haze),0);
                if (x<0) face(true,combatBrightIcon,1,1,0,0,sparkColor(br,bg,bb,1,haze),0);
            }
            if (Math.abs(y)>half) {
                if (y>0) face(true,combatBrightIcon,2,0,-1,0,sparkColor(br,bg,bb,2,haze),0);
                if (y<0) face(true,combatBrightIcon,3,0,1,0,sparkColor(br,bg,bb,3,haze),0);
            }
            if (Math.abs(z)>half) {
                if (z>0) face(true,combatBrightIcon,4,0,0,-1,sparkColor(br,bg,bb,4,haze),0);
                if (z<0) face(true,combatBrightIcon,5,0,0,1,sparkColor(br,bg,bb,5,haze),0);
            }
        }

        private int sparkColor(float br,float bg,float bb,int side,float haze) {
            float shade = SHADE[side]/255.0f;
            float r = Mth.lerp(haze,br*shade,fogR);
            float g = Mth.lerp(haze,bg*shade,fogG);
            float b = Mth.lerp(haze,bb*shade,fogB);
            return 0xFF000000 | (Mth.clamp((int)(r*255.0f),0,255)<<16)
                    | (Mth.clamp((int)(g*255.0f),0,255)<<8) | Mth.clamp((int)(b*255.0f),0,255);
        }
    }

    private FlowRenderer() {}
}
