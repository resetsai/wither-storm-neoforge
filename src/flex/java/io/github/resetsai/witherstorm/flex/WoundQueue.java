package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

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

    record Candidate(BlockPos pos, WoundFront front, int tier, int headUrgency) {}

    private record Entry(BlockPos pos, int tier, int headUrgency, double distSqr) {}

    private final StormEyeLayout[] eyes;
    private final Map<Section, BlockPos[]> activeBySection = new HashMap<>();
    private final Map<BlockPos, Long> linedUntil = new HashMap<>();
    private final Map<BlockPos, Long> cooldownUntil = new HashMap<>();
    private int seenClearGeneration;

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
        cooldownUntil.clear();
    }

    /** Records glass-lining debounce using {@link WoundFront#GLASS_DEFLECT_COOLDOWN_TICKS}. */
    void recordGlassLined(BlockPos pos, long nowTick) {
        linedUntil.put(pos.immutable(), nowTick + WoundFront.GLASS_DEFLECT_COOLDOWN_TICKS);
    }

    /** Immediately clears glass-lining debounce when glass is broken at {@code pos}. */
    void clearGlassDebounce(BlockPos pos) {
        linedUntil.remove(pos);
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
            activeBySection.clear();
        }
        List<Section> reconfirmed = wounds.drainReconfirmedAirSections();
        if (!linedUntil.isEmpty() && !reconfirmed.isEmpty()) {
            for (Section section : reconfirmed) {
                if (wounds.isUnknown(section)) {
                    continue;
                }
                long[] holes = wounds.holesIn(section);
                if (holes.length == 0) {
                    continue;
                }
                linedUntil.keySet().removeIf(pos ->
                        Section.at(pos.getX(), pos.getY(), pos.getZ()).equals(section)
                                && Arrays.binarySearch(holes, pos.asLong()) >= 0);
            }
        }
        List<Section> dirty = wounds.drainDirtySections();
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
    }

    /** Drops expired glass-lining and knockdown cooldown timestamps. */
    void pruneExpired(long nowTick) {
        linedUntil.values().removeIf(until -> until <= nowTick);
        cooldownUntil.values().removeIf(until -> until <= nowTick);
    }

    private static boolean onCooldown(Map<BlockPos, Long> map, BlockPos pos, long nowTick) {
        Long until = map.get(pos);
        return until != null && until > nowTick;
    }

    int classifyTier(BlockPos pos, int[] headOut, int[] channelOut) {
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
            for (int ch = 0; ch < layout.core.length; ch++) {
                if (layout.core[ch].get(bit)) {
                    headOut[0] = h;
                    channelOut[0] = ch;
                    return TIER_OPTICAL_CORE;
                }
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
    static int headUrgency(StormEyeMask mask, int channel) {
        if (mask == StormEyeMask.UNVERIFIED) {
            return URGENCY_UNLATCHED;
        }
        int latches = mask.latches();
        if ((latches & 16) != 0) {
            return URGENCY_BLINDED;
        }
        if ((latches & (1 << channel)) != 0) {
            return URGENCY_LATCHED;
        }
        return URGENCY_UNLATCHED;
    }

    /**
     * Selects the highest-priority ready wound not leased or on cooldown.
     * Glass-lined candidates encountered during inspection are automatically debounced.
     */
    Optional<Candidate> selectNext(
            ServerLevel level,
            BodyWounds wounds,
            StormVolume volume,
            BlockPos anchor,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> connected) {
        return selectNext(level, wounds, volume, anchor, nowTick, leased, connected,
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
        sync(wounds);
        pruneExpired(nowTick);
        if (activeBySection.isEmpty()) {
            return Optional.empty();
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
        for (Entry entry : ranked) {
            Optional<WoundFront> inspected = wounds.inspect(level, volume, entry.pos, leased, connected);
            if (inspected.isEmpty()) {
                continue;
            }
            WoundFront front = inspected.get();
            if (front.linedBlocked()) {
                recordGlassLined(entry.pos, nowTick);
                continue;
            }
            if (front.reason() == WoundFront.Reason.READY) {
                return Optional.of(new Candidate(entry.pos, front, entry.tier, entry.headUrgency));
            }
        }
        return Optional.empty();
    }
}
