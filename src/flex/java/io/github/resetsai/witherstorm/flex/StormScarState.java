package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;

/**
 * Pure non-GL client scar stream replica state machine.
 * Enforces monotonic streamEpoch/revision ordering, bounded recovery after projection budget exhaustion,
 * deterministic section order, precomputed zero-allocation hole masks, and never exposes a sparse replica.
 */
final class StormScarState {
    private static final long[] EMPTY = new long[0];
    private static final int BUDGET_RETRY_PER_PASS = 4;
    private static final int MAX_BUDGET_DEFERRED = 512;

    private UUID activeId;
    private long activeEpoch;
    private long latestTime;
    private long latestRevision;
    private StormEdits replica;
    private StormEdits completeEdits;
    private final Map<Section, StormEditsSnapshot> pending = new LinkedHashMap<>();
    private final Map<Section, StormEditsSnapshot> budgetDeferred = new LinkedHashMap<>();
    private final Map<Section, Long> sectionRevisions = new HashMap<>();
    private final Map<Section, long[]> sectionHoles = new LinkedHashMap<>();
    private final Set<Section> dirtySections = new LinkedHashSet<>();
    private long[] cachedOpenings = EMPTY;
    private boolean openingsDirty;
    private int totalHoles;
    private boolean intact = true;
    private boolean fullRepackPending;
    private boolean holesRemoved;
    private int lastReplicaEdits = -1;
    private int lastReplicaSections = -1;
    private boolean budgetRetryPending;

    boolean active() {
        return activeId != null;
    }

    boolean unedited() {
        return intact && pending.isEmpty() && budgetDeferred.isEmpty();
    }

    boolean hasUpdates() {
        return !pending.isEmpty() || !dirtySections.isEmpty() || fullRepackPending || budgetRetryPending;
    }

    boolean fullRepackPending() {
        return fullRepackPending;
    }

    boolean consumeHolesRemoved() {
        boolean removed = holesRemoved;
        holesRemoved = false;
        return removed;
    }

    int deferredBudgetCount() {
        return budgetDeferred.size();
    }

    long latestRevision() {
        return latestRevision;
    }

    int totalHoles() {
        return totalHoles;
    }

    Map<Section, long[]> sectionHoles() {
        return sectionHoles;
    }

    Set<Section> dirtySections() {
        return dirtySections;
    }

    /** Returns only a complete display projection; null lets window views fall back to authored baseline. */
    StormEdits edits() {
        return completeEdits;
    }

    void setCompleteEdits(StormEdits next) {
        completeEdits = next;
    }

    void finishFrame() {
        intact = totalHoles == 0;
        dirtySections.clear();
        fullRepackPending = false;
    }

    void onDiscardMesh() {
        completeEdits = null;
        fullRepackPending = !sectionHoles.isEmpty();
    }

    private void resetState() {
        latestTime = 0;
        latestRevision = 0;
        replica = null;
        pending.clear();
        budgetDeferred.clear();
        sectionRevisions.clear();
        sectionHoles.clear();
        dirtySections.clear();
        cachedOpenings = EMPTY;
        openingsDirty = false;
        totalHoles = 0;
        intact = true;
        fullRepackPending = true;
        holesRemoved = true;
        lastReplicaEdits = -1;
        lastReplicaSections = -1;
        budgetRetryPending = false;
    }

    void clear() {
        activeId = null;
        activeEpoch = 0;
        resetState();
        completeEdits = null;
        fullRepackPending = false;
    }

    void receive(StormScarPacket value) {
        if (!value.id().equals(activeId)) {
            activeId = value.id();
            activeEpoch = value.streamEpoch();
            resetState();
        } else if (value.streamEpoch() < activeEpoch) {
            return;
        } else if (value.streamEpoch() > activeEpoch) {
            activeEpoch = value.streamEpoch();
            resetState();
        } else if (value.reset()) {
            if (value.time() < latestTime
                    || value.revision() < latestRevision
                    || (value.time() == latestTime && value.revision() == latestRevision)) {
                return;
            }
            resetState();
        }
        if (value.time() > latestTime) {
            latestTime = value.time();
        }
        if (value.revision() > latestRevision) {
            latestRevision = value.revision();
        }
        for (byte[] raw : value.sections()) {
            StormEditsSnapshot snap;
            try {
                snap = StormEditsSnapshot.decode(raw);
            } catch (IllegalArgumentException invalid) {
                LogUtils.getLogger().warn("STORM_SCAR_VIEW dropped malformed snapshot: {}", invalid.getMessage());
                continue;
            }
            Long installedRev = sectionRevisions.get(snap.section());
            if (installedRev != null && snap.revision() < installedRev) {
                continue;
            }
            var deferred = budgetDeferred.get(snap.section());
            if (deferred != null && snap.revision() < deferred.revision()) {
                continue;
            }
            if (deferred != null) {
                budgetDeferred.remove(snap.section());
            }
            var existing = pending.get(snap.section());
            if (existing == null || snap.revision() > existing.revision()) {
                pending.put(snap.section(), snap);
            }
        }
    }

    long[] openings() {
        if (openingsDirty) {
            long[] out = new long[totalHoles];
            int i = 0;
            for (long[] arr : sectionHoles.values()) {
                System.arraycopy(arr, 0, out, i, arr.length);
                i += arr.length;
            }
            Arrays.sort(out);
            cachedOpenings = out;
            openingsDirty = false;
        }
        return cachedOpenings.clone();
    }

    /** Builds a precomputed per-64^3-page primitive BitSet omit mask for zero-allocation EXACT repack. */
    StormPatch.Owners buildHoleMask() {
        return holeMask(sectionHoles.values());
    }

    static StormPatch.Owners holeMask(Iterable<long[]> holesBySection) {
        return new HoleMask(holesBySection);
    }

    private static final class HoleMask implements StormPatch.Owners {
        private final HashMap<Long, BitSet> byPage = new HashMap<>();
        private boolean hasLast;
        private long lastKey;
        private BitSet lastSet;

        private static long pageKey(int x, int y, int z) {
            return BlockPos.asLong(x >> 6, y >> 6, z >> 6);
        }

        private static int pageIndex(int x, int y, int z) {
            return (x & 63) | ((y & 63) << 6) | ((z & 63) << 12);
        }

        HoleMask(Iterable<long[]> holesBySection) {
            for (long[] arr : holesBySection) {
                for (long encoded : arr) {
                    int x = BlockPos.getX(encoded);
                    int y = BlockPos.getY(encoded);
                    int z = BlockPos.getZ(encoded);
                    for (int i = x - 1; i <= x + 1; i++) {
                        for (int j = y - 1; j <= y + 1; j++) {
                            for (int k = z - 1; k <= z + 1; k++) {
                                long pk = pageKey(i, j, k);
                                if (!hasLast || pk != lastKey) {
                                    lastSet = byPage.computeIfAbsent(pk, ignored -> new BitSet());
                                    lastKey = pk;
                                    hasLast = true;
                                }
                                lastSet.set(pageIndex(i, j, k));
                            }
                        }
                    }
                }
            }
            hasLast = false;
            lastSet = null;
        }

        @Override
        public boolean include(int x, int y, int z) {
            long pk = pageKey(x, y, z);
            BitSet set;
            if (hasLast && pk == lastKey) {
                set = lastSet;
            } else {
                set = byPage.get(pk);
                lastKey = pk;
                lastSet = set;
                hasLast = true;
            }
            return set != null && set.get(pageIndex(x, y, z));
        }
    }

    private static long[] extractAirHoles(StormEditsSnapshot snap, StormEdits target) {
        if (!snap.known() || snap.size() == 0) {
            return EMPTY;
        }
        var section = snap.section();
        var vol = target.volume();
        int bx = section.x() << 4;
        int by = section.y() << 4;
        int bz = section.z() << 4;
        long[] buf = new long[Math.min(16, snap.size())];
        int n = 0;
        for (int i = 0; i < snap.size(); i++) {
            if (!snap.cell(i).equals(Cell.AIR)) {
                continue;
            }
            int slot = snap.slot(i);
            int x = bx + (slot & 15);
            int z = bz + ((slot >>> 4) & 15);
            int y = by + ((slot >>> 8) & 15);
            if (vol.stateAt(x, y, z) <= 0) {
                continue;
            }
            if (n == buf.length) {
                buf = Arrays.copyOf(buf, n * 2);
            }
            buf[n++] = BlockPos.asLong(x, y, z);
        }
        if (n == 0) {
            return EMPTY;
        }
        long[] out = Arrays.copyOf(buf, n);
        Arrays.sort(out);
        return out;
    }

    private static boolean anyHoleRemoved(long[] prev, long[] next) {
        if (prev == null || prev.length == 0) {
            return false;
        }
        if (next.length == 0) {
            return true;
        }
        for (long h : prev) {
            if (Arrays.binarySearch(next, h) < 0) {
                return true;
            }
        }
        return false;
    }

    private boolean tryInstall(StormEditsSnapshot snap, boolean logWarning) {
        var sec = snap.section();
        Long installedRev = sectionRevisions.get(sec);
        if (installedRev != null && snap.revision() < installedRev) {
            return true;
        }
        StormEdits.Change change;
        try {
            change = replica.install(snap);
        } catch (IllegalArgumentException invalid) {
            LogUtils.getLogger().warn("STORM_SCAR_VIEW rejected invalid snapshot section={}: {}",
                    sec, invalid.getMessage());
            return true;
        } catch (IllegalStateException exhausted) {
            var prev = budgetDeferred.get(sec);
            if (prev == null || snap.revision() >= prev.revision()) {
                if (prev == null && budgetDeferred.size() >= MAX_BUDGET_DEFERRED) {
                    var oldest = budgetDeferred.entrySet().iterator();
                    oldest.next();
                    oldest.remove();
                }
                budgetDeferred.remove(sec);
                budgetDeferred.put(sec, snap);
            }
            if (logWarning) {
                LogUtils.getLogger().warn("STORM_SCAR_VIEW deferred snapshot section={}: {}",
                        sec, exhausted.getMessage());
            }
            return false;
        }
        budgetDeferred.remove(sec);
        sectionRevisions.put(sec, snap.revision());
        long[] nextHoles = extractAirHoles(snap, replica);
        long[] prevHoles = sectionHoles.get(sec);
        int prevLen = prevHoles == null ? 0 : prevHoles.length;
        if (anyHoleRemoved(prevHoles, nextHoles)) {
            holesRemoved = true;
        }
        if (nextHoles.length == 0) {
            sectionHoles.remove(sec);
        } else {
            sectionHoles.put(sec, nextHoles);
        }
        totalHoles += nextHoles.length - prevLen;
        if (change.changed() || prevLen != nextHoles.length) {
            dirtySections.add(sec);
            openingsDirty = true;
        }
        return true;
    }

    /** Drains queued snapshots into the client replica and retries budget-deferred sections when capacity frees. */
    void installPending(StormVolume volume) {
        if (replica == null) {
            replica = StormEdits.replica(volume);
            fullRepackPending = true;
        } else if (replica.volume() != volume) {
            resetState();
            replica = StormEdits.replica(volume);
        }
        if (pending.isEmpty() && !budgetRetryPending) {
            return;
        }
        int editsBefore = replica.editCount();
        int sectionsBefore = replica.sectionCount();
        boolean capacityFreed = lastReplicaEdits >= 0
                && (editsBefore < lastReplicaEdits || sectionsBefore < lastReplicaSections);
        boolean deferredThisPass = false;

        for (var snap : pending.values()) {
            if (!tryInstall(snap, true)) {
                deferredThisPass = true;
            }
        }
        pending.clear();

        capacityFreed |= replica.editCount() < editsBefore || replica.sectionCount() < sectionsBefore;
        budgetRetryPending = false;
        if (!budgetDeferred.isEmpty() && capacityFreed) {
            int budget = Math.min(BUDGET_RETRY_PER_PASS, budgetDeferred.size());
            var it = budgetDeferred.entrySet().iterator();
            List<StormEditsSnapshot> retry = new ArrayList<>(budget);
            while (budget-- > 0 && it.hasNext()) {
                retry.add(it.next().getValue());
                it.remove();
            }
            for (var snap : retry) {
                if (!tryInstall(snap, false)) {
                    deferredThisPass = true;
                }
            }
            budgetRetryPending = !budgetDeferred.isEmpty() && !deferredThisPass;
        }
        lastReplicaEdits = replica.editCount();
        lastReplicaSections = replica.sectionCount();
        intact = totalHoles == 0;
    }
}
