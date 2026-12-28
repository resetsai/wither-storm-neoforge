package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.literal;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.joml.Quaterniond;

/** Showcase only. Actual baked models, NEW_ENTITY bytes and render-thread CPU, no GPU timing claim. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class CavityProbe {
    private static volatile boolean pending;
    private static final int WARMUP = 40, SAMPLES = 96;
    private static final int QUAD = 36*4;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase") || Boolean.getBoolean("witherstorm.guest")) return;
        event.getDispatcher().register(literal("flexcavity")
                .requires(s -> s.hasPermission(2) && s.getPlayer()!=null
                        && s.getServer() instanceof IntegratedServer host
                        && host.isSingleplayerOwner(s.getPlayer().getGameProfile())
                        && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .executes(c -> { pending = true; return 1; }));
    }

    private static CellGrid tube(Block aperture,boolean partitions) {
        return CellGrid.of(BlockPos.ZERO,new BlockPos(43,8,5),p -> {
            boolean wall = p.getX()==0 || p.getX()==43 || p.getY()==0 || p.getY()==8
                    || p.getZ()==0 || p.getZ()==5 || partitions && p.getX()%6==0;
            if (p.equals(new BlockPos(22,4,0))) return aperture.defaultBlockState();
            return (wall ? ShellBlocks.PLATE.get() : Blocks.AIR).defaultBlockState();
        });
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (!pending || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        pending = false;
        var mc = Minecraft.getInstance();
        if (mc.level==null || DefaultVertexFormat.NEW_ENTITY.getVertexSize()!=36) throw new IllegalStateException();
        var matrix = event.getPoseStack().last();
        var base = event.getCamera().getPosition().add(-21,-4,4);
        double angle = Math.toRadians(50);
        var map = Lattice.workshop(new PoseSample(base,new Quaterniond(),new Quaterniond().rotationY(angle*.5),
                new Quaterniond().rotationY(angle),1),true);
        if (!map.safe()) throw new IllegalStateException("Unsafe test geometry");
        var outside = map.project(22.5,4.5,-11);
        var inside = map.project(22.5,4.5,2.5);
        var closed = new FlexRenderer.Mesh(mc,tube(ShellBlocks.PLATE.get(),false));
        test("outside",mc,matrix,closed,map,outside,true);
        test("far",mc,matrix,closed,map,map.project(22.5,4.5,-80),true);
        test("inside",mc,matrix,closed,map,inside,true);
        test("near",mc,matrix,closed,map,map.project(22.5,4.5,1.05),false);
        test("breach",mc,matrix,new FlexRenderer.Mesh(mc,tube(Blocks.AIR,false)),map,outside,false);
        test("glass",mc,matrix,new FlexRenderer.Mesh(mc,tube(Blocks.GLASS,false)),map,outside,false);
        var split = new FlexRenderer.Mesh(mc,tube(ShellBlocks.PLATE.get(),true));
        test("splitOutside",mc,matrix,split,map,outside,true);
        test("splitInside",mc,matrix,split,map,inside,true);
        var replica = Replica.get(mc.level);
        if (replica!=null) test("live",mc,matrix,new FlexRenderer.Mesh(mc,replica.grid.cells),
                replica.grid.map,event.getCamera().getPosition(),null);
        LogUtils.getLogger().info("CAVITY_PROBE_DONE live={}",replica!=null);
    }

    private static MeshData emit(Minecraft mc,PoseStack.Pose matrix,FlexRenderer.Mesh mesh,Lattice map,
                                 Vec3 eye,ByteBufferBuilder buffer,boolean enabled) {
        buffer.clear();
        double distance = mesh.prepare(map,eye,Map.of(),0);
        mesh.selectArea(map,eye,distance,enabled);
        var out = new BufferBuilder(buffer,VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
        int skipped = mesh.draw(mc,matrix,mesh.faces,out,eye,SurfaceLod.far(false,distance));
        mesh.draw(mc,matrix,mesh.chests,out,eye,false);
        var data = out.buildOrThrow();
        if (data.vertexBuffer().remaining()!=(mesh.faces.size()+mesh.chests.size()-skipped)*QUAD)
            throw new IllegalStateException("Lost vertices");
        return data;
    }

    private static boolean same(ByteBuffer full,int i,ByteBuffer kept,int j) {
        // Ignore the one uninitialized padding byte of each NEW_ENTITY vertex.
        for (int k=0; k<QUAD; k++)
            if (k%36!=35 && full.get(full.position()+i+k)!=kept.get(kept.position()+j+k)) return false;
        return true;
    }

    private static void test(String label,Minecraft mc,PoseStack.Pose matrix,FlexRenderer.Mesh mesh,
                             Lattice map,Vec3 eye,Boolean expectDrop) {
        int count = mesh.faces.size()+mesh.chests.size();
        var clock = ManagementFactory.getThreadMXBean();
        if (!clock.isCurrentThreadCpuTimeSupported() || !clock.isThreadCpuTimeEnabled()) throw new IllegalStateException();
        try (var a = new ByteBufferBuilder(count*QUAD); var b = new ByteBufferBuilder(count*QUAD)) {
            int after;
            try (var all = emit(mc,matrix,mesh,map,eye,a,false); var reduced = emit(mc,matrix,mesh,map,eye,b,true)) {
                var full = all.vertexBuffer();
                var kept = reduced.vertexBuffer();
                int j = 0;
                for (int i=0; i<full.remaining() && j<kept.remaining(); i+=QUAD)
                    if (same(full,i,kept,j)) j+=QUAD;
                if (j!=kept.remaining()) throw new IllegalStateException("Changed surviving vertices "+label);
                after = kept.remaining()/QUAD;
                count = full.remaining()/QUAD;
                if (expectDrop!=null && expectDrop!=(after<count))
                    throw new IllegalStateException("Unexpected cull "+label+" eligible="+mesh.eligible.cardinality()+" submitted="+after+"/"+count);
            }
            long[][] cpu = new long[2][SAMPLES];
            for (int i=-WARMUP; i<SAMPLES; i++) for (int j=0; j<2; j++) {
                int mode = (i&1)^j;
                long start = clock.getCurrentThreadCpuTime();
                try (var data = emit(mc,matrix,mesh,map,eye,mode==0 ? a : b,mode==1)) {
                    if (data.drawState().vertexCount()!=(mode==0 ? count : after)*4) throw new IllegalStateException();
                }
                if (i>=0) cpu[mode][i] = clock.getCurrentThreadCpuTime()-start;
            }
            for (var samples : cpu) Arrays.sort(samples);
            LogUtils.getLogger().info("CAVITY_CPU scene={} cells={} before={} after={} bytesSaved={} cpuNsP50={}/{} samples={} byteCheck=true",
                    label,mesh.cells.occupied().size(),count,after,(count-after)*QUAD,cpu[0][SAMPLES/2],cpu[1][SAMPLES/2],SAMPLES);
        }
    }
}
