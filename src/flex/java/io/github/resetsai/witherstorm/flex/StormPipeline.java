package io.github.resetsai.witherstorm.flex;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.neoforged.fml.ModList;

/** Optional public Iris v0 API only. No private pipeline hooks and no settings writes. */
final class StormPipeline {
    private static volatile StormPipeline instance=new StormPipeline();
    private final boolean iris=ModList.get().isLoaded("iris");
    private final boolean sodium=ModList.get().isLoaded("sodium");
    private final StormBulk.Api writer=sodium && Boolean.getBoolean("witherstorm.bulk") ? new StormBulk.Api():null;
    static StormBulk.Api writer() { return instance.writer; }
    static boolean bulk() { var w=writer(); return w!=null && w.ready(); }
    private final String mode=System.getProperty("witherstorm.renderer","AUTO").toUpperCase(java.util.Locale.ROOT);
    private final int vertexLimit;
    private MethodHandle pack,shadow;
    private volatile boolean failed;
    private int last=-1;

    private StormPipeline() {
        vertexLimit=com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()
                ? org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS)
                : -1;
        if (!iris) return;
        try {
            var api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            var access=MethodHandles.publicLookup();
            var instance=access.findStatic(api,"getInstance",MethodType.methodType(api)).invoke();
            var check=MethodType.methodType(boolean.class);
            pack=access.findVirtual(api,"isShaderPackInUse",check).bindTo(instance);
            shadow=access.findVirtual(api,"isRenderingShadowPass",check).bindTo(instance);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) {
            com.mojang.logging.LogUtils.getLogger().warn("No Iris v0 status available. Skipping optional integration.",unavailable);
        }
    }

    private static boolean query(MethodHandle method,boolean fallback) {
        if (method==null) return fallback;
        try { return (boolean)method.invokeExact(); }
        catch (VirtualMachineError fatal) { throw fatal; }
        catch (Throwable unavailable) { return fallback; }
    }

    static void reload() { instance=new StormPipeline(); }

    static void fallback(Throwable cause) {
        var current=instance;
        if (!current.failed)
            com.mojang.logging.LogUtils.getLogger().warn("STORM_RENDER_FALLBACK until reload",cause);
        current.failed=true;
    }

    static boolean pack() { var p=instance; return p.iris && query(p.pack,true); }
    /** Only explicit success permits changing pack-local lighting. Missing API is not active. */
    static boolean active() { var p=instance; return p.iris && query(p.pack,false); }
    static boolean shadowCasting() { var p=instance; return p.iris && query(p.pack,false) && query(p.shadow,false); }
    static boolean receiving() { var p=instance; return p.iris && query(p.pack,false) && !query(p.shadow,true); }
    static boolean shadow() { var p=instance; return p.iris && query(p.shadow,false); }

    static boolean basic() {
        var p=instance;
        boolean active=pack();
        boolean basic=active || p.failed || p.mode.equals("STANDARD") || p.vertexLimit<916;
        int choice=(basic?1:0) | (active?2:0);
        if (p.last!=choice) {
            p.last=choice;
            var logger=com.mojang.logging.LogUtils.getLogger();
            logger.info("STORM_RENDER mode={} sodium={} iris={} activeOrUnknown={} vertexLimit={} path={} fallback={}",
                    p.mode,p.sodium,p.iris,active,p.vertexLimit,basic?"position_color":"authored",p.failed);
        }
        return basic;
    }
}
