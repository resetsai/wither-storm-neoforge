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
 * Enforces monotonic streamEpoch/revision ordering, atomic reset validation, bounded multi-pass
 * recovery after projection budget exhaustion, and incremental zero-allocation per-page hole masks.
 */
final class StormScarState {
    private static final long[] EMPTY = new long[0];
    private static final int BUDGET_RETRY_PER_PASS = 4;
    private static final int MAX_BUDGET_DEFERRED = 512;

    private record StagedReset(
            UUID id, long epoch, long time, long revision,
            List<StormEditsSnapshot> base,
            Map<Section, StormEditsSnapshot> continuations,
            long contTime, long contRevision, boolean overflowed) {}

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
    private final StormHoleMask holeMask = new StormHoleMask();
    private long[] cachedOpenings = EMPTY;
    private boolean openingsDirty;
    private int totalHoles;
    private boolean intact = true;
    private boolean fullRepackPending;
    private boolean holesRemoved;
    private int lastReplicaEdits = -1;
    private int lastReplicaSections = -1;
    private boolean budgetRetryPending;
    private int budgetRetryRemaining;
    private boolean resyncRequired;
    private UUID pendingResyncId;
    private boolean retryRebuild;
    private StagedReset stagedReset;

    boolean active() {
        return activeId != null || stagedReset != null;
    }

    boolean unedited() {
        return intact && pending.isEmpty() && budgetDeferred.isEmpty()
                && !resyncRequired && stagedReset == null;
    }

    boolean hasUpdates() {
        return !pending.isEmpty() || !dirtySections.isEmpty()
                || fullRepackPending || budgetRetryPending || stagedReset != null;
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

    boolean needsResync() {
        return resyncRequired;
    }

    UUID activeId() {
        return activeId;
    }

    UUID resyncId() {
        return activeId != null ? activeId : pendingResyncId;
    }

    boolean budgetRetryPending() {
        return budgetRetryPending;
    }

    int stagedContinuationCount() {
        return stagedReset == null ? 0 : stagedReset.continuations().size();
    }

    boolean retryRebuild() {
        return retryRebuild;
    }

    void markRebuildFailed() {
        retryRebuild = true;
    }

    void clearRetryRebuild() {
        retryRebuild = false;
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
        return resyncRequired ? null : completeEdits;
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
        retryRebuild = false;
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
        holeMask.clear();
        cachedOpenings = EMPTY;
        openingsDirty = false;
        totalHoles = 0;
        intact = true;
        fullRepackPending = true;
        holesRemoved = true;
        lastReplicaEdits = -1;
        lastReplicaSections = -1;
        budgetRetryPending = false;
        budgetRetryRemaining = 0;
        resyncRequired = false;
        pendingResyncId = null;
        completeEdits = null;
        retryRebuild = false;
    }

    void clear() {
        activeId = null;
        activeEpoch = 0;
        stagedReset = null;
        resetState();
        fullRepackPending = false;
    }

    private static List<StormEditsSnapshot> decodeAll(List<byte[]> rawSections) {
        if (rawSections.isEmpty()) {
            return List.of();
        }
        List<StormEditsSnapshot> decoded = new ArrayList<>(rawSections.size());
        for (byte[] raw : rawSections) {
            try {
                decoded.add(StormEditsSnapshot.decode(raw));
            } catch (IllegalArgumentException invalid) {
                LogUtils.getLogger().warn(
                        "STORM_SCAR_VIEW rejected reset with malformed snapshot: {}", invalid.getMessage());
                return null;
            }
        }
        return decoded;
    }

    private boolean validateAndCommitReset(
            UUID id, long epoch, long time, long revision,
            List<StormEditsSnapshot> snapshots, StormVolume volume) {
        StormEdits candidate = StormEdits.replica(volume);
        Map<Section, Long> nextRevs = new HashMap<>();
        Map<Section, long[]> nextHoles = new LinkedHashMap<>();
        int nextTotalHoles = 0;
        for (StormEditsSnapshot snap : snapshots) {
            try {
                candidate.install(snap);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                LogUtils.getLogger().warn(
                        "STORM_SCAR_VIEW rejected invalid reset epoch={} section={}: {}",
                        epoch, snap.section(), invalid.getMessage());
                return false;
            }
            var sec = snap.section();
            Long prevRev = nextRevs.get(sec);
            if (prevRev == null || snap.revision() >= prevRev) {
                nextRevs.put(sec, snap.revision());
                long[] holes = extractAirHoles(snap, candidate);
                long[] old = nextHoles.get(sec);
                int oldLen = old == null ? 0 : old.length;
                if (holes.length == 0) {
                    nextHoles.remove(sec);
                } else {
                    nextHoles.put(sec, holes);
                }
                nextTotalHoles += holes.length - oldLen;
            }
        }
        activeId = id;
        activeEpoch = epoch;
        resetState();
        replica = candidate;
        latestTime = time;
        latestRevision = revision;
        sectionRevisions.putAll(nextRevs);
        sectionHoles.putAll(nextHoles);
        for (long[] holes : nextHoles.values()) {
            holeMask.setAll(holes);
        }
        dirtySections.addAll(nextRevs.keySet());
        totalHoles = nextTotalHoles;
        openingsDirty = true;
        intact = totalHoles == 0;
        lastReplicaEdits = candidate.editCount();
        lastReplicaSections = candidate.sectionCount();
        return true;
    }

    private void stageOrCommitReset(StormScarPacket value) {
        List<StormEditsSnapshot> decoded = decodeAll(value.sections());
        if (decoded == null) {
            if (activeId == null) { resyncRequired = true; pendingResyncId = value.id(); }
            else if (value.streamEpoch() > activeEpoch) { resyncRequired = true; }
            return;
        }
        if (replica != null) {
            if (validateAndCommitReset(
                    value.id(), value.streamEpoch(), value.time(), value.revision(), decoded, replica.volume())) {
                stagedReset = null;
            } else if (activeId != null && value.streamEpoch() > activeEpoch) {
                resyncRequired = true;
            }
            return;
        }
        if (stagedReset != null && value.id().equals(stagedReset.id())) {
            if (value.streamEpoch() < stagedReset.epoch()) {
                return;
            }
            if (value.streamEpoch() == stagedReset.epoch()
                    && (value.time() < stagedReset.time()
                            || value.revision() < stagedReset.revision()
                            || (value.time() == stagedReset.time() && value.revision() == stagedReset.revision()))) {
                return;
            }
        }
        stagedReset = new StagedReset(
                value.id(), value.streamEpoch(), value.time(), value.revision(),
                decoded, new LinkedHashMap<>(), value.time(), value.revision(), false);
    }

    void receive(StormScarPacket value) {
        if (stagedReset != null && value.id().equals(stagedReset.id())
                && value.streamEpoch() == stagedReset.epoch() && !value.reset()) {
            Map<Section, StormEditsSnapshot> cont = stagedReset.continuations();
            boolean overflowed = stagedReset.overflowed();
            for (byte[] raw : value.sections()) {
                StormEditsSnapshot snap;
                try {
                    snap = StormEditsSnapshot.decode(raw);
                } catch (IllegalArgumentException invalid) {
                    LogUtils.getLogger().warn("STORM_SCAR_VIEW dropped malformed continuation: {}", invalid.getMessage());
                    continue;
                }
                var prev = cont.get(snap.section());
                if (prev == null && cont.size() >= MAX_BUDGET_DEFERRED) {
                    overflowed = true;
                    continue;
                }
                if (prev == null || snap.revision() >= prev.revision()) {
                    cont.put(snap.section(), snap);
                }
            }
            stagedReset = new StagedReset(
                    stagedReset.id(), stagedReset.epoch(), stagedReset.time(), stagedReset.revision(),
                    stagedReset.base(), cont,
                    Math.max(stagedReset.contTime(), value.time()),
                    Math.max(stagedReset.contRevision(), value.revision()),
                    overflowed);
            return;
        }
        if (!value.id().equals(activeId)) {
            if (value.reset()) {
                stageOrCommitReset(value);
            }
            return;
        }
        if (value.streamEpoch() < activeEpoch) {
            return;
        }
        if (value.streamEpoch() > activeEpoch) {
            if (value.reset()) {
                stageOrCommitReset(value);
            } else {
                resyncRequired = true;
            }
            return;
        }
        if (value.reset()) {
            if (value.time() < latestTime
                    || value.revision() < latestRevision
                    || (value.time() == latestTime && value.revision() == latestRevision)) {
                return;
            }
            stageOrCommitReset(value);
            return;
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

    /** Returns the incrementally maintained per-64^3-page primitive hole mask for zero-allocation EXACT repack. */
    StormPatch.Owners holeMask() {
        return holeMask;
    }

    static StormPatch.Owners holeMask(Iterable<long[]> holesBySection) {
        StormHoleMask mask = new StormHoleMask();
        for (long[] arr : holesBySection) {
            mask.setAll(arr);
        }
        return mask;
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
                    if (!resyncRequired) {
                        resyncRequired = true;
                        LogUtils.getLogger().warn(
                                "STORM_SCAR_VIEW deferred cap {} reached; marking resync required",
                                MAX_BUDGET_DEFERRED);
                    }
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
        holeMask.replaceSection(prevHoles, nextHoles);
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

    /** Drains queued snapshots into the client replica and retries budget-deferred sections across passes. */
    void installPending(StormVolume volume) {
        if (stagedReset != null) {
            StagedReset candidate = stagedReset;
            stagedReset = null;
            if (validateAndCommitReset(
                    candidate.id(), candidate.epoch(), candidate.time(),
                    candidate.revision(), candidate.base(), volume)) {
                latestTime = Math.max(latestTime, candidate.contTime());
                latestRevision = Math.max(latestRevision, candidate.contRevision());
                for (var snap : candidate.continuations().values()) {
                    tryInstall(snap, true);
                }
                if (candidate.overflowed()) {
                    resyncRequired = true;
                }
                if (!budgetDeferred.isEmpty()) {
                    budgetRetryPending = true;
                    budgetRetryRemaining = budgetDeferred.size();
                }
                lastReplicaEdits = replica.editCount();
                lastReplicaSections = replica.sectionCount();
                intact = totalHoles == 0;
            } else {
                resyncRequired = true;
                pendingResyncId = candidate.id();
            }
        }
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

        for (var snap : pending.values()) {
            tryInstall(snap, true);
        }
        pending.clear();

        capacityFreed |= replica.editCount() < editsBefore || replica.sectionCount() < sectionsBefore;
        boolean retryWasPending = budgetRetryPending;
        budgetRetryPending = false;
        if (!budgetDeferred.isEmpty() && (capacityFreed || retryWasPending)) {
            if (capacityFreed) budgetRetryRemaining = budgetDeferred.size();
            int budget = Math.min(BUDGET_RETRY_PER_PASS, budgetDeferred.size());
            var it = budgetDeferred.entrySet().iterator();
            List<StormEditsSnapshot> retry = new ArrayList<>(budget);
            while (budget-- > 0 && it.hasNext()) {
                retry.add(it.next().getValue());
                it.remove();
            }
            boolean anySucceeded = false;
            for (var snap : retry) {
                if (tryInstall(snap, false)) {
                    anySucceeded = true;
                }
            }
            budgetRetryRemaining = anySucceeded
                    ? budgetDeferred.size()
                    : Math.max(0, budgetRetryRemaining - retry.size());
            budgetRetryPending = !budgetDeferred.isEmpty() && (anySucceeded || budgetRetryRemaining > 0);
        }
        lastReplicaEdits = replica.editCount();
        lastReplicaSections = replica.sectionCount();
        intact = totalHoles == 0;
    }
}
