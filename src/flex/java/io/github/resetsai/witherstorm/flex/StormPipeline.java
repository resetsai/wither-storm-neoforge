package io.github.resetsai.witherstorm.flex;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.neoforged.fml.ModList;

/** Optional public Iris v0 API only. No private pipeline hooks and no settings writes. */
final class StormPipeline {
    private static final StormPipeline INSTANCE=new StormPipeline();
    private final boolean iris=ModList.get().isLoaded("iris");
    private MethodHandle pack,shadow;

    private StormPipeline() {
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

    static boolean pack() { return INSTANCE.iris && query(INSTANCE.pack,true); }
    static boolean shadow() { return INSTANCE.iris && query(INSTANCE.shadow,false); }
}
