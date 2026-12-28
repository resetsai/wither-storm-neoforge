package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Shared collision geometry for the rig lattice and the full-size material chart. */
class ContactGrid<M extends ContactGrid.Chart> {
    abstract static class Chart {
        Vec3 project(Vec3 p) { return project(p.x,p.y,p.z); }
        abstract Vec3 project(double x,double y,double z);
        abstract Vec3 inverseInCell(Vec3 point,BlockPos pos);
    }

    record Part(CellGrid.Cell cell, AABB bounds) {}

    private static final double EPS = 1e-8;
    final CellGrid cells;
    final M map;
    final List<Part> parts;
    final AABB bounds;

    ContactGrid(CellGrid cells, M map) {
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
        return new SurfaceMotion(new ContactGrid<>(this,volume));
    }

    private ContactGrid(ContactGrid<M> source, AABB volume) {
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
}
