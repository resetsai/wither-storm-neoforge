package io.github.resetsai.witherstorm.flex;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** Separate game-tick catch-up from real time spent without an accepted server frame. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormFrameClock {
    @SubscribeEvent
    public static void completed(RenderFrameEvent.Post event) {
        StormSupport.frameBoundary();
    }
    private StormFrameClock() {}
}
