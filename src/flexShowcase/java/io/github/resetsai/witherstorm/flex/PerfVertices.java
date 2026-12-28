package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.joml.Quaternionf;
import org.slf4j.Logger;

/** Showcase only. Compare two CPU submission paths using one frozen scene and separate buffers. */
@EventBusSubscriber(modid="witherstorm", value=Dist.CLIENT)
public final class PerfVertices {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int WARMUP = 128, SAMPLES = 256;
    private static volatile String pending;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase") || Boolean.getBoolean("witherstorm.guest")) return;
        event.getDispatcher().register(literal("flexmesh")
                .requires(s -> s.hasPermission(2) && s.getPlayer() != null
                        && s.getServer() instanceof IntegratedServer host
                        && host.isSingleplayerOwner(s.getPlayer().getGameProfile())
                        && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .then(argument("label",StringArgumentType.word()).executes(c -> {
                    var label = StringArgumentType.getString(c,"label");
                    if (pending != null || label.length() > 48) return 0;
                    pending = label;
                    return 1;
                })));
    }

    @SubscribeEvent
    public static void clear(ServerStoppingEvent event) { pending = null; }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        var label = pending;
        if (label == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        pending = null;
        var mc = Minecraft.getInstance();
        var view = mc.level == null ? null : Replica.get(mc.level);
        if (view == null) {
            LOG.warn("FLEX_MESH no structure for {}",label);
            return;
        }
        var mesh = new FlexRenderer.Mesh(mc,view.grid.cells);
        var eye = event.getCamera().getPosition();
        var pose = event.getPoseStack().last();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var map = view.renderMap(partial);
        int faces = mesh.faces.size() + mesh.chests.size();
        var format = DefaultVertexFormat.NEW_ENTITY;
        int stride = format.getVertexSize();
        if (faces == 0 || stride != 36 || format.getOffset(VertexFormatElement.NORMAL) != 32)
            throw new IllegalStateException("Expected a non-empty vanilla entity vertex stream");
        try (var a = new ByteBufferBuilder(faces*4*stride); var b = new ByteBufferBuilder(faces*4*stride)) {
            // Stress case only. Exercise a hole, lid pivots and non-orthonormal normals on a
            // separate snapshot. The actual benchmark uses the original, unmodified scene.
            var states = mesh.cells.copyStates();
            boolean arm = states.length == CellGrid.size(true);
            int hole = mesh.cells.index(new BlockPos(0,2,2));
            boolean opened = states[hole].is(Blocks.POLISHED_BLACKSTONE_BRICKS);
            if (opened) states[hole] = Blocks.AIR.defaultBlockState();
            var stressMesh = new FlexRenderer.Mesh(mc,CellGrid.workshop(states,arm,mesh.cells.motion));
            var lids = new HashMap<BlockPos,LidPacket.Step>();
            for (var tri : stressMesh.chests) lids.put(tri.source(),new LidPacket.Step(8,9));
            stressMesh.prepare(map,eye,lids,.75f);
            var tilt = new PoseStack();
            tilt.mulPose(new Quaternionf().rotateXYZ(.23f,-.41f,.59f));
            tilt.scale(.95f,1.25f,1.06f);
            var extra = new PerfVertices(mc,stressMesh,eye,tilt.last(),false);
            int stress = extra.compare(a,b);
            var steps = LidPacket.visible(view);
            var distance = mesh.prepare(map,eye,steps,partial);
            boolean far = SurfaceLod.far(false,distance);
            var probe = new PerfVertices(mc,mesh,eye,pose,far);
            int vertices = probe.compare(a,b);
            var tip = map.project(arm ? 44 : 12,.5,3).subtract(map.project(0,.5,3));
            LOG.info("FLEX_MESH_VERIFY phase={} version={} far={} triangles={} vertices={} lids={} hole={} stress={} diff=0 tip={}",
                    label,view.version,far,faces,vertices,lids.size(),opened,stress,tip);
            probe.time(label,a,b,vertices);
        }
    }

    private final Minecraft mc;
    private final FlexRenderer.Mesh mesh;
    private final Vec3 eye;
    private final PoseStack.Pose pose;
    private final boolean far;

    private PerfVertices(Minecraft mc, FlexRenderer.Mesh mesh, Vec3 eye, PoseStack.Pose pose, boolean far) {
        this.mc = mc;
        this.mesh = mesh;
        this.eye = eye;
        this.pose = pose;
        this.far = far;
    }

    private MeshData emit(ByteBufferBuilder bytes, boolean baseline) {
        bytes.clear();
        var out = new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
        if (baseline) {
            original(mc,pose,mesh.faces,out,eye,far);
            original(mc,pose,mesh.chests,out,eye,false);
        } else {
            mesh.draw(mc,pose,mesh.faces,out,eye,far);
            mesh.draw(mc,pose,mesh.chests,out,eye,false);
        }
        return out.buildOrThrow();
    }

    private int compare(ByteBufferBuilder a, ByteBufferBuilder b) {
        try (var before = emit(a,true); var after = emit(b,false)) {
            var left = before.vertexBuffer();
            var right = after.vertexBuffer();
            if (left.remaining() != right.remaining() || left.remaining() % 36 != 0)
                throw new IllegalStateException("Changed vertex count");
            // NEW_ENTITY contains 35 meaningful bytes followed by a byte of unused padding.
            for (int i = 0; i < left.remaining(); i++) {
                if (i%36 != 35 && left.get(left.position()+i) != right.get(right.position()+i))
                    throw new IllegalStateException("Changed vertex "+(i/36)+" byte "+i%36);
            }
            return left.remaining()/36;
        }
    }

    private void time(String label, ByteBufferBuilder a, ByteBufferBuilder b, int vertices) {
        var clock = ManagementFactory.getThreadMXBean();
        boolean cpu = clock.isCurrentThreadCpuTimeSupported() && clock.isThreadCpuTimeEnabled();
        var wall = new long[2][SAMPLES];
        var work = new long[2][SAMPLES];
        for (int i = -WARMUP; i < SAMPLES; i++) for (int j = 0; j < 2; j++) {
            // Alternate AB/BA to share warm-up, GC and scheduling effects.
            int mode = (i&1)^j;
            long c0 = cpu ? clock.getCurrentThreadCpuTime() : 0;
            long start = System.nanoTime();
            try (var data = emit(mode == 0 ? a : b,mode == 0)) {
                if (data.drawState().vertexCount() != vertices) throw new IllegalStateException("Unstable scene");
            }
            long elapsed = System.nanoTime()-start;
            if (i >= 0) {
                wall[mode][i] = elapsed;
                work[mode][i] = cpu ? clock.getCurrentThreadCpuTime()-c0 : 0;
            }
        }
        if (compare(a,b) != vertices) throw new IllegalStateException("Changed scene");
        for (int i = 0; i < 2; i++)
            LOG.info("FLEX_MESH phase={} path={} warmup={} samples={} vertices={} wallUs={} cpuUs={}",
                    label,i == 0 ? "baseline" : "packed",WARMUP,SAMPLES,vertices,
                    percentiles(wall[i]),cpu ? percentiles(work[i]) : "NA");
    }

    private static String percentiles(long[] times) {
        Arrays.sort(times);
        return String.format(Locale.ROOT,"%.2f/%.2f/%.2f",times[times.length/2-1]*.001,
                times[(int)Math.ceil(times.length*.95)-1]*.001,times[(int)Math.ceil(times.length*.99)-1]*.001);
    }

    /** Frozen reference loop from the chain-of-setters renderer, including original light sampling. */
    private int original(Minecraft mc, PoseStack.Pose matrix, List<FlexRenderer.Tri> tris,
                         VertexConsumer out, Vec3 eye, boolean distant) {
        var world = mesh.world;
        var eligible = mesh.eligible;
        BlockPos last = null;
        Vec3 sample = null;
        int light = 0, skipped = 0;
        for (int i = 0; i < tris.size(); i++) {
            var tri = tris.get(i);
            var a = world[tri.a().index()];
            var b = world[tri.b().index()];
            var c = world[tri.c().index()];
            if (last != tri.source()) {
                sample = a;
                last = tri.source();
            }
            var cross = b.subtract(a).cross(c.subtract(a));
            if (distant && eligible.get(i) && SurfaceLod.hidden(a,cross)) {
                skipped++;
                continue;
            }
            if (sample != null) {
                light = LevelRenderer.getLightColor(mc.level,BlockPos.containing(sample.add(eye)));
                sample = null;
            }
            var normal = cross.normalize();
            vertex(matrix,out,a,tri.a(),light,normal);
            vertex(matrix,out,b,tri.b(),light,normal);
            vertex(matrix,out,c,tri.c(),light,normal);
            vertex(matrix,out,c,tri.c(),light,normal);
        }
        return skipped;
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 p,
                               FlexRenderer.Corner uv, int ambient, Vec3 normal) {
        int light = LightTexture.pack(Math.max(uv.block(),LightTexture.block(ambient)),
                Math.min(uv.sky(),LightTexture.sky(ambient)));
        out.addVertex(pose,(float)p.x,(float)p.y,(float)p.z)
                .setColor(uv.color() | 0xFF000000).setUv(uv.u(),uv.v()).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose,(float)normal.x,(float)normal.y,(float)normal.z);
    }
}
