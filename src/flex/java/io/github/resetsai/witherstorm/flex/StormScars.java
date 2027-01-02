package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Authoritative verified scar ledger + per-section StormEditsSnapshot streamer.
 * Cold chunks invalidate gameplay authority (BodyWounds) while preserving
 * the last-confirmed display snapshot until ChunkEvent.Load re-samples them.
 */
@EventBusSubscriber(modid = "witherstorm")
public final class StormScars {
    private static final AttachmentType<BitSet> MARKS = AttachmentType.builder(() -> new BitSet(256))
            .serialize(Codec.LONG_STREAM.xmap(
                    s -> BitSet.valueOf(s.limit(4).toArray()),
                    b -> Arrays.stream(b.toLongArray())))
            .build();
    private static final int WARN_QUEUE = 512;
    private static final int SAMPLE_PER_TICK = 4;
    private static final int BUDGET_RETRY_PER_TICK = 2;
    private static final int BUDGET_PROBE_INTERVAL = 20;
    private static final int SEND_PER_TICK = StormScarPacket.MAX_SECTIONS_PER_PACKET;
    private static final int RESYNC_COOLDOWN_TICKS = 60;
    private static final int COLD_RETRIES = 20;
    private static final int MAX_PENDING_DAMAGE = 4096;
    private static final long[] EMPTY_HOLES = new long[0];

    private static StormScars active;
    private static final AtomicLong NEXT_STREAM_EPOCH = new AtomicLong();
    private static final List<Consumer<Section>> LISTENERS = new ArrayList<>();

    private final ServerLevel level;
    private final StormDamageStore store;
    private final LinkedHashMap<Section, Integer> pending = new LinkedHashMap<>();
    private final LinkedHashSet<Section> budgetDeferred = new LinkedHashSet<>();
    private final LinkedHashMap<Long, BlockState> pendingDamage = new LinkedHashMap<>();
    private final Map<Section, StormEditsSnapshot> display = new LinkedHashMap<>();
    private final Map<Long, Set<Section>> sectionsByColumn = new HashMap<>();
    private final Set<Section> cold = new HashSet<>();
    private final BodyWounds wounds = new BodyWounds();
    private final Map<ServerPlayer, PlayerQueue> queues = StormSupport.actorMap();
    private StormVolume volume;
    private StormEdits authority;
    private BlockState[] palette;
    private long lastSavedDamagedRevision = -1;
    private long nextWarning;
    private long nextBudgetWarning;
    private int lastAuthorityEdits = -1;
    private int lastAuthoritySections = -1;
    private boolean budgetSaturated;
    private long nextBudgetProbe;
    private boolean damageStoreDirty;
    private boolean pendingDamageOverflow;

    private static final class PlayerQueue {
        UUID stageId;
        long streamEpoch;
        long nextResyncTick;
        boolean needsReset = true;
        final LinkedHashSet<Section> outgoing = new LinkedHashSet<>();
    }

    private StormScars(ServerLevel level) { this(level, StormDamageStore.open(level)); }

    StormScars(ServerLevel level, StormDamageStore store) {
        this.level = level;
        this.store = store;
        wounds.restoreDamagedCells(store.snapshot());
        this.lastSavedDamagedRevision = wounds.damagedRevision();
    }

    private static long columnKey(int chunkX, int chunkZ) { return ((long) chunkZ << 32) | (chunkX & 0xffffffffL); }
    static long allocateStreamEpoch() { return NEXT_STREAM_EPOCH.incrementAndGet(); }

    boolean damageUnverified() { return store.isUnverified() || pendingDamageOverflow; }
    StormDamageStore damageStore() { return store; }
    BodyWounds localWounds() { return wounds; }

    private void syncDamageStore() {
        damageStoreDirty = false;
        if (damageUnverified()) return;
        long rev = wounds.damagedRevision();
        if (rev != lastSavedDamagedRevision) {
            lastSavedDamagedRevision = rev;
            store.update(wounds.snapshotDamagedCells());
        }
    }

    private boolean ensureAssets() {
        if (authority != null) {
            return true;
        }
        var asset = StormAssets.load();
        if (!asset.isDone() || asset.isCompletedExceptionally()) {
            return false;
        }
        var vol = asset.join().design().volume();
        this.volume = vol;
        authority = StormEdits.verified(vol);
        palette = StormGenerator.states(vol);
        return true;
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath("witherstorm", "authored_recheck"), () -> MARKS);
    }

    /** Hook for gameplay authority consumers. */
    public static void onSectionChange(Consumer<Section> listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static boolean isCold(Section section) {
        if (active == null || section == null || active.damageUnverified()) {
            return true;
        }
        Set<Section> column = active.sectionsByColumn.get(columnKey(section.x(), section.z()));
        return column == null || !column.contains(section)
                || active.cold.contains(section)
                || active.wounds.isUnknown(section);
    }

    public static StormEdits verified() { return active == null ? null : active.authority; }
    static BodyWounds bodyWounds() { return active == null ? null : active.wounds; }
    static StormVolume activeVolume() { return active == null ? null : active.volume; }

    static boolean commitAuthoritativeRepair(ServerLevel level, StormVolume volume, BlockPos pos) {
        if (level == null || level.dimension() != StormGenerator.KEY || !level.getServer().isSameThread()) throw new IllegalArgumentException("权威伤口提交必须在 body_v1 维度主线程执行");
        var scars = get(level);
        if (scars.damageUnverified() || !scars.wounds.commitRepair(level, volume, pos)) {
            return false;
        }
        scars.syncDamageStore();
        scars.enqueue(Section.at(pos.getX(), pos.getY(), pos.getZ()));
        return true;
    }

    static StormScars get(ServerLevel level) {
        if (active == null || active.level != level) {
            active = new StormScars(level);
        }
        return active;
    }

    static void observe(LevelChunk chunk, BlockPos pos) {
        observe(chunk, pos, null);
    }

    // Called at the return of a successful vanilla write. Never alter its result.
    public static void observe(LevelChunk chunk, BlockPos pos, BlockState next) {
        if (!(chunk.getLevel() instanceof ServerLevel level) || level.dimension() != StormGenerator.KEY
                || !level.getServer().isSameThread()) {
            return;
        }
        StormSupport.invalidate(level, pos);
        StormEyeLedger.observe(level, pos);
        int i = chunk.getSectionIndex(pos.getY());
        if (i < 0 || i >= 256) {
            return;
        }
        var marks = chunk.getData(MARKS);
        if (!marks.get(i)) {
            var nextMarks = (BitSet) marks.clone();
            nextMarks.set(i);
            chunk.setData(MARKS, nextMarks);
        }
        get(level).observeBlock(pos, next);
    }

    void observeBlock(BlockPos pos, BlockState next) {
        if (next != null) {
            long packed = pos.asLong();
            if (ensureAssets()) {
                int baseState = volume.stateAt(pos.getX(), pos.getY(), pos.getZ());
                if (baseState > 0 && baseState < palette.length && !next.equals(palette[baseState])) {
                    store.removeAssimilated(pos);
                    if (wounds.markDamaged(Section.at(pos.getX(), pos.getY(), pos.getZ()), packed)) damageStoreDirty = true;
                }
            } else {
                bufferPendingDamage(packed, next);
            }
        }
        enqueue(Section.at(pos.getX(), pos.getY(), pos.getZ()));
    }

    @SubscribeEvent
    public static void load(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != StormGenerator.KEY
                || !(event.getChunk() instanceof LevelChunk chunk)) {
            return;
        }
        var eye = chunk.getPos();
        if (StormEyeLedger.relevant(eye.x, eye.z)) {
            Runnable enqueue = () -> StormEyeLedger.loaded(level, eye.x, eye.z);
            if (level.getServer().isSameThread()) {
                enqueue.run();
            } else {
                level.getServer().execute(enqueue);
            }
        }
        var marks = chunk.hasData(MARKS) ? chunk.getData(MARKS) : null;
        var p = chunk.getPos();
        Runnable task = () -> {
            var scars = get(level);
            if (marks != null) {
                for (int i = marks.nextSetBit(0); i >= 0 && i < level.getSectionsCount(); i = marks.nextSetBit(i + 1)) {
                    scars.enqueue(new Section(p.x, level.getSectionYFromSectionIndex(i), p.z));
                }
            }
            for (Section damaged : scars.wounds.damagedSectionsInColumn(p.x, p.z)) {
                scars.enqueue(damaged);
            }
        };
        if (level.getServer().isSameThread()) {
            task.run();
        } else {
            level.getServer().execute(task);
        }
    }

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == StormGenerator.KEY
                && event.getChunk() instanceof LevelChunk chunk && level.getServer().isSameThread()) {
            StormEyeLedger.leaving(level, chunk);
            StormSupport.unloaded(level, chunk);
            if (active != null && active.level == level) {
                active.markColumnCold(chunk.getPos().x, chunk.getPos().z);
            }
        }
    }

    void bufferPendingDamage(long packed, BlockState next) {
        if (pendingDamageOverflow || next == null) return;
        if (!pendingDamage.containsKey(packed) && pendingDamage.size() >= MAX_PENDING_DAMAGE) {
            pendingDamageOverflow = true;
            LogUtils.getLogger().warn("STORM_SCAR_DAMAGE_OVERFLOW max={} failing closed", MAX_PENDING_DAMAGE);
        } else {
            pendingDamage.put(packed, next);
        }
    }

    private void flushPendingDamage() {
        if (pendingDamage.isEmpty() || !ensureAssets()) return;
        for (var e : pendingDamage.entrySet()) {
            long packed = e.getKey();
            int x = BlockPos.getX(packed), y = BlockPos.getY(packed), z = BlockPos.getZ(packed);
            int baseState = volume.stateAt(x, y, z);
            if (baseState > 0 && baseState < palette.length && !e.getValue().equals(palette[baseState])
                    && wounds.markDamaged(Section.at(x, y, z), packed)) {
                damageStoreDirty = true;
            }
        }
        pendingDamage.clear();
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (active != null && active.level.getServer() == event.getServer()) {
            active.flushPendingDamage();
            if (active.damageStoreDirty) active.syncDamageStore();
        }
    }

    static void clearActiveForServer(MinecraftServer server) {
        if (active != null && active.level.getServer() == server) {
            LISTENERS.clear();
            if (active.damageStoreDirty) active.syncDamageStore();
            active.pendingDamage.clear();
            active.wounds.clear();
            active = null;
        }
    }

    static StormScars swapActiveForTest(StormScars next) { StormScars prev = active; active = next; return prev; }
    static List<Consumer<Section>> listenersForTest() { return LISTENERS; }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        StormEyeLedger.close(event.getServer());
        StormSupport.reset(event.getServer().overworld());
        clearActiveForServer(event.getServer());
    }

    void enqueue(Section section) {
        if (!pending.containsKey(section) && pending.size() >= WARN_QUEUE && level.getGameTime() >= nextWarning) {
            nextWarning = level.getGameTime() + 100;
            LogUtils.getLogger().warn("STORM_SCAR_BACKLOG pending={} section={} retaining all scars",
                    pending.size(), section);
        }
        pending.put(section, 0);
    }

    int deferredBudgetCount() {
        return budgetDeferred.size();
    }

    StormEdits authorityForTest() {
        ensureAssets();
        return authority;
    }

    private void markColumnCold(int chunkX, int chunkZ) {
        pending.keySet().removeIf(sec -> sec.x() == chunkX && sec.z() == chunkZ);
        budgetDeferred.removeIf(sec -> sec.x() == chunkX && sec.z() == chunkZ);
        wounds.markChunkUnknown(chunkX, chunkZ);
        Set<Section> column = sectionsByColumn.get(columnKey(chunkX, chunkZ));
        if (column == null || column.isEmpty()) {
            return;
        }
        for (Section s : column) {
            if (cold.add(s)) {
                invalidateSafely(s);
                notifyChanged(s);
            }
        }
    }

    private void invalidateSafely(Section section) {
        if (authority == null) {
            return;
        }
        try {
            authority.invalidate(section);
        } catch (IllegalStateException ignored) {
            // Section budget exhausted; cold + BodyWounds.markUnknown already fail closed.
        }
    }

    private void notifyChanged(Section section) {
        for (var listener : LISTENERS) {
            listener.accept(section);
        }
    }

    private void sample(Section s, int retries) {
        var chunk = level.getChunkSource().getChunkNow(s.x(), s.z());
        if (chunk == null) {
            if (retries < COLD_RETRIES) {
                pending.put(s, retries + 1);
                return;
            }
            // Locked P2: mark cold/unknown for gameplay authority, preserve display snapshot.
            budgetDeferred.remove(s);
            wounds.markUnknown(s);
            if (cold.add(s)) {
                invalidateSafely(s);
                notifyChanged(s);
                LogUtils.getLogger().debug("STORM_SCAR_COLD section={} holdingLastDisplay={}",
                        s, display.containsKey(s));
            }
            return;
        }
        var storage = chunk.getSection(level.getSectionIndex(s.y() << 4));
        var pos = new BlockPos.MutableBlockPos();
        long[][] unknownBuf = {new long[16]};
        int[] unknownCount = {0};
        long[][] airBuf = {new long[16]};
        int[] airCount = {0};
        final boolean unverified = damageUnverified();
        StormEdits.Change change;
        try {
            change = authority.replaceSection(s, (x, y, z, baseState, baseGroup) -> {
                var expected = palette[baseState];
                var actual = storage.getBlockState(x & 15, y & 15, z & 15);
                if (actual == expected) {
                    if (baseState != 0) {
                        long packed = BlockPos.asLong(x, y, z);
                        if (unverified || wounds.isPersistentlyDamaged(s, packed)) {
                            if (unknownCount[0] == unknownBuf[0].length) {
                                unknownBuf[0] = Arrays.copyOf(unknownBuf[0], unknownCount[0] * 2);
                            }
                            unknownBuf[0][unknownCount[0]++] = packed;
                            return Cell.UNKNOWN;
                        }
                    }
                    return baseState == 0 ? Cell.AIR : new Cell(baseState, baseGroup);
                }
                pos.set(x, y, z);
                if (actual.is(Blocks.AIR) && !expected.isAir() && !chunk.getBlockEntities().containsKey(pos)) {
                    if (airCount[0] == airBuf[0].length) {
                        airBuf[0] = Arrays.copyOf(airBuf[0], airCount[0] * 2);
                    }
                    airBuf[0][airCount[0]++] = pos.asLong();
                    return Cell.AIR;
                }
                // Record glass lining, player fills, block entities, and other non-air states as UNKNOWN.
                if (unknownCount[0] == unknownBuf[0].length) {
                    unknownBuf[0] = Arrays.copyOf(unknownBuf[0], unknownCount[0] * 2);
                }
                unknownBuf[0][unknownCount[0]++] = pos.asLong();
                return Cell.UNKNOWN;
            });
        } catch (IllegalStateException exhausted) {
            budgetDeferred.add(s);
            budgetSaturated = true;
            wounds.markUnknown(s);
            cold.add(s);
            invalidateSafely(s);
            if (level.getGameTime() >= nextBudgetWarning) {
                nextBudgetWarning = level.getGameTime() + 100;
                LogUtils.getLogger().warn("STORM_SCAR_BUDGET section={} holdingLastDisplay={} reason={}",
                        s, display.containsKey(s), exhausted.getMessage());
            }
            notifyChanged(s);
            return;
        }
        budgetDeferred.remove(s);
        cold.remove(s);
        sectionsByColumn.computeIfAbsent(columnKey(s.x(), s.z()), k -> new HashSet<>()).add(s);
        long[] holes = airCount[0] == 0 ? EMPTY_HOLES : Arrays.copyOf(airBuf[0], airCount[0]);
        Arrays.sort(holes);
        long[] unknownCells = unknownCount[0] == 0 ? EMPTY_HOLES : Arrays.copyOf(unknownBuf[0], unknownCount[0]);
        Arrays.sort(unknownCells);
        wounds.recordSection(s, holes, unknownCells);
        damageStoreDirty = true;
        if (unknownCount[0] != 0) {
            LogUtils.getLogger().debug("STORM_SCAR_UNKNOWN_CELLS section={} count={}", s, unknownCount[0]);
        }
        boolean firstDisplay = !display.containsKey(s);
        if (!change.changed() && !firstDisplay) {
            return;
        }
        var snap = authority.snapshot(s);
        display.put(s, snap);
        for (var q : queues.values()) {
            q.outgoing.add(s);
        }
        notifyChanged(s);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        StormEyeLedger.tick(event.getServer());
        if (active != null && active.level.getServer() == event.getServer()) {
            active.drain();
        }
    }

    void drain() {
        if (damageStoreDirty) syncDamageStore();
        if (pending.isEmpty() && budgetDeferred.isEmpty() && pendingDamage.isEmpty()) return;
        if (!ensureAssets()) return;
        flushPendingDamage();
        int editsBefore = authority.editCount();
        int sectionsBefore = authority.sectionCount();
        long now = level.getGameTime();
        boolean releasedAcross = lastAuthorityEdits >= 0
                && (editsBefore < lastAuthorityEdits || sectionsBefore < lastAuthoritySections);
        boolean probeDue = !budgetDeferred.isEmpty() && now >= nextBudgetProbe;
        if (releasedAcross || probeDue) {
            budgetSaturated = false;
            if (probeDue) {
                nextBudgetProbe = now + BUDGET_PROBE_INTERVAL;
            }
        }
        if (!budgetDeferred.isEmpty() && !budgetSaturated) {
            int retryBudget = Math.min(BUDGET_RETRY_PER_TICK, budgetDeferred.size());
            var it = budgetDeferred.iterator();
            while (retryBudget-- > 0 && it.hasNext()) {
                Section deferred = it.next();
                it.remove();
                pending.putIfAbsent(deferred, 0);
            }
        }
        int budget = Math.min(SAMPLE_PER_TICK, pending.size());
        while (budget-- > 0) {
            var entry = pending.pollFirstEntry();
            sample(entry.getKey(), entry.getValue());
        }
        int editsAfter = authority.editCount();
        int sectionsAfter = authority.sectionCount();
        if (editsAfter < editsBefore || sectionsAfter < sectionsBefore) {
            budgetSaturated = false;
        }
        if (budgetDeferred.isEmpty()) {
            budgetSaturated = false;
            nextBudgetProbe = 0;
        } else if (nextBudgetProbe <= now) {
            nextBudgetProbe = now + BUDGET_PROBE_INTERVAL;
        }
        lastAuthorityEdits = editsAfter;
        lastAuthoritySections = sectionsAfter;
        if (damageStoreDirty) syncDamageStore();
    }

    static void publish(ServerPlayer player, StormPacket stage, boolean initial) {
        StormEyeLedger.publish(player, stage, initial);
        var cache = active;
        if (cache == null || cache.level.getServer() != player.getServer() || cache.authority == null) {
            return;
        }
        var q = cache.queues.computeIfAbsent(player, ignored -> new PlayerQueue());
        if (initial || !stage.id().equals(q.stageId)) {
            q.stageId = stage.id();
            q.streamEpoch = allocateStreamEpoch();
            q.needsReset = true;
            q.outgoing.clear();
            q.outgoing.addAll(cache.display.keySet());
        }
        if (!q.needsReset && q.outgoing.isEmpty()) {
            return;
        }
        var batch = new ArrayList<byte[]>(SEND_PER_TICK);
        long maxRev = cache.authority.revision();
        var it = q.outgoing.iterator();
        while (it.hasNext() && batch.size() < SEND_PER_TICK) {
            var section = it.next();
            it.remove();
            var snap = cache.display.get(section);
            if (snap == null) {
                continue;
            }
            batch.add(snap.encode());
            if (snap.revision() > maxRev) {
                maxRev = snap.revision();
            }
        }
        boolean reset = q.needsReset;
        if (!reset && batch.isEmpty()) {
            return;
        }
        q.needsReset = false;
        PacketDistributor.sendToPlayer(player,
                new StormScarPacket(stage.id(), stage.serverTime(), maxRev, reset, q.streamEpoch, batch));
    }

    static boolean requestResync(ServerPlayer player, UUID stageId, long now) {
        var cache = active;
        if (cache == null || player == null || stageId == null
                || cache.level.getServer() != player.getServer() || cache.authority == null) {
            return false;
        }
        var q = cache.queues.get(player);
        if (q == null || !stageId.equals(q.stageId) || now < q.nextResyncTick) {
            return false;
        }
        q.nextResyncTick = now + RESYNC_COOLDOWN_TICKS;
        q.streamEpoch = allocateStreamEpoch();
        q.needsReset = true;
        q.outgoing.clear();
        q.outgoing.addAll(cache.display.keySet());
        return true;
    }

    static void unwatch(ServerPlayer player) { if (active != null && player != null) active.queues.remove(player); }
    static boolean isWatching(ServerPlayer player) { return active != null && player != null && active.queues.containsKey(player); }

    static int outgoingCount(ServerPlayer player) {
        var q = (active == null || player == null) ? null : active.queues.get(player);
        return q == null ? 0 : q.outgoing.size();
    }

    static long playerStreamEpoch(ServerPlayer player) {
        var q = (active == null || player == null) ? null : active.queues.get(player);
        return q == null ? 0 : q.streamEpoch;
    }
}
