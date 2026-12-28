package io.github.resetsai.witherstorm.height;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.ShellBlocks;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Server-owned fixture. ColumnLink takes material windows from an immutable sample on the server thread. */
@EventBusSubscriber(modid = "witherstorm")
public final class ColumnProbe {
    private static final Logger LOG = LogUtils.getLogger();
    private static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("witherstorm", "height_probe"));
    private static final TicketType<ChunkPos> TICKET = TicketType.create("witherstorm_column",
            Comparator.comparingLong(ChunkPos::toLong));
    private static final int X = 48, Z = 32, LOW = -1500, END = 1500;
    // Align with ColumnPages, not vanilla section Y. Slice 0 starts at -1500, not -1504.
    private static final int STEP = 16, STRIDE = STEP*9, PARTS = (END-LOW+STEP-1)/STEP;
    private static final ChunkPos[] PLOT = {
            new ChunkPos(2, 1), new ChunkPos(3, 1), new ChunkPos(2, 2), new ChunkPos(3, 2)};
    private static final BlockPos CUT = new BlockPos(X, 0, Z + 1);
    private static ColumnProbe active;
    private static Snapshot visible;

    /** Null while the baseline is unavailable, including chunk replacement. */
    public static Snapshot current() { return visible; }
    public static boolean recovering() { return active!=null && visible==null; }

    /** Immutable outer table and immutable, shared 16-ring arrays. */
    public static final class Snapshot {
        private final byte[][] cells;
        private final int[] count;
        private final int hash;

        private Snapshot(byte[][] cells, int[] count, int hash) {
            this.cells = cells;
            this.count = count;
            this.hash = hash;
        }

        public boolean shared(Snapshot old, int i) { return old!=null && old.cells[i]==cells[i]; }

        /** Relative X/Z, absolute Y. 0 air/outside, 1 plate, 2 vein, 3 node, 4 stone. */
        public int material(int dx, int y, int dz) {
            if (dx < -1 || dx > 1 || dz < -1 || dz > 1 || y < LOW || y >= END) return 0;
            int k = (y-LOW)*9 + (dz+1)*3 + dx+1;
            return cells[k/STRIDE][k%STRIDE];
        }

        public int blocks() { return (END-LOW)*9 - count[0]; }

        private boolean hole() { return material(0, 0, 1) == 0; }
    }

    private final BitSet dirty = new BitSet(PARTS);
    private int clock, cursor, audits, quiet, fullReads;
    private boolean evicting;

    private final ServerLevel level;
    private final LevelChunk[] chunks = new LevelChunk[PLOT.length];
    private final BlockState[] palette = {Blocks.AIR.defaultBlockState(), ShellBlocks.PLATE.get().defaultBlockState(),
            ShellBlocks.VEIN.get().defaultBlockState(), ShellBlocks.NODE.get().defaultBlockState(), Blocks.STONE.defaultBlockState()};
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
        for (String action : new String[]{"install", "verify", "cut", "patch", "release", "silent", "evict"})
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
        // Diagnostic controls. One real edit without neighbour notices, or genuine chunk eviction.
        if ("silent".equals(action)) {
            if (visible==null || visible.hole() || !active.dirty.isEmpty()) return 0;
            if (!world.setBlock(CUT,active.palette[0],Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return 0;
            LOG.info("COLUMN_SILENT clock={} marked={}",active.clock,active.dirty.get(-LOW/STEP));
            return 1;
        }
        if ("evict".equals(action)) {
            if (visible==null) return 0;
            active.unpin();
            active.evicting = true;
            active.age = 0;
            return 1;
        }
        if ("install".equals(action) || "verify".equals(action)) visible = null;
        active.action = action;
        active.age = active.slices = 0;
        active.nextY = LOW;
        LOG.info("FLEX_COLUMN_BEGIN action={} x={} z={} y=-1500..1499", action, X, Z);
        return 1;
    }

    @SubscribeEvent
    public static void neighbour(BlockEvent.NeighborNotifyEvent e) {
        var test = active;
        if (test==null || e.getLevel()!=test.level || visible==null) return;
        var p = e.getPos();
        int y = p.getY()-LOW;
        if (y>=0 && y<END-LOW && Math.abs(p.getX()-X)<=1 && Math.abs(p.getZ()-Z)<=1)
            test.dirty.set(y/STEP);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var test = active;
        if (test == null || event.getServer() != test.level.getServer()) return;
        if (event.getServer().isPublished()) {
            release(event.getServer(), "published");
            return;
        }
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
        test.unpin();
        LOG.info("COLUMN_WATCH_END slices=0 dirty={} fullReads={} auditReads={} quiet={} ticks={}",
                test.dirty.cardinality(),test.fullReads,test.audits,test.quiet,test.clock);
        LOG.info("FLEX_COLUMN_RELEASE reason={} tickets=0", reason);
    }

    private void unpin() {
        visible = null;
        dirty.clear();
        Arrays.fill(chunks,null);
        while (tickets > 0) {
            var pos = PLOT[--tickets];
            level.getChunkSource().removeRegionTicket(TICKET, pos, 2, pos);
        }
    }

    private void step() {
        var source = level.getChunkSource();
        if ((action!=null || visible==null) && ++age > 1200) throw new IllegalStateException("column probe timeout");
        if (evicting) {
            for (var c : PLOT) if (source.getChunkNow(c.x,c.z)!=null) return;
            LOG.info("COLUMN_EVICT loaded=0 tickets={} ticks={}",tickets,age);
            evicting = false;
        }
        // Non-persistent level-31 tickets, unique to this probe. Never take over /forceload tickets.
        while (tickets < PLOT.length) {
            var pos = PLOT[tickets];
            source.addRegionTicket(TICKET, pos, 2, pos);
            tickets++;
        }
        for (int i = 0; i < PLOT.length; i++) {
            var pos = PLOT[i];
            var chunk = source.getChunkNow(pos.x,pos.z);
            boolean ready = chunk!=null && level.isPositionEntityTicking(pos.getBlockAt(0,0,0));
            if (visible!=null && (!ready || chunks[i]!=chunk)) {
                visible = null;
                dirty.clear();
                age = 0;
                Arrays.fill(chunks,null);
                return;
            }
            if (!ready) return;
            chunks[i] = chunk;
        }
        if (action==null) {
            if (visible==null) baseline(false);
            else refresh(null);
            return;
        }
        if ("install".equals(action)) {
            if (nextY == LOW) scan(true,true);
            if (!writeSlice()) return;
            baseline(true);
        } else if ("verify".equals(action)) {
            baseline(true);
        } else {
            if (visible==null) baseline(true);
            boolean cutting = "cut".equals(action);
            int original = pattern(0, 0, 1);
            change(CUT, cutting ? original : 0, cutting ? 0 : original);
            dirty.set(-LOW/STEP);
            refresh(action);
        }
        var sample = visible;
        if (!"verify".equals(action) && sample.hole() != "cut".equals(action))
            throw new IllegalStateException("unexpected hole after " + action);
        LOG.info("FLEX_COLUMN_OK action={} blocks={} plate={} vein={} node={} hole={} tickets={} ticks={} "
                        + "slices={} hash={}", action, sample.blocks(), sample.count[1], sample.count[2], sample.count[3],
                sample.hole(), tickets, age, slices, Integer.toUnsignedString(sample.hash,16));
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

    private void baseline(boolean strict) {
        visible = scan(false,strict);
        dirty.clear();
        LOG.info("COLUMN_BASELINE clock={} reads={} slices={} strict={} hash={}",clock,(END-LOW)*9,
                PARTS,strict,Integer.toUnsignedString(visible.hash,16));
    }

    private Snapshot scan(boolean empty,boolean strict) {
        var cells = new byte[PARTS][];
        int[] counts = new int[palette.length];
        int hash = 1;
        for (int i = 0; i < PARTS; i++) {
            cells[i] = read(i,empty,strict);
            fullReads += cells[i].length;
            for (byte value : cells[i]) {
                counts[value]++;
                hash = 31*hash + value;
            }
        }
        return new Snapshot(cells,counts,hash);
    }

    private byte[] read(int i, boolean empty, boolean strict) {
        int start = LOW+i*STEP, stop = Math.min(start+STEP,END);
        var cells = new byte[(stop-start)*9];
        var pos = new BlockPos.MutableBlockPos();
        int k = 0;
        for (int y = start; y < stop; y++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var chunk = chunks[(dx < 0 ? 0 : 1) + (dz < 0 ? 0 : 2)];
            var state = chunk.getBlockState(pos.set(X+dx,y,Z+dz));
            int value = 0;
            while (value < palette.length && palette[value]!=state) value++;
            if (value==palette.length || dx==0 && dz==0 && value!=0
                    || strict && value!=(empty ? 0 : pattern(dx,y,dz)) && !(value==0 && pos.equals(CUT)))
                throw new IllegalStateException("unexpected column material at "+pos);
            cells[k++] = (byte)value;
        }
        return cells;
    }

    // A changed segment's hash delta carries the same suffix weight as in Arrays.hashCode(byte[]).
    private static int weight(int exponent) {
        int base = 31, out = 1;
        while (exponent>0) {
            if ((exponent & 1)!=0) out *= base;
            base *= base;
            exponent >>>= 1;
        }
        return out;
    }

    /** Read storage only for invalidated slices and one rotating audit every fourth tick. */
    private void refresh(String edit) {
        int audit = ++clock % 4 == 0 ? cursor++ % PARTS : -1;
        if (audit>=0 && !dirty.get(audit)) dirty.set(audit);
        else audit = -1;
        if (dirty.isEmpty()) {
            quiet++;
            return;
        }
        var old = visible;
        byte[][] cells = null;
        int[] counts = null;
        int hash = old.hash, reads = 0, changed = 0, repaired = 0;
        for (int i = dirty.nextSetBit(0); i>=0; i = dirty.nextSetBit(i+1)) {
            var sample = read(i,false,false);
            if (i==audit) audits += sample.length;
            else reads += sample.length;
            var prior = old.cells[i];
            if (Arrays.equals(sample,prior)) continue;
            if (cells==null) {
                cells = old.cells.clone();
                counts = old.count.clone();
            }
            if (i==audit) repaired++;
            cells[i] = sample;
            changed++;
            for (byte v : prior) counts[v]--;
            for (byte v : sample) counts[v]++;
            hash += (Arrays.hashCode(sample)-Arrays.hashCode(prior))*weight((END-LOW)*9-i*STRIDE-sample.length);
        }
        dirty.clear();
        if (cells!=null) visible = new Snapshot(cells,counts,hash);
        if (changed!=0 || reads!=0)
            LOG.info("COLUMN_DIRTY clock={} action={} reads={} changed={} repaired={} blocks={} stone={} hash={}",
                    clock,edit==null ? "observe" : edit,reads,changed,repaired,visible.blocks(),visible.count[4],
                    Integer.toUnsignedString(hash,16));
    }

    private static int pattern(int dx, int y, int dz) {
        if (dx == 0 && dz == 0) return 0;
        // Walk clockwise around the eight perimeter cells. The vein advances one cell every two layers.
        int slot = dz == -1 ? dx + 1 : dx == 1 ? dz + 3 : dz == 1 ? 5 - dx : 7;
        if (Math.floorMod(y, 32) == 16 && slot % 4 == (Math.floorDiv(y, 32) & 1) * 2 + 1) return 3;
        return slot == Math.floorMod(Math.floorDiv(y, 2), 8) ? 2 : 1;
    }
}
