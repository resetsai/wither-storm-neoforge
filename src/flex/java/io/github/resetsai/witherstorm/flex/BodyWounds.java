package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
 * strictly fail closed (never returned as repairable). All live reads use {@code getChunkNow}.
 */
final class BodyWounds {
    private static final long[] EMPTY_HOLES = new long[0];

    enum CellStatus { AIR, GLASS, OCCUPIED, UNKNOWN }

    private final Map<Section, long[]> verifiedBySection = new HashMap<>();
    private final Set<Section> unknownSections = new HashSet<>();
    private final Map<Long, Set<Section>> sectionsByColumn = new HashMap<>();
    private final LinkedHashSet<Section> dirtySections = new LinkedHashSet<>();
    private int woundCount;
    private int clearGeneration;

    private static long columnKey(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xffffffffL);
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

    /** Records verified air-hole wounds for a loaded {@code body_v1} section. */
    void recordSection(Section section, long[] holes) {
        long[] next = holes == null || holes.length == 0 ? EMPTY_HOLES : holes.clone();
        long[] prev = verifiedBySection.get(section);
        boolean wasUnknown = unknownSections.remove(section);
        if (prev != null && Arrays.equals(prev, next) && !wasUnknown) {
            return;
        }
        int prevLen = prev == null ? 0 : prev.length;
        woundCount += next.length - prevLen;
        if (next.length == 0) {
            verifiedBySection.remove(section);
            untrackSection(section);
        } else {
            verifiedBySection.put(section, next);
            trackSection(section);
        }
        dirtySections.add(section);
    }

    /** Marks a single section unknown/cold and removes it from repairable wounds (fail-closed). */
    void markUnknown(Section section) {
        long[] prev = verifiedBySection.remove(section);
        if (prev != null) {
            woundCount -= prev.length;
        }
        boolean added = unknownSections.add(section);
        if (added) {
            trackSection(section);
        }
        if (prev != null || added) {
            dirtySections.add(section);
        }
    }

    /** Marks all tracked sections in an unloaded chunk column as unknown/cold (fail-closed). */
    void markChunkUnknown(int chunkX, int chunkZ) {
        Set<Section> column = sectionsByColumn.get(columnKey(chunkX, chunkZ));
        if (column == null || column.isEmpty()) {
            return;
        }
        for (Section section : column) {
            long[] prev = verifiedBySection.remove(section);
            if (prev != null) {
                woundCount -= prev.length;
            }
            boolean added = unknownSections.add(section);
            if (prev != null || added) {
                dirtySections.add(section);
            }
        }
    }

    /** Removes all tracked state on server stop / world reset. */
    void clear() {
        verifiedBySection.clear();
        unknownSections.clear();
        sectionsByColumn.clear();
        dirtySections.clear();
        woundCount = 0;
        clearGeneration++;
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
        return unknownSections.contains(Section.at(pos.getX(), pos.getY(), pos.getZ()));
    }

    Collection<Section> verifiedSections() {
        return Collections.unmodifiableSet(verifiedBySection.keySet());
    }

    long[] holesIn(Section section) {
        long[] holes = verifiedBySection.get(section);
        return holes == null ? EMPTY_HOLES : holes;
    }

    /** Returns and clears sections updated since the last drain for incremental queue sync. */
    List<Section> drainDirtySections() {
        if (dirtySections.isEmpty()) {
            return List.of();
        }
        List<Section> batch = List.copyOf(dirtySections);
        dirtySections.clear();
        return batch;
    }

    boolean containsWound(BlockPos pos) {
        Section section = Section.at(pos.getX(), pos.getY(), pos.getZ());
        if (unknownSections.contains(section)) {
            return false;
        }
        long[] holes = verifiedBySection.get(section);
        if (holes == null) {
            return false;
        }
        long key = pos.asLong();
        for (long hole : holes) {
            if (hole == key) {
                return true;
            }
        }
        return false;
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
     * {@code AIR} for open holes, or {@code UNKNOWN} if the chunk is cold/unverified.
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
     * Returns {@link Optional#empty()} if the target section is cold/unverified (fail-closed).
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
        Predicate<BlockPos> isTissue = p -> !coldNeighbors.contains(p)
                && !isUnknown(p)
                && volume.stateAt(p.getX(), p.getY(), p.getZ()) > 0;
        Predicate<BlockPos> isDamaged = this::containsWound;
        return Optional.of(WoundFront.inspect(window, target, isTissue, isDamaged, protectedCell, connected));
    }
}
