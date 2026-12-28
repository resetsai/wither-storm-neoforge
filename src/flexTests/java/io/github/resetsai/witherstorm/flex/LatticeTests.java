package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
public final class LatticeTests {
    private static final BlockPos LO = BlockPos.ZERO, HI = new BlockPos(9, 6, 6);
    private static final BlockPos HOLE = new BlockPos(4,4,0), DEVICE = new BlockPos(4,4,2);
    private static final Vec3 OUTSIDE = new Vec3(4.37, 4.63, 0), INSIDE = new Vec3(4.37, 4.63, 2);

    private static Lattice room(int angle) {
        double a = Math.toRadians(-angle);
        return new Lattice(new PoseSample(Vec3.ZERO, new Quaterniond(), new Quaterniond().rotationY(a/2),
                new Quaterniond().rotationY(a), 1), 10, 0, 3.5, LO, HI);
    }

    private static List<BlockPos> roomCells(boolean open, boolean installed) {
        var cells = new ArrayList<BlockPos>();
        for (var p : BlockPos.betweenClosed(LO, HI)) {
            int x = p.getX(), y = p.getY(), z = p.getZ();
            if (open && p.equals(HOLE)) continue;
            if (x == 0 || x == 9 || y == 0 || y == 6 || z == 0 || z == 6
                    || y == 3 && !(x == 1 && z == 4) || installed && y == 4 && z == 2 && x >= 2 && x <= 7)
                cells.add(p.immutable());
        }
        return cells;
    }

    private static void rayTests(GameTestHelper h, Lattice map) {
        Vec3 wall = map.project(OUTSIDE), device = map.project(INSIDE);
        var dir = device.subtract(wall).normalize();
        var origin = wall.subtract(dir);
        var end = origin.add(dir.scale(10));
        var back = map.project(new Vec3(4.37, 4.63, 1.5));
        for (int step = 0; step < 4; step++) {
            boolean open = step == 0 || step == 2;
            var list = roomCells(open, step != 0);
            var view = CellGrid.of(LO, HI, p -> (list.contains(p) ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            var projected = new ProjectedGrid(view, map);
            var hit = projected.pick(origin, end);
            var expected = step == 0 ? new BlockPos(4,4,6) : open ? DEVICE : HOLE;
            h.assertTrue(hit != null && hit.pos().equals(expected) && hit.face() == Direction.NORTH, "wrong visible cell " + hit);
            if (step != 0) h.assertTrue(hit.local().distanceTo(open ? INSIDE : OUTSIDE) < 1e-8, "wrong local hit");
            var inner = projected.pick(back, origin);
            h.assertTrue(open ? inner == null : inner != null && inner.pos().equals(HOLE)
                    && inner.face() == Direction.SOUTH, "phantom wall or missing inner face");
            h.assertTrue(view.occupied().size() == list.size(), "wrong occupancy");
        }
    }

    @GameTest(template = "grid", timeoutTicks = 80)
    public static void obliqueShapes(GameTestHelper h) {
        var q = new Quaterniond().rotationY(.12).rotateZ(.045);
        var placement = new Vec3(12_354_321, 178, -10_434_212);
        var map = Lattice.workshop(new PoseSample(placement, new Quaterniond(), q, new Quaterniond(q).mul(q), 1.01));
        h.assertTrue(map.safe(), "moderate compound rotation was rejected");
        var thin = new AABB(3.92, 1.13, 2.03, 4.12, 1.875, 3.04);
        int samples = 0;
        double peak = 0;
        for (var face : Direction.values()) for (var t : Facet.box(thin, face)) {
            var p = t.center();
            var expected = map.project(t.a()).add(map.project(t.b())).add(map.project(t.c())).scale(1.0/3);
            peak = Math.max(peak, expected.distanceTo(map.project(p)));
            var restored = map.inverseInCell(expected, BlockPos.containing(p));
            h.assertTrue(restored != null && restored.distanceTo(p) < 2e-8, "thin model failed inverse");
            samples++;
        }
        h.assertTrue(samples > 12 && peak < 2e-8, "thin model crossed an affine boundary");
        var extreme = Lattice.workshop(new PoseSample(placement, q, q, q, 1.3));
        h.assertTrue(!extreme.safe(), "excessive extension permitted");
        LogUtils.getLogger().info("FLEX_THIN triangles={} peakError={} excessiveExtension=rejected", samples, peak);
        h.succeed();
    }

    @GameTest(template = "grid", timeoutTicks = 80)
    public static void fullVolumeRoom(GameTestHelper h) {
        int[][] order = {{0,1,2},{0,2,1},{1,0,2},{1,2,0},{2,0,1},{2,1,0}};
        for (int angle : new int[]{0,24,-24,45,180}) {
            var map = room(angle);
            h.assertTrue(map.safe() == (Math.abs(angle) <= 24), "wrong pose budget at " + angle);
            h.assertTrue(map.minDet() < 0 == (angle == 180), "wrong orientation");
            if (!map.safe()) continue;
            double error = 0;
            int samples = 0, shared = 0;
            for (var p : BlockPos.betweenClosed(LO,HI)) {
                Vec3 lower = Vec3.atLowerCornerOf(p);
                for (int[] perm : order) {
                    var weights = new double[3];
                    weights[perm[0]] = .9;
                    weights[perm[1]] = .7;
                    weights[perm[2]] = .4;
                    var point = lower.add(weights[0], weights[1], weights[2]);
                    var restored = map.inverseInCell(map.project(point), p);
                    h.assertTrue(restored != null, "missing inverse " + p);
                    error = Math.max(error, restored.distanceTo(point));
                    samples++;
                }
                for (var dir : new Direction[]{Direction.EAST, Direction.UP, Direction.SOUTH}) {
                    var other = p.relative(dir);
                    if (other.getX() > 9 || other.getY() > 6 || other.getZ() > 6) continue;
                    var a = Facet.box(new AABB(p), dir);
                    var b = Facet.box(new AABB(other), dir.getOpposite());
                    h.assertTrue(a.size() == 2 && b.size() == 2, "wrong face split");
                    for (Facet triangle : a) {
                        var mapped = map.project(triangle.center());
                        h.assertTrue(b.stream().anyMatch(t -> map.project(t.center()).distanceTo(mapped) < 1e-9),
                                "mismatched boundary");
                        shared++;
                    }
                }
            }
            double deviation = map.project(new Vec3(4.5,4.5,2.5)).distanceTo(
                    map.project(new Vec3(2.5,4.5,2.5)).lerp(map.project(new Vec3(6.5,4.5,2.5)),.5));
            h.assertTrue(samples == 2940 && shared == 2562 && error < 1e-9, "roundtrip or boundary error");
            h.assertTrue(Math.abs(deviation - (angle == 0 ? 0 : angle > 0 ? .087215 : .080202)) < 1e-6,
                    "deviation differs from offline reference " + deviation);
            rayTests(h, map);
            LogUtils.getLogger().info("FLEX_ROOM angle={} minDet={} tets={} shared={} inverseError={} sag={} rayTests=pass",
                    angle, map.minDet(), samples, shared, error, deviation);
        }
        var rest = room(0);
        h.assertTrue(Lattice.accept(rest, room(45)) == rest && Lattice.accept(rest, room(180)) == rest,
                "invalid pose not rejected");
        var p = new Vec3(8.5, 6.5, 3.5);
        var old = rest.project(p);
        var view = CellGrid.of(LO, HI, b -> (b.equals(BlockPos.containing(p)) ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var projected = new ProjectedGrid(view, room(24));
        h.assertTrue(projected.pick(old.add(0,3,0),old.add(0,-1,0)) == null, "stale hit");
        LogUtils.getLogger().info("FLEX_ROOM_OK fallback=45,180 oldPosition=miss");
        h.succeed();
    }
}
