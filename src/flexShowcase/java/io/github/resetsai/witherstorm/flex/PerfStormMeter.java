package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.blaze3d.platform.GlUtil;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Test-only integrated-server counters. No chunk lookup, tickets or server-side world changes. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfStormMeter {
    private static final Logger LOG=LogUtils.getLogger();
    private static final IdentityHashMap<ServerLevel,LongOpenHashSet> FULL=new IdentityHashMap<>();
    private static final boolean ENABLED=Boolean.getBoolean("witherstorm.showcase")
            && !Boolean.getBoolean("witherstorm.guest");
    private static volatile PerfStormMeter current;

    @SubscribeEvent public static void load(ChunkEvent.Load e) { count(e,true); }
    @SubscribeEvent public static void unload(ChunkEvent.Unload e) { count(e,false); }
    private static void count(ChunkEvent e,boolean add) {
        if (!ENABLED || !(e.getLevel() instanceof ServerLevel level) || !(e.getChunk() instanceof LevelChunk)) return;
        long key=e.getChunk().getPos().toLong();
        // Plot columns use LevelChunk too. Sable removal need not emit a matching vanilla unload.
        var sublevels=dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        if (sublevels!=null && sublevels.inBounds(e.getChunk().getPos().getMiddleBlockPosition(0))) return;
        var set=FULL.computeIfAbsent(level,l->new LongOpenHashSet());
        if (add) set.add(key); else set.remove(key);
    }
    @SubscribeEvent public static void closed(ServerStoppedEvent e) {
        FULL.clear();
        pending=null;
        current=null;
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!ENABLED) return;
        event.getDispatcher().register(literal("stormmeter").requires(src->src.hasPermission(2)
                && src.getPlayer()!=null && src.getServer() instanceof IntegratedServer host
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
                && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .then(argument("phase",StringArgumentType.word()).executes(c->{
                    var phase=StringArgumentType.getString(c,"phase");
                    if (phase.length()>40) return 0;
                    if (current!=null) current.end=true;
                    if (!phase.equals("stop")) pending=phase;
                    else pending=null;
                    return 1;
                })));
    }

    private static String pending;

    private static int forced(ServerLevel level) {
        var data=level.getDataStorage().get(ForcedChunksSavedData.factory(),ForcedChunksSavedData.FILE_ID);
        if (data==null) return 0;
        var blocks=data.getBlockForcedChunks();
        var entities=data.getEntityForcedChunks();
        if (blocks.isEmpty() && entities.isEmpty()) return data.getChunks().size();
        var chunks=new LongOpenHashSet(data.getChunks());
        for (LongSet set:blocks.getChunks().values()) chunks.addAll(set);
        for (LongSet set:blocks.getTickingChunks().values()) chunks.addAll(set);
        for (LongSet set:entities.getChunks().values()) chunks.addAll(set);
        for (LongSet set:entities.getTickingChunks().values()) chunks.addAll(set);
        return chunks.size();
    }

    private final String label;
    private final long begin;
    private final LongArrayList ticks=new LongArrayList(),frames=new LongArrayList();
    private final int[] min=new int[9],max=new int[9];
    private long previous,initial;
    private boolean end;
    private String hardware="no_frames";

    private PerfStormMeter(String label,long begin) {
        this.label=label;
        this.begin=begin;
        Arrays.fill(min,Integer.MAX_VALUE);
        Arrays.fill(max,-1);
        LOG.info("STORM_METER_START {}",label);
    }

    private void update(int k,int value) {
        min[k]=Math.min(min[k],value);
        max[k]=Math.max(max[k],value);
    }
    private void world(int k,ServerLevel level) {
        if (level==null) return;
        var set=FULL.get(level);
        update(k,set==null?0:set.size());
        update(k+1,level.getChunkSource().getLoadedChunksCount());
        update(k+2,forced(level));
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (current==null && pending==null) return;
        var server=e.getServer();
        long now=System.nanoTime();
        var sample=current;
        if (sample!=null) {
            var times=server.getTickTimesNanos();
            sample.ticks.add(times[server.getTickCount()%times.length]);
            sample.world(0,server.overworld());
            sample.world(3,server.getLevel(StormGenerator.KEY));
            sample.world(6,server.getLevel(Workshop.KEY));
            if (sample.end || sample.ticks.size()>=12000) sample.finish(now);
        }
        if (pending!=null) {
            current=new PerfStormMeter(pending,now);
            pending=null;
        }
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Pre e) {
        var s=current;
        if (s!=null) s.frame(System.nanoTime());
    }
    private synchronized void frame(long now) {
        if (current!=this || frames.size()>=500000) return;
        if (previous==0) {
            initial=now;
            var mc=Minecraft.getInstance();
            hardware=String.format(Locale.ROOT,"renderer=%s %dx%d view=%d sim=%d vsync=%s cap=%d processors=%d",
                    GlUtil.getRenderer(),mc.getWindow().getWidth(),mc.getWindow().getHeight(),
                    mc.options.getEffectiveRenderDistance(),mc.options.simulationDistance().get(),
                    mc.options.enableVsync().get(),mc.options.framerateLimit().get(),Runtime.getRuntime().availableProcessors());
        } else frames.add(now-previous);
        previous=now;
    }

    private static String timing(LongArrayList values) {
        if (values.isEmpty()) return "NA";
        long[] sorted=values.toLongArray();
        Arrays.sort(sorted);
        int n=sorted.length;
        return String.format(Locale.ROOT,"%.3f/%.3f/%.3f",sorted[(n-1)/2]/1e6,sorted[(n*95-1)/100]/1e6,sorted[n-1]/1e6);
    }
    private String range(int offset) {
        if (max[offset]<0) return "NA";
        return min[offset]==max[offset]?""+max[offset]:min[offset]+".."+max[offset];
    }
    private String info(int offset) { return range(offset)+"/"+range(offset+1)+"/"+range(offset+2); }

    private synchronized void finish(long now) {
        current=null;
        double seconds=(now-begin)/1e9;
        double fps=frames.isEmpty()?0:frames.size()*1e9/(previous-initial);
        LOG.info("STORM_METER {}",String.format(Locale.ROOT,
                "%s sec=%.3f ticks=%d tps=%.2f mspt=%s frames=%d fps=%.2f ms=%s overworld=%s body=%s workshop=%s %s",
                label,seconds,ticks.size(),ticks.size()/seconds,timing(ticks),frames.size(),fps,timing(frames),
                info(0),info(3),info(6),hardware));
    }
}
