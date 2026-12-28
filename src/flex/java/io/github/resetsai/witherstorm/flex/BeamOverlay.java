package io.github.resetsai.witherstorm.flex;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class BeamOverlay {
    private BeamOverlay() {}

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { BeamLink.SCREEN.clear(); }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) BeamLink.SCREEN.clear();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        BeamLink.SCREEN.tick(Replica.get(Minecraft.getInstance().level));
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var level=Minecraft.getInstance().level;
        if (level==null) return;
        double partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var s=BeamLink.SCREEN.sample(Replica.get(level),partial);
        if (s==null) return;
        var phase=switch (s.kind()) {
            case WARMUP -> BeamRenderer.Phase.WARMUP;
            case FIRING -> BeamRenderer.Phase.FIRING;
            case DECAY -> BeamRenderer.Phase.DECAY;
            case OFF -> throw new IllegalStateException("Hidden beam");
        };
        BeamRenderer.draw(event,s.start(),s.end(),s.intensity(),phase,
                level.getGameTime()+partial,s.seed(),s.phaseTicks());
    }
}
