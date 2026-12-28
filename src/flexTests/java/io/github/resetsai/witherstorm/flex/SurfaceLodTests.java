package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class SurfaceLodTests {
    @GameTest(template = "joint")
    public static void conservativeFaces(GameTestHelper h) {
        h.assertTrue(!SurfaceLod.far(false,47*47) && SurfaceLod.far(false,48*48)
                && SurfaceLod.far(true,37*37) && !SurfaceLod.far(true,36*36)
                && !SurfaceLod.far(true,0) && !SurfaceLod.far(true,Double.NaN), "LOD hysteresis");
        var p = BlockPos.ZERO;
        var a = new Vec3(0,0,1);
        var b = new Vec3(1,0,1);
        var c = new Vec3(1,1,1);
        var d = new Vec3(0,1,1);
        h.assertTrue(SurfaceLod.snap(a.add(-Math.ulp(1f)/2,0,Math.ulp(1f))).equals(a)
                && !SurfaceLod.snap(a.add(1e-6,0,0)).equals(a), "rotated corner tolerance");
        h.assertTrue(SurfaceLod.unitFace(p,Direction.SOUTH,a,b,c,d)
                && !SurfaceLod.unitFace(p,Direction.NORTH,a,b,c,d)
                && !SurfaceLod.unitFace(p,Direction.SOUTH,a,d,c,b)
                && !SurfaceLod.unitFace(p,Direction.SOUTH,a,b,d,c)
                && !SurfaceLod.unitFace(p,Direction.SOUTH,a,b,c.scale(.5),d)
                && !SurfaceLod.unitFace(p,Direction.SOUTH,a,b,c.add(0,0,-1),d), "partial or reversed face");
        h.assertTrue(SurfaceLod.hidden(a.scale(60),a) && !SurfaceLod.hidden(a.scale(-60),a)
                && !SurfaceLod.hidden(new Vec3(90,0,1),a) && !SurfaceLod.hidden(a.scale(60),Vec3.ZERO),
                "front, back, degenerate or grazing triangle");

        var cells = CellGrid.of(p,new BlockPos(7,0,0),pos -> switch (pos.getX()) {
            case 0 -> Blocks.STONE.defaultBlockState();
            case 1 -> Blocks.SEA_LANTERN.defaultBlockState();
            case 2 -> ShellBlocks.VEIN.get().defaultBlockState();
            case 3 -> Blocks.GLASS.defaultBlockState();
            case 4 -> Blocks.STONE_SLAB.defaultBlockState();
            case 5 -> Blocks.HOPPER.defaultBlockState();
            case 6 -> Blocks.CHEST.defaultBlockState();
            default -> ShellBlocks.NODE.get().defaultBlockState();
        });
        var seal = new SurfaceLod.Seal(cells);
        for (var cell : cells.occupied()) {
            int x = cell.pos().getX();
            h.assertTrue(seal.candidate(cell.pos()) == (x <= 2 || x == 7), "wrong solid state " + cell);
            if (!seal.candidate(cell.pos())) continue;
            for (var dir : Direction.values())
                if (Block.shouldRenderFace(cell.state(),cells,cell.pos(),dir,cell.pos().relative(dir))
                        && !(x == 0 && dir == Direction.UP)) seal.cover(cell.pos(),dir);
        }
        // One missing opaque quad disqualifies all three connected cells, but not the isolated pulse node.
        h.assertTrue(seal.finish().equals(java.util.Set.of(new BlockPos(7,0,0))), "incomplete shell accepted");
        h.succeed();
    }

    private record Face(Vec3 a, Vec3 ab, Vec3 ac, boolean hidden) {
        double depth(Vec3 ray) {
            var p = ray.cross(ac);
            double det = ab.dot(p);
            if (Math.abs(det) < 1e-12) return Double.POSITIVE_INFINITY;
            var q = ab.cross(a);
            double u = -a.dot(p)/det, v = ray.dot(q)/det;
            if (u < -1e-9 || v < -1e-9 || u+v > 1+1e-9) return Double.POSITIVE_INFINITY;
            double f = ac.dot(q)/det;
            return f > 0 ? f : Double.POSITIVE_INFINITY;
        }
    }

    @GameTest(template = "joint")
    public static void bentWindow(GameTestHelper h) {
        int rays = 0, hits = 0, skipped = 0, total = 0;
        for (int angle : new int[]{-70,0,70}) {
            double yaw = Math.toRadians(angle);
            var map = Lattice.workshop(new PoseSample(new Vec3(0,.5,3), new Quaterniond(),
                    new Quaterniond().rotationY(yaw/2),new Quaterniond().rotationY(yaw),1),true);
            h.assertTrue(map.safe(),"unsafe test pose");
            var center = map.project(19.5,2.5,3);
            var side = map.project(19.5,2.5,4).subtract(center).normalize();
            for (boolean open : new boolean[]{true,false}) for (int sign : new int[]{-1,1}) {
                var cells = CellGrid.of(new BlockPos(16,0,2),new BlockPos(22,4,3),p ->
                        (open && p.getX() == 19 && p.getY() == 2 ? Blocks.AIR : Blocks.STONE).defaultBlockState());
                var eye = center.add(side.scale(64*sign));
                var faces = new ArrayList<Face>();
                var seal = new SurfaceLod.Seal(cells);
                int culled = 0;
                for (var cell : cells.occupied()) for (var face : cell.outline()) {
                    if (!Block.shouldRenderFace(cell.state(),cells,cell.pos(),face.normal(),
                            cell.pos().relative(face.normal()))) continue;
                    seal.cover(cell.pos(),face.normal());
                    var tri = face.triangle();
                    var a = map.project(tri.a()).subtract(eye);
                    var ab = map.project(tri.b()).subtract(eye).subtract(a);
                    var ac = map.project(tri.c()).subtract(eye).subtract(a);
                    boolean hidden = SurfaceLod.hidden(a,ab.cross(ac));
                    if (hidden) culled++;
                    faces.add(new Face(a,ab,ac,hidden));
                }
                h.assertTrue(seal.finish().size() == cells.occupied().size(), "incomplete wall");
                h.assertTrue(culled > 0 && culled < faces.size(), "empty comparison");
                skipped += culled;
                total += faces.size();
                for (int x = -17; x <= 17; x++) for (int y = -13; y <= 13; y++) {
                    var ray = map.project(19.5+x*.247,2.5+y*.247,3).subtract(eye);
                    double all = Double.POSITIVE_INFINITY, reduced = all;
                    for (var face : faces) {
                        double depth = face.depth(ray);
                        all = Math.min(all,depth);
                        if (!face.hidden) reduced = Math.min(reduced,depth);
                    }
                    h.assertTrue(all == reduced, "changed first surface at " + angle + "/" + sign + "/" + x + "/" + y);
                    if (x == 0 && y == 0) h.assertTrue(Double.isInfinite(all) == open, "hole or repair lost");
                    if (Double.isFinite(all)) hits++;
                    rays++;
                }
            }
        }
        h.assertTrue(hits > 0 && hits < rays, "missing silhouette control");
        LogUtils.getLogger().info("FLEX_LOD_WALL rays={} hits={} triangles={} skipped={} submitted={}",
                rays,hits,total,skipped,total-skipped);
        h.succeed();
    }
}
