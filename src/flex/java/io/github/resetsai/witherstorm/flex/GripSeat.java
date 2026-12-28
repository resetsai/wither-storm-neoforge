package io.github.resetsai.witherstorm.flex;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Two full, load-bearing faces meeting at a longitudinal edge. No distance-only capture. */
record GripSeat(BlockPos floor, BlockPos tooth, double along) {
    private static final double EPS = .001;
    private static final List<Facet> TOP = faces(Direction.UP);
    private static final List<Facet> LEFT = faces(Direction.SOUTH);
    private static final List<Facet> RIGHT = faces(Direction.NORTH);

    private static List<Facet> faces(Direction normal) {
        return Facet.box(new AABB(BlockPos.ZERO), normal);
    }

    private record Plane(Vec3 a, Vec3 b, Vec3 c, Vec3 normal) {
        static Plane of(Facet face, BlockPos base, Lattice map) {
            var p = Vec3.atLowerCornerOf(base);
            var a = map.project(p.add(face.a()));
            var b = map.project(p.add(face.b()));
            var c = map.project(p.add(face.c()));
            return new Plane(a, b, c, b.subtract(a).cross(c.subtract(a)).normalize());
        }

        // A world-axis-aligned item touches the plane at its most negative support point.
        double offset(Vec3 origin, AABB item) {
            return normal.dot(a.subtract(origin)) + .5 * (Math.abs(normal.x) * item.getXsize()
                    + Math.abs(normal.y) * item.getYsize() + Math.abs(normal.z) * item.getZsize());
        }

        boolean touches(TriangleClip clip, AABB expanded) {
            return clip.intersects(a, b, c, expanded);
        }
    }

    static GripSeat find(ProjectedGrid view, Connectivity links, AABB item) {
        if (!links.driveable() || new SurfaceMotion(view).intersects(item.deflate(EPS))) return null;
        for (int x = 40; x <= 43; x++) for (int z = 2; z <= 3; z++) {
            var floor = new BlockPos(x, 0, z);
            var tooth = new BlockPos(x, 1, z == 2 ? 1 : 4);
            if (!links.controlled(floor) || !links.controlled(tooth)) continue;
            var edge = view.map.project(x, 1, z == 2 ? 2 : 4);
            var line = view.map.project(x + 1, 1, z == 2 ? 2 : 4).subtract(edge);
            double along = item.getCenter().subtract(edge).dot(line) / line.lengthSqr();
            if (along < 0 || along > 1) continue;
            var seat = new GripSeat(floor, tooth, along);
            if (seat.touches(view.map, item)) return seat;
        }
        return null;
    }

    private List<Facet> wall() { return tooth.getZ() == 1 ? LEFT : RIGHT; }

    boolean touches(Lattice map, AABB box) {
        var clip = new TriangleClip();
        var expanded = box.inflate(EPS);
        return TOP.stream().anyMatch(f -> Plane.of(f, floor, map).touches(clip, expanded))
                && wall().stream().anyMatch(f -> Plane.of(f, tooth, map).touches(clip, expanded));
    }

    /** Solve both contact planes while preserving the original edge fraction. Try both triangles
     * per face, as the two halves of a deformed quad need not be coplanar. */
    Vec3 displacement(ProjectedGrid next, AABB box) {
        int x = floor.getX(), z = tooth.getZ() == 1 ? 2 : 4;
        var a = next.map.project(x, 1, z);
        var axis = next.map.project(x + 1, 1, z).subtract(a);
        var origin = a.add(axis.scale(along));
        var motion = new SurfaceMotion(next);
        for (var base : TOP) for (var side : wall()) {
            var up = Plane.of(base, floor, next.map);
            var out = Plane.of(side, tooth, next.map);
            Vec3 v = out.normal.cross(axis), w = axis.cross(up.normal);
            double determinant = up.normal.dot(v);
            if (Math.abs(determinant) < .5) continue;
            var offset = v.scale(up.offset(origin, box)).add(w.scale(out.offset(origin, box))).scale(1 / determinant);
            var delta = origin.add(offset).subtract(box.getCenter());
            var target = box.move(delta);
            if (touches(next.map, target) && !motion.intersects(target.deflate(EPS))) return delta;
        }
        return null;
    }
}
