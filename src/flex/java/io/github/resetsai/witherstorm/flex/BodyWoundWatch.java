package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.BodyWoundBook.Decision;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Source;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Records verified authored-solid holes after a committed body_v1 write.
 *
 * <p>The path is live read-back, then {@link StormEdits}, then {@link BodyWoundBook}.
 * This class never writes blocks, never stores inventories, and never treats
 * {@link StormScars} as authority. Failed, cancelled, unloaded, native-air and
 * non-authoritative observations leave the wound ledger unchanged.
 */
@EventBusSubscriber(modid = "witherstorm")
public final class BodyWoundWatch {
    private static final int QUEUE = 512;
    private static BodyWoundWatch active;
    private final ServerLevel level;
    private record Sight(BlockPos pos, BlockState previous) {}
    private final ArrayDeque<Sight> pending = new ArrayDeque<>();
    private StormEdits edits;
    private BlockState[] palette;
    private StormVolume volume;

    private BodyWoundWatch(ServerLevel level) {
        this.level = level;
    }

    /** Called after a successful vanilla chunk write. Never alters the write result. */
    public static void observe(LevelChunk chunk, BlockPos pos) {
        observe(chunk, pos, chunk.getBlockState(pos));
    }

    public static void observe(LevelChunk chunk, BlockPos pos, BlockState previous) {
        if (!(chunk.getLevel() instanceof ServerLevel level) || level.dimension() != StormGenerator.KEY
                || !level.getServer().isSameThread()) return;
        get(level).enqueue(pos.immutable(), previous);
    }

    /**
     * Shared verified path used by the live body_v1 hook and GameTest fixtures.
     *
     * <p>On any rejection or thrown read, the wound book is restored from its
     * pre-call snapshot. {@link StormEdits} may drop an uncertain verified section,
     * but the sparse wound list is never left half-updated.
     */
    public static Decision recordVerifiedBreak(
            BodyWoundBook book,
            StormEdits edits,
            int x, int y, int z,
            boolean loaded,
            boolean authoritative,
            Source source,
            Consumer<net.minecraft.nbt.CompoundTag> persist) {
        Objects.requireNonNull(book);
        Objects.requireNonNull(edits);
        require(book.volume().sha256().equals(edits.volume().sha256()), "原稿摘要不匹配");
        var before = book.save();
        int count = book.woundCount();
        try {
            var decision = apply(book, edits, x, y, z, loaded, authoritative, source);
            if (decision == Decision.RECORDED) {
                var after = book.save();
                require(book.woundCount() == count + 1 && book.isWound(x, y, z), "伤口登记后读回不一致");
                if (persist != null) persist.accept(after);
            } else {
                require(book.woundCount() == count, "拒绝路径改动了伤口账本");
            }
            return decision;
        } catch (RuntimeException failure) {
            book.read(before);
            throw failure;
        }
    }

    static Decision apply(
            BodyWoundBook book,
            StormEdits edits,
            int x, int y, int z,
            boolean loaded,
            boolean authoritative,
            Source source) {
        if (!authoritative) return Decision.IGNORED_NON_AUTHORITY;
        if (!BodyWoundBook.inside(x, y, z)) return Decision.IGNORED_OUT_OF_BOUNDS;
        if (!loaded) return Decision.IGNORED_UNLOADED;
        Objects.requireNonNull(source);
        var section = Section.at(x, y, z);
        if (edits.stateAt(x, y, z) < 0) {
            try {
                edits.replaceSection(section, source);
            } catch (RuntimeException failure) {
                edits.invalidate(section);
                return Decision.IGNORED_UNLOADED;
            }
        }
        int baseState = book.volume().stateAt(x, y, z);
        int baseGroup = baseState == 0 ? -1 : book.volume().groupAt(x, y, z);
        Cell live;
        try {
            live = source.read(x, y, z, baseState, baseGroup);
        } catch (RuntimeException failure) {
            edits.invalidate(section);
            return Decision.IGNORED_UNLOADED;
        }
        if (live == null || live.equals(Cell.UNKNOWN)) {
            try {
                edits.observe(x, y, z, -1, -2);
            } catch (RuntimeException ignored) {
                edits.invalidate(section);
            }
            return Decision.IGNORED_NOT_AIR;
        }
        try {
            edits.observe(x, y, z, live.state(), live.group());
        } catch (RuntimeException failure) {
            edits.invalidate(section);
            return Decision.IGNORED_UNLOADED;
        }
        return book.observe(edits, x, y, z, true);
    }

    static Cell classify(StormVolume volume, BlockState[] palette, LevelChunk chunk, BlockPos pos,
                         int baseState, int baseGroup) {
        var actual = chunk.getBlockState(pos);
        if (actual.hasBlockEntity() || chunk.getBlockEntities().containsKey(pos)) return Cell.UNKNOWN;
        if (actual.is(net.minecraft.world.level.block.Blocks.AIR)) return Cell.AIR;
        if (baseState > 0 && baseState < palette.length && actual == palette[baseState])
            return new Cell(baseState, baseGroup);
        return Cell.UNKNOWN;
    }

    private static BodyWoundWatch get(ServerLevel level) {
        if (active == null || active.level != level) active = new BodyWoundWatch(level);
        return active;
    }

    private void enqueue(BlockPos pos, BlockState previous) {
        if (pending.size() >= QUEUE && pending.stream().noneMatch(sight -> sight.pos.equals(pos))) {
            LogUtils.getLogger().warn("FLEX_BODY_WOUND queue full pos={} skipped", pos.toShortString());
            return;
        }
        pending.addLast(new Sight(pos, previous));
        drain();
    }

    private boolean ready() {
        if (volume != null) return true;
        var asset = StormAssets.load();
        if (!asset.isDone() || asset.isCompletedExceptionally()) return false;
        volume = asset.join().design().volume();
        palette = StormGenerator.states(volume);
        edits = StormEdits.verified(volume);
        return true;
    }

    private void drain() {
        if (!ready()) return;
        var store = BodyWoundStore.open(level);
        if (store.unverified()) return;
        int budget = Math.min(QUEUE, pending.size());
        while (budget-- > 0 && !pending.isEmpty()) {
            var sight = pending.removeFirst();
            recordLive(store, sight);
        }
    }

    private void recordLive(BodyWoundStore store, Sight sight) {
        var pos = sight.pos;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        boolean loaded = chunk != null;
        Source source = (cx, cy, cz, baseState, baseGroup) -> {
            var liveChunk = level.getChunkSource().getChunkNow(cx >> 4, cz >> 4);
            if (liveChunk == null) throw new IllegalStateException("body_v1 chunk unloaded");
            return classify(volume, palette, liveChunk, new BlockPos(cx, cy, cz), baseState, baseGroup);
        };
        try {
            var decision = recordVerifiedBreak(store.book(), edits, x, y, z, loaded, true, source, tag -> {
                store.persist(level);
            });
            if (decision == Decision.RECORDED) {
                LogUtils.getLogger().info("FLEX_BODY_WOUND live=recorded pos={} count={}",
                        pos.toShortString(), store.book().woundCount());
                StormStage.acceptDebris(level, pos, sight.previous);
                var overworld = level.getServer().getLevel(net.minecraft.world.level.Level.OVERWORLD);
                var supply = overworld==null ? null : StormStage.ring(overworld);
                RingWave.body(supply==null ? level.getGameTime() : supply.time(), x, z);
            }
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("FLEX_BODY_WOUND live=rejected pos={} reason={}",
                    pos.toShortString(), failure.toString());
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (active != null && active.level.getServer() == event.getServer()) active.drain();
    }

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload event) {
        if (active == null || event.getLevel() != active.level || !(event.getChunk() instanceof LevelChunk chunk)
                || !active.level.getServer().isSameThread() || active.edits == null) return;
        var column = chunk.getPos();
        for (int y = active.level.getMinSection(); y < active.level.getMaxSection(); y++) {
            try {
                active.edits.invalidate(new Section(column.x, y, column.z));
            } catch (IllegalArgumentException ignored) {
                // Sections outside body_v1 bounds are not part of the wound projection.
            }
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (active != null && active.level.getServer() == event.getServer()) {
            BodyWoundStore.close(event.getServer());
            active = null;
        }
    }
}
