package io.github.resetsai.witherstorm.flex;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.height.ColumnProbe;
import java.util.ArrayList;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.slf4j.Logger;

/** Diagnostic 1:1 viewer, integrated server only. A window changes the camera origin, never the material chart. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class ColumnView {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int LOW = -1500, HIGH = 1499, LENGTH = HIGH-LOW+1, RADIUS = 64, HALO = 16;
    private static final Vec3 FOCUS = new Vec3(80,140,160);
    private record Request(int y, boolean moving) {}
    private static volatile Request request;
    private static Request shown;
    private static ColumnProbe.Snapshot source;
    private static Chart chart;
    private static FlexRenderer.Mesh mesh;
    private static long changed;
    private static long nextProbe;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.heightProbe") || !Boolean.getBoolean("witherstorm.showcase")) return;
        var root = Commands.literal("columnview").requires(s -> s.hasPermission(2) && s.getServer().isSingleplayer());
        var height = Commands.argument("y",IntegerArgumentType.integer(LOW,HIGH));
        for (String mode : new String[]{"hold","move"})
            height.then(Commands.literal(mode).executes(c -> {
                request = new Request(IntegerArgumentType.getInteger(c,"y"),mode.equals("move"));
                return 1;
            }));
        root.then(height).then(Commands.literal("off").executes(c -> { request=null; return 1; }));
        event.getDispatcher().register(root);
    }

    private record Chart(Lattice first, Lattice second) {
        // X is arc length. A 90° turn maps the axis to world +Y, and chart +Y to world -X.
        private static Lattice build(int polarity) {
            var samples = new ArrayList<Quaterniondc>();
            for (int i=0;i<9;i++) {
                double phase = (i-4)*Math.PI/4;
                samples.add(new Quaterniond()
                        .rotationZ(Math.PI/2 + .35*Math.sin(phase) + polarity*.23*Math.cos(phase))
                        .rotateY(.16*Math.sin(phase*2))
                        .rotateX(.24*Math.sin(phase) + polarity*.14*Math.cos(phase)));
            }
            return new Lattice(new PoseSample(Vec3.ZERO,samples,1),LENGTH,.5,.5,
                    new BlockPos(0,-1,-1),new BlockPos(LENGTH-1,1,1));
        }

        static Chart checked() {
            long start = System.nanoTime();
            var a = build(1);
            var b = build(-1);
            check(a.safe() && b.safe() && a.safeTo(b) && b.safeTo(a),"uncertified 3000-cell transition");
            var mid = a.between(b,.5);
            double peak = 0;
            int samples = 0;
            for (var map : new Lattice[]{a,mid,b}) for (int i=0;i<LENGTH;i++)
                for (int v=-1;v<=1;v++) for (int w=-1;w<=1;w++) {
                    var cell = new BlockPos(i,v,w);
                    var point = Vec3.atLowerCornerOf(cell).add(i%2==0 ? .177 : .77, .35, .63);
                    var inverse = map.inverseInCell(map.project(point),cell);
                    if (inverse==null) throw new IllegalStateException("FLEX_COLUMN_VIEW_FAIL missing inverse at "+cell);
                    peak = Math.max(peak,point.distanceTo(inverse));
                    samples++;
                }
            check(peak<1e-7,"excessive round trip error");
            LOG.info("FLEX_COLUMN_CHART length={} controls=9 path=both samples={} error={} detA={} detB={} checkUs={}",
                    LENGTH,samples,peak,a.minDet(),b.minDet(),(System.nanoTime()-start)/1000);
            return new Chart(a,b);
        }
    }

    private static void check(boolean ok,String message) {
        if (!ok) throw new IllegalStateException("FLEX_COLUMN_VIEW_FAIL " + message);
    }

    private static BlockState state(int material) {
        return switch (material) {
            case 0 -> Blocks.AIR.defaultBlockState();
            case 1 -> ShellBlocks.PLATE.get().defaultBlockState();
            case 2 -> ShellBlocks.VEIN.get().defaultBlockState();
            case 3 -> ShellBlocks.NODE.get().defaultBlockState();
            default -> throw new IllegalStateException("Unknown column material");
        };
    }

    // Both queries use the exact lattice feeding this frame. Only the centre has an editable aperture.
    private static int checkSurface(ColumnProbe.Snapshot snapshot, int y, Lattice map, double ticks) {
        int center = y-LOW;
        var scene = new ProjectedGrid(mesh.cells,map);
        var ray = scene.pick(map.project(center+.5,.5,3.8),map.project(center+.5,.5,-2.8));
        boolean hole = snapshot.material(0,y,1)==0;
        var expected = new BlockPos(center,0,hole ? -1 : 1);
        check(ray!=null && ray.pos().equals(expected),"inconsistent wall hit " + ray);
        if (y==0) {
            var start = map.project(center+.5,.5,.5).add(0,0,2.35);
            var body = new AABB(start,start).inflate(.045);
            double dz = new SurfaceMotion(scene).axis(body,2,-2.35);
            check(hole ? Math.abs(dz+2.35)<1e-8 : dz> -1.6 && dz<-.3,"unexpected wall sweep " + dz);
            LOG.info("FLEX_COLUMN_MOTION t={} blocks={} hole={} hitDz={} sweepDz={}",
                    (int)ticks,snapshot.blocks(),hole,ray.pos().getZ(),dz);
        }
        return ray.pos().getZ();
    }

    private static void refresh(Minecraft mc, ColumnProbe.Snapshot snapshot, Request focus) {
        if (chart==null) chart = Chart.checked();
        int center = focus.y-LOW;
        int first = Math.max(0,center-RADIUS), last = Math.min(LENGTH-1,center+RADIUS-1);
        int start = Math.max(0,first-HALO), end = Math.min(LENGTH-1,last+HALO);
        var cells = CellGrid.of(new BlockPos(start,-1,-1),new BlockPos(end,1,1),
                pos -> state(snapshot.material(-pos.getY(),pos.getX()+LOW,pos.getZ())));
        mesh = new FlexRenderer.Mesh(mc,cells,p -> p.getX()>=first && p.getX()<=last);
        int hit = checkSurface(snapshot,focus.y,chart.first,0);
        boolean hole = snapshot.material(0,focus.y,1)==0;
        int sides = (last-first+1)*16 + (first==0?8:0) + (last==LENGTH-1?8:0);
        // One missing wall cell removes two faces and exposes four, including the two adjacent Y planes.
        if (snapshot.material(0,0,1)==0) {
            int cut = -LOW;
            if (cut>first && cut<=last+1) sides++;
            if (cut>=first-1 && cut<last) sides++;
        }
        check(mesh.faces.size()==sides*2, "wrong boundary triangle count " + mesh.faces.size() + " vs " + sides*2);
        shown = focus;
        source = snapshot;
        changed = mc.level.getGameTime();
        nextProbe = 5;
        LOG.info("FLEX_COLUMN_VIEW y={} move={} blocks={} draw={}..{} cached={} triangles={} hole={} hitDz={}",
                focus.y,focus.moving,snapshot.blocks(),first+LOW,last+LOW,cells.occupied().size(),
                mesh.faces.size(),hole,hit);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var focus = request;
        var snapshot = ColumnProbe.current();
        if (focus==null || snapshot==null || mc.level==null || mc.level.dimension()!=Level.OVERWORLD
                || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished()) {
            clear();
            return;
        }
        if (source!=snapshot || shown!=focus || mesh==null) refresh(mc,snapshot,focus);
        var partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double ticks = mc.level.getGameTime()-changed+partial;
        var map = focus.moving ? chart.first.between(chart.second,.5-.5*Math.cos(ticks*Math.PI/120)) : chart.first;
        if (focus.moving && ticks>=nextProbe) {
            checkSurface(snapshot,focus.y,map,ticks);
            nextProbe = ((long)ticks/5+1)*5;
        }
        var eye = event.getCamera().getPosition();
        var pivot = map.project(focus.y-LOW+.5,.5,.5);
        // Rebase before casting to floats. Block and frame scale are unchanged.
        mesh.prepare(map,eye.subtract(FOCUS).add(pivot),Map.of(),partial);
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        mesh.draw(mc,event.getPoseStack().last(),mesh.faces,buffers.getBuffer(type),eye,false);
        buffers.endBatch(type);
    }

    @SubscribeEvent
    public static void reload(ModelEvent.BakingCompleted event) { clear(); }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        request = null;
        clear();
        chart = null;
    }

    private static void clear() {
        mesh = null;
        source = null;
        shown = null;
    }
}
