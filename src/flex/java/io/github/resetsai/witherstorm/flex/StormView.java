package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import org.joml.Vector3d;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormView {
    private static final VertexFormat FORMAT=DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL;
    private static ShaderInstance shader;
    private static StormPacket packet;
    private static Level level;
    private static CompletableFuture<Bake> baking;
    private static Mesh mesh;
    private static long received;
    private static final StormExactPause pause=new StormExactPause();
    private static boolean suspended;
    private static boolean failed,tileFailed;
    private static int frames;
    private static Boolean lastStock;
    private static StormPacket sampled;
    private static StormFrame pose;
    private static long sampleAge;
    private static float sampleDelta;

    @SubscribeEvent public static void frame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        sampled=null;
        pose=null;
        StormBodyCompat.stats.reset();
        if (suspended && pause.expire(System.nanoTime()))
            LogUtils.getLogger().debug("STORM_EXACT_PAUSE expired");
    }

    private static StormFrame sample(RenderLevelStageEvent event) {
        long age=level.getGameTime()-received;
        float delta=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if (pose==null || sampled!=packet || sampleAge!=age || sampleDelta!=delta || pose.rig()!=mesh.rig) {
            pose=StormFootPhase.sample(level,Minecraft.getInstance().getCameraEntity(),packet,mesh.rig,age,delta);
            StormBodyCompat.serial++;
            sampled=packet;
            sampleAge=age;
            sampleDelta=delta;
        }
        return pose;
    }

    static boolean reference;
    static int submitted,batches;
    static boolean visible(SurfacePages.Page page,StormFrame frame,org.joml.Vector3dc viewer,
                           Matrix4f clip,int slot) {
        if ((!reference || !SurfacePages.dynamic(slot)) && !page.visible(frame,viewer,clip)) return false;
        submitted+=page.count();
        batches++;
        return true;
    }
    private StormView() {}

    static Level activeLevel() { return suspended ? null : level; }
    static StormPacket activePacket() { return suspended ? null : packet; }
    static boolean isPacketFresh(Level world) {
        return !suspended && level == world && packet != null && world.getGameTime() - received <= 360;
    }

    private static StormFrame cachedProjectorFrame;
    private static BlockPos cachedProjectorOrigin;
    private static int cachedProjectorDivisor;
    private static FlowPath.TargetProjector cachedProjector;
    private static StormPacket cachedWakePacket;
    private static StormRig cachedWakeRig;
    private static long cachedWakeTick=Long.MIN_VALUE;
    private static TentacleWake.Pose cachedWakePose;

    /** Returns the live body_v1 -> Overworld surface projector for the active storm matching {@code structureId}. */
    static FlowPath.TargetProjector targetProjector(RenderLevelStageEvent event,java.util.UUID structureId) {
        if (suspended || level==null || packet==null || mesh==null || structureId==null
                || !packet.id().equals(structureId)) return null;
        var f=sample(event);
        if (f==null) return null;
        if (f==cachedProjectorFrame && packet.divisor()==cachedProjectorDivisor
                && packet.origin().equals(cachedProjectorOrigin) && cachedProjector!=null) return cachedProjector;
        cachedProjectorFrame=f; cachedProjectorOrigin=packet.origin(); cachedProjectorDivisor=packet.divisor();
        cachedProjector=FlowPath.projector(packet.origin(),packet.divisor(),f);
        return cachedProjector;
    }

    /** Returns an accepted, StormFootPhase-free pose for deterministic client tentacle wake evaluation. */
    static TentacleWake.Pose wakePose(java.util.UUID structureId,long flowReceivedTick) {
        if (suspended || level==null || packet==null || mesh==null || structureId==null
                || !packet.id().equals(structureId) || packet.mode()==StormPacket.Mode.STOP) return null;
        long elapsed=Math.max(0L,flowReceivedTick-received);
        long poseTick=packet.mode()==StormPacket.Mode.BIND ? 0L
                : packet.liveUpdates() ? packet.serverTime()
                : packet.serverTime()+Math.clamp(elapsed,0L,40L);
        if (cachedWakePose!=null && cachedWakePacket==packet && cachedWakeRig==mesh.rig && cachedWakeTick==poseTick)
            return cachedWakePose;
        StormFrame f;
        try {
            f=packet.mode()==StormPacket.Mode.BIND ? mesh.rig.rest()
                    : packet.liveUpdates() ? mesh.rig.frame(packet.sample(mesh.rig,poseTick),packet.paths().interpolate(1.0))
                    : mesh.rig.frame(packet.sample(mesh.rig,poseTick));
        } catch (RuntimeException e) { return null; }
        cachedWakePacket=packet; cachedWakeRig=mesh.rig; cachedWakeTick=poseTick;
        cachedWakePose=new TentacleWake.Pose(f,packet.origin(),packet.divisor());
        return cachedWakePose;
    }

    static boolean nativeTiles(StormPacket state) {
        return !tileFailed && "EXACT".equals(System.getProperty("witherstorm.detail"))
                && state.divisor()==1 && !Boolean.getBoolean("witherstorm.noExactTiles")
                && StormPipeline.receiving() && net.minecraft.client.renderer.GameRenderer.getRendertypeEntityCutoutNoCullShader()!=null;
    }

    // Never submit an authored shader while Iris may be rendering a pack.
    static boolean stock() {
        return StormPipeline.basic() || shader==null && (net.neoforged.fml.ModList.get().isLoaded("iris")
                || "EXACT".equals(System.getProperty("witherstorm.detail")));
    }

    @SubscribeEvent public static void shaders(RegisterShadersEvent event) {
        pause.clear();
        tileFailed=false;
        // Pack-local textures must reload even when the authored shader fails.
        if (mesh!=null) mesh.atlas=false;
        StormScarView.reload();
        StormWindowView.reload();
        StormTiles.invalidate();
        StormExactRenderer.invalidate();
        StormShotView.reload();
        StormPipeline.reload();
        StormShadow.reload();
        StormFixtureView.clear();
        shader=null;
        failed=false;
        var key=ResourceLocation.fromNamespaceAndPath("witherstorm","storm_body");
        try {
            // Always register when a pack is active. It may be toggled off before the next reload.
            event.registerShader(new ShaderInstance(event.getResourceProvider(),key,FORMAT),instance->shader=instance);
        } catch (IOException | RuntimeException error) {
            StormPipeline.fallback(error);
        }
    }

    static void receive(Level world,StormPacket state) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (world!=level || packet!=null && !packet.id().equals(state.id())) clear();
        if (packet!=null && packet.id().equals(state.id()) && state.serverTime()<packet.serverTime()) return;
        if (packet==null || !packet.id().equals(state.id()) || packet.epoch()!=state.epoch() || !packet.origin().equals(state.origin()) || state.divisor()!=1)
            StormSupport.clearClient();
        if (state.mode()==StormPacket.Mode.STOP) { clear(); return; }
        if (packet!=null && (packet.mode()!=state.mode() || !packet.origin().equals(state.origin())
                || state.divisor()!=packet.divisor())) StormShotView.clear();
        level=world;
        suspended=false;
        packet=state;
        received=world.getGameTime();
        if (mesh==null && baking==null && !failed) bake(StormPipeline.basic());
    }

    static void receiveShot(Level world,StormShotPacket value) {
        if (!suspended && world==level && packet!=null && packet.mode()==StormPacket.Mode.LIVE)
            StormShotView.offer(value,world.getGameTime());
    }

    static void receiveSupport(Level world,StormSupportPacket value) {
        if (!suspended && world==level && packet!=null && packet.id().equals(value.stage().id())
                && packet.origin().equals(value.stage().origin())) StormSupport.receive(world,value);
    }

    static void receiveScars(Level world,StormScarPacket value) {
        if (world==level && packet!=null && packet.id().equals(value.id())) StormScarView.receive(value);
    }

    private static void bake(boolean compat) {
        var saved=pause.take(packet.id(),System.nanoTime());
        baking=saved==null
                ? StormAssets.load().thenApplyAsync(rig->new Bake(rig,compat,null),Util.backgroundExecutor())
                : StormAssets.load().thenCombineAsync(saved,(rig,data)->new Bake(rig,compat,data),Util.backgroundExecutor());
    }

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }
    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel()==level) clear();
    }

    private static void suspend() {
        if (!"EXACT".equals(System.getProperty("witherstorm.detail"))) { clear(); return; }
        if (!Boolean.getBoolean("witherstorm.noExactPause")) {
            var source=mesh!=null && mesh.exact!=null
                    ? CompletableFuture.completedFuture(mesh.exact.source())
                    : baking==null ? null : baking.thenApply(b->b.exact);
            if (source!=null) pause.offer(packet.id(),System.nanoTime(),source);
        }
        release(true);
    }

    private static void clear() {
        pause.clear();
        release(false);
    }

    private static void release(boolean transientGap) {
        if (baking!=null) baking.thenAccept(Bake::close);
        if (mesh!=null) mesh.close();
        mesh=null;
        sampled=null;
        pose=null;
        cachedProjectorFrame=null; cachedProjectorOrigin=null; cachedProjector=null;
        cachedWakePacket=null; cachedWakeRig=null; cachedWakeTick=Long.MIN_VALUE; cachedWakePose=null;
        StormSupport.clearClient();
        if (transientGap) StormScarView.discardMesh();
        else StormScarView.clear();
        StormFixtureView.clear();
        StormRuler.clear();
        StormShotView.clear();
        StormLightView.release();
        StormWindowView.clear();
        StormAshView.clear();
        baking=null;
        suspended=transientGap;
        if (!transientGap) {
            level=null;
            packet=null;
        }
        failed=false;
        frames=0;
        lastStock=null;
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (packet==null || failed || suspended) return;
        if (event.getStage()==RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS && mesh!=null && mesh.compat!=null) {
            StormShadow.render(event,()->{
                var mc=Minecraft.getInstance();
                if (level!=mc.level || level.getGameTime()-received>360) return;
                var view=sample(event);
                StormScarView.update(mesh);
                mesh.draw(mc,event,packet,view);
                StormScarView.render(mc,event,packet,view);
                StormWindowView.render(mc,event,packet,view);
                StormFixtureView.cast(mc,event,packet,view);
                FlowRenderer.renderShadow(event,mc);
            });
            return;
        }
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || StormPipeline.shadow()) return;
        var mc=Minecraft.getInstance();
        if (level!=mc.level) { clear(); return; }
        if (level.getGameTime()-received>360) { suspend(); return; }
        boolean compat=stock();
        if (shader==null && !compat) return;
        try {
            if (mesh==null) {
                if (baking==null) bake(compat);
                if (!baking.isDone()) return;
                var ready=baking;
                baking=null;
                try (var source=ready.join()) { mesh=new Mesh(source); }
            }
            if (!mesh.supports(compat)) {
                mesh.close();
                mesh=null;
                bake(compat);
                return;
            }
            var view=sample(event);
            StormScarView.update(mesh);
            submitted=batches=0;
            try {
                mesh.draw(mc,event,packet,view);
            } catch (RuntimeException error) {
                if (compat) throw error;
                StormPipeline.fallback(error);
                if (mesh.compat==null) {
                    mesh.close();
                    mesh=null;
                    bake(true);
                    return;
                }
                compat=true;
                mesh.draw(mc,event,packet,view);
            }
            StormScarView.render(mc,event,packet,view);
            StormFixtureView.render(mc,event,packet,view);
            StormWindowView.render(mc,event,packet,view);
            StormShotView.render(event,level.getGameTime(),packet.serverTime());
            StormLightView.render(event,packet,view);
            StormRuler.project(event,packet,mesh.rig.design().volume());
            if (lastStock==null || lastStock!=compat) {
                LogUtils.getLogger().info("STORM_VIEW_SWAP previous={} stock={} dual={} frame={} age={}",
                        lastStock,compat,mesh.dual(),frames,level.getGameTime()-received);
                lastStock=compat;
            }
            if (frames++==0) LogUtils.getLogger().info("STORM_VIEW_READY mode={} origin={} divisor={} time={}",
                    packet.mode(),packet.origin().toShortString(),packet.divisor(),packet.serverTime());
        } catch (RuntimeException error) {
            failed=true;
            LogUtils.getLogger().error("Block volume display stopped",error);
        }
    }

    /** Platform-independent CPU work until the completed buffers are uploaded on the render thread. */
    static final class Bake implements AutoCloseable,SurfacePages.Writer {
        final StormRig rig;
        final ByteBufferBuilder[] memory=new ByteBufferBuilder[SurfacePages.COUNT];
        final BufferBuilder[] batches=new BufferBuilder[SurfacePages.COUNT];
        final SurfacePages.Page[] pages;
        final StormBodyCompat compat;
        final boolean authored;
        final StormScarIndex scars;
        final StormExactData exact;

        Bake(StormRig rig,java.util.function.Consumer<VolumeSurface.Sink> draw) {
            this.rig=rig;
            scars=null;
            exact=null;
            boolean dual=net.neoforged.fml.ModList.get().isLoaded("iris");
            boolean stock=stock();
            authored=dual || !stock;
            compat=dual || stock ? new StormBodyCompat(rig,"EXACT".equals(System.getProperty("witherstorm.detail"))):null;
            try {
                var partition=new SurfacePages(rig,this);
                draw.accept(partition);
                pages=partition.finish();
            } catch (RuntimeException | Error failure) { close(); throw failure; }
        }

        Bake(StormRig rig,boolean stock,StormExactData saved) {
            this.rig=rig;
            boolean dual=net.neoforged.fml.ModList.get().isLoaded("iris");
            authored=dual || !stock;
            compat=dual || stock ? new StormBodyCompat(rig):null;
            long time=System.nanoTime();
            try {
                String tier=System.getProperty("witherstorm.detail","STANDARD");
                if ("EXACT".equals(tier)) {
                    if (saved!=null && saved.rig==rig) {
                        exact=saved;
                        int restored=saved.restore();
                        LogUtils.getLogger().info("STORM_EXACT_RESUME restored={} ms={}",restored,(System.nanoTime()-time)/1000000);
                    } else {
                        exact=new StormExactData(rig);
                        LogUtils.getLogger().info("STORM_EXACT_DATA pages={} batches={} units={} rectangles={} source={} packed={} indexMs={} packMs={}",
                                exact.pages,exact.batches.size(),exact.units,exact.faces,exact.sourceBytes,exact.bytes,exact.indexMs,exact.packMs);
                    }
                    scars=new StormScarIndex();
                    pages=new SurfacePages.Page[0];
                    return;
                }
                exact=null;
                var detail=VolumeSurface.Detail.valueOf(tier);
                var partition=new SurfacePages(rig,this);
                var geometry=new VolumeSurface(rig,detail);
                scars=new StormScarIndex(geometry.nativeArea());
                var stats=geometry.bake(StormWindows.outside(partition));
                pages=partition.finish();
                LogUtils.getLogger().info("STORM_SURFACE tier={} boxes={} samples={} occupied={} faces={} lit={} bytes={} ms={}",
                        detail,rig.design().volume().boxCount(),stats.samples(),stats.filled(),stats.faces(),stats.luminous(),
                        (long)stats.faces()*4*((compat!=null?16:0)+(authored?FORMAT.getVertexSize():0)),(System.nanoTime()-time)/1000000);
            } catch (RuntimeException | Error failure) { close(); throw failure; }
        }
        @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int group,StormRig.Skin skin) {
            if (scars!=null) scars.vertex(batch,x,y,z,axis,sign);
            if (compat!=null) {
                compat.vertex(batch,x,y,z,axis,sign,state,ao,group,skin);
                if (!authored) return;
            }
            if (memory[batch]==null) {
                memory[batch]=new ByteBufferBuilder(65536);
                batches[batch]=new BufferBuilder(memory[batch],VertexFormat.Mode.QUADS,FORMAT);
            }
            batches[batch].addVertex(x,y,z).setUv(skin.first(),(float)skin.mix())
                    .setColor(state,ao,group,255).setNormal(axis==0?sign:0,axis==1?sign:0,axis==2?sign:0);
        }
        @Override public void close() {
            for (var b:memory) if (b!=null) b.close();
        }
    }

    static final class Mesh implements AutoCloseable {
        final StormRig rig;
        final VertexBuffer[] gpu=new VertexBuffer[SurfacePages.COUNT];
        final SurfacePages.Page[] pages;
        final StormBodyCompat compat;
        final boolean authored;
        final StormScarIndex scars;
        final float[] controls=new float[StormRig.CAPACITY*16];
        final float[] colors=new float[7*16],sprites=new float[7*16];
        boolean atlas;

        final StormExactRenderer exact;

        Mesh(Bake source) {
            exact=source.exact==null?null:new StormExactRenderer(source.exact);
            rig=source.rig;
            pages=source.pages;
            compat=source.compat;
            authored=source.authored;
            scars=source.scars;
            try {
                for (int i=0;i<gpu.length;i++) if (source.batches[i]!=null) {
                    var v=gpu[i]=new VertexBuffer(VertexBuffer.Usage.STATIC);
                    v.bind();
                    v.upload(source.batches[i].buildOrThrow());
                }
            } catch (RuntimeException | Error failure) { close();throw failure; }
            finally { VertexBuffer.unbind(); }
        }

        boolean supports(boolean basic) { return basic ? compat!=null : authored; }
        boolean dual() { return authored && compat!=null; }

        void sprites(Minecraft mc) {
            var palette=rig.design().volume().palette();
            for (int j=1;j<palette.size();j++) {
                String name=palette.get(j);
                int marker=name.indexOf('[');
                if (marker>=0) name=name.substring(0,marker);
                var state=BuiltInRegistries.BLOCK.get(ResourceLocation.parse(name)).defaultBlockState();
                var sprite=mc.getBlockRenderer().getBlockModel(state).getParticleIcon(ModelData.EMPTY);
                var pigment=rig.design().pigment(j);
                int k=j*4;
                colors[k]=((pigment.rgb()>>16)&255)/255f;
                colors[k+1]=((pigment.rgb()>>8)&255)/255f;
                colors[k+2]=(pigment.rgb()&255)/255f;
                colors[k+3]=(float)pigment.emission();
                sprites[k]=sprite.getU0(); sprites[k+1]=sprite.getV0();
                sprites[k+2]=sprite.getU1(); sprites[k+3]=sprite.getV1();
            }
            atlas=true;
        }
        void draw(Minecraft mc,RenderLevelStageEvent event,StormPacket state,StormFrame view) {
            boolean stock=stock();
            if (stock && nativeTiles(state)) {
                try {
                    StormTileLight.ACTIVE.begin(mc.level,event.getCamera().getPosition(),event.getModelViewMatrix());
                    draw(mc,event,state,view,true,true);
                    return;
                } catch (RuntimeException error) {
                    tileFailed=true;
                    if (exact!=null) exact.dropTiles();
                    if (compat!=null) compat.dropTiles();
                    LogUtils.getLogger().warn("Native atlas unavailable, retaining exact faces until reload",error);
                } finally {
                    StormTileLight.ACTIVE.end();
                }
            }
            draw(mc,event,state,view,stock,false);
        }

        private void draw(Minecraft mc,RenderLevelStageEvent event,StormPacket state,StormFrame view,
                          boolean stock,boolean tile) {
            if ((!stock || tile) && !atlas) sprites(mc);
            var camera=event.getCamera().getPosition();
            var pos=state.origin();
            var d=view.offset();
            var matrix=new Matrix4f(event.getModelViewMatrix())
                    .translate((float)(pos.getX()-camera.x+d.x()/state.divisor()),
                            (float)(pos.getY()-camera.y+d.y()/state.divisor()),
                            (float)(pos.getZ()-camera.z+d.z()/state.divisor()))
                    .scale(1f/state.divisor()).rotate(new Quaternionf(view.rotation()));
            var projection=event.getProjectionMatrix();
            var clip=new Matrix4f(projection).mul(matrix);
            if (scars!=null && StormShadow.inspect!=null && StormPipeline.shadowCasting())
                StormShadow.inspect.accept(view,clip);
            var viewer=view.toLocal(new Vector3d(camera.x-pos.getX(),camera.y-pos.getY(),camera.z-pos.getZ())
                    .mul(state.divisor()));
            if (stock) {
                if (exact!=null) {
                    if (!StormPipeline.shadowCasting()) {
                        RenderSystem.enableDepthTest();
                        RenderSystem.depthMask(true);
                        RenderSystem.enableCull();
                        RenderSystem.disableBlend();
                    }
                    exact.draw(view,clip,matrix,projection,net.minecraft.client.renderer.GameRenderer.getPositionColorShader(),true,controls,
                            viewer,tile?sprites:null);
                    return;
                }
                compat.draw(pages,view,viewer,clip,matrix,new Matrix4f(projection),controls,
                        scars!=null && state.divisor()==1 && StormScarView.unedited(),tile && scars==null?sprites:null);
                return;
            }
            shader.safeGetUniform("Sprites").set(sprites);
            shader.safeGetUniform("Pigment").set(colors);
            var pose=view.action();
            shader.safeGetUniform("Radiance").set(
                    StormLightView.eyeDark(0)?-1f:pose==null?0:(float)pose.head(0).charge(),
                    StormLightView.eyeDark(1)?-1f:pose==null?0:(float)pose.head(1).charge(),
                    StormLightView.eyeDark(2)?-1f:pose==null?0:(float)pose.head(2).charge(),1.08f);
            int old=RenderSystem.getShaderTexture(0);
            try {
                RenderSystem.enableDepthTest();
                RenderSystem.depthMask(true);
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
                RenderSystem.setShaderTexture(0,TextureAtlas.LOCATION_BLOCKS);
                if (exact!=null) {
                    exact.draw(view,clip,matrix,projection,shader,false,controls,viewer,null);
                    return;
                }
                int family=-1;
                for (int i=0;i<gpu.length;i++) if (gpu[i]!=null && visible(pages[i],view,viewer,clip,i)) {
                    if (family!=pages[i].family()) {
                        family=pages[i].family();
                        view.palette(family,controls);
                        shader.safeGetUniform("Frames").set(controls);
                    }
                    gpu[i].bind();
                    gpu[i].drawWithShader(matrix,projection,shader);
                }
            } finally {
                VertexBuffer.unbind();
                RenderSystem.setShaderTexture(0,old);
            }
        }
        @Override public void close() {
            if (exact!=null) exact.close();
            if (compat!=null) {
                compat.close();
                if (!authored) return;
            }
            int count=0,remaining=0;
            for (var v:gpu) if (v!=null) {
                v.close();
                count++;
                if (!v.isInvalid()) remaining++;
            }
            LogUtils.getLogger().debug("STORM_MESH_CLOSED stock=false vbos={} remaining={}",count,remaining);
        }
    }
}
