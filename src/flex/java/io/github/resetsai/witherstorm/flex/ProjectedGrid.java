package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** An immutable pair of material snapshot and pose. All distances are measured in world space. */
final class ProjectedGrid extends ContactGrid<Lattice> {
    record Hit(BlockPos pos, Direction face, Vec3 local, Vec3 world, double fraction) {}
    private static final double EPS = 1e-8;

    ProjectedGrid(CellGrid cells, Lattice map) { super(cells,map); }

    Hit pick(Vec3 eye, Vec3 end) {
        return pick(this,eye,end);
    }

    /** The same ordered tetrahedral outlines on both the workshop and a native material chart. */
    static Hit pick(ContactGrid<?> grid,Vec3 eye,Vec3 end) {
        var map=grid.map;
        Vec3 ray = end.subtract(eye);
        AABB search = new AABB(eye,end).inflate(EPS);
        if (!grid.bounds.intersects(search) || !Double.isFinite(ray.lengthSqr())) return null;
        Hit best = null;
        for (Part part : grid.parts) {
            if (!part.bounds().intersects(search)) continue;
            if (!part.bounds().contains(eye) && part.bounds().clip(eye,end).isEmpty()) continue;
            for (var face : part.cell().outline()) {
                var t = face.triangle();
                Vec3 a = map.project(t.a());
                Vec3 ab = map.project(t.b()).subtract(a);
                Vec3 ac = map.project(t.c()).subtract(a);
                Vec3 e = eye.subtract(a);
                Vec3 p = ray.cross(ac), q = e.cross(ab);
                double det = ab.dot(p);
                if (Math.abs(det) < 1e-12) continue;
                double u = e.dot(p)/det, v = ray.dot(q)/det;
                if (u < -EPS || v < -EPS || u+v > 1+EPS) continue;
                double f = ac.dot(q)/det;
                // Occupied cells are in stable (z,y,x) order; at ties retain the first triangle.
                if (f < 0 || f > 1 || best != null && f >= best.fraction-EPS) continue;
                Vec3 local = t.a().scale(1-u-v).add(t.b().scale(u)).add(t.c().scale(v));
                best = new Hit(part.cell().pos(), face.normal(), local, eye.add(ray.scale(f)), f);
            }
        }
        return best;
    }
}
