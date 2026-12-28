package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.Util;

/** Immutable data only. No level, session or player information is shared between logical sides. */
final class StormAssets {
    private static volatile CompletableFuture<StormRig> model;
    private StormAssets() {}

    static synchronized CompletableFuture<StormRig> load() {
        if (model==null) model=CompletableFuture.supplyAsync(()->{
            long t=System.nanoTime();
            try {
                var design=StormDesign.bundled();
                var rig=new StormRig(design);
                LogUtils.getLogger().info("STORM_LOADED blocks={} boxes={} groups={} arms={} ms={}",
                        design.volume().blockCount(),design.volume().boxCount(),design.volume().groups().size(),
                        rig.arms().size(),(System.nanoTime()-t)/1000000);
                return rig;
            } catch (IOException | RuntimeException e) {
                LogUtils.getLogger().error("Cannot bind block volume",e);
                throw new CompletionException(e);
            }
        },Util.backgroundExecutor());
        return model;
    }
}
