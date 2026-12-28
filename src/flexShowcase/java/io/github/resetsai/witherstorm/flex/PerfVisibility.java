package io.github.resetsai.witherstorm.flex;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.showcase.ShowcaseDirector;
import java.util.Arrays;
import java.util.HashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfVisibility {
    private static final HashSet<Object> stages=new HashSet<>();
    private static final long[] elapsed=new long[14];
    private static String label;
    private static int i,faces,draws;
    private static long prev;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase")) return;
        event.getDispatcher().register(Commands.literal("stormcost")
                .requires(src->src.hasPermission(2) && src.getPlayer()!=null
                        && src.getServer() instanceof IntegratedServer host && src.getLevel()==host.overworld()
                        && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
                        && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .then(Commands.argument("name",StringArgumentType.word()).executes(ctx->{
                    String name=StringArgumentType.getString(ctx,"name");
                    Minecraft.getInstance().execute(()->{
                        label=name;
                        StormView.reference=label.startsWith("Ref");
                        i=-4;
                        faces=draws=0;
                    });
                    return 1;
                })));
    }

    @SubscribeEvent public static void shadow(RenderLevelStageEvent e) {
        if (StormPipeline.shadowCasting() && GameRenderer.getPositionColorShader()!=null && stages.add(e.getStage()))
            LogUtils.getLogger().info("LIGHT_PASS stage={} camera={} shader={} model={} ortho={}",
                e.getStage(),e.getCamera().getPosition(),GameRenderer.getPositionColorShader().getName(),
                e.getModelViewMatrix(),e.getProjectionMatrix());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void ready(ClientTickEvent.Pre e) {
        if (label!=null) ShowcaseDirector.volumeReady=i==elapsed.length;
    }

    @SubscribeEvent public static void record(RenderFrameEvent.Pre e) {
        if (label==null || i>=elapsed.length) return;
        long now=System.nanoTime();
        if (i>=0) {
            elapsed[i]=now-prev;
            faces+=StormView.submitted;
            draws+=StormView.batches;
        }
        prev=now;
        if (++i!=elapsed.length) return;
        Arrays.sort(elapsed);
        LogUtils.getLogger().info("STORM_COST name={} pack={} n={} faces={} draws={} fps={} p50={} p95={}",
                label,StormPipeline.active(),i,faces/i,draws/i,(1.e9*i)/Arrays.stream(elapsed).sum(),
                elapsed[i/2]*1.e-6,elapsed[(int)(.95*i)]*1.e-6);
    }
}
