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
public final class CavityVisibilityTests {
    private static final BlockPos WINDOW = new BlockPos(14,2,0);
    private static final BlockPos DIVIDER = new BlockPos(17,2,2);
    private static final BlockPos LEFT = new BlockPos(12,2,2);
    private static final BlockPos RIGHT = new BlockPos(22,2,2);

    private static CellGrid rooms(Block window,Block divider) {
        return CellGrid.of(new BlockPos(12,0,0),new BlockPos(22,5,5),p -> {
            boolean wall = p.getX()==12 || p.getX()==22 || p.getX()==17 ||
                    p.getY()==0 || p.getY()==5 || p.getZ()==0 || p.getZ()==5;
            return (p.equals(WINDOW) ? window : p.equals(DIVIDER) ? divider :
                    wall ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        });
    }

    private static CavityVisibility bake(CellGrid cells,boolean missing) {
        var seal = new SurfaceLod.Seal(cells);
        for (var cell : cells.occupied()) if (seal.candidate(cell.pos()))
            for (var dir : Direction.values())
                if ((!seal.candidate(cell.pos().relative(dir))
                        || Block.shouldRenderFace(cell.state(),cells,cell.pos(),dir,cell.pos().relative(dir)))
                        && !(missing && cell.pos().equals(WINDOW) && dir==Direction.NORTH)) seal.cover(cell.pos(),dir);
        return CavityVisibility.bake(cells,seal.finish());
    }

    private static Lattice bent(double yaw) {
        return Lattice.workshop(new PoseSample(new Vec3(50,90,100),new Quaterniond(),
                new Quaterniond().rotationY(Math.toRadians(yaw/2)),
                new Quaterniond().rotationY(Math.toRadians(yaw)),1),true);
    }

    @GameTest(template = "joint")
    public static void roomConnectivity(GameTestHelper h) {
        var full = rooms(Blocks.STONE,Blocks.STONE);
        h.assertTrue(bake(full,true)==null,"Incomplete resource-pack shell");
        for (var opening : new Block[]{Blocks.AIR,Blocks.GLASS,Blocks.STONE_SLAB,Blocks.CHEST,Blocks.PISTON,
                Blocks.LADDER,Blocks.HOPPER,Blocks.FURNACE}) {
            var changed = bake(rooms(opening,Blocks.STONE),false);
            h.assertTrue(changed!=null && changed.face(LEFT,Direction.EAST)==CavityVisibility.OUTSIDE
                    && changed.face(RIGHT,Direction.WEST)>CavityVisibility.OUTSIDE,"Closed passable window "+opening);
            h.assertTrue(bake(rooms(opening,Blocks.AIR),false)==null,"Culled around two corners "+opening);
        }
        var view = bake(full,false);
        int a = view.face(LEFT,Direction.EAST), b = view.face(RIGHT,Direction.WEST);
        h.assertTrue(a>CavityVisibility.OUTSIDE && b>CavityVisibility.OUTSIDE && a!=b,"Joined separate rooms");
        h.assertTrue(view.face(LEFT,Direction.WEST)==CavityVisibility.OUTSIDE,"Exterior lost");
        int checks = 0;
        for (int angle=-60; angle<=60; angle+=12) {
            var start = bent(angle);
            var end = bent(angle+1);
            h.assertTrue(start.safe() && end.safe(),"Unsafe motion fixture");
            for (var map : new Lattice[]{start,start.between(end,.37),end}) {
                h.assertTrue(view.camera(map,map.project(14.5,2.5,-4),0)==CavityVisibility.OUTSIDE,
                        "Exterior inside world AABB");
                h.assertTrue(view.camera(map,map.project(12.5,2.7,2.7),0)==CavityVisibility.ALL,"Eye inside solid");
                h.assertTrue(view.camera(map,map.project(16.93,2.7,2.7),0)==CavityVisibility.ALL,"Near clip guard");
                for (int x=13; x<=21; x++) if (x!=17)
                    for (int y=1; y<=4; y++) for (int z=1; z<=4; z++) {
                        var eye = map.project(x+.46,y+.58,z+.34);
                        int expected = x<17 ? a : b;
                        h.assertTrue(view.camera(map,eye,0)==expected,"Wrong room at "+eye);
                        h.assertTrue(view.camera(map,eye,0)==expected,"Lost warm eye");
                        checks++;
                    }
            }
        }
        LogUtils.getLogger().info("CAVITY_CONNECT checks={} rooms=2 apertureVariants=8 missingUv=all nearClip=all",checks);
        h.succeed();
    }

    private record Face(Vec3 a,Vec3 u,Vec3 v,boolean kept) {
        double depth(Vec3 ray) {
            var p = ray.cross(v);
            double det = u.dot(p);
            if (Math.abs(det)<1e-12) return Double.POSITIVE_INFINITY;
            var q = u.cross(a);
            double x = -a.dot(p)/det, y = ray.dot(q)/det;
            if (x < -1e-9 || y < -1e-9 || x+y>1+1e-9) return Double.POSITIVE_INFINITY;
            double f = v.dot(q)/det;
            return f>0 ? f : Double.POSITIVE_INFINITY;
        }
    }

    @GameTest(template = "joint",timeoutTicks = 300)
    public static void firstVisibleSurface(GameTestHelper h) {
        int rays = 0, hits = 0, saved = 0;
        for (boolean open : new boolean[]{true,false}) for (double yaw : new double[]{-54,0,54}) {
            var cells = rooms(open ? Blocks.AIR : Blocks.STONE,Blocks.STONE);
            var view = bake(cells,false);
            var map = bent(yaw);
            for (int origin=0; origin<3; origin++) {
                var eye = origin==0 ? map.project(14.5,2.5,-8) : map.project(origin==1 ? 14.5 : 19.5,2.5,2.5);
                int area = view.camera(map,eye,origin==0 ? 9 : 0);
                h.assertTrue(area!=CavityVisibility.ALL,"No camera classification");
                var faces = new ArrayList<Face>();
                for (var cell : cells.occupied()) for (var face : cell.outline()) {
                    if (!Block.shouldRenderFace(cell.state(),cells,cell.pos(),face.normal(),
                            cell.pos().relative(face.normal()))) continue;
                    int label = view.face(cell.pos(),face.normal());
                    boolean kept = label==CavityVisibility.ALL || label==area;
                    if (!kept) saved++;
                    var tri = face.triangle();
                    var a = map.project(tri.a()).subtract(eye);
                    faces.add(new Face(a,map.project(tri.b()).subtract(eye).subtract(a),
                            map.project(tri.c()).subtract(eye).subtract(a),kept));
                }
                for (int i=0; i<181; i++) {
                    var aim = i==0 ? map.project(14.5,2.5,0) :
                            map.project(11.17+(i*29%109)*.12,-1.34+(i*7%61)*.143,-1.12+(i*13%59)*.153);
                    var ray = aim.subtract(eye);
                    double all = Double.POSITIVE_INFINITY, reduced = all;
                    for (var face : faces) {
                        double depth = face.depth(ray);
                        all = Math.min(all,depth);
                        if (face.kept) reduced = Math.min(reduced,depth);
                    }
                    h.assertTrue(all==reduced,"Lost first hit "+origin+" yaw="+yaw+" opening="+open);
                    if (Double.isFinite(all)) hits++;
                    rays++;
                }
            }
        }
        h.assertTrue(saved>0 && hits>0 && hits<rays,"Missing omission, hit or miss control");
        LogUtils.getLogger().info("CAVITY_RAYS rays={} hits={} skipped={} mismatch=0",rays,hits,saved);
        h.succeed();
    }
}
