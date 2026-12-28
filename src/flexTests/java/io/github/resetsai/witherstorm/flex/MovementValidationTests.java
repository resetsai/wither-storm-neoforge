package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MovementValidationTests {
    private static ProjectedGrid scene(CellGrid cells, double slope, double offset) {
        var q = new Quaterniond().rotationZ(slope);
        var pose = new PoseSample(new Vec3(80,118.5+offset,163), q, q, q, 1);
        return new ProjectedGrid(cells,Lattice.workshop(pose,true));
    }

    private static AABB standing(ProjectedGrid grid, double x, double z) {
        var raw = new AABB(x-.3,119,z-.3,x+.3,120.8,z+.3);
        var foot = new SurfaceMotion(grid).support(raw,.02,.02);
        if (foot == null) throw new AssertionError("missing fixture floor");
        return raw.move(0,foot.point().y-raw.minY,0);
    }

    /** Reproduce the original per-pose rejection using the final position, even when grounded. */
    private static boolean direct(ProjectedGrid grid, AABB from, Vec3 delta) {
        var s = new SurfaceMotion(grid);
        return !s.intersects(from.deflate(.015)) && !s.intersects(from.move(delta).deflate(.015))
                && s.collide(from,delta,.6,true).distanceToSqr(delta) < .035*.035;
    }

    @GameTest(template = "grid")
    public static void supportedPacket(GameTestHelper h) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        double slope = -.00005;
        var server = scene(cells,slope,0);
        // Observed X/Z travel and positive final dy. Synthesize the missing poses on a shallow
        // rising deck, choosing a tiny vertical carry that produces that dy on the client.
        double[][] walks = {
                {111.99347593,163.29727214,-.21508762,.03364467,.00000276032},
                {111.65730901,163.39257018,-.18808274,.02884313,.00000509530},
                {99.08714910,162.73049561,-.21642202,-.02494650,.00000259905}
        };
        int oldCorrections = 0;
        for (var w : walks) {
            var from = standing(server,w[0],w[1]);
            var client = scene(cells,slope,w[4]-Math.tan(slope)*w[2]);
            var carry = SurfaceMotion.carry(server,client,from);
            var input = new Vec3(w[2],-.0784000015,w[3]);
            var actual = new SurfaceMotion(client).collide(from.move(carry),input,.6,true);
            var delta = carry.add(actual);
            h.assertTrue(Math.abs(delta.y-w[4]) < 1e-8 && actual.x == w[2] && actual.z == w[3],
                    "client did not walk " + delta);
            boolean direct = false;
            for (int i = 0; i < 4; i++) {
                var history = scene(cells,slope,i*.0000001);
                direct |= direct(history,from,delta);
                h.assertTrue(FlexBodies.walkOnContact(history,from,delta,.6), "legal step rejected " + delta);
            }
            if (!direct) oldCorrections++;
        }
        h.assertTrue(oldCorrections == walks.length,"fixture must reproduce old corrections");
        LogUtils.getLogger().info("FLEX_WALK_VALIDATED traces={} oldRejected={} supported=accepted history=4",
                walks.length,oldCorrections);
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void blockedPacket(GameTestHelper h) {
        var wall = new BlockPos(31,1,2);
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 && p.getX() >= 12 || p.equals(wall) || p.equals(wall.above())
                        ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var grid = scene(cells,0,0);
        var from = standing(grid,112.4,163.25);
        var around = new Vec3(-.22,0,.14);
        var s = new SurfaceMotion(grid);
        h.assertTrue(!s.intersects(from.deflate(1e-6)) && !s.intersects(from.move(around).deflate(1e-6)),
                "both endpoints must be clear");
        h.assertTrue(!direct(grid,from,around) && !FlexBodies.walkOnContact(grid,from,around,.6),
                "crossed a solid corner despite blocked X sweep");
        h.assertTrue(!FlexBodies.walkOnContact(grid,from,new Vec3(-.22,0,0),.6), "entered wall");
        var edge = standing(grid,92,163);
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge,new Vec3(-.4,0,0),.6), "walked on missing floor");
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge.move(0,.01,0),new Vec3(.2,0,0),.6),
                "manufactured contact while airborne");
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge,new Vec3(.2,.05,0),.6), "accepted arbitrary ascent");
        LogUtils.getLogger().info("FLEX_WALK_BLOCKED corner=blocked wall=blocked gap=blocked air=blocked rise=blocked");
        h.succeed();
    }
}
