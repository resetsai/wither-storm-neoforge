package io.github.resetsai.witherstorm.flex;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Conservative look-ahead for a low sill. Never moves a block, commits a pose or grants clearance. */
final class MotionGround {
    static double lift(ServerLevel world,ProjectedGrid accepted,Vec3 target) {
        var seat = accepted.map.project(42.5,1.125,2.125);
        var delta = new Vec3(target.x-seat.x,0,target.z-seat.z);
        double length = delta.length();
        if (length>9) delta = delta.scale(9/length);
        AABB tip = new AABB(seat,seat);
        for (var part : accepted.parts)
            if (part.cell().pos().getX()>=40) tip = tip.minmax(part.bounds());
        // Ground clearance is a command relative to the final empty-fork height.
        double floor = target.y-1.125;
        double bottom = Math.min(floor,target.y-(seat.y-tip.minY));
        var probe = new AABB(tip.minX,bottom-.2,tip.minZ,tip.maxX,floor+2.25,tip.maxZ)
                .expandTowards(delta).inflate(.05,0,.05);
        // Vanilla collision iterators inspect neighbours for overhanging shapes.
        var loaded = probe.inflate(2);
        int x0 = (int)Math.floor(loaded.minX)>>4, x1 = (int)Math.floor(loaded.maxX)>>4;
        int z0 = (int)Math.floor(loaded.minZ)>>4, z1 = (int)Math.floor(loaded.maxZ)>>4;
        for (int x=x0;x<=x1;x++) for (int z=z0;z<=z1;z++)
            if (!world.hasChunk(x,z)) return 0; // Do not load terrain. The final sweep still checks it.
        double rise = 0;
        for (var shape : world.getBlockCollisions(null,probe))
            for (var box : shape.toAabbs()) if (box.intersects(probe))
                rise = Math.max(rise,box.maxY+.8-bottom);
        return Math.min(3.5,rise);
    }

    private MotionGround() {}
}
