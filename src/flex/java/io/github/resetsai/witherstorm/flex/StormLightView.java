package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import java.io.IOException;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Visualizes only the authorized segment, using the same eye and accepted frame as StormView. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormLightView {
    private static final VertexFormat FORMAT=DefaultVertexFormat.POSITION_TEX;
    private static ShaderInstance shader;
    private static VertexBuffer mesh;
    private static boolean failed;
    private StormLightView() {}

    @SubscribeEvent public static void shaders(RegisterShadersEvent event) throws IOException {
        var key=ResourceLocation.fromNamespaceAndPath("witherstorm","storm_light");
        event.registerShader(new ShaderInstance(event.getResourceProvider(),key,FORMAT),instance->{
            release();
            shader=instance;
            failed=false;
        });
    }

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { release(); }

    private static void release() {
        var previous=mesh;
        mesh=null;
        if (previous==null) return;
        if (RenderSystem.isOnRenderThread()) previous.close();
        else RenderSystem.recordRenderCall(previous::close);
    }

    private static VertexBuffer upload() {
        var buffer=new VertexBuffer(VertexBuffer.Usage.STATIC);
        try (var bytes=new ByteBufferBuilder(StormLightShape.VERTICES*FORMAT.getVertexSize())) {
            var out=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,FORMAT);
            StormLightShape.bake((x,y,t,layer,radius)->out.addVertex(x,y,t).setUv(layer,radius));
            buffer.bind();
            buffer.upload(out.buildOrThrow());
            return buffer;
        } catch (RuntimeException | Error failure) {
            buffer.close();
            throw failure;
        }
    }

    // Called immediately after the opaque body. Keep its tested depth and never write glass depth.
    static void render(RenderLevelStageEvent event,StormPacket state,StormFrame view) {
        var beam=state.beam();
        if (beam==null || shader==null || failed) return;
        var camera=event.getCamera().getPosition();
        var origin=state.origin();
        var light=StormLightShape.sample(view,beam.head(),beam.length(),beam.contact(),state.divisor(),
                event.getModelViewMatrix(),origin.getX()-camera.x,origin.getY()-camera.y,origin.getZ()-camera.z);
        if (light==null) return;
        try {
            if (mesh==null) mesh=upload();
            shader.safeGetUniform("Beam").set(light.length(),light.aperture(),light.spread(),light.contact()?1f:0f);
            shader.safeGetUniform("Flow").set(light.power(),light.phase(),light.turns(),(float)beam.head());
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            mesh.bind();
            mesh.drawWithShader(light.modelView(),event.getProjectionMatrix(),shader);
        } catch (RuntimeException error) {
            failed=true;
            release();
            LogUtils.getLogger().error("Eye light disabled until the next shader reload",error);
        } finally {
            VertexBuffer.unbind();
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
        }
    }
}
