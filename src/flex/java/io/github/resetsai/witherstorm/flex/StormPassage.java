package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Bounded continuous support transport between two consecutive full-size material poses.
 * This never changes the legacy movement budget or the vanilla packet-speed checks. */
final class StormPassage {
    private static final double EPS=1e-5;
    private static final int MAX_STEPS=4;
    private static final double MAX_VERTEX_STEP=1.1;

    final ContactGrid<StormChart> from, to;
    private final int steps;
    private List<ContactGrid<StormChart>> subdivisions;

    StormPassage(ContactGrid<StormChart> from,ContactGrid<StormChart> to) {
        this.from=from;
        this.to=to;
        steps=from==to ? 1 : from.cells!=to.cells ? 0
                : Math.max(1,(int)Math.ceil(from.map.reach(to.map)/MAX_VERTEX_STEP));
    }

    boolean safe() { return steps>0 && steps<=MAX_STEPS; }

    private List<ContactGrid<StormChart>> frames() {
        if (subdivisions==null) {
            var path=new ArrayList<ContactGrid<StormChart>>(steps);
            for (int i=1;i<steps;i++)
                path.add(new ContactGrid<>(from.cells,from.map.between(to.map,i/(double)steps)));
            path.add(to);
            subdivisions=List.copyOf(path);
        }
        return subdivisions;
    }

    /** A null return means transport was not proven. A zero delta can be a valid hold. */
    Vec3 move(Entity e,AABB start) {
        if (!safe()) return null;
        if (from==to) return Vec3.ZERO;
        ContactGrid<?> old=from;
        var box=start;
        var total=Vec3.ZERO;
        for (var next:frames()) {
            var delta=SurfaceMotion.carry(old,next,box);
            var end=box.move(delta);
            var surface=new SurfaceMotion(next);
            if (surface.support(end,EPS,EPS)==null || !clear(e,box,delta,old,next)) return null;
            if (e.isVehicle()) for (var rider:e.getIndirectPassengers()) {
                if (!rider.noPhysics && !rider.isSpectator()
                        && !clear(rider,rider.getBoundingBox().move(total),delta,old,next)) return null;
            }
            total=total.add(delta);
            box=end;
            old=next;
        }
        return total;
    }

    private static boolean clear(Entity e,AABB box,Vec3 delta,ContactGrid<?> from,ContactGrid<?> to) {
        if (delta.lengthSqr()>2.25 || SweepGuard.hits(from,to,box.deflate(EPS),delta,12)) return false;
        var level=e.level();
        var sweep=box.expandTowards(delta);
        if (!level.getWorldBorder().isWithinBounds(sweep) || !level.hasChunksAt(
                BlockPos.containing(sweep.minX,sweep.minY,sweep.minZ),
                BlockPos.containing(sweep.maxX,sweep.maxY,sweep.maxZ))) return false;
        if (level instanceof ServerLevel server &&
                !server.isPositionEntityTicking(BlockPos.containing(box.getCenter().add(delta)))) return false;
        var actual=Entity.collideBoundingBox(e,delta,box,level,level.getEntityCollisions(e,sweep));
        return actual.distanceToSqr(delta)<1e-10 && level.noCollision(e,box.move(delta).deflate(EPS));
    }
}
