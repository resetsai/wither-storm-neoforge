package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.ColumnLink.LAYOUT;
import static io.github.resetsai.witherstorm.flex.ColumnLink.LENGTH;
import static io.github.resetsai.witherstorm.flex.ColumnLink.LOW;
import static io.github.resetsai.witherstorm.flex.ColumnLink.RADIUS;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.slf4j.Logger;

/** Diagnostic 1:1 viewer, integrated server only. A window changes the camera origin, never the material chart. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class ColumnView {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Vec3 FOCUS = new Vec3(80,140,160);
    private static ColumnPages.Reader reader;
    private static UUID active, retired;
    private static ColumnLink.Window current, shown;
    private static Chart chart;
    private static Map<ColumnPages.Page,FlexRenderer.Mesh> meshes = Map.of();
    private static CellGrid centerCells;
    private static long changed, nextProbe;

    static void receive(Level level, ColumnLink.Window window, ColumnPages.Frame frame) {
        if (Minecraft.getInstance().level!=level || frame.id().equals(retired)) return;
        if (reader==null) {
            if (frame.base()!=0 || frame.first()<0) return;
            active = frame.id();
            reader = LAYOUT.new Reader(active);
        }
        if (!frame.id().equals(active)) return;
        if (!reader.accept(frame)) {
            if (reader.needsBaseline()) {
                current = null;
                dropBakes();
            }
            return;
        }
        if (frame.first()==-1) {
            check(reader.resident()==0 && reader.pages().isEmpty(),"leaked data after release");
            LOG.info("COLUMN_RX_LEAVE seq={} resident=0",frame.serial());
            retired = active;
            active = null;
            reader = null;
            current = null;
            dropBakes();
            return;
        }
        int center = window.y()-LOW;
        check(frame.first()==Math.max(0,center-RADIUS) && frame.last()==Math.min(LENGTH-1,center+RADIUS-1),
                "shifted window");
        current = window;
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

    // The local ray and sweep use the centre page with its halo and the same lattice as the visible surface.
    private static int checkSurface(ColumnLink.Window focus, Lattice map, double ticks) {
        int center = focus.y()-LOW;
        var scene = new ProjectedGrid(centerCells,map);
        var ray = scene.pick(map.project(center+.5,.5,3.8),map.project(center+.5,.5,-2.8));
        boolean hole = centerCells.getBlockState(new BlockPos(center,0,1)).isAir();
        var expected = new BlockPos(center,0,hole ? -1 : 1);
        check(centerCells.getBlockState(expected).isAir() ? ray==null : ray!=null && ray.pos().equals(expected),
                "inconsistent wall hit " + ray);
        if (focus.y()==0) {
            var start = map.project(center+.5,.5,.5).add(0,0,2.35);
            var body = new AABB(start,start).inflate(.045);
            double dz = new SurfaceMotion(scene).axis(body,2,-2.35);
            check(hole ? Math.abs(dz+2.35)<1e-8 : dz> -1.6 && dz<-.3,"unexpected wall sweep " + dz);
            LOG.info("FLEX_COLUMN_MOTION t={} blocks={} hole={} hitDz={} sweepDz={}",
                    (int)ticks,focus.blocks(),hole,ray==null ? 0 : ray.pos().getZ(),dz);
        }
        return ray==null ? 0 : ray.pos().getZ();
    }

    private static void refresh(Minecraft mc, ColumnLink.Window focus) {
        if (chart==null) chart = Chart.checked();
        int center = focus.y()-LOW;
        var pages = reader.pages();
        int first = pages.getFirst().first(), last = pages.getLast().last();
        var next = new IdentityHashMap<ColumnPages.Page,FlexRenderer.Mesh>();
        int cached = 0, triangles = 0, rebuilt = 0, expectedStart = first, sides = 0;
        var directions = Direction.values();
        centerCells = null;
        for (var page : pages) {
            check(page.first()==expectedStart,"missing or duplicate page");
            expectedStart = page.last()+1;
            if (page.first()<=center && center<=page.last()) centerCells = page.cells();
            var mesh = meshes.get(page);
            if (mesh==null) {
                mesh = new FlexRenderer.Mesh(mc,page.cells(),page::contains);
                rebuilt++;
            }
            next.put(page,mesh);
            triangles += mesh.faces.size();
            // Count the original visible slab plus exactly 16 neighbouring slices each side.
            int a = page.first()==first ? first-16 : page.first();
            int b = page.last()==last ? last+16 : page.last();
            for (var cell : page.cells().occupied()) {
                int x = cell.pos().getX();
                if (a<=x && x<=b) cached++;
                // Count neighbours independently of the baked model, including cross-page holes.
                if (page.contains(cell.pos())) for (var face : directions)
                    if (page.cells().getBlockState(cell.pos().relative(face)).isAir()) sides++;
            }
        }
        check(centerCells!=null && expectedStart==last+1,"missing centre page");
        meshes = next;
        int hit = checkSurface(focus,chart.first,0);
        boolean hole = centerCells.getBlockState(new BlockPos(center,0,1)).isAir();
        check(triangles==sides*2, "wrong boundary triangle count " + triangles + " vs " + sides*2);
        shown = focus;
        changed = mc.level.getGameTime();
        nextProbe = 5;
        LOG.info("COLUMN_RX y={} bytes={} resident={} pages={} rebuilt={} reused={}",focus.y(),
                focus.slices().length,reader.resident(),pages.size(),rebuilt,pages.size()-rebuilt);
        LOG.info("FLEX_COLUMN_VIEW y={} move={} blocks={} draw={}..{} cached={} triangles={} hole={} hitDz={}",
                focus.y(),focus.moving(),focus.blocks(),first+LOW,last+LOW,cached,triangles,hole,hit);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var focus = current;
        if (focus==null || mc.level==null || mc.level.dimension()!=Level.OVERWORLD
                || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished()) return;
        if (shown!=focus) refresh(mc,focus);
        var partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double ticks = mc.level.getGameTime()-changed+partial;
        var map = focus.moving() ? chart.first.between(chart.second,.5-.5*Math.cos(ticks*Math.PI/120)) : chart.first;
        if (focus.moving() && ticks>=nextProbe) {
            checkSurface(focus,map,ticks);
            nextProbe = ((long)ticks/5+1)*5;
        }
        var eye = event.getCamera().getPosition();
        var pivot = map.project(focus.y()-LOW+.5,.5,.5);
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var relative = eye.subtract(FOCUS).add(pivot);
        for (var page : reader.pages()) {
            var mesh = meshes.get(page);
            mesh.prepare(map,relative,Map.of(),partial);
            mesh.draw(mc,event.getPoseStack().last(),mesh.faces,buffers.getBuffer(type),eye,false);
        }
        buffers.endBatch(type);
    }

    @SubscribeEvent
    public static void reload(ModelEvent.BakingCompleted event) { dropBakes(); }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        current = null;
        reader = null;
        active = retired = null;
        chart = null;
        dropBakes();
    }

    private static void dropBakes() {
        meshes = Map.of();
        centerCells = null;
        shown = null;
    }
}
