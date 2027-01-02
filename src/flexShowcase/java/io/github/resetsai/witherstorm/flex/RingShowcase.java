package io.github.resetsai.witherstorm.flex;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

/**
 * Development-only showcase helper for Phase D ring-flow visual & video verification.
 * Compiled only under {@code -Pflex -Pshowcase}; never packaged into release jars.
 * Dispatches genuine {@link FlowPacket} frames over the live NeoForge channel so
 * codec, {@link FlowReplica}, {@link FlowRenderer}, and {@link StormShadow} run end-to-end.
 */
@EventBusSubscriber(modid = "witherstorm")
public final class RingShowcase {
    private static final Logger LOG = LogUtils.getLogger();
    private static final UUID DEMO_STAGE = UUID.fromString("3b0f5b4a-9b90-4a8e-a12c-7e83a159f001");
    private static final int[] NATURAL_PALETTES = {
            FlowPath.PALETTE_GRASS,
            FlowPath.PALETTE_DIRT,
            FlowPath.PALETTE_STONE,
            FlowPath.PALETTE_COBBLESTONE,
            FlowPath.PALETTE_ANDESITE,
            FlowPath.PALETTE_DEEPSLATE,
            FlowPath.PALETTE_OAK_LOG,
            FlowPath.PALETTE_SAND,
            FlowPath.PALETTE_GRAVEL,
    };

    private static UUID activeStage = DEMO_STAGE;
    private static boolean active;
    private static long serial;
    private static long revision;
    private static long tick;
    private static Vec3 center = Vec3.ZERO;
    private static double radius = 93.75;
    private static List<FlowPath.Unit> repairRoster = List.of();

    private RingShowcase() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("ringv3")
                        .then(Commands.literal("seed")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, FlowPacket.LIMIT))
                                        .then(Commands.argument("mode", StringArgumentType.word())
                                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(12.0, 4096.0))
                                                                                .executes(ctx -> seed(
                                                                                        ctx.getSource(),
                                                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                                                        StringArgumentType.getString(ctx, "mode"),
                                                                                        new Vec3(
                                                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                                                DoubleArgumentType.getDouble(ctx, "y"),
                                                                                                DoubleArgumentType.getDouble(ctx, "z")),
                                                                                        DoubleArgumentType.getDouble(ctx, "radius"))))))))))
                        .then(Commands.literal("seed-live")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, FlowPacket.LIMIT))
                                        .then(Commands.argument("mode", StringArgumentType.word())
                                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(12.0, 4096.0))
                                                                                .executes(ctx -> seedLive(
                                                                                        ctx.getSource(),
                                                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                                                        StringArgumentType.getString(ctx, "mode"),
                                                                                        new Vec3(
                                                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                                                DoubleArgumentType.getDouble(ctx, "y"),
                                                                                                DoubleArgumentType.getDouble(ctx, "z")),
                                                                                        DoubleArgumentType.getDouble(ctx, "radius"))))))))))
                        .then(Commands.literal("wake")
                                .executes(ctx -> wakeStatus(ctx.getSource())))
                        .then(Commands.literal("clear")
                                .executes(ctx -> clear(ctx.getSource()))));
    }

    private static int seedLive(net.minecraft.commands.CommandSourceStack src, int count, String mode, Vec3 anchor, double r) {
        UUID live = StormStage.liveId(src.getServer().overworld());
        if (live == null) {
            src.sendFailure(Component.literal("No LIVE StormStage found for ringv3 seed-live"));
            return 0;
        }
        return seedFor(src, live, count, mode, anchor, r);
    }

    private static int wakeStatus(net.minecraft.commands.CommandSourceStack src) {
        long wt = FlowReplica.lastWakeTick;
        int caps = FlowReplica.lastWakeCapsules;
        int disp = FlowReplica.lastWakeDisplaced;
        LOG.info("R4_1_SHOWCASE_WAKE stage={} tick={} capsules={} displacedUnits={}", activeStage, wt, caps, disp);
        src.sendSuccess(() -> Component.literal("R4_1_SHOWCASE_WAKE capsules=" + caps + " displacedUnits=" + disp), false);
        return disp;
    }

    private static int seed(net.minecraft.commands.CommandSourceStack src, int count, String mode, Vec3 anchor, double r) {
        return seedFor(src, DEMO_STAGE, count, mode, anchor, r);
    }

    private static int seedFor(net.minecraft.commands.CommandSourceStack src, UUID stageId, int count, String mode, Vec3 anchor, double r) {
        long now = Math.max(40_000L, src.getLevel().getGameTime());
        if (active) {
            serial++;
            PacketDistributor.sendToAllPlayers(FlowPacket.hide(activeStage, serial, now));
        }
        List<FlowPath.Unit> units = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = new UUID(0x52494E4756330000L ^ (i * 0x9E3779B97F4A7C15L), 0x1000000000000000L | i);
            int layer = FlowPath.layer(id);
            int phase = FlowPath.PHASE_ORBIT;
            int palette = NATURAL_PALETTES[Math.floorMod(i, NATURAL_PALETTES.length)];
            int bias = Math.floorMod(i * 5, 16);

            if ("combat".equalsIgnoreCase(mode)) {
                if (layer <= 1 && (i % 5 == 0)) {
                    phase = (i % 10 == 0) ? FlowPath.PHASE_DEBRIS_EJECT : FlowPath.PHASE_REPAIR_DIRECT;
                    palette = FlowPath.PALETTE_STORM;
                    bias = 0;
                }
            } else if ("overcap".equalsIgnoreCase(mode)) {
                if (i % 4 == 0) {
                    phase = FlowPath.PHASE_OVERCAP_SHRED;
                    palette = FlowPath.PALETTE_STONE;
                    bias = 15;
                }
            } else if ("repair".equalsIgnoreCase(mode)) {
                if (i % 4 == 0) {
                    phase = (i % 12 == 0) ? FlowPath.PHASE_LINED_DEFLECT
                            : (i % 8 == 0) ? FlowPath.PHASE_REPAIR_RECALL : FlowPath.PHASE_REPAIR_DIRECT;
                    palette = FlowPath.PALETTE_STORM;
                    bias = 0;
                }
            } else if ("steady".equalsIgnoreCase(mode)) {
                if (layer <= 1 && (i % 3 == 0)) {
                    palette = FlowPath.PALETTE_STORM;
                }
            }

            short visual = FlowPath.packVisual(phase, palette, bias);
            double ang = (i * 2.399963229728653) % (2.0 * Math.PI);
            Vec3 source = anchor.add(Math.cos(ang) * Math.min(24.0, r * 0.2), -Math.min(18.0, r * 0.25), Math.sin(ang) * Math.min(24.0, r * 0.2));
            FlowPath.Unit probe = new FlowPath.Unit(id, 0L, source, anchor, null, visual);
            int enter = FlowPath.ingress(probe, anchor, r);
            long born = Math.max(0L, now - enter - 300L - (i % 600));
            FlowPath.Target target = null;
            if ("repair".equalsIgnoreCase(mode) && (i % 4 == 0)) {
                boolean deflect = phase == FlowPath.PHASE_LINED_DEFLECT;
                int spreadX = (i % 5 - 2) * 3;
                int spreadY = ((i / 5) % 4 - 1) * 3;
                BlockPos tgtPos = BlockPos.containing(anchor.x + spreadX, anchor.y + spreadY, anchor.z + (deflect ? 6 : 2));
                long launch = now - ((i * 3L) % 60L);
                target = new FlowPath.Target(tgtPos, launch, 72, Direction.SOUTH,
                        deflect ? FlowPath.Target.MODE_DEFLECT : FlowPath.Target.MODE_REPAIR);
            }
            units.add(new FlowPath.Unit(id, born, source, anchor, null, visual, target));
        }

        serial++;
        revision = serial;
        tick = now;
        center = anchor;
        radius = r;
        repairRoster = "repair".equalsIgnoreCase(mode) ? new ArrayList<>(units) : List.of();
        activeStage = stageId;
        active = true;

        FlowPacket packet = new FlowPacket(activeStage, serial, tick, -1, revision, center, radius, units, List.of());
        PacketDistributor.sendToAllPlayers(packet);
        LOG.info("RING_SHOWCASE_SEED mode={} count={} center={} radius={} serial={}", mode, count, anchor, r, serial);
        src.sendSuccess(() -> Component.literal("ringv3 seeded " + count + " (" + mode + ")"), false);
        return count;
    }

    private static int clear(net.minecraft.commands.CommandSourceStack src) {
        if (active) {
            serial++;
            tick++;
            PacketDistributor.sendToAllPlayers(FlowPacket.hide(activeStage, serial, tick));
            active = false;
            repairRoster = List.of();
        }
        src.sendSuccess(() -> Component.literal("ringv3 cleared"), false);
        return 1;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!active) return;
        serial++;
        tick++;
        List<FlowPath.Unit> refreshed = List.of();
        if (!repairRoster.isEmpty()) {
            List<FlowPath.Unit> batch = null;
            for (int i = 0; i < repairRoster.size(); i++) {
                FlowPath.Unit u = repairRoster.get(i);
                FlowPath.Target t = u.target();
                if (t != null && tick >= t.launchTick() + t.duration()) {
                    FlowPath.Target nextT = new FlowPath.Target(t.pos(), tick, t.duration(), t.face(), t.mode());
                    FlowPath.Unit nextU = new FlowPath.Unit(u.id(), u.born(), u.source(), u.origin(), u.peel(), u.visual(), nextT);
                    repairRoster.set(i, nextU);
                    if (batch == null) batch = new ArrayList<>();
                    batch.add(nextU);
                }
            }
            if (batch != null) refreshed = batch;
        }
        long base = revision;
        if (!refreshed.isEmpty()) revision = serial;
        FlowPacket frame = new FlowPacket(activeStage, serial, tick, base, revision, center, radius,
                List.of(), List.of(), refreshed);
        PacketDistributor.sendToAllPlayers(frame);
    }
}
