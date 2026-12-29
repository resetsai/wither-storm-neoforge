package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.BitSet;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.system.MemoryUtil;

/** One replica for the current stage. Never used by a hit, movement or world write. */
final class StormScarView {
    private static StormScarPacket packet,applied;
    private static StormView.Mesh parent,patch;
    private static StormEdits edits;
    private static BitSet[] hidden=new BitSet[SurfacePages.COUNT];
    private static boolean intact=true;
    static boolean unedited() { return intact && packet==applied; }
    private StormScarView() {}

    static void receive(StormScarPacket value) {
        if (packet==null || !packet.id().equals(value.id()) || packet.time()<=value.time()
                && packet.revision()<value.revision()) packet=value;
    }

    static void reload() { if (patch!=null) patch.atlas=false; }

    static void clear() {
        StormLightView.forget();
        packet=null;
        discardMesh();
    }

    // A normal heartbeat does not carry an unchanged list of openings.
    static void discardMesh() {
        if (patch!=null) patch.close();
        patch=parent=null;
        applied=null;
        intact=true;
        edits=null;
        hidden=new BitSet[SurfacePages.COUNT];
    }

    static StormEdits edits() { return edits; }
    static long[] openings() { return applied==null ? new long[0] : applied.holes().clone(); }

    /** Keep draw count and the original index type. Collapse omitted triangles instead of painting over them. */
    static void mask(VertexBuffer buffer,int faces,BitSet bits) {
        var type=VertexFormat.IndexType.least(faces*4);
        int size=Math.multiplyExact(faces,6*type.bytes);
        try (var scratch=new ByteBufferBuilder(size)) {
            long cursor=scratch.reserve(size);
            for (int face=0;face<faces;face++) {
                int a=4*face,d=bits!=null && bits.get(face)?0:1;
                // RenderSystem's sequential QUADS pattern.
                if (type==VertexFormat.IndexType.SHORT) {
                    MemoryUtil.memPutShort(cursor,(short)a);
                    MemoryUtil.memPutShort(cursor+2,(short)(a+d));
                    MemoryUtil.memPutShort(cursor+4,(short)(a+2*d));
                    MemoryUtil.memPutShort(cursor+6,(short)(a+2*d));
                    MemoryUtil.memPutShort(cursor+8,(short)(a+3*d));
                    MemoryUtil.memPutShort(cursor+10,(short)a);
                    cursor+=12;
                } else {
                    MemoryUtil.memPutInt(cursor,a);
                    MemoryUtil.memPutInt(cursor+4,a+d);
                    MemoryUtil.memPutInt(cursor+8,a+2*d);
                    MemoryUtil.memPutInt(cursor+12,a+2*d);
                    MemoryUtil.memPutInt(cursor+16,a+3*d);
                    MemoryUtil.memPutInt(cursor+20,a);
                    cursor+=24;
                }
            }
            buffer.bind();
            buffer.uploadIndexBuffer(scratch.build());
        } finally { VertexBuffer.unbind(); }
    }

    static void update(StormView.Mesh mesh) {
        if (packet==null || parent==mesh && applied==packet) return;
        var plan=mesh.scars.plan(mesh.rig,(x,y,z)->!StormWindows.CORE.owners.contains(x,y,z)
                && !StormWindows.JAW.owners.contains(x,y,z));
        int accepted=0;
        var air=packet.holes();
        long[] active=mesh.exact==null?null:new long[air.length];
        for (long encoded:air) {
            if (plan.add(BlockPos.getX(encoded),BlockPos.getY(encoded),BlockPos.getZ(encoded))) {
                if (active!=null) active[accepted]=encoded;
                accepted++;
            }
        }
        boolean rejected=plan.overflow();
        var next=plan.hide();
        StormView.Mesh replacement=null;
        int[] emitted={0};
        if (!rejected && accepted>0) {
            try (var source=new StormView.Bake(mesh.rig,sink->emitted[0]=plan.bake(sink))) {
                if (emitted[0]!=0) replacement=new StormView.Mesh(source);
            }
        }
        int removed=0;
        try {
            if (mesh.exact!=null) mesh.exact.holes(rejected?new long[0]:java.util.Arrays.copyOf(active,accepted));
            for (int i=0;i<next.length;i++) {
                if (next[i]!=null) removed+=next[i].cardinality();
                if (Objects.equals(parent==mesh?hidden[i]:null,next[i])) continue;
                if (mesh.compat!=null) mesh.compat.hide(i,next[i]);
                if (mesh.authored) mask(mesh.gpu[i],mesh.pages[i].count(),next[i]);
            }
        } catch (RuntimeException | Error failure) {
            if (replacement!=null) replacement.close();
            throw failure;
        }
        if (patch!=null) patch.close();
        patch=replacement;
        hidden=next;
        parent=mesh;
        edits=rejected || accepted==0?null:plan.edits();
        applied=packet;
        intact=air.length==0;
        LogUtils.getLogger().info("STORM_SCAR_VIEW revision={} holes={} exact={} hidden={} emitted={} overflow={} stock={}",
                packet.revision(),air.length,rejected?0:accepted,removed,emitted[0],rejected,StormView.stock());
    }

    static void render(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        if (patch!=null) patch.draw(mc,event,stage,frame);
    }
}
