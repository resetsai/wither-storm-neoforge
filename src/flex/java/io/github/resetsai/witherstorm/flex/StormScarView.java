package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.system.MemoryUtil;

/** One incremental StormEdits replica for the current stage. Never used by hits, movement or world writes. */
final class StormScarView {
    private static final long[] EMPTY = new long[0];

    private static UUID activeId;
    private static long activeEpoch;
    private static long latestTime;
    private static long latestRevision;
    private static StormEdits replica;
    private static final Map<Section, StormEditsSnapshot> pending = new LinkedHashMap<>();
    private static final Map<Section, Long> sectionRevisions = new HashMap<>();
    private static final Map<Section, long[]> sectionHoles = new LinkedHashMap<>();
    private static final Set<Section> dirtySections = new LinkedHashSet<>();

    private static StormView.Mesh parent, patch;
    private static StormEdits edits;
    private static BitSet[] hidden = new BitSet[SurfacePages.COUNT];
    private static long[] cachedOpenings = EMPTY;
    private static boolean openingsDirty;
    private static int totalHoles;
    private static boolean intact = true;
    private static boolean fullRepackPending;

    static boolean unedited() {
        return intact && pending.isEmpty();
    }

    private StormScarView() {}

    private static void resetState() {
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

    static void receive(StormScarPacket value) {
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

    static void reload() {
        if (patch != null) {
            patch.atlas = false;
        }
    }

    static void clear() {
        StormLightView.forget();
        activeId = null;
        activeEpoch = 0;
        resetState();
        fullRepackPending = false;
        discardMesh();
    }

    // A normal heartbeat does not carry an unchanged list of openings.
    // Keep replica, sectionRevisions, and sectionHoles intact across transient mesh discards.
    static void discardMesh() {
        if (patch != null) {
            patch.close();
        }
        patch = parent = null;
        edits = null;
        hidden = new BitSet[SurfacePages.COUNT];
        fullRepackPending = !sectionHoles.isEmpty();
    }

    /** Returns only a complete display projection; null lets window views fall back to authored baseline. */
    static StormEdits edits() {
        return edits;
    }

    static long[] openings() {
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

    /** Keep draw count and the original index type. Collapse omitted triangles instead of painting over them. */
    static void mask(VertexBuffer buffer, int faces, BitSet bits) {
        var type = VertexFormat.IndexType.least(faces * 4);
        int size = Math.multiplyExact(faces, 6 * type.bytes);
        try (var scratch = new ByteBufferBuilder(size)) {
            long cursor = scratch.reserve(size);
            for (int face = 0; face < faces; face++) {
                int a = 4 * face;
                int d = bits != null && bits.get(face) ? 0 : 1;
                if (type == VertexFormat.IndexType.SHORT) {
                    MemoryUtil.memPutShort(cursor, (short) a);
                    MemoryUtil.memPutShort(cursor + 2, (short) (a + d));
                    MemoryUtil.memPutShort(cursor + 4, (short) (a + 2 * d));
                    MemoryUtil.memPutShort(cursor + 6, (short) (a + 2 * d));
                    MemoryUtil.memPutShort(cursor + 8, (short) (a + 3 * d));
                    MemoryUtil.memPutShort(cursor + 10, (short) a);
                    cursor += 12;
                } else {
                    MemoryUtil.memPutInt(cursor, a);
                    MemoryUtil.memPutInt(cursor + 4, a + d);
                    MemoryUtil.memPutInt(cursor + 8, a + 2 * d);
                    MemoryUtil.memPutInt(cursor + 12, a + 2 * d);
                    MemoryUtil.memPutInt(cursor + 16, a + 3 * d);
                    MemoryUtil.memPutInt(cursor + 20, a);
                    cursor += 24;
                }
            }
            buffer.bind();
            buffer.uploadIndexBuffer(scratch.build());
        } finally {
            VertexBuffer.unbind();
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
        return n == 0 ? EMPTY : Arrays.copyOf(buf, n);
    }

    private static boolean hasHoleNear(StormEdits ed, int x, int y, int z) {
        var vol = ed.volume();
        for (int i = x - 1; i <= x + 1; i++) {
            for (int j = y - 1; j <= y + 1; j++) {
                for (int k = z - 1; k <= z + 1; k++) {
                    if (vol.stateAt(i, j, k) > 0 && ed.stateAt(i, j, k) == 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Drains queued snapshots into the client replica, failing closed on projection budget exhaustion. */
    static void installPending(StormVolume volume) {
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

    static void update(StormView.Mesh mesh) {
        if (activeId == null) {
            return;
        }
        if (parent == mesh && pending.isEmpty() && dirtySections.isEmpty() && !fullRepackPending) {
            return;
        }
        installPending(mesh.rig.design().volume());
        var plan = mesh.scars.plan(mesh.rig, (x, y, z) -> !StormWindows.CORE.owners.contains(x, y, z)
                && !StormWindows.JAW.owners.contains(x, y, z));
        long[] acceptedHoles = mesh.exact != null && (fullRepackPending || parent != mesh)
                ? new long[totalHoles] : null;
        int accepted = 0;
        for (long[] arr : sectionHoles.values()) {
            for (long encoded : arr) {
                if (plan.add(BlockPos.getX(encoded), BlockPos.getY(encoded), BlockPos.getZ(encoded))) {
                    if (acceptedHoles != null) {
                        acceptedHoles[accepted] = encoded;
                    }
                    accepted++;
                }
            }
        }
        boolean overflow = plan.overflow();
        var next = plan.hide();
        StormView.Mesh replacement = null;
        int[] emitted = {0};
        if (accepted > 0) {
            try (var source = new StormView.Bake(mesh.rig, sink -> emitted[0] = plan.bake(sink))) {
                if (emitted[0] != 0) {
                    replacement = new StormView.Mesh(source);
                }
            }
        }
        int removed = 0;
        try {
            if (mesh.exact != null) {
                if (acceptedHoles != null) {
                    long[] trimmed = Arrays.copyOf(acceptedHoles, accepted);
                    Arrays.sort(trimmed);
                    mesh.exact.holes(trimmed);
                } else if (!dirtySections.isEmpty()) {
                    StormEdits ed = plan.edits();
                    StormPatch.Owners omit = (x, y, z) -> hasHoleNear(ed, x, y, z);
                    mesh.exact.repack(dirtySections, omit);
                }
            }
            for (int i = 0; i < next.length; i++) {
                if (next[i] != null) {
                    removed += next[i].cardinality();
                }
                if (Objects.equals(parent == mesh ? hidden[i] : null, next[i])) {
                    continue;
                }
                if (mesh.compat != null) {
                    mesh.compat.hide(i, next[i]);
                }
                if (mesh.authored) {
                    mask(mesh.gpu[i], mesh.pages[i].count(), next[i]);
                }
            }
        } catch (RuntimeException | Error failure) {
            if (replacement != null) {
                replacement.close();
            }
            throw failure;
        }
        if (patch != null) {
            patch.close();
        }
        patch = replacement;
        hidden = next;
        parent = mesh;
        edits = accepted == 0 ? null : plan.edits();
        intact = totalHoles == 0;
        dirtySections.clear();
        fullRepackPending = false;
        LogUtils.getLogger().info(
                "STORM_SCAR_VIEW revision={} holes={} sections={} exact={} hidden={} emitted={} overflow={} stock={}",
                latestRevision, totalHoles, sectionHoles.size(), accepted, removed, emitted[0], overflow, StormView.stock());
    }

    static void render(Minecraft mc, RenderLevelStageEvent event, StormPacket stage, StormFrame frame) {
        if (patch != null) {
            patch.draw(mc, event, stage, frame);
        }
    }
}
