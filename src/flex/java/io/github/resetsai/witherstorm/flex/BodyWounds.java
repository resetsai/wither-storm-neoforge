package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormColumn;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Full-body 1:1 wound ledger indexed by {@link Section}. Fed incrementally by {@code StormScars}
 * without full-volume scans. Cold/unloaded sections are tracked in {@code unknownSections} and
 * strictly fail closed (never returned as repairable). Damaged cells remain marked across restarts
 * until an explicit authoritative repair commit verifies and restores them.
 */
final class BodyWounds {
    private static final long[] EMPTY_HOLES = new long[0];
    private static final int BODY_LIMIT = 30_000_000;
    private static final int MIN_SEC_XZ = -BODY_LIMIT >> 4;
    private static final int MAX_SEC_XZ = BODY_LIMIT >> 4;
    private static final int MIN_SEC_Y = StormColumn.LOW >> 4;
    private static final int MAX_SEC_Y = StormColumn.HIGH >> 4;

    enum CellStatus { AIR, GLASS, OCCUPIED, UNKNOWN }

    private final Map<Section, long[]> verifiedBySection = new HashMap<>();
    private final Map<Section, long[]> unknownBySection = new HashMap<>();
    private final Map<Section, long[]> damagedBySection = new HashMap<>();
    private final Set<Section> unknownSections = new HashSet<>();
    private final Map<Long, Set<Section>> sectionsByColumn = new HashMap<>();
    private final Map<Section, Long> dirtyVersion = new HashMap<>();
    private final Map<Section, Map<Long, Long>> reconfirmedAir = new HashMap<>();
    private long syncVersion;
    private int woundCount;
    private int clearGeneration;
    private long damagedRevision;
    private StormVolume cachedVolume;
    private BlockState[] cachedPalette;

    private static long columnKey(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xffffffffL);
    }

    static boolean isInBounds(int sx, int sy, int sz) {
        return sx >= MIN_SEC_XZ && sx < MAX_SEC_XZ
                && sz >= MIN_SEC_XZ && sz < MAX_SEC_XZ
                && sy >= MIN_SEC_Y && sy < MAX_SEC_Y;
    }

    private static Section sectionOrNull(int x, int y, int z) {
        int sx = x >> 4;
        int sy = y >> 4;
        int sz = z >> 4;
        return isInBounds(sx, sy, sz) ? new Section(sx, sy, sz) : null;
    }

    private BlockState[] paletteFor(StormVolume volume) {
        if (cachedVolume != volume || cachedPalette == null) {
            cachedPalette = StormGenerator.states(volume);
            cachedVolume = volume;
        }
        return cachedPalette;
    }

    private void trackSection(Section section) {
        sectionsByColumn.computeIfAbsent(columnKey(section.x(), section.z()), k -> new HashSet<>())
                .add(section);
    }

    private void untrackSection(Section section) {
        long key = columnKey(section.x(), section.z());
        Set<Section> column = sectionsByColumn.get(key);
        if (column != null) {
            column.remove(section);
            if (column.isEmpty()) {
                sectionsByColumn.remove(key);
            }
        }
    }

    private static long[] normalizeSorted(long[] positions) {
        if (positions == null || positions.length == 0) {
            return EMPTY_HOLES;
        }
        long[] copy = positions.clone();
        Arrays.sort(copy);
        int u = 1;
        for (int i = 1; i < copy.length; i++) {
            if (copy[i] != copy[u - 1]) {
                copy[u++] = copy[i];
            }
        }
        return u == copy.length ? copy : Arrays.copyOf(copy, u);
    }

    private static long[] mergeSorted(long[] a, long[] b, long[] c) {
        int total = (a == null ? 0 : a.length) + b.length + c.length;
        if (total == 0) {
            return EMPTY_HOLES;
        }
        long[] tmp = new long[total];
        int n = 0;
        if (a != null) {
            System.arraycopy(a, 0, tmp, n, a.length);
            n += a.length;
        }
        System.arraycopy(b, 0, tmp, n, b.length);
        n += b.length;
        System.arraycopy(c, 0, tmp, n, c.length);
        n += c.length;
        Arrays.sort(tmp, 0, n);
        int u = 1;
        for (int i = 1; i < n; i++) {
            if (tmp[i] != tmp[u - 1]) {
                tmp[u++] = tmp[i];
            }
        }
        return u == tmp.length ? tmp : Arrays.copyOf(tmp, u);
    }

    private static long[] removeValue(long[] sorted, long target) {
        if (sorted == null) {
            return null;
        }
        int idx = Arrays.binarySearch(sorted, target);
        if (idx < 0) {
            return sorted;
        }
        if (sorted.length == 1) {
            return EMPTY_HOLES;
        }
        long[] next = new long[sorted.length - 1];
        System.arraycopy(sorted, 0, next, 0, idx);
        System.arraycopy(sorted, idx + 1, next, idx, sorted.length - idx - 1);
        return next;
    }

    long damagedRevision() {
        return damagedRevision;
    }

    /** Immediately marks a single cell persistently damaged (closes break-before-sample window). */
    boolean markDamaged(Section section, long packedPos) {
        long[] prev = damagedBySection.get(section);
        if (prev != null && Arrays.binarySearch(prev, packedPos) >= 0) {
            return false;
        }
        long[] next;
        if (prev == null || prev.length == 0) {
            next = new long[]{packedPos};
        } else {
            int ins = ~Arrays.binarySearch(prev, packedPos);
            next = new long[prev.length + 1];
            System.arraycopy(prev, 0, next, 0, ins);
            next[ins] = packedPos;
            System.arraycopy(prev, ins, next, ins + 1, prev.length - ins);
        }
        damagedBySection.put(section, next);
        trackSection(section);
        damagedRevision++;
        markDirty(section);
        return true;
    }

    /** Thread-safe immutable snapshot of damagedBySection for async SavedData writes. */
    Map<Section, long[]> snapshotDamagedCells() {
        if (damagedBySection.isEmpty()) {
            return Map.of();
        }
        Map<Section, long[]> copy = new HashMap<>(damagedBySection.size());
        for (var entry : damagedBySection.entrySet()) {
            long[] cells = entry.getValue();
            if (cells != null && cells.length != 0) {
                copy.put(entry.getKey(), cells.clone());
            }
        }
        return copy;
    }

    /** Restores persisted damagedBySection on world load; marks restored sections unknown until sampled. */
    void restoreDamagedCells(Map<Section, long[]> restored) {
        if (restored == null || restored.isEmpty()) {
            return;
        }
        for (var entry : restored.entrySet()) {
            Section section = entry.getKey();
            long[] cells = normalizeSorted(entry.getValue());
            if (cells.length == 0) {
                continue;
            }
            long[] merged = mergeSorted(damagedBySection.get(section), cells, EMPTY_HOLES);
            damagedBySection.put(section, merged);
            if (!verifiedBySection.containsKey(section)) {
                unknownSections.add(section);
            }
            trackSection(section);
            markDirty(section);
        }
        damagedRevision++;
    }

    /** Lists sections with persisted damage in the given chunk column. */
    List<Section> damagedSectionsInColumn(int chunkX, int chunkZ) {
        Set<Section> column = sectionsByColumn.get(columnKey(chunkX, chunkZ));
        if (column == null || column.isEmpty()) {
            return List.of();
        }
        List<Section> out = new ArrayList<>();
        for (Section section : column) {
            if (damagedBySection.containsKey(section)) {
                out.add(section);
            }
        }
        return out;
    }

    /** Records verified air-hole wounds for a loaded {@code body_v1} section. */
    void recordSection(Section section, long[] holes) {
        recordSection(section, holes, EMPTY_HOLES);
    }

    /** Records verified air-hole wounds and explicit UNKNOWN cells for a loaded {@code body_v1} section. */
    void recordSection(Section section, long[] holes, long[] unknownCells) {
        long[] nextHoles = normalizeSorted(holes);
        long[] nextUnknown = normalizeSorted(unknownCells);
        long[] prevHoles = verifiedBySection.get(section);
        long[] prevUnknown = unknownBySection.get(section);
        long[] prevDamaged = damagedBySection.get(section);
        long[] nextDamaged = mergeSorted(prevDamaged, nextHoles, nextUnknown);
        boolean wasUnknown = unknownSections.remove(section);
        boolean sameHoles = prevHoles == null ? nextHoles.length == 0 : Arrays.equals(prevHoles, nextHoles);
        boolean sameUnknown = prevUnknown == null ? nextUnknown.length == 0 : Arrays.equals(prevUnknown, nextUnknown);
        boolean sameDamaged = prevDamaged == null ? nextDamaged.length == 0 : Arrays.equals(prevDamaged, nextDamaged);
        if (sameHoles && sameUnknown && sameDamaged && !wasUnknown) {
            return;
        }
        if (nextHoles.length == 0) {
            reconfirmedAir.remove(section);
        } else {
            Map<Long, Long> rc = reconfirmedAir.computeIfAbsent(section, k -> new HashMap<>());
            rc.keySet().removeIf(p -> Arrays.binarySearch(nextHoles, p) < 0);
            for (long p : nextHoles) {
                if (wasUnknown || prevHoles == null || Arrays.binarySearch(prevHoles, p) < 0) {
                    rc.put(p, ++syncVersion);
                }
            }
            if (rc.isEmpty()) reconfirmedAir.remove(section);
        }
        int prevLen = prevHoles == null ? 0 : prevHoles.length;
        woundCount += nextHoles.length - prevLen;
        if (nextHoles.length == 0) {
            verifiedBySection.remove(section);
        } else {
            verifiedBySection.put(section, nextHoles);
        }
        if (nextUnknown.length == 0) {
            unknownBySection.remove(section);
        } else {
            unknownBySection.put(section, nextUnknown);
        }
        if (!sameDamaged) {
            damagedRevision++;
        }
        if (nextDamaged.length == 0) {
            damagedBySection.remove(section);
        } else {
            damagedBySection.put(section, nextDamaged);
        }
        if (nextHoles.length == 0 && nextUnknown.length == 0 && nextDamaged.length == 0) {
            untrackSection(section);
        } else {
            trackSection(section);
        }
        markDirty(section);
    }

    /** Clears persistent damage and unknown state only when live block matches authored palette. */
    boolean commitRepair(ServerLevel level, StormVolume volume, BlockPos pos) {
        if (isUnknown(pos)) {
            return false;
        }
        BlockState[] palette = paletteFor(volume);
        int baseState = volume.stateAt(pos.getX(), pos.getY(), pos.getZ());
        if (baseState <= 0 || baseState >= palette.length) {
            return false;
        }
        BlockState live = liveState(level, pos);
        if (live == null || !live.equals(palette[baseState])) {
            return false;
        }
        Section section = sectionOrNull(pos.getX(), pos.getY(), pos.getZ());
        if (section == null) {
            return false;
        }
        long packed = pos.asLong();
        boolean changed = false;
        long[] prevDamaged = damagedBySection.get(section);
        long[] nextDamaged = removeValue(prevDamaged, packed);
        if (nextDamaged != prevDamaged) {
            changed = true;
            damagedRevision++;
            if (nextDamaged.length == 0) {
                damagedBySection.remove(section);
            } else {
                damagedBySection.put(section, nextDamaged);
            }
        }
        long[] prevHoles = verifiedBySection.get(section);
        long[] nextHoles = removeValue(prevHoles, packed);
        if (nextHoles != prevHoles) {
            changed = true;
            woundCount--;
            if (nextHoles.length == 0) {
                verifiedBySection.remove(section);
            } else {
                verifiedBySection.put(section, nextHoles);
            }
            Map<Long, Long> rc = reconfirmedAir.get(section);
            if (rc != null && rc.remove(packed) != null && rc.isEmpty()) {
                reconfirmedAir.remove(section);
            }
        }
        long[] prevUnknown = unknownBySection.get(section);
        long[] nextUnknown = removeValue(prevUnknown, packed);
        if (nextUnknown != prevUnknown) {
            changed = true;
            if (nextUnknown.length == 0) {
                unknownBySection.remove(section);
            } else {
                unknownBySection.put(section, nextUnknown);
            }
        }
        if (changed) {
            if (!verifiedBySection.containsKey(section)
                    && !unknownBySection.containsKey(section)
                    && !damagedBySection.containsKey(section)) {
                untrackSection(section);
            }
            markDirty(section);
        }
        return changed;
    }

    /** Marks a single section unknown/cold and removes it from repairable wounds (fail-closed). */
    void markUnknown(Section section) {
        reconfirmedAir.remove(section);
        long[] prev = verifiedBySection.remove(section);
        long[] prevUnknown = unknownBySection.remove(section);
        if (prev != null) {
            woundCount -= prev.length;
        }
        boolean added = unknownSections.add(section);
        if (added) {
            trackSection(section);
        }
        if (prev != null || prevUnknown != null || added) {
            markDirty(section);
        }
    }

    /** Marks all tracked sections in an unloaded chunk column as unknown/cold (fail-closed). */
    void markChunkUnknown(int chunkX, int chunkZ) {
        Set<Section> column = sectionsByColumn.get(columnKey(chunkX, chunkZ));
        if (column == null || column.isEmpty()) {
            return;
        }
        for (Section section : column) {
            reconfirmedAir.remove(section);
            long[] prev = verifiedBySection.remove(section);
            long[] prevUnknown = unknownBySection.remove(section);
            if (prev != null) {
                woundCount -= prev.length;
            }
            boolean added = unknownSections.add(section);
            if (prev != null || prevUnknown != null || added) {
                markDirty(section);
            }
        }
    }

    /** Removes all tracked state on server stop / world reset. */
    void clear() {
        verifiedBySection.clear();
        unknownBySection.clear();
        damagedBySection.clear();
        unknownSections.clear();
        sectionsByColumn.clear();
        dirtyVersion.clear();
        reconfirmedAir.clear();
        woundCount = 0;
        clearGeneration++;
        damagedRevision++;
        cachedVolume = null;
        cachedPalette = null;
    }

    int clearGeneration() {
        return clearGeneration;
    }

    int woundCount() {
        return woundCount;
    }

    int verifiedSectionCount() {
        return verifiedBySection.size();
    }

    int unknownSectionCount() {
        return unknownSections.size();
    }

    boolean isUnknown(Section section) {
        return unknownSections.contains(section);
    }

    boolean isUnknown(BlockPos pos) {
        Section section = sectionOrNull(pos.getX(), pos.getY(), pos.getZ());
        return section == null || unknownSections.contains(section);
    }

    boolean isUnknownCell(BlockPos pos) {
        Section section = sectionOrNull(pos.getX(), pos.getY(), pos.getZ());
        if (section == null || unknownSections.contains(section)) {
            return true;
        }
        long[] unknown = unknownBySection.get(section);
        return unknown != null && Arrays.binarySearch(unknown, pos.asLong()) >= 0;
    }

    /** Used by StormScars.sample() even while unknownSections still contains section during reload rescan. */
    boolean isPersistentlyDamaged(Section section, long packedPos) {
        long[] damaged = damagedBySection.get(section);
        return damaged != null && Arrays.binarySearch(damaged, packedPos) >= 0;
    }

    boolean isPersistentlyDamaged(BlockPos pos) {
        Section section = sectionOrNull(pos.getX(), pos.getY(), pos.getZ());
        return section != null && !unknownSections.contains(section)
                && isPersistentlyDamaged(section, pos.asLong());
    }

    Collection<Section> verifiedSections() {
        return Collections.unmodifiableSet(verifiedBySection.keySet());
    }

    long[] holesIn(Section section) {
        long[] holes = verifiedBySection.get(section);
        return holes == null ? EMPTY_HOLES : holes;
    }

    private void markDirty(Section section) { dirtyVersion.put(section, ++syncVersion); }

    long syncVersion() { return syncVersion; }

    /** Lists sections updated after {@code sinceVersion} (non-destructive, multi-consumer safe). */
    List<Section> dirtySectionsSince(long sinceVersion) {
        if (dirtyVersion.isEmpty() || syncVersion <= sinceVersion) return List.of();
        List<Section> out = new ArrayList<>();
        for (var e : dirtyVersion.entrySet()) {
            if (e.getValue() > sinceVersion) out.add(e.getKey());
        }
        return out;
    }

    /** Lists cells that transitioned to confirmed air after {@code sinceVersion} (non-destructive). */
    List<Long> reconfirmedAirCellsSince(long sinceVersion) {
        if (reconfirmedAir.isEmpty() || syncVersion <= sinceVersion) return List.of();
        List<Long> out = new ArrayList<>();
        for (var secEntry : reconfirmedAir.entrySet()) {
            if (unknownSections.contains(secEntry.getKey())) continue;
            for (var e : secEntry.getValue().entrySet()) {
                if (e.getValue() > sinceVersion) out.add(e.getKey());
            }
        }
        return out;
    }

    boolean containsWound(BlockPos pos) {
        Section section = sectionOrNull(pos.getX(), pos.getY(), pos.getZ());
        if (section == null || unknownSections.contains(section)) {
            return false;
        }
        long[] holes = verifiedBySection.get(section);
        return holes != null && Arrays.binarySearch(holes, pos.asLong()) >= 0;
    }

    /** Hot-path chunk read via {@code getChunkNow} only. Returns {@code null} if cold/out of bounds. */
    static BlockState liveState(ServerLevel level, BlockPos pos) {
        int sectionIndex = level.getSectionIndex(pos.getY());
        if (sectionIndex < 0 || sectionIndex >= level.getSectionsCount()) {
            return null;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return null;
        }
        var section = chunk.getSection(sectionIndex);
        if (section.hasOnlyAir()) {
            return Blocks.AIR.defaultBlockState();
        }
        return section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }

    /**
     * Checks live block state at a wound cell without force-loading chunks.
     * Returns {@code GLASS} for glass-lined wounds, {@code OCCUPIED} for non-air/non-glass blocks,
     * {@code AIR} for open holes, or {@code UNKNOWN} if the chunk is cold/unverified/out of bounds.
     */
    CellStatus cellStatus(ServerLevel level, BlockPos pos) {
        if (isUnknown(pos)) {
            return CellStatus.UNKNOWN;
        }
        BlockState state = liveState(level, pos);
        if (state == null) {
            return CellStatus.UNKNOWN;
        }
        if (state.is(Blocks.GLASS)) {
            return CellStatus.GLASS;
        }
        return state.isAir() ? CellStatus.AIR : CellStatus.OCCUPIED;
    }

    /**
     * Adapter delegating 1:1 {@code body_v1} inspection directly to {@link WoundFront#inspect}.
     * Builds a bounded 3x3x3 {@link CellGrid} from {@code getChunkNow} reads only.
     * Returns {@link Optional#empty()} if the target section is cold/unverified/out of bounds (fail-closed).
     * Repair source neighbors must match authored palette and not be marked UNKNOWN or persistently damaged.
     */
    Optional<WoundFront> inspect(
            ServerLevel level,
            StormVolume volume,
            BlockPos target,
            Predicate<BlockPos> protectedCell,
            Predicate<BlockPos> connected) {
        if (isUnknown(target)) {
            return Optional.empty();
        }
        BlockState targetState = liveState(level, target);
        if (targetState == null) {
            return Optional.empty();
        }
        BlockState[] palette = paletteFor(volume);
        Set<BlockPos> coldNeighbors = new HashSet<>(4);
        CellGrid window = CellGrid.of(
                target.offset(-1, -1, -1),
                target.offset(1, 1, 1),
                p -> {
                    if (p.equals(target)) {
                        return targetState;
                    }
                    if (isUnknown(p)) {
                        coldNeighbors.add(p.immutable());
                        return Blocks.AIR.defaultBlockState();
                    }
                    BlockState s = liveState(level, p);
                    if (s == null) {
                        coldNeighbors.add(p.immutable());
                        return Blocks.AIR.defaultBlockState();
                    }
                    return s;
                });
        Predicate<BlockPos> isTissue = p -> {
            if (coldNeighbors.contains(p) || isUnknown(p)) {
                return false;
            }
            int baseState = volume.stateAt(p.getX(), p.getY(), p.getZ());
            if (baseState <= 0 || baseState >= palette.length) {
                return false;
            }
            if (p.equals(target)) {
                return true;
            }
            BlockState live = window.getBlockState(p);
            if (live.is(Blocks.GLASS)) {
                return true;
            }
            return !isUnknownCell(p) && !isPersistentlyDamaged(p) && live.equals(palette[baseState]);
        };
        Predicate<BlockPos> isDamaged = p -> containsWound(p) || isPersistentlyDamaged(p);
        return Optional.of(WoundFront.inspect(window, target, isTissue, isDamaged, protectedCell, connected));
    }
}
