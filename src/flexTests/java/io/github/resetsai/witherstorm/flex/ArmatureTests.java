package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ArmatureTests {
    private static final BlockPos LO = new BlockPos(-1, -2, 0), HI = new BlockPos(47, 8, 5);

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void armCarapace(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var grid = h.getLevel().getServer().getLevel(Level.END);
        var origin = new BlockPos(2044 + 96 * 42, 176, 80);
        // Keep this one-tick layout test independent of the live rig's activation and chunk tickets.
        for (var p : BlockPos.betweenClosed(origin.offset(LO), origin.offset(HI)))
            h.assertTrue(grid.isEmptyBlock(p), "armature test area already occupied at " + p);
        try {
            Workshop.install(grid, origin);
            var prior = CellGrid.of(LO, HI, p -> grid.getBlockState(origin.offset(p)));
            var chest = origin.offset(8, 1, 4);
            var original = grid.getBlockEntity(chest);
            var tip = origin.offset(43, 0, 3);
            grid.setBlockAndUpdate(tip, Blocks.GLASS.defaultBlockState());
            boolean rejected = false;
            try {
                Armature.build(grid, origin);
            } catch (IllegalStateException conflict) {
                rejected = true;
            }
            h.assertTrue(rejected && grid.getBlockState(tip).is(Blocks.GLASS), "overwrote an occupied tail anchor");
            grid.removeBlock(tip, false);
            h.assertTrue(prior.current(grid, origin), "late conflict left a partially assembled arm");
            Armature.build(grid, origin);
            var built = CellGrid.of(LO, HI, p -> grid.getBlockState(origin.offset(p)));
            h.assertTrue(original != null && original == grid.getBlockEntity(chest), "changed workshop chest");
            var added = new HashSet<BlockPos>();
            for (var p : BlockPos.betweenClosed(LO, HI)) {
                var old = prior.getBlockState(p);
                var state = built.getBlockState(p);
                if (old == state) continue;
                h.assertTrue(old.isAir() && shellSpace(p) && p.getX() < 44,
                        "changed workshop, occupied cell or growth reserve " + p);
                h.assertTrue(!state.hasBlockEntity() && state.isCollisionShapeFullBlock(built, p), "non-solid detail " + p);
                added.add(p.immutable());
            }
            int count = added.size();
            int nativeCount = 0, legacy = 0, obsidian = 0, crying = 0, pulses = 0;
            for (var p : added) {
                var state = built.getBlockState(p);
                var block = state.getBlock();
                if (net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block)
                        .getNamespace().equals("minecraft")) nativeCount++;
                else {
                    h.assertTrue(ShellBlocks.isShell(block), "Unrecognised material: "+block);
                    if (state.is(ShellBlocks.NODE.get())) pulses++;
                    else legacy++;
                }
                if (state.is(Blocks.OBSIDIAN)) obsidian++;
                if (state.is(Blocks.CRYING_OBSIDIAN)) crying++;
            }
            for (int x=14; x<=16; x++) for (int z=4; z<=5; z++)
                h.assertTrue(built.getBlockState(new BlockPos(x,3,z)).is(Blocks.OBSIDIAN), "missing solid socket bed");
            h.assertTrue(nativeCount*100 >= count*95 && pulses==2 && legacy>0 && obsidian>6
                    && crying>0 && crying*10 < count, "unexpected fresh shell palette "+nativeCount+"/"+count);
            LogUtils.getLogger().info("ARM_MATERIALS total={} vanilla={} obsidian={} crying={} panels={} nodes={}",
                    count,nativeCount,obsidian,crying,legacy,pulses);

            var links = Connectivity.analyze(built, true);
            for (var p : added) h.assertTrue(links.controlled(p), "unattached shell material " + p);
            // The existing workshop is the only seed. No free-floating ornament may survive this flood.
            var frontier = new ArrayDeque<BlockPos>();
            for (var cell : prior.occupied()) frontier.add(cell.pos());
            while (!frontier.isEmpty()) {
                var p = frontier.remove();
                for (var d : Direction.values()) if (added.remove(p.relative(d))) frontier.add(p.relative(d));
            }
            h.assertTrue(added.isEmpty(), "floating plates " + added);
            checkRoute(h, built, 0);
            checkRoute(h, built, 45);
            checkRoute(h, built, -45);
            LogUtils.getLogger().info("ARMATURE cells={} connected=true conflict=refused reserved=44..47 yaw=0,45,-45 windows=clear roof=clear", count);
        } finally {
            for (int y = HI.getY(); y >= LO.getY(); y--)
                for (var p : BlockPos.betweenClosed(origin.offset(-1, y, 0), origin.offset(47, y, 5)))
                    if (!grid.isEmptyBlock(p)) grid.removeBlock(p.immutable(), false);
        }
        h.succeed();
    }

    private static boolean shellSpace(BlockPos p) {
        int x = p.getX(), y = p.getY(), z = p.getZ();
        if (x < 0 || x >= 12 || y < 0) return true;
        if (y >= 7) return (z != 2 && z != 3) || x >= 5; // Ladder opening and roof landing.
        if (z == 0 || z == 5) return x >= 9 || (x >= 3 && x <= 5 && y >= 4);
        if (z == 2 || z == 3) return x >= 9 && y >= 4; // Preserve the two-wide doorway.
        return x >= 9 && (y >= 4 || x == 11);
    }

    private static void checkRoute(GameTestHelper h, CellGrid cells, int angle) {
        double yaw = Math.toRadians(angle);
        var pose = new PoseSample(new Vec3(0, .5, 3), new Quaterniond(), new Quaterniond().rotationY(yaw / 2),
                new Quaterniond().rotationY(yaw), 1);
        var map = new Lattice(pose, 44, .5, 3, LO, HI);
        h.assertTrue(map.safe(), "unsafe arm test pose");
        var view = new ProjectedGrid(cells, map);
        var motion = new SurfaceMotion(view);
        for (int x = 2; x <= 43; x++) for (int z = 2; z <= 3; z++) {
            var top = map.project(new Vec3(x + .5, 1, z + .5));
            var hit = view.pick(top.add(0, 2.1, 0), top.add(0, -.2, 0));
            h.assertTrue(hit != null && hit.pos().equals(new BlockPos(x, 0, z)) && hit.face() == Direction.UP,
                    "obstructed path at " + x + ", " + z);
            var box = new AABB(top.x - .3, top.y, top.z - .3, top.x + .3, top.y + 1.8, top.z + .3);
            h.assertTrue(!motion.intersects(box.deflate(1e-4)) && motion.support(box, .01, .01) != null,
                    "missing support or clearance at " + x + ", " + z);
        }
        for (int x : new int[]{4, 7}) {
            double y = x == 7 ? 3.5 : 2.5;
            h.assertTrue(view.pick(map.project(x + .5, y, 0), map.project(x + .5, y, 6)) == null,
                    "blocked workshop sightline at " + x);
        }
        for (int z = 2; z <= 3; z++) {
            var exit = map.project(.5, 7, z + .5);
            var body = new AABB(exit.x - .3, exit.y, exit.z - .3, exit.x + .3, exit.y + 1.8, exit.z + .3);
            h.assertTrue(!motion.intersects(body.deflate(1e-4)) && motion.support(body, .01, .01) != null,
                    "blocked ladder exit at " + z);
        }
        for (int x = 40; x <= 43; x++) for (int z : new int[]{1, 4}) {
            var hit = view.pick(map.project(new Vec3(x + .5, 1.5, 3)), map.project(new Vec3(x + .5, 1.5, z + .5)));
            h.assertTrue(hit != null && hit.pos().equals(new BlockPos(x, 1, z))
                    && hit.face() == (z == 1 ? Direction.SOUTH : Direction.NORTH), "lost fork at " + x + ", " + z);
        }
    }
}
