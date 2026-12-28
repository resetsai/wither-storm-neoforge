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
    private static long submitted,prepared,staticFaces,sun,camera,bulk,bytes;
    static String measuring() { return label!=null && i>=0 && i<elapsed.length?label:null; }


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
                        if (name.startsWith("Scan")) { PerfSolar.request(name.substring(4)); return; }
                        if (name.equals("Reload")) {
                            Minecraft.getInstance().reloadResourcePacks();
                            return;
                        }
                        if (name.equals("SunOFF") || name.equals("SunNATIVE") || name.equals("SunCLAMP")) {
                            StormShadow.range=StormShadow.Range.valueOf(name.substring(3));
                            StormShadow.reload();
                            return;
                        }
                        if (name.startsWith("Check")) {
                            preclamp=name.equals("CheckON");
                            logged=false;
                            return;
                        }
                        if (name.startsWith("Original")) {
                            StormShadow.range=StormShadow.Range.OFF;
                            StormBodyCompat.sharing=false;
                        } else if (name.startsWith("Twice") || name.startsWith("Reuse")) {
                            StormShadow.range=StormShadow.Range.CLAMP;
                            StormBodyCompat.sharing=name.startsWith("Reuse");
                        }
                        label=name;
                        submitted=prepared=staticFaces=sun=camera=bulk=bytes=0;
                        StormView.reference=label.startsWith("Ref");
                        i=-4;
                        faces=draws=0;
                    });
                    return 1;
                })));
    }

    private static boolean preclamp,was,logged,check;
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void set(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS || !StormPipeline.shadowCasting()) return;
        if (stages.add(StormShadow.range)) {
            LogUtils.getLogger().info("LIGHT_DEPTH range={} depth={} func={} write={} mask={} glDepthClamp={} glCull={} glBlend={}",
                    StormShadow.range,org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST),
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_FUNC),
                    org.lwjgl.opengl.GL11.glGetBoolean(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK),
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_WRITEMASK),
                    org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP),
                    org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE),
                    org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND));
        }
        if (!preclamp) return;
        was=org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        if (!was) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        check=true;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void clear(RenderLevelStageEvent e) {
        if (!check || e.getStage()!=RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) return;
        boolean preserved=org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        if (!was) org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        check=false;
        if (!logged || !preserved) LogUtils.getLogger().info("LIGHT_RESTORE enabledIn=true preserved={} before={} after={}",
                preserved,was,org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP));
        logged=true;
    }

    @SubscribeEvent public static void shadow(RenderLevelStageEvent e) {
        if (StormPipeline.shadowCasting() && stages.add(e.getStage()) && GameRenderer.getPositionColorShader()!=null)
            LogUtils.getLogger().info("LIGHT_PASS stage={} camera={} shader={} model={} ortho={}",
                e.getStage(),e.getCamera().getPosition(),GameRenderer.getPositionColorShader().getName(),
                e.getModelViewMatrix(),e.getProjectionMatrix());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void ready(ClientTickEvent.Pre e) {
        if (label!=null) ShowcaseDirector.volumeReady=i==elapsed.length;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void record(RenderFrameEvent.Pre e) {
        if (label==null || i>=elapsed.length) return;
        long now=System.nanoTime();
        if (i>=0) {
            elapsed[i]=now-prev;
            var stats=StormBodyCompat.stats;
            submitted+=stats.uploaded;
            prepared+=stats.reused;
            staticFaces+=stats.stationary;
            sun+=stats.shadow;
            camera+=stats.main;
            bulk+=stats.bulk;
            bytes=Math.max(bytes,stats.allocated);
            faces+=StormView.submitted;
            draws+=StormView.batches;
        }
        prev=now;
        if (++i!=elapsed.length) return;
        Arrays.sort(elapsed);
        LogUtils.getLogger().info("SUN_CACHE name={} n={} main={} sun={} static={} upload={} reused={} bulk={} reserved={}",
                label,i,camera/i,sun/i,staticFaces/i,submitted/i,prepared/i,bulk/i,bytes);
        LogUtils.getLogger().info("STORM_COST name={} pack={} n={} faces={} draws={} fps={} p50={} p95={}",
                label,StormPipeline.active(),i,faces/i,draws/i,(1.e9*i)/Arrays.stream(elapsed).sum(),
                elapsed[i/2]*1.e-6,elapsed[(int)(.95*i)]*1.e-6);
    }
}
