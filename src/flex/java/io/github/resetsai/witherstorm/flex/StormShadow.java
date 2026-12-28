package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/** Scoped to the pack's own opaque orthographic solar pass. No world illumination writes. */
final class StormShadow {
    enum Range { OFF, NATIVE, CLAMP }
    static Range range=Range.CLAMP;
    static int submitted,draws;
    static boolean sliced;
    private static boolean failed;
    private static Range logged;
    static java.util.function.BiConsumer<io.github.resetsai.witherstorm.flex.motion.StormFrame,org.joml.Matrix4fc> inspect;

    static void reload() { failed=false; logged=null; }

    static void render(RenderLevelStageEvent event,Runnable scene) {
        if (range==Range.OFF || failed || !StormPipeline.shadowCasting()) return;
        var p=event.getProjectionMatrix();
        if (p.m03()!=0 || p.m13()!=0 || p.m23()!=0 || p.m33()!=1 || !(p.m22()<0)
                || !p.isFinite() || !event.getModelViewMatrix().isFinite()) return;
        boolean supported=GL.getCapabilities().OpenGL32;
        boolean entered=supported && GL11.glIsEnabled(GL32.GL_DEPTH_CLAMP);
        int func=GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        boolean normal=func==GL11.GL_LESS || func==GL11.GL_LEQUAL;

        boolean testing=GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean write=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        if (!write || testing && !normal) return;
        boolean clamp=range==Range.CLAMP && supported;
        submitted=draws=0;
        sliced=false;
        try {
            // Light rays stay parallel beyond the near plane. A rear-facing far cap at
            // depth 1 must not overwrite empty texels or transmit spurious color.
            if (!testing) RenderSystem.enableDepthTest();
            if (clamp && !entered) GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            if ((clamp || entered || !testing) && func!=GL11.GL_LESS) RenderSystem.depthFunc(GL11.GL_LESS);
            scene.run();
        } catch (RuntimeException error) {
            failed=true;
            LogUtils.getLogger().warn("STORM_SHADOW_DISABLED until shader reload",error);
        } finally {
            if ((clamp || entered || !testing) && func!=GL11.GL_LESS) RenderSystem.depthFunc(func);
            if (clamp && !entered) GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            if (!testing) RenderSystem.disableDepthTest();
        }
        if (!failed && logged!=range) {
            logged=range;
            LogUtils.getLogger().info("STORM_SHADOW mode={} clampIn={} clampOut={} funcIn={} funcOut={} faces={} draws={} depthIn={} depthOut={} writeIn={} writeOut={}",
                    range,entered,supported && GL11.glIsEnabled(GL32.GL_DEPTH_CLAMP),
                    func,GL11.glGetInteger(GL11.GL_DEPTH_FUNC),submitted,draws,testing,GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
                    write,GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        }
    }

    private StormShadow() {}
}
