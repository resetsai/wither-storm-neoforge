package io.github.resetsai.witherstorm.height;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.ShellBlocks;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Server-owned fixture. The only cross-thread state is a complete immutable sample of the four chunks. */
@EventBusSubscriber(modid = "witherstorm")
public final class ColumnProbe {
    private static final Logger LOG = LogUtils.getLogger();
    private static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("witherstorm", "height_probe"));
    private static final TicketType<ChunkPos> TICKET = TicketType.create("witherstorm_column",
            Comparator.comparingLong(ChunkPos::toLong));
    private static final int X = 48, Z = 32, LOW = -1500, END = 1500;
    private static final ChunkPos[] PLOT = {
            new ChunkPos(2, 1), new ChunkPos(3, 1), new ChunkPos(2, 2), new ChunkPos(3, 2)};
    private static final BlockPos CUT = new BlockPos(X, 0, Z + 1);
    private static ColumnProbe active;
    private static volatile Snapshot visible;

    /** Null before a successful scan, while changing the column and after release. */
    public static Snapshot current() { return visible; }

    public static final class Snapshot {
        private final byte[] cells;
        private final int plate, vein, node;

        private Snapshot(byte[] observed, int[] count) {
            cells = observed.clone();
            plate = count[1];
            vein = count[2];
            node = count[3];
        }

        /** Relative X/Z, absolute Y. 0 air/outside, 1 night plate, 2 crystal vein, 3 pulse node. */
        public int material(int dx, int y, int dz) {
            if (dx < -1 || dx > 1 || dz < -1 || dz > 1 || y < LOW || y >= END) return 0;
            return cells[index(dx, y, dz)];
        }

        public int blocks() { return plate + vein + node; }

        private boolean hole() { return material(0, 0, 1) == 0; }
    }

    private final ServerLevel level;
    private final LevelChunk[] chunks = new LevelChunk[PLOT.length];
    private final BlockState[] palette = {Blocks.AIR.defaultBlockState(), ShellBlocks.PLATE.get().defaultBlockState(),
            ShellBlocks.VEIN.get().defaultBlockState(), ShellBlocks.NODE.get().defaultBlockState()};
    private String action;
    private int tickets, age, nextY, slices;

    private ColumnProbe(ServerLevel level) {
        this.level = level;
    }

    private static boolean isolated(MinecraftServer server) {
        if (!server.isSingleplayer() || server.isPublished()) return false;
        String name = server.getWorldData().getLevelName();
        Path run = Path.of("").toAbsolutePath().normalize();
        return run.endsWith("flex-height") && name.matches("Showcase-[0-9a-f-]{36}")
                && server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                        .equals(run.resolve("saves").resolve(name));
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.heightProbe") || !Boolean.getBoolean("witherstorm.showcase")) return;
        var root = Commands.literal("columnprobe").requires(s -> s.hasPermission(2) && isolated(s.getServer()));
        for (String action : new String[]{"install", "verify", "cut", "patch", "release"})
            root.then(Commands.literal(action).executes(c -> begin(c.getSource().getServer(), action)));
        event.getDispatcher().register(root);
    }

    private static int begin(MinecraftServer server, String action) {
        var world = server.getLevel(KEY);
        if (!isolated(server) || world == null || world.getMinBuildHeight() != -2032
                || world.getMaxBuildHeight() != 2032 || (active != null && active.level != world)) {
            LOG.error("FLEX_COLUMN_FAIL action={} reason=wrong_world", action);
            return 0;
        }
        if ("release".equals(action)) {
            release(server, "command");
            return 1;
        }
        if (active == null) active = new ColumnProbe(world);
        if (active.action != null) {
            LOG.error("FLEX_COLUMN_FAIL action={} reason=busy", action);
            return 0;
        }
        visible = null;
        active.action = action;
        active.age = active.slices = 0;
        active.nextY = LOW;
        LOG.info("FLEX_COLUMN_BEGIN action={} x={} z={} y=-1500..1499", action, X, Z);
        return 1;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var test = active;
        if (test == null || event.getServer() != test.level.getServer()) return;
        if (event.getServer().isPublished()) {
            release(event.getServer(), "published");
            return;
        }
        if (test.action == null) return;
        try {
            test.step();
        } catch (RuntimeException failure) {
            LOG.error("FLEX_COLUMN_FAIL action={} ticks={}", test.action, test.age, failure);
            test.action = null;
            release(event.getServer(), "failure");
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player.serverLevel().getServer(), "logout");
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        release(event.getServer(), "stop");
    }

    private static void release(MinecraftServer server, String reason) {
        var test = active;
        if (test == null || test.level.getServer() != server) return;
        visible = null;
        active = null;
        if (test.action != null) LOG.error("FLEX_COLUMN_FAIL action={} reason=interrupted", test.action);
        while (test.tickets > 0) {
            var pos = PLOT[--test.tickets];
            test.level.getChunkSource().removeRegionTicket(TICKET, pos, 2, pos);
        }
        LOG.info("FLEX_COLUMN_RELEASE reason={} tickets=0", reason);
    }

    private void step() {
        if (++age > 1200) throw new IllegalStateException("column probe timeout");
        var source = level.getChunkSource();
        // Non-persistent level-31 tickets, unique to this probe. Never take over /forceload tickets.
        while (tickets < PLOT.length) {
            var pos = PLOT[tickets];
            source.addRegionTicket(TICKET, pos, 2, pos);
            tickets++;
        }
        for (int i = 0; i < PLOT.length; i++) {
            var pos = PLOT[i];
            chunks[i] = source.getChunkNow(pos.x, pos.z);
            if (chunks[i] == null || !level.isPositionEntityTicking(pos.getBlockAt(0, 0, 0))) return;
        }

        if ("install".equals(action)) {
            if (nextY == LOW) scan(true);
            if (!writeSlice()) return;
        } else if ("cut".equals(action) || "patch".equals(action)) {
            boolean cutting = "cut".equals(action);
            if (scan(false).hole() == cutting) throw new IllegalStateException("unexpected edit state");
            int original = pattern(0, 0, 1);
            change(CUT, cutting ? original : 0, cutting ? 0 : original);
        }
        Snapshot sample = scan(false);
        if (!"verify".equals(action) && sample.hole() != "cut".equals(action))
            throw new IllegalStateException("unexpected hole after " + action);
        visible = sample;
        LOG.info("FLEX_COLUMN_OK action={} blocks={} plate={} vein={} node={} hole={} tickets={} ticks={} "
                        + "slices={} hash={}", action, sample.blocks(), sample.plate, sample.vein, sample.node,
                sample.hole(), tickets, age, slices, Integer.toUnsignedString(Arrays.hashCode(sample.cells), 16));
        action = null;
    }

    /** At most 48 rings per tick. Yield after roughly 8 ms, at a complete ring boundary. */
    private boolean writeSlice() {
        slices++;
        int stop = Math.min(END, nextY + 48);
        long deadline = System.nanoTime() + 8_000_000L;
        do {
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                change(new BlockPos(X + dx, nextY, Z + dz), 0, pattern(dx, nextY, dz));
            }
            nextY++;
        } while (nextY < stop && System.nanoTime() < deadline);
        return nextY == END;
    }

    private void change(BlockPos pos, int from, int to) {
        if (level.getBlockState(pos) != palette[from] || !level.setBlockAndUpdate(pos, palette[to]))
            throw new IllegalStateException("unexpected block or denied write at " + pos);
    }

    /** Capture storage, never the pattern. Validate every cell including the 3,000 air cells. */
    private Snapshot scan(boolean requireEmpty) {
        var observed = new byte[(END - LOW) * 9];
        int[] counts = new int[palette.length];
        var pos = new BlockPos.MutableBlockPos();
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var chunk = chunks[(dx < 0 ? 0 : 1) + (dz < 0 ? 0 : 2)];
            for (int y = LOW; y < END; y++) {
                var state = chunk.getBlockState(pos.set(X + dx, y, Z + dz));
                int actual = 0;
                while (actual < palette.length && palette[actual] != state) actual++;
                int expected = requireEmpty ? 0 : pattern(dx, y, dz);
                if (actual != expected && !(actual == 0 && pos.equals(CUT)))
                    throw new IllegalStateException("unexpected column material at " + pos);
                observed[index(dx, y, dz)] = (byte)actual;
                counts[actual]++;
            }
        }
        return new Snapshot(observed, counts);
    }

    private static int index(int dx, int y, int dz) {
        return (y - LOW) * 9 + (dz + 1) * 3 + dx + 1;
    }

    private static int pattern(int dx, int y, int dz) {
        if (dx == 0 && dz == 0) return 0;
        // Walk clockwise around the eight perimeter cells. The vein advances one cell every two layers.
        int slot = dz == -1 ? dx + 1 : dx == 1 ? dz + 3 : dz == 1 ? 5 - dx : 7;
        if (Math.floorMod(y, 32) == 16 && slot % 4 == (Math.floorDiv(y, 32) & 1) * 2 + 1) return 3;
        return slot == Math.floorMod(Math.floorDiv(y, 2), 8) ? 2 : 1;
    }
}
