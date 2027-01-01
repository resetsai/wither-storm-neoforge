package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.io.IOException;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Passive light is sampled locally. Only the server can report a paid hit or boost range. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormLightView {
    private static final VertexFormat FORMAT=DefaultVertexFormat.POSITION_TEX;
    private static ShaderInstance shader;
    private static final StormLightClips clips=new StormLightClips();
    private static VertexBuffer[] meshes;
    private static Bridge bridge;
    private static boolean bridgeFailed;
    private static boolean failed;

    public record Snapshot(int count,int headMask,long frame,long gameTick,
                           float p0,float p1,float p2,float b0,float b1,float b2) {
        static final Snapshot EMPTY=new Snapshot(0,0,0,0,0,0,0,0,0,0);
    }

    private static volatile Snapshot lastRendered=Snapshot.EMPTY;
    private static long renderFrame;

    public static Snapshot snapshot() { return lastRendered; }
    private static final class Channel {
        StormEyePacket latest;
        StormEyeMask injury=StormEyeMask.CLEAR,applied;
        StormMouth source,trimmed;
    }

    private static final Channel[] channels={new Channel(),new Channel(),new Channel()};
    private StormLightView() {}

    static void accept(StormEyePacket value) {
        var channel=channels[value.head()];
        if (!value.supersedes(channel.latest)) return;
        channel.latest=value;
        channel.injury=value.pixels().length==0?StormEyeMask.CLEAR
                :new StormEyeMask(value.head(),value.latches(),java.util.BitSet.valueOf(value.pixels()));
        var injury=channel.injury;
        LogUtils.getLogger().info("STORM_EYE_VIEW revision={} area={} trip={} active={} head={}",
                value.revision(),injury.count(),injury.latches(),!injury.dark(),value.head());
    }

    // This is the confirmed mask for the current display, cleared on departure.
    static boolean eyeDark(int head) { return channels[head].injury.dark(); }

    // Packed RGB and ABGR both have green in the middle byte. Keep the pigment
    // after removing the optical glow. Physical lights behind the panes stay visible.
    static int unlit(int rgb) {
        return (rgb&0xff000000) | ((rgb&0xfc00fc)>>>2) | ((rgb&0x00f800)>>>3);
    }

    static void forget() {
        for (int i=0;i<channels.length;i++) channels[i]=new Channel();
    }

    private static StormLightShape aperture(StormPacket stage,StormLightShape beam) {
        // The stage and its optical snapshot are separate packets. Never flash an
        // injured beam during a reconnect or before the matching epoch arrives.
        int i=beam.mouth().eye;
        var channel=channels[i];
        var latest=channel.latest;
        if (latest==null || !stage.id().equals(latest.id()) || stage.epoch()!=latest.epoch()) return null;
        var mask=channel.injury;
        if (mask.dark()) return null;
        if (channel.applied!=mask || channel.source!=beam.mouth()) {
            channel.source=beam.mouth();
            channel.trimmed=channel.source.expose(mask);
            channel.applied=mask;
            if (meshes!=null && meshes[i]!=null) {
                meshes[i].close();
                meshes[i]=null;
            }
        }
        if (channel.source==channel.trimmed) return beam;
        return new StormLightShape(beam.modelView(),beam.length(),beam.aperture(),beam.spread(),
                beam.contact(),beam.power(),beam.phase(),beam.turns(),beam.boost(),channel.trimmed);
    }

    @SubscribeEvent public static void shaders(RegisterShadersEvent event) {
        var key=ResourceLocation.fromNamespaceAndPath("witherstorm","storm_light");
        release();
        shader=null;
        clips.reset();
        bridgeFailed=false;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),key,FORMAT),instance->{
                shader=instance;
                failed=false;
            });
        } catch (IOException | RuntimeException error) {
            failed=true;
            LogUtils.getLogger().warn("Using standard eye light until shader reload",error);
        }
    }

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { release(); }

    static void release() {
        lastRendered=Snapshot.EMPTY;
        for (var channel:channels) {
            channel.applied=null;
            channel.source=channel.trimmed=null;
        }
        var previous=meshes;
        var fallback=bridge;
        meshes=null;
        bridge=null;
        if (previous==null && fallback==null) return;
        Runnable task=()->{
            int remaining=0;
            if (previous!=null) for (var mesh:previous) if (mesh!=null) {
                mesh.close();
                if (!mesh.isInvalid()) remaining++;
            }
            if (fallback!=null) {
                fallback.close();
                if (!fallback.batch.isInvalid()) remaining++;
            }
            LogUtils.getLogger().debug("STORM_LIGHT_CLOSED custom={} stock={} remaining={}",
                    previous!=null,fallback!=null,remaining);
        };
        if (RenderSystem.isOnRenderThread()) task.run();
        else RenderSystem.recordRenderCall(task::run);
    }

    private static VertexBuffer upload(StormMouth mouth) {
        var buffer=new VertexBuffer(VertexBuffer.Usage.STATIC);
        try (var bytes=new ByteBufferBuilder(StormLightShape.vertices(mouth)*FORMAT.getVertexSize())) {
            var out=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,FORMAT);
            StormLightShape.bake(mouth,(x,y,t,layer,radius)->out.addVertex(x,y,t).setUv(layer,radius));
            buffer.bind();
            buffer.upload(out.buildOrThrow());
            return buffer;
        } catch (RuntimeException | Error failure) {
            buffer.close();
            throw failure;
        }
    }

    // Iris can omit unknown programs. Keep exactly one dynamic stock-format
    // batch for all three heads, without requesting extra colour attachments.
    private static final class Bridge implements AutoCloseable,StormLightRings.Sink {
        final StormLightRings rings=new StormLightRings();
        final StormHeart heart=new StormHeart();
        final StormLightSurface surface=new StormLightSurface();
        final Matrix4f identity=new Matrix4f();
        final ByteBufferBuilder scratch=new ByteBufferBuilder(3*(StormLightRings.MAX_VERTICES+StormHeart.MAX_VERTICES)*16);
        final VertexBuffer batch=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        final StormBulk writer=new StormBulk(8192);
        boolean bulk;
        boolean skipSurface;
        BufferBuilder output;
        boolean logged;

        @Override public void vertex(float x,float y,float z,int color) {
            if (bulk) writer.vertex(x,y,z,color);
            else output.addVertex(x,y,z).setColor(color);
        }

        void collect(StormLightShape beam,RenderLevelStageEvent event,float length,boolean pack,boolean bright) {
            if (output==null) {
                output=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
                bulk=writer.begin(output);
            }
            rings.ends=clips.ends;
            heart.ends=clips.filaments;
            if (pack) rings.draw(beam,event.getProjectionMatrix(),length,this);
            if (bright) heart.draw(beam,event.getProjectionMatrix(),length,this);
        }

        void submit(RenderLevelStageEvent event) {
            if (output==null) return;
            if (bulk) writer.end();
            var stock=GameRenderer.getPositionColorShader();
            if (stock==null) throw new IllegalStateException("Missing position_color shader");
            batch.bind();
            var data=output.build();
            if (data==null) { output=null; return; }
            batch.upload(data);
            output=null;
            batch.drawWithShader(identity,event.getProjectionMatrix(),stock);
            if (!logged && StormPipeline.basic()) {
                logged=true;
                LogUtils.getLogger().info("STORM_LIGHT_COMPAT shader={}",stock.getName());
            }
        }

        @Override public void close() {
            writer.close();
            batch.close();
            scratch.close();
        }
    }

    private static void prepareLight() {
        if (meshes==null) meshes=new VertexBuffer[3];
        float optics=switch (System.getProperty("witherstorm.optics","ORCHID")) {
            case "VIOLET" -> 0;
            case "UMBRA" -> 2;
            case "RIMLESS" -> 3;
            case "FULL" -> 4;
            default -> 1;
        };
        shader.safeGetUniform("Optics").set(optics);
    }

    // Called immediately after the opaque body. Keep its tested depth and never write glass depth.
    static void render(RenderLevelStageEvent event,StormPacket state,StormFrame view) {
        if (StormPipeline.shadow()) return;
        boolean pack=StormPipeline.basic() || shader==null || failed;
        var clientLevel=net.minecraft.client.Minecraft.getInstance().level;
        long gameTick=clientLevel==null?0:clientLevel.getGameTime();
        long frameSeq=++renderFrame;
        if (view.action()==null || (pack && bridgeFailed) || state.mode()==StormPacket.Mode.BIND
                || state.mode()==StormPacket.Mode.STOP) {
            lastRendered=new Snapshot(0,0,frameSeq,gameTick,0,0,0,0,0,0);
            return;
        }
        var camera=event.getCamera().getPosition();
        var origin=state.origin();
        try {
            boolean bright=!"BROAD".equals(System.getProperty("witherstorm.optics"));
            if ((pack || bright) && bridge==null) bridge=new Bridge();
            if (!pack) {
                prepareLight();
                shader.safeGetUniform("Bright").set(bright?1f:0f);
            }
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            // Align client tractor beam cones with MCSM lifecycle: idle/search/bite/hurt/discharge
            // keep eye glow on the body mesh only; cones ignite on active PULL/SWEEP lock or server beam.
            var pose=view.action();
            var cue=state.current(pose.clock());
            boolean beamBeat=!cue.discharge()
                    && (cue.beat()==StormScore.Beat.PULL || cue.beat()==StormScore.Beat.SWEEP);
            int drawnCount=0, drawnMask=0;
            float[] drawnPower=new float[3], drawnBoost=new float[3];
            for (int i=0;i<3;i++) {
                var headBeam=state.beam(i);
                boolean surge=headBeam!=null;
                if (!surge && !(beamBeat && cue.lead()==i && pose.head(i).power()>0)) continue;
                boolean paid=surge && headBeam.contact();
                double reach=StormLightShape.REACH/state.divisor();
                double segment=surge ? headBeam.length():reach;
                var light=StormLightShape.sample(view,i,segment,paid,state.divisor(),event.getModelViewMatrix(),
                        origin.getX()-camera.x,origin.getY()-camera.y,origin.getZ()-camera.z,surge);
                if (light!=null) light=aperture(state,light);
                if (light==null) continue;
                float length=(float)Math.max(reach,segment);
                if (!light.visible(event.getProjectionMatrix(),length)) continue;
                if (light.power()>0.05f) {
                    drawnCount++;
                    drawnMask|=1<<i;
                    drawnPower[i]=light.power();
                    drawnBoost[i]=light.boost();
                }
                clips.sample(net.minecraft.client.Minecraft.getInstance().level,camera,state,view,i,light,length);
                if (pack || bright) bridge.collect(light,event,length,pack,bright);
                if (pack) {
                    if (!bridge.skipSurface && StormPipeline.receiving() && !Boolean.getBoolean("witherstorm.noSpill")) {
                        try {
                            var level=net.minecraft.client.Minecraft.getInstance().level;
                            if (level!=null) bridge.surface.collect(level,view,state,event,i,light,bridge);
                        } catch (StormBulk.FailedBatch partial) {
                            throw partial;
                        } catch (RuntimeException unavailable) {
                            bridge.skipSurface=true;
                            LogUtils.getLogger().warn("Local incident light omitted until reload",unavailable);
                        }
                    }
                    continue;
                }
                var mesh=meshes[i];
                if (mesh==null) mesh=meshes[i]=upload(light.mouth());
                mesh.bind();
                float stop=light.length()/length;
                shader.safeGetUniform("RailStops").set(clips.ends);
                shader.safeGetUniform("Beam").set(length,light.aperture(),light.spread()/stop,paid?stop:-stop);
                shader.safeGetUniform("Flow").set(light.power(),light.phase(),light.turns(),light.boost());
                mesh.drawWithShader(light.modelView(),event.getProjectionMatrix(),shader);
            }
            if (pack || bright) bridge.submit(event);
            lastRendered=new Snapshot(drawnCount,drawnMask,frameSeq,gameTick,
                    drawnPower[0],drawnPower[1],drawnPower[2],drawnBoost[0],drawnBoost[1],drawnBoost[2]);
        } catch (StormBulk.FailedBatch partial) {
            release(); // Do not replay a partially written batch.
        } catch (RuntimeException error) {
            if (pack) bridgeFailed=true;
            else failed=true;
            release();
            LogUtils.getLogger().error(pack?"Standard light failed until reload":"Eye light switching to standard path",error);
        } finally {
            VertexBuffer.unbind();
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
        }
    }
}
