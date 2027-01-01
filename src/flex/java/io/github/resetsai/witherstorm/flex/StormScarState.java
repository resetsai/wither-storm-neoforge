package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;

/**
 * Pure non-GL client scar stream replica state machine.
 * Enforces monotonic streamEpoch/revision ordering, fail-closed projection budget handling,
 * deterministic section order, and never exposes a sparse replica as a complete display projection.
 */
final class StormScarState {
    private static final long[] EMPTY = new long[0];

    private UUID activeId;
    private long activeEpoch;
    private long latestTime;
    private long latestRevision;
    private StormEdits replica;
    private StormEdits completeEdits;
    private final Map<Section, StormEditsSnapshot> pending = new LinkedHashMap<>();
    private final Map<Section, Long> sectionRevisions = new HashMap<>();
    private final Map<Section, long[]> sectionHoles = new LinkedHashMap<>();
    private final Set<Section> dirtySections = new LinkedHashSet<>();
    private long[] cachedOpenings = EMPTY;
    private boolean openingsDirty;
    private int totalHoles;
    private boolean intact = true;
    private boolean fullRepackPending;

    boolean active() {
        return activeId != null;
    }

    boolean unedited() {
        return intact && pending.isEmpty();
    }

    boolean hasUpdates() {
        return !pending.isEmpty() || !dirtySections.isEmpty() || fullRepackPending;
    }

    boolean fullRepackPending() {
        return fullRepackPending;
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
        sectionRevisions.clear();
        sectionHoles.clear();
        dirtySections.clear();
        cachedOpenings = EMPTY;
        openingsDirty = false;
        totalHoles = 0;
        intact = true;
        fullRepackPending = true;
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
        return n == 0 ? EMPTY : Arrays.copyOf(buf, n);
    }

    /** Drains queued snapshots into the client replica, failing closed on projection budget exhaustion. */
    void installPending(StormVolume volume) {
        if (replica == null) {
            replica = StormEdits.replica(volume);
            fullRepackPending = true;
        } else if (replica.volume() != volume) {
            resetState();
            replica = StormEdits.replica(volume);
        }
        if (pending.isEmpty()) {
            return;
        }
        for (var snap : pending.values()) {
            var sec = snap.section();
            Long installedRev = sectionRevisions.get(sec);
            if (installedRev != null && snap.revision() < installedRev) {
                continue;
            }
            StormEdits.Change change;
            try {
                change = replica.install(snap);
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                LogUtils.getLogger().warn("STORM_SCAR_VIEW rejected snapshot section={}: {}",
                        sec, rejected.getMessage());
                continue;
            }
            sectionRevisions.put(sec, snap.revision());
            long[] nextHoles = extractAirHoles(snap, replica);
            long[] prevHoles = sectionHoles.get(sec);
            int prevLen = prevHoles == null ? 0 : prevHoles.length;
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
        }
        pending.clear();
        intact = totalHoles == 0;
    }
}
