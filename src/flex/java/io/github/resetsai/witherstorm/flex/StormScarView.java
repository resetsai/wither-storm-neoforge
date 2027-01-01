package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.system.MemoryUtil;

/** Client GL bridge for StormScarState. Never used by hits, movement or world writes. */
final class StormScarView {
    private static final long RESYNC_RETRY_TICKS = 80L;
    private static final StormScarState state = new StormScarState();

    private static StormView.Mesh parent;
    private static long nextResyncGameTime;
    private static final Map<Section, StormView.Mesh> sectionPatches = new LinkedHashMap<>();
    private static StormScarIndex.Plan committed;
    private static boolean deferred;
    private static BitSet[] hidden = new BitSet[SurfacePages.COUNT];

    private StormScarView() {}

    static boolean unedited() {
        return state.unedited();
    }

    static boolean needsResync() {
        return state.needsResync();
    }

    static void receive(StormScarPacket value) {
        state.receive(value);
    }

    static void reload() {
        for (var patch : sectionPatches.values()) {
            patch.atlas = false;
        }
    }

    static void clear() {
        StormLightView.forget();
        nextResyncGameTime = 0;
        state.clear();
        discardMesh();
    }

    private static void maybeRequestResync() {
        if (!state.needsResync()) {
            return;
        }
        UUID id = state.resyncId();
        var mc = Minecraft.getInstance();
        if (id == null || mc.level == null || mc.getConnection() == null) {
            return;
        }
        long now = mc.level.getGameTime();
        if (now < nextResyncGameTime) {
            return;
        }
        nextResyncGameTime = now + RESYNC_RETRY_TICKS;
        PacketDistributor.sendToServer(new StormScarPacket.Resync(id));
    }

    private static void closePatches() {
        for (var patch : sectionPatches.values()) {
            patch.close();
        }
        sectionPatches.clear();
    }

    // A normal heartbeat does not carry an unchanged list of openings.
    // Keep replica, sectionRevisions, and sectionHoles intact across transient mesh discards.
    static void discardMesh() {
        closePatches();
        parent = null;
        committed = null;
        deferred = false;
        hidden = new BitSet[SurfacePages.COUNT];
        state.onDiscardMesh();
    }

    /** Returns only a complete display projection; null lets window views fall back to authored baseline. */
    static StormEdits edits() {
        return state.edits();
    }

    static long[] openings() {
        return state.openings();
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

    static void update(StormView.Mesh mesh) {
        maybeRequestResync();
        if (!state.active()) {
            return;
        }
        if (parent == mesh && !state.hasUpdates() && !deferred && !state.retryRebuild()) {
            return;
        }
        state.installPending(mesh.rig.design().volume());
        maybeRequestResync();
        boolean rebuild = state.retryRebuild() || parent != mesh || committed == null || state.consumeHolesRemoved();
        if (rebuild) {
            committed = mesh.scars.plan(mesh.rig, (x, y, z) -> !StormWindows.CORE.owners.contains(x, y, z)
                    && !StormWindows.JAW.owners.contains(x, y, z));
        }
        committed.beginBatch();
        if (rebuild || deferred) {
            for (long[] arr : state.sectionHoles().values()) {
                for (long encoded : arr) {
                    committed.add(BlockPos.getX(encoded), BlockPos.getY(encoded), BlockPos.getZ(encoded));
                }
            }
        } else {
            for (Section sec : state.dirtySections()) {
                long[] arr = state.sectionHoles().get(sec);
                if (arr == null) {
                    continue;
                }
                for (long encoded : arr) {
                    committed.add(BlockPos.getX(encoded), BlockPos.getY(encoded), BlockPos.getZ(encoded));
                }
            }
        }
        int accepted = committed.acceptedCount();
        boolean overflow = committed.overflow();
        var next = committed.hide();
        Set<Section> toBake = rebuild ? committed.dirtySections()
                : (committed.batchChanged() ? committed.batchDirtySections() : Set.of());
        Map<Section, StormView.Mesh> staged = new LinkedHashMap<>();
        int emitted = 0;
        try {
            if (accepted > 0 && !toBake.isEmpty()) {
                for (Section sec : toBake) {
                    int[] faces = {0};
                    try (var source = new StormView.Bake(mesh.rig, sink -> faces[0] = committed.bakeSection(sec, sink))) {
                        emitted += faces[0];
                        if (faces[0] != 0) {
                            staged.put(sec, new StormView.Mesh(source));
                        } else {
                            staged.put(sec, null);
                        }
                    }
                }
            }
            int removed = 0;
            if (mesh.exact != null) {
                if (state.fullRepackPending() || parent != mesh) {
                    mesh.exact.holes(state.openings());
                } else if (!state.dirtySections().isEmpty()) {
                    mesh.exact.repack(state.dirtySections(), state.holeMask());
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
            if (accepted == 0 || rebuild) {
                closePatches();
            }
            for (var entry : staged.entrySet()) {
                var prev = entry.getValue() == null
                        ? sectionPatches.remove(entry.getKey())
                        : sectionPatches.put(entry.getKey(), entry.getValue());
                if (prev != null) {
                    prev.close();
                }
            }
            hidden = next;
            parent = mesh;
            state.setCompleteEdits(overflow || accepted == 0 || state.needsResync() ? null : committed.edits());
            state.finishFrame();
            state.clearRetryRebuild();
            deferred = overflow;
            LogUtils.getLogger().info(
                    "STORM_SCAR_VIEW revision={} holes={} sections={} exact={} hidden={} emitted={} overflow={} stock={}",
                    state.latestRevision(), state.totalHoles(), state.sectionHoles().size(),
                    accepted, removed, emitted, overflow, StormView.stock());
        } catch (RuntimeException | Error failure) {
            state.markRebuildFailed();
            for (var built : staged.values()) {
                if (built != null) {
                    built.close();
                }
            }
            throw failure;
        }
    }

    static void render(Minecraft mc, RenderLevelStageEvent event, StormPacket stage, StormFrame frame) {
        for (var patch : sectionPatches.values()) {
            patch.draw(mc, event, stage, frame);
        }
    }
}
