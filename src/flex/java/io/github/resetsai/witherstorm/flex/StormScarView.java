package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.system.MemoryUtil;

/** Client GL bridge for StormScarState. Never used by hits, movement or world writes. */
final class StormScarView {
    private static final StormScarState state = new StormScarState();

    private static StormView.Mesh parent, patch;
    private static BitSet[] hidden = new BitSet[SurfacePages.COUNT];

    private StormScarView() {}

    static boolean unedited() {
        return state.unedited();
    }

    static void receive(StormScarPacket value) {
        state.receive(value);
    }

    static void reload() {
        if (patch != null) {
            patch.atlas = false;
        }
    }

    static void clear() {
        StormLightView.forget();
        state.clear();
        discardMesh();
    }

    // A normal heartbeat does not carry an unchanged list of openings.
    // Keep replica, sectionRevisions, and sectionHoles intact across transient mesh discards.
    static void discardMesh() {
        if (patch != null) {
            patch.close();
        }
        patch = parent = null;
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

    static void update(StormView.Mesh mesh) {
        if (!state.active()) {
            return;
        }
        if (parent == mesh && !state.hasUpdates()) {
            return;
        }
        state.installPending(mesh.rig.design().volume());
        var plan = mesh.scars.plan(mesh.rig, (x, y, z) -> !StormWindows.CORE.owners.contains(x, y, z)
                && !StormWindows.JAW.owners.contains(x, y, z));
        long[] acceptedHoles = mesh.exact != null && (state.fullRepackPending() || parent != mesh)
                ? new long[state.totalHoles()] : null;
        int accepted = 0;
        for (long[] arr : state.sectionHoles().values()) {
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
                } else if (!state.dirtySections().isEmpty()) {
                    StormEdits ed = plan.edits();
                    StormPatch.Owners omit = (x, y, z) -> hasHoleNear(ed, x, y, z);
                    mesh.exact.repack(state.dirtySections(), omit);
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
        state.setCompleteEdits(accepted == 0 ? null : plan.edits());
        state.finishFrame();
        LogUtils.getLogger().info(
                "STORM_SCAR_VIEW revision={} holes={} sections={} exact={} hidden={} emitted={} overflow={} stock={}",
                state.latestRevision(), state.totalHoles(), state.sectionHoles().size(),
                accepted, removed, emitted[0], overflow, StormView.stock());
    }

    static void render(Minecraft mc, RenderLevelStageEvent event, StormPacket stage, StormFrame frame) {
        if (patch != null) {
            patch.draw(mc, event, stage, frame);
        }
    }
}
