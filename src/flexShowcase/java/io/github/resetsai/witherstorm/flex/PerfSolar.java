package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.GZIPOutputStream;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Explicit showcase-only synchronous depth capture. Never mix these frames into timings. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfSolar {
    private static String requested;
    private static int[] viewport;
    private static int draw;
    private static float[] before;
    private static StormFrame pose;
    private static Matrix4f clip;
    private static long[] holes;

    static void request(String slot) {
        if (slot.matches("[A-Za-z0-9]{1,28}")) requested=slot;
    }

    private static float[] read() {
        int prior=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        if (prior!=draw) GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,draw);
        try {
            var a=new float[viewport[2]*viewport[3]];
            GL11.glReadPixels(viewport[0],viewport[1],viewport[2],viewport[3],
                    GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,a);
            return a;
        } finally {
            if (prior!=draw) GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,prior);
        }
    }

    private static int attachment;
    private static float[] depth(RenderLevelStageEvent e,boolean start) {
        // Iris applies the actual shadow FBO only inside ShaderInstance.apply/clear.
        // Match VertexBuffer.drawWithShader without issuing an extra draw.
        var shader=net.minecraft.client.renderer.GameRenderer.getPositionColorShader();
        if (shader==null) throw new IllegalStateException("Missing position/color program");
        shader.setDefaultUniforms(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,
                new Matrix4f(e.getModelViewMatrix()),new Matrix4f(e.getProjectionMatrix()),
                net.minecraft.client.Minecraft.getInstance().getWindow());
        int prior=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        shader.apply();
        try {
            int active=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            if (active==0) throw new IllegalStateException("No shadow framebuffer");
            int object=GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,
                    GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            int[] view=new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT,view);
            LogUtils.getLogger().info("SUN_FBO start={} prior={} draw={} depth={} w={} h={}",
                    start,prior,active,object,view[2],view[3]);
            if (object==0 || view[2]<16 || view[3]<16 || view[2]>2048 || view[3]>2048)
                throw new IllegalStateException("Unsupported depth target");
            if (start) { draw=active; attachment=object; viewport=view; }
            if (active!=draw || object!=attachment || !java.util.Arrays.equals(view,viewport))
                throw new IllegalStateException("Shadow target changed");
            return read();
        } finally {
            shader.clear();
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void pre(RenderLevelStageEvent e) {
        if (requested==null || e.getStage()!=RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS
                || !StormPipeline.shadowCasting()) return;
        try {
            before=depth(e,true);
            StormShadow.inspect=(frame,projection)->{
                pose=frame;
                clip=new Matrix4f(projection);
                holes=StormScarView.openings();
            };
        } catch (RuntimeException error) {
            LogUtils.getLogger().warn("SUN_PROBE failed {}",requested,error);
            requested=null;
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void post(RenderLevelStageEvent e) {
        if (before==null || e.getStage()!=RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) return;
        StormShadow.inspect=null;
        try {
            if (pose==null) throw new IllegalStateException("Stage is not ready");
            var after=depth(e,false);
            int changed=0,behind=0;
            for (int i=0;i<before.length;i++) {
                if (before[i]>after[i]) changed++;
                if (before[i]<after[i]) behind++;
            }
            Path root=Files.createDirectories(Path.of("storm-solar"));
            var path=root.resolve(requested+".sun");
            try (var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(
                        Files.newOutputStream(path,StandardOpenOption.CREATE_NEW))))) {
                out.writeInt(0x53554e32);
                out.writeInt(viewport[2]);
                out.writeInt(viewport[3]);
                out.writeBoolean(pose.action()!=null);
                out.writeBoolean(StormShadow.sliced);
                for (float f:clip.get(new float[16])) out.writeFloat(f);
                var knots=new float[StormRig.CAPACITY*16];
                for (int family=0;family<21;family++) {
                    pose.palette(family,knots);
                    for (float f:knots) out.writeFloat(f);
                }
                out.writeInt(holes.length);
                for (var p:holes) out.writeLong(p);
                for (float f:before) out.writeFloat(f);
                for (float f:after) out.writeFloat(f);
            }
            LogUtils.getLogger().info("SUN_PROBE name={} {}x{} changed={} behind={} animated={} holes={} slice={}",
                    requested,viewport[2],viewport[3],changed,behind,pose.action()!=null,holes.length,StormShadow.sliced);
        } catch (IOException|RuntimeException ex) {
            LogUtils.getLogger().warn("SUN_PROBE failed {}",requested,ex);
        } finally {
            requested=null;
            before=null;
            pose=null;
            holes=null;
            clip=null;
        }
    }

    private PerfSolar() {}
}
