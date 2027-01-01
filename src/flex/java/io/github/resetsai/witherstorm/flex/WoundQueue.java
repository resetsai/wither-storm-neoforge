package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/**
 * Deterministic, incremental anatomical priority selector for 1:1 full-body wounds.
 * Priority tuple: {@code (tier, headUrgency, distanceToSqr, BlockPos::compareTo)}.
 * Never scans the full body volume; ingests only dirty sections from {@link BodyWounds}.
 */
final class WoundQueue {
    static final int TIER_OPTICAL_CORE = 0;
    static final int TIER_CORE_AND_EYE_RIM = 1;
    static final int TIER_JAW = 2;
    static final int TIER_BODY = 3;

    static final int URGENCY_BLINDED = 0;
    static final int URGENCY_LATCHED = 1;
    static final int URGENCY_UNLATCHED = 2;

    static final int KNOCKDOWN_COOLDOWN_TICKS = 70;
    private static final Direction[] FACES = Direction.values();

    record Candidate(BlockPos pos, WoundFront front, int tier, int headUrgency) {}

    record Selection(Optional<Candidate> ready, Optional<BlockPos> newlyLined) {}

    private record Entry(BlockPos pos, int tier, int headUrgency, double distSqr) {}

    private final StormEyeLayout[] eyes;
    private final Map<Section, BlockPos[]> activeBySection = new HashMap<>();
    private final Map<BlockPos, Long> linedUntil = new HashMap<>();
    private final Map<BlockPos, Integer> linedFaceMask = new HashMap<>();
    private final Map<BlockPos, Long> cooldownUntil = new HashMap<>();
    private int seenClearGeneration;
    private long seenSyncVersion;

    WoundQueue(StormRig rig) {
        int count = StormEyeLayout.REGIONS.length;
        this.eyes = new StormEyeLayout[count];
        for (int i = 0; i < count; i++) {
            this.eyes[i] = new StormEyeLayout(rig, StormEyeLayout.REGIONS[i]);
        }
    }

    /** Clears all queued sections and cooldown state. */
    void clear() {
        activeBySection.clear();
        linedUntil.clear();
        linedFaceMask.clear();
        cooldownUntil.clear();
        seenSyncVersion = 0L;
    }

    /** Computes 6-bit axial mask of live {@link Blocks#GLASS} neighbors without loading cold chunks. */
    static int glassFaceMask(ServerLevel level, BodyWounds wounds, StormVolume volume, BlockPos pos) {
        int mask = 0;
        for (Direction face : FACES) {
            var next = pos.relative(face);
            if (wounds.isUnknown(next) || volume.stateAt(next.getX(), next.getY(), next.getZ()) <= 0) {
                continue;
            }
            var state = BodyWounds.liveState(level, next);
            if (state != null && state.is(Blocks.GLASS)) {
                mask |= 1 << face.get3DDataValue();
            }
        }
        return mask;
    }

    /** Records glass-lining debounce using {@link WoundFront#GLASS_DEFLECT_COOLDOWN_TICKS}. */
    void recordGlassLined(BlockPos pos, long nowTick) {
        recordGlassLined(pos, nowTick, 0);
    }

    void recordGlassLined(BlockPos pos, long nowTick, int faceMask) {
        var key = pos.immutable();
        linedUntil.put(key, nowTick + WoundFront.GLASS_DEFLECT_COOLDOWN_TICKS);
        if (faceMask != 0) linedFaceMask.put(key, faceMask);
        else linedFaceMask.remove(key);
    }

    /** Clears glass-lining debounce on {@code pos} alone (never clears unrelated neighbors). */
    void clearGlassDebounceSingle(BlockPos pos) {
        linedUntil.remove(pos);
        linedFaceMask.remove(pos);
    }

    /**
     * Clears glass-lining debounce at {@code pos} and removes only the opposite directional bit from
     * any 6-axial neighbor debounced by {@link WoundFront.Reason#GLASS_FACE}; a neighbor's debounce
     * expires only once all of its recorded glass faces have been cleared.
     */
    void clearGlassDebounce(BlockPos pos) {
        clearGlassDebounceSingle(pos);
        if (linedFaceMask.isEmpty()) return;
        for (Direction face : FACES) {
            var neighbor = pos.relative(face);
            Integer mask = linedFaceMask.get(neighbor);
            if (mask == null) continue;
            int remaining = mask & ~(1 << face.getOpposite().get3DDataValue());
            if (remaining == 0) {
                linedFaceMask.remove(neighbor);
                linedUntil.remove(neighbor);
            } else {
                linedFaceMask.put(neighbor, remaining);
            }
        }
    }

    /** Returns true iff {@code pos} is currently under active glass-lining debounce at {@code nowTick}. */
    boolean isGlassDebounced(BlockPos pos, long nowTick) {
        return onCooldown(linedUntil, pos, nowTick);
    }

    /** Records knockdown re-dispatch cooldown (default 70 ticks per locked P5). */
    void recordKnockdown(BlockPos pos, long nowTick) {
        cooldownUntil.put(pos.immutable(), nowTick + KNOCKDOWN_COOLDOWN_TICKS);
    }

    void recordKnockdown(BlockPos pos, long nowTick, int ticks) {
        cooldownUntil.put(pos.immutable(), nowTick + ticks);
    }

    /** Incrementally pulls only dirty sections from {@link BodyWounds}. */
    void sync(BodyWounds wounds) {
        int gen = wounds.clearGeneration();
        if (gen != seenClearGeneration) {
            seenClearGeneration = gen;
            seenSyncVersion = 0L;
            activeBySection.clear();
            linedUntil.clear();
            linedFaceMask.clear();
            cooldownUntil.clear();
        }
        long targetVersion = wounds.syncVersion();
        if (targetVersion == seenSyncVersion) {
            return;
        }
        List<Long> reconfirmed = wounds.reconfirmedAirCellsSince(seenSyncVersion);
        if (!linedUntil.isEmpty() && !reconfirmed.isEmpty()) {
            for (long packed : reconfirmed) {
                clearGlassDebounce(BlockPos.of(packed));
            }
        }
        List<Section> dirty = wounds.dirtySectionsSince(seenSyncVersion);
        for (Section section : dirty) {
            if (wounds.isUnknown(section)) {
                activeBySection.remove(section);
                continue;
            }
            long[] holes = wounds.holesIn(section);
            if (holes.length == 0) {
                activeBySection.remove(section);
                continue;
            }
            BlockPos[] positions = new BlockPos[holes.length];
            for (int i = 0; i < holes.length; i++) {
                positions[i] = BlockPos.of(holes[i]);
            }
            activeBySection.put(section, positions);
        }
        seenSyncVersion = targetVersion;
    }

    /** Drops expired glass-lining and knockdown cooldown timestamps. */
    void pruneExpired(long nowTick) {
        linedUntil.entrySet().removeIf(e -> {
            if (e.getValue() <= nowTick) {
                linedFaceMask.remove(e.getKey());
                return true;
            }
            return false;
        });
        cooldownUntil.values().removeIf(until -> until <= nowTick);
    }

    private static boolean onCooldown(Map<BlockPos, Long> map, BlockPos pos, long nowTick) {
        Long until = map.get(pos);
        return until != null && until > nowTick;
    }

    int classifyTier(BlockPos pos, int[] headOut, int[] channelMaskOut) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        for (int h = 0; h < eyes.length; h++) {
            StormEyeLayout layout = eyes[h];
            int slot = layout.region.slot(x, y, z);
            if (slot < 0 || layout.material[slot] == 0) {
                continue;
            }
            int bit = layout.address[slot];
            int channelMask = 0;
            for (int ch = 0; ch < layout.core.length; ch++) {
                if (layout.core[ch].get(bit)) {
                    channelMask |= 1 << ch;
                }
            }
            if (channelMask != 0) {
                headOut[0] = h;
                channelMaskOut[0] = channelMask;
                return TIER_OPTICAL_CORE;
            }
            return TIER_CORE_AND_EYE_RIM;
        }
        if (StormWindows.CORE.owners.contains(x, y, z)) {
            return TIER_CORE_AND_EYE_RIM;
        }
        if (StormWindows.JAW.owners.contains(x, y, z)) {
            return TIER_JAW;
        }
        return TIER_BODY;
    }

    /**
     * Explicit optical urgency from {@link StormEyeMask#latches()}:
     * bit 4 (16) = full-eye blind latch (highest), bit {@code 1 << channel} = channel latch,
     * otherwise unlatched (including {@link StormEyeMask#UNVERIFIED}).
     */
    static int headUrgency(StormEyeMask mask, int channelMask) {
        if (mask == StormEyeMask.UNVERIFIED) {
            return URGENCY_UNLATCHED;
        }
        int latches = mask.latches();
        if ((latches & 16) != 0) {
            return URGENCY_BLINDED;
        }
        if ((latches & channelMask) != 0) {
            return URGENCY_LATCHED;
        }
        return URGENCY_UNLATCHED;
    }

    Optional<Candidate> selectNext(
            ServerLevel level,
            BodyWounds wounds,
            StormVolume volume,
            BlockPos anchor,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> connected) {
        return selectNext(level, wounds, volume, anchor, nowTick, leased, p -> false, connected,
                head -> StormEyeLedger.sample(level, head));
    }

    Optional<Candidate> selectNext(
            ServerLevel level,
            BodyWounds wounds,
            StormVolume volume,
            BlockPos anchor,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> connected,
            IntFunction<StormEyeMask> eyeMaskSampler) {
        return selectNext(level, wounds, volume, anchor, nowTick, leased, p -> false, connected, eyeMaskSampler);
    }

    Optional<Candidate> selectNext(
            ServerLevel level,
            BodyWounds wounds,
            StormVolume volume,
            BlockPos anchor,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> reserved,
            Predicate<BlockPos> connected,
            IntFunction<StormEyeMask> eyeMaskSampler) {
        return selectWithLiningFeedback(
                level, wounds, volume, anchor, nowTick, leased, reserved, connected, eyeMaskSampler).ready();
    }

    /**
     * Separates transient in-flight {@code leased} targets from permanent {@code reserved} cells
     * passed to {@link BodyWounds#inspect}, and reports the first newly debounced glass-lined wound
     * when no READY wound is available so callers can emit ADR 0003 {@code LINED_BLOCKED} feedback.
     */
    Selection selectWithLiningFeedback(
            ServerLevel level,
            BodyWounds wounds,
            StormVolume volume,
            BlockPos anchor,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> reserved,
            Predicate<BlockPos> connected,
            IntFunction<StormEyeMask> eyeMaskSampler) {
        if (!level.getServer().isSameThread() || level.noSave) {
            return new Selection(Optional.empty(), Optional.empty());
        }
        sync(wounds);
        pruneExpired(nowTick);
        if (activeBySection.isEmpty()) {
            return new Selection(Optional.empty(), Optional.empty());
        }
        List<Entry> ranked = new ArrayList<>();
        int[] headOut = new int[1];
        int[] channelOut = new int[1];
        for (var mapEntry : activeBySection.entrySet()) {
            if (wounds.isUnknown(mapEntry.getKey())) {
                continue;
            }
            for (BlockPos pos : mapEntry.getValue()) {
                if (leased.test(pos)
                        || onCooldown(linedUntil, pos, nowTick)
                        || onCooldown(cooldownUntil, pos, nowTick)) {
                    continue;
                }
                int tier = classifyTier(pos, headOut, channelOut);
                int urgency = tier == TIER_OPTICAL_CORE
                        ? headUrgency(eyeMaskSampler.apply(headOut[0]), channelOut[0])
                        : URGENCY_UNLATCHED;
                ranked.add(new Entry(pos, tier, urgency, pos.distSqr(anchor)));
            }
        }
        ranked.sort(Comparator.comparingInt(Entry::tier)
                .thenComparingInt(Entry::headUrgency)
                .thenComparingDouble(Entry::distSqr)
                .thenComparing(Entry::pos));
        BlockPos firstNewlyLined = null;
        for (Entry entry : ranked) {
            Optional<WoundFront> inspected = wounds.inspect(level, volume, entry.pos, reserved, connected);
            if (inspected.isEmpty()) {
                continue;
            }
            WoundFront front = inspected.get();
            if (front.linedBlocked()) {
                int mask = front.reason() == WoundFront.Reason.GLASS_FACE ? glassFaceMask(level, wounds, volume, entry.pos) : 0;
                recordGlassLined(entry.pos, nowTick, mask);
                if (firstNewlyLined == null) {
                    firstNewlyLined = entry.pos;
                }
                continue;
            }
            if (front.reason() == WoundFront.Reason.READY) {
                return new Selection(
                        Optional.of(new Candidate(entry.pos, front, entry.tier, entry.headUrgency)),
                        Optional.empty());
            }
        }
        return new Selection(Optional.empty(), Optional.ofNullable(firstNewlyLined));
    }
}
