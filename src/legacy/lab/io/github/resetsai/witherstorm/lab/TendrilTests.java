package io.github.resetsai.witherstorm.lab;

import io.github.resetsai.witherstorm.TendrilEntity;
import io.github.resetsai.witherstorm.TendrilMesh;
import io.github.resetsai.witherstorm.WitherStorm;
import java.util.BitSet;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class TendrilTests {
    private record Edge(Vec3 a, Vec3 b) {}

    static void closed(GameTestHelper h, TendrilMesh mesh) {
        var edges = new HashMap<Edge, Integer>();
        h.assertTrue(!mesh.faces().isEmpty(), "Empty surface");
        for (var face : mesh.faces()) {
            h.assertTrue(mesh.occupied(face.cell()), "Dangling face");
            Vec3[] corners = {face.a(), face.b(), face.c(), face.d()};
            for (int i = 0; i < 4; i++) {
                Vec3 a = corners[i], b = corners[(i + 1) % 4];
                h.assertTrue(a.distanceToSqr(b) > 1e-12, "Collapsed edge");
                edges.merge(new Edge(a, b), 1, Integer::sum);
            }
        }
        edges.forEach((edge, count) -> h.assertTrue(count.equals(edges.get(new Edge(edge.b(), edge.a()))),
            "Unbalanced surface edge " + edge));
    }

    private static TendrilEntity spawn(GameTestHelper h) {
        var entity = new TendrilEntity(WitherStorm.TENDRIL.get(), h.getLevel());
        entity.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(3, 2, 3))));
        h.assertTrue(h.getLevel().addFreshEntity(entity), "Tendril did not spawn");
        return entity;
    }

    // The four columns cut by the showcase commands span rings 9–10 and x = 1–2.
    private static Vec3 apertureCenter(TendrilMesh mesh, int z) {
        int base = 9 * 25 + z * 5 + 1;
        return mesh.center(base).add(mesh.center(base + 1))
            .add(mesh.center(base + 25)).add(mesh.center(base + 26)).scale(0.25);
    }

    @GameTest(template = "grid")
    public static void tendrilThroughHole(GameTestHelper h) {
        BitSet removed = new BitSet();
        for (int ring = 9; ring <= 10; ring++) {
            for (int z = 0; z < 5; z++) {
                for (int x = 1; x <= 2; x++) removed.set(ring * 25 + z * 5 + x);
            }
        }
        record Pose(int length, int bend, int stretch, double ticks) {}
        var poses = new Pose[] {
            new Pose(18, 0, 100, 0),
            new Pose(18, 78, 86, 35),
            new Pose(27, 132, 111, 291.5),
            new Pose(27, 148, 111, 355),
            new Pose(36, 150, 80, 736.75),
            new Pose(36, 150, 140, 12345)
        };
        for (var pose : poses) {
            var solid = new TendrilMesh(pose.length(), pose.bend(), pose.stretch(), pose.ticks(), new BitSet());
            var tunnel = new TendrilMesh(pose.length(), pose.bend(), pose.stretch(), pose.ticks(), removed);
            closed(h, solid);
            closed(h, tunnel);
            removed.stream().forEach(cell -> h.assertTrue(solid.occupied(cell) && !tunnel.occupied(cell),
                "Missing cut at " + cell + " for " + pose));

            // Extend both ends one cell beyond the skin so a segment entirely inside
            // the volume cannot produce a false pass.
            Vec3 near = apertureCenter(solid, 0), far = apertureCenter(solid, 4);
            Vec3 step = far.subtract(near).scale(0.25);
            Vec3 start = near.subtract(step), end = far.add(step);
            var before = solid.hit(start, end);
            h.assertTrue(before != null && removed.get(before.cell()), "Control ray missed " + pose);
            h.assertTrue(tunnel.hit(start, end) == null && tunnel.hit(end, start) == null,
                "Obstructed hole for " + pose);

            int adjacent = 10 * 25 + 3;
            Vec3 first = tunnel.center(adjacent), last = tunnel.center(adjacent + 20);
            Vec3 offset = last.subtract(first).scale(0.25);
            var beside = tunnel.hit(first.subtract(offset), last.add(offset));
            h.assertTrue(beside != null && beside.cell() == adjacent, "Adjacent cell missed for " + pose);
        }
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void tendrilPickingAndRepair(GameTestHelper h) {
        var entity = spawn(h);
        var mesh = entity.mesh(0);
        h.assertTrue(mesh == entity.mesh(0), "Same-frame mesh rebuilt");
        closed(h, mesh);
        Vec3 start = new Vec3(0, -2, 0), end = new Vec3(0, 2, 0);
        h.assertTrue(mesh.hit(start, new Vec3(0, -0.1, 0)) == null, "Hit beyond reach");
        var first = mesh.hit(start, end);
        h.assertTrue(first != null && first.cell() == 12 && first.point().lengthSqr() < 1e-12, "Wrong base hit");
        h.assertTrue(entity.cut(12) && !entity.cut(12), "Cut was not idempotent");
        var damaged = entity.mesh(0);
        var second = damaged.hit(start, end);
        h.assertTrue(second != null && second.cell() == 37, "Exposed cell not hit");
        h.assertTrue(damaged.faces().stream().anyMatch(TendrilMesh.Face::wound), "No wound after cut");
        closed(h, damaged);
        entity.heal();
        h.assertTrue(entity.mesh(0).faces().equals(mesh.faces()), "Repair did not restore original surface");
        entity.discard();
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void tendrilDeformation(GameTestHelper h) {
        var entity = spawn(h);
        var level = h.getLevel();
        long start = level.getGameTime();
        int tip = 17 * 25 + 12;
        Vec3 initial = entity.mesh(0).center(tip);
        entity.bend(0);
        entity.stretch(140);
        h.assertTrue(entity.mesh(0).center(tip).distanceTo(initial) < 1e-6, "Instantaneous deformation");
        for (int delay : new int[]{8, 15, 23, 32}) {
            h.runAfterDelay(delay, () -> {
                long time = level.getGameTime();
                double t = Math.min(1, (time - start) / 30.0);
                double eased = t * t * (3 - 2 * t);
                var expected = new TendrilMesh(18, 110 * (1 - eased), 100 + 40 * eased, time, new BitSet());
                var mesh = entity.mesh(0);
                h.assertTrue(mesh.center(tip).distanceTo(expected.center(tip)) < 1e-6, "Wrong interpolation at " + delay);
                closed(h, mesh);
                if (delay == 32) {
                    var point = mesh.center(tip);
                    h.assertTrue(point.y > 24 && Math.abs(point.x) < 1e-6, "Tip did not straighten and extend");
                    entity.discard();
                    h.succeed();
                }
            });
        }
    }

    @GameTest(template = "grid")
    public static void tendrilSaveDuringGrowth(GameTestHelper h) {
        var entity = spawn(h);
        entity.grow(5);
        entity.bend(145);
        entity.stretch(85);
        h.assertTrue(entity.cut(12) && entity.cut(10 * 25 + 12), "Failed to make two holes");
        h.runAfterDelay(7, () -> {
            int length = entity.length();
            h.assertTrue(length > 18 && length < 23, "Growth was not gradual");
            var snapshot = entity.mesh(0).faces();
            var tag = new CompoundTag();
            h.assertTrue(entity.save(tag), "Entity save failed");
            entity.discard();
            var loaded = EntityType.create(tag, h.getLevel()).orElseThrow();
            h.assertTrue(loaded instanceof TendrilEntity && h.getLevel().addFreshEntity(loaded), "Entity reload failed");
            var restored = (TendrilEntity) loaded;
            h.assertTrue(restored.length() == length && restored.targetLength() == 23, "Lost growth progress");
            h.assertTrue(restored.mesh(0).faces().equals(snapshot), "Shape changed on reload");
            h.runAfterDelay(27, () -> {
                var mesh = restored.mesh(0);
                h.assertTrue(restored.length() == 23 && mesh.occupied(22 * 25 + 12), "Growth failed to resume");
                h.assertTrue(!mesh.occupied(12) && !mesh.occupied(10 * 25 + 12), "Lost damage on growth");
                closed(h, mesh);
                restored.discard();
                h.succeed();
            });
        });
    }
}
