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
    static final double MAX_REACH=MAX_STEPS*MAX_VERTEX_STEP;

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

    /** A rising floor may overtake an airborne actor. No jump azimuth or velocity
     * is inherited. Only the exact vertical exit at the foot rectangle is allowed,
     * and only if the material witness itself came up from below. A missing prior
     * surface, side entry or unresolved swept interval vetoes the entire step. */
    Vec3 lift(Entity e,AABB start) {
        return lift(e,start,false);
    }

    // Inside a verified batch a surface can approach without touching on the
    // first interval. Only a wholly clear swept interval may count as zero.
    Vec3 lift(Entity e,AABB start,boolean intermediate) {
        if (!safe() || from==to || e.isVehicle()) return null;
        var old=from;
        var box=start;
        double lift=0;
        for (var next:frames()) {
            var surface=new SurfaceMotion(next);
            var delta=Vec3.ZERO;
            if (surface.intersects(box.deflate(EPS))) {
                var contact=surface.support(box,EPS,MAX_VERTEX_STEP+EPS);
                var before=new SurfaceMotion(old);
                var low=before.support(box,MAX_VERTEX_STEP+EPS,EPS);
                if (contact==null || low==null
                        || old.map.project(contact.local()).y>=contact.point().y-EPS
                        || from.map.project(contact.local()).y>start.minY+EPS
                            && !strikesSole(low,next,box)) return null;
                double dy=contact.point().y-box.minY;
                if (!(dy>EPS && dy<=MAX_VERTEX_STEP)) return null;
                delta=new Vec3(0,dy,0);
            }
            // A sloped face can be tangent at both ends and fractionally
            // higher in between. Resolve the vertical clearance sooner, while
            // keeping Y monotone and testing the entire sweep with unchanged
            // endpoint, EPS and world-collision limits.
            if (delta.y>0 && lift>0) {
                var mid=new ContactGrid<>(old.cells,old.map.between(next.map,.5));
                Vec3 early=delta.scale(.75);
                if (!clear(e,box,early,old,mid,16)
                        || !clear(e,box.move(early),delta.subtract(early),mid,next,16)) return null;
            } else if (!clear(e,box,delta,old,next,16)) return null;
            lift+=delta.y;
            box=box.move(delta);
            old=next;
        }
        if (lift==0) return intermediate ? Vec3.ZERO : null;
        if (new SurfaceMotion(to).support(box,EPS,EPS)==null) return null;
        return new Vec3(0,lift,0);
    }

    // The highest material triangle can change on a rolling slope. Require
    // the old underfoot witness to cross the sole from below, within its XZ
    // footprint, if the new highest point itself started above that sole.
    private static boolean strikesSole(SurfaceMotion.Support low,ContactGrid<?> next,AABB box) {
        Vec3 from=low.point(),to=next.map.project(low.local());
        if (from.y>box.minY+EPS || to.y<box.minY || to.y<=from.y+EPS) return false;
        var touch=from.lerp(to,Math.max(0,(box.minY-from.y)/(to.y-from.y)));
        return touch.x>=box.minX && touch.x<=box.maxX && touch.z>=box.minZ && touch.z<=box.maxZ;
    }

    private static boolean clear(Entity e,AABB box,Vec3 delta,ContactGrid<?> from,ContactGrid<?> to) {
        return clear(e,box,delta,from,to,12);
    }

    private static boolean clear(Entity e,AABB box,Vec3 delta,ContactGrid<?> from,ContactGrid<?> to,int depth) {
        if (delta.lengthSqr()>2.25 || SweepGuard.hits(from,to,box.deflate(EPS),delta,depth)) return false;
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
