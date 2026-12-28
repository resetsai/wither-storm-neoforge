package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.blaze3d.platform.GlUtil;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Test-only. Integrated server owns the sample, render thread contributes frame intervals. */
@EventBusSubscriber(modid="witherstorm", value=Dist.CLIENT)
public final class PerfHarness {
    private static final Logger LOG = LogUtils.getLogger();
    private static volatile PerfHarness current;

    private static boolean host(CommandSourceStack src) {
        var player = src.getPlayer();
        return src.hasPermission(2) && player != null && src.getServer() instanceof IntegratedServer server
                && server.isSingleplayerOwner(player.getGameProfile())
                && server.getWorldData().getLevelName().startsWith("Showcase-");
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        if (!Boolean.getBoolean("witherstorm.showcase") || Boolean.getBoolean("witherstorm.guest")) return;
        e.getDispatcher().register(literal("flexperf").requires(PerfHarness::host)
                .then(literal("start").then(argument("label", StringArgumentType.word()).executes(c -> {
                    var label = StringArgumentType.getString(c, "label");
                    if (current != null || Observers.trace != null || label.length() > 48) {
                        LOG.warn("FLEX_PERF rejected overlapping or invalid sample {}", label);
                        return 0;
                    }
                    current = new PerfHarness(c.getSource().getServer(), label);
                    LOG.info("FLEX_PERF_START phase={}", label);
                    return 1;
                })))
                .then(literal("stop").executes(c -> {
                    if (current == null) return 0;
                    current.stop = true;
                    return 1;
                })));
    }

    private final MinecraftServer server;
    private final String label;
    private final LongArrayList ticks = new LongArrayList(), frames = new LongArrayList();
    private final LinkedHashMap<UUID, Traffic> traffic = new LinkedHashMap<>();
    private boolean stop;
    private volatile long begin;
    private long pre, previousFrame, peakHeap;
    private int activeTicks, sendErrors, minBlocks = Integer.MAX_VALUE, maxBlocks;
    private int minPlayers = Integer.MAX_VALUE, maxPlayers;
    private double minYaw = 180, maxYaw = -180;
    private final int[] controls = new int[10];
    private int unknownControls, blockedTicks, unreadyTicks;
    private int minControls = Integer.MAX_VALUE, maxControls, minChunks = Integer.MAX_VALUE, maxChunks;
    private int minFrames = Integer.MAX_VALUE, maxFrames;
    private final Range wave = new Range(), tipX = new Range(), tipY = new Range(), tipZ = new Range();
    private String hardware = "no_render_frames";

    private PerfHarness(MinecraftServer server, String label) {
        this.server = server;
        this.label = label;
    }

    // Open and close at Pre boundaries, even when a command arrives in the middle of a tick.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void before(ServerTickEvent.Pre e) {
        var s = current;
        if (s == null || s.server != e.getServer()) return;
        long now = System.nanoTime();
        if (s.stop || s.ticks.size() >= 12000) {
            s.finish(now, s.stop ? "stop" : "limit");
            return;
        }
        if (s.begin == 0) {
            Observers.trace = s::sent;
            s.begin = now;
        }
        s.pre = now;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void after(ServerTickEvent.Post e) {
        var s = current;
        if (s == null || s.server != e.getServer() || s.begin == 0) return;
        s.ticks.add(System.nanoTime() - s.pre);
        var runtime = Runtime.getRuntime();
        s.peakHeap = Math.max(s.peakHeap, runtime.totalMemory() - runtime.freeMemory());
        int players = s.server.getPlayerCount();
        s.minPlayers = Math.min(s.minPlayers, players);
        s.maxPlayers = Math.max(s.maxPlayers, players);
        for (var player : s.server.getPlayerList().getPlayers()) s.account(player);
        var rig = FlexRig.find(s.server.overworld());
        s.measure(rig);
    }

    private static final class Range {
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;

        void add(double value) {
            low = Math.min(low, value);
            high = Math.max(high, value);
        }

        String text() {
            return low > high ? "NA" : String.format(Locale.ROOT, "%.4f..%.4f", low, high);
        }
    }

    /** Sample the accepted projection after the rig tick. Do not equate motor bodies with pose samples. */
    private void measure(FlexRig rig) {
        int blocks = 0, count = 0, chunks = 0;
        if (rig != null && rig.active()) {
            blocks = rig.projected().cells.occupied().size();
            activeTicks++;
            if (rig.obstacle() != null) blockedTicks++;
            count = rig.controlCount();
            if (rig.activation() instanceof GridLease lease && lease.ready()) chunks = lease.size();
            else unreadyTicks++;
            int samples = rig.pose().controls().size();
            minFrames = Math.min(minFrames, samples);
            maxFrames = Math.max(maxFrames, samples);
            double yaw = rig.pose().yaw();
            minYaw = Math.min(minYaw, yaw);
            maxYaw = Math.max(maxYaw, yaw);
            wave.add(rig.waveAmplitude());
            // Same rest-space point throughout. Root-relative coordinates remove whole-rig translation.
            var map = rig.projected().map;
            var tip = map.project(rig.arm() ? 44 : 12, .5, 3).subtract(map.project(0, .5, 3));
            tipX.add(tip.x);
            tipY.add(tip.y);
            tipZ.add(tip.z);
        }
        if (count == 0 || count == 3 || count == 5 || count == 9) controls[count]++;
        else unknownControls++;
        minControls = Math.min(minControls, count);
        maxControls = Math.max(maxControls, count);
        minChunks = Math.min(minChunks, chunks);
        maxChunks = Math.max(maxChunks, chunks);
        minBlocks = Math.min(minBlocks, blocks);
        maxBlocks = Math.max(maxBlocks, blocks);
    }

    @SubscribeEvent
    public static void shutdown(ServerStoppingEvent e) {
        var s = current;
        if (s != null && s.server == e.getServer()) s.finish(System.nanoTime(), "shutdown");
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre e) {
        var s = current;
        if (s != null && s.begin != 0) s.render(System.nanoTime());
    }

    private synchronized void render(long now) {
        if (current != this) return;
        if (previousFrame == 0) {
            var mc = Minecraft.getInstance();
            hardware = String.format(Locale.ROOT,
                    "cpu=\"%s\" renderer=\"%s\" size=%dx%d render=%d vsync=%s fpsCap=%d",
                    GlUtil.getCpuInfo(), GlUtil.getRenderer(), mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                    mc.options.getEffectiveRenderDistance(), mc.options.enableVsync().get(), mc.options.framerateLimit().get());
        } else if (frames.size() < 500000) frames.add(now - previousFrame);
        previousFrame = now;
    }

    private static final class Traffic {
        final String role;
        int packets, baselines, hidden;
        long bytes;

        Traffic(String role) { this.role = role; }
    }

    private Traffic account(ServerPlayer player) {
        return traffic.computeIfAbsent(player.getUUID(), id ->
                new Traffic(server.isSingleplayerOwner(player.getGameProfile()) ? "host" : "guest" + traffic.size()));
    }

    /** Logical payload only. The integrated connection itself may skip encoding entirely. */
    private void sent(ServerPlayer player, FramePacket packet) {
        var counter = account(player);
        var raw = Unpooled.buffer(256);
        try {
            FramePacket.CODEC.encode(new RegistryFriendlyByteBuf(raw, player.registryAccess()), packet);
            counter.bytes += raw.readableBytes();
            counter.packets++;
            if (packet.pose() == null) counter.hidden++;
            else if (packet.baseRevision() == -1) counter.baselines++;
        } catch (RuntimeException error) {
            if (++sendErrors == 1) LOG.warn("FLEX_PERF failed to size frame", error);
        } finally {
            raw.release();
        }
    }

    private static String timing(LongArrayList values) {
        if (values.isEmpty()) return "NA";
        long[] sorted = values.toLongArray();
        Arrays.sort(sorted);
        int n = sorted.length;
        return String.format(Locale.ROOT, "%.3f/%.3f/%.3f",
                sorted[(n*50-1)/100] / 1e6, sorted[(n*95-1)/100] / 1e6, sorted[(n*99-1)/100] / 1e6);
    }

    private synchronized void finish(long now, String reason) {
        current = null;
        Observers.trace = null;
        if (ticks.isEmpty()) {
            LOG.warn("FLEX_PERF phase={} reason={} no complete ticks", label, reason);
            return;
        }
        double seconds = (now - begin) / 1e9;
        var list = server.getPlayerList();
        LOG.info("FLEX_PERF_ENV phase={} {} processors={} heapLimitMiB={} view={} simulation={} java={}",
                label, hardware, Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory() >> 20,
                list.getViewDistance(), list.getSimulationDistance(), Runtime.version());
        LOG.info(String.format(Locale.ROOT, "FLEX_PERF phase=%s reason=%s seconds=%.3f ticks=%d tps=%.2f "
                + "tickMs=%s intervals=%d frameMs=%s capped=%s peakHeapMiB=%.2f players=%d..%d blocks=%d..%d "
                + "activeTicks=%d yaw=%s txErrors=%d", label, reason, seconds, ticks.size(), ticks.size()/seconds,
                timing(ticks), frames.size(), timing(frames), frames.size() == 500000, peakHeap/1048576.0,
                minPlayers, maxPlayers, minBlocks, maxBlocks, activeTicks,
                activeTicks == 0 ? "NA" : String.format(Locale.ROOT, "%.2f..%.2f", minYaw, maxYaw), sendErrors));
        LOG.info(String.format(Locale.ROOT, "FLEX_PERF_GEOMETRY phase=%s controls=%d..%d controls0=%d "
                + "controls3=%d controls5=%d controls9=%d unknownControls=%d poseSamples=%s chunks=%d..%d "
                + "unreadyTicks=%d blockedTicks=%d waveDeg=%s tipX=%s tipY=%s tipZ=%s tipSpanZ=%s",
                label, minControls, maxControls, controls[0], controls[3], controls[5], controls[9], unknownControls,
                activeTicks == 0 ? "NA" : minFrames + ".." + maxFrames, minChunks, maxChunks,
                unreadyTicks, blockedTicks, wave.text(), tipX.text(), tipY.text(), tipZ.text(),
                activeTicks == 0 ? "NA" : String.format(Locale.ROOT, "%.4f", tipZ.high-tipZ.low)));
        for (var tx : traffic.values()) {
            LOG.info(String.format(Locale.ROOT, "FLEX_PERF_TX phase=%s role=%s packets=%d baselines=%d "
                    + "hidden=%d bytes=%d bytesPerSec=%.2f", label, tx.role, tx.packets, tx.baselines,
                    tx.hidden, tx.bytes, tx.bytes/seconds));
        }
    }
}
