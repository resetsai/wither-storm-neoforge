package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** An immutable pair of material snapshot and pose. All distances are measured in world space. */
final class ProjectedGrid {
    record Hit(BlockPos pos, Direction face, Vec3 local, Vec3 world, double fraction) {}
    record Part(CellGrid.Cell cell, AABB bounds) {}

    private static final double EPS = 1e-8;
    final CellGrid cells;
    final Lattice map;
    final List<Part> parts;
    final AABB bounds;

    ProjectedGrid(CellGrid cells, Lattice map) {
        this.cells = cells;
        this.map = map;
        var list = new ArrayList<Part>();
        AABB volume = null;
        for (var cell : cells.surface().occupied()) {
            var box = bounds(cell.pos());
            for (var p : cell.overhang()) box = box.minmax(bounds(p));
            list.add(new Part(cell,box));
            volume = volume == null ? box : volume.minmax(box);
        }
        this.bounds = volume == null ? new AABB(Vec3.ZERO,Vec3.ZERO) : volume;
        this.parts = List.copyOf(list);
    }

    // Narrow the candidate list once for repeated sweeps wholly inside a known volume.
    // Part bounds include piston overhangs and all eight deformed corners.
    SurfaceMotion within(AABB volume) {
        return new SurfaceMotion(new ProjectedGrid(this,volume));
    }

    private ProjectedGrid(ProjectedGrid source, AABB volume) {
        cells = source.cells;
        map = source.map;
        bounds = source.bounds;
        var nearby = new ArrayList<Part>();
        for (var part : source.parts) if (part.bounds.intersects(volume)) nearby.add(part);
        parts = List.copyOf(nearby);
    }

    AABB bounds(BlockPos p) {
        double x0 = Double.MAX_VALUE, y0 = x0, z0 = x0;
        double x1 = -x0, y1 = -x0, z1 = -x0;
        for (int i = 0; i < 8; i++) {
            var v = map.project(p.getX()+(i&1), p.getY()+((i>>1)&1), p.getZ()+((i>>2)&1));
            x0 = Math.min(x0,v.x); x1 = Math.max(x1,v.x);
            y0 = Math.min(y0,v.y); y1 = Math.max(y1,v.y);
            z0 = Math.min(z0,v.z); z1 = Math.max(z1,v.z);
        }
        return new AABB(x0-EPS,y0-EPS,z0-EPS,x1+EPS,y1+EPS,z1+EPS);
    }

    Hit pick(Vec3 eye, Vec3 end) {
        Vec3 ray = end.subtract(eye);
        AABB search = new AABB(eye,end).inflate(EPS);
        if (!bounds.intersects(search) || !Double.isFinite(ray.lengthSqr())) return null;
        Hit best = null;
        for (Part part : parts) {
            if (!part.bounds.intersects(search)) continue;
            if (!part.bounds.contains(eye) && part.bounds.clip(eye,end).isEmpty()) continue;
            for (var face : part.cell.outline()) {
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
                best = new Hit(part.cell.pos(), face.normal(), local, eye.add(ray.scale(f)), f);
            }
        }
        return best;
    }
}
