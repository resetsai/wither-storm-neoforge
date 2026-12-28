package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Conservative continuous test. A possible unresolved contact stops the whole proposed motion. */
final class SweepGuard {
    static String obstacle(ServerLevel world, ProjectedGrid a, ProjectedGrid b) {
        if (!a.map.safeTo(b.map)) return "形变预算";
        AABB volume = a.bounds.minmax(b.bounds);
        var min = BlockPos.containing(volume.minX,volume.minY,volume.minZ);
        var max = BlockPos.containing(volume.maxX,volume.maxY,volume.maxZ);
        if (!world.isInWorldBounds(min) || !world.isInWorldBounds(max)
                || !world.getWorldBorder().isWithinBounds(min) || !world.getWorldBorder().isWithinBounds(max)) return "世界边界";
        for (int x = min.getX()>>4; x <= max.getX()>>4; x++) for (int z = min.getZ()>>4; z <= max.getZ()>>4; z++)
            if (!world.hasChunk(x,z)) return "未加载区域";
        for (var solid : world.getBlockCollisions(null,volume)) {
            for (var box : solid.toAabbs()) {
                if (hits(a,b,box.deflate(1e-5),Vec3.ZERO)) return "地形 " + BlockPos.containing(box.getCenter()).toShortString();
            }
        }
        for (var p : world.players()) {
            if (p.isSpectator() || p.noPhysics || !p.isAlive() || !p.getBoundingBox().intersects(volume.inflate(.3))) continue;
            var body = p.getBoundingBox();
            // The input position may refer to a recently acknowledged pose, one or two ticks behind.
            boolean ride = !p.getAbilities().flying && !p.isPassenger();
            var surface = new SurfaceMotion(a);
            var foot = ride ? surface.support(body,.045,.045) : null;
            // Under delayed movement reports the surface can overtake the feet. Mirror the local
            // shallow-contact resolution for the sweep, never move the actual player a second time.
            if (ride && foot == null && p.getDeltaMovement().y <= .05) {
                double lift = surface.footLift(body);
                if (lift > 0 && world.noCollision(p,body.expandTowards(0,lift,0).deflate(1e-5))) {
                    body = body.move(0,lift,0);
                    foot = surface.support(body,.001,.001);
                }
            }
            if (foot != null) body = body.move(0,foot.point().y-body.minY,0);
            Vec3 delta = foot == null ? Vec3.ZERO : SurfaceMotion.carry(a,b,body);
            if (delta.lengthSqr() > 1e-14) {
                var move = Entity.collideBoundingBox(p,delta,body,world,world.getEntityCollisions(p,body.expandTowards(delta)));
                if (move.distanceToSqr(delta) > 1e-9) return "乘员前方受阻";
            }
            // Even before a client has caught up with a lateral carry, its last reported box
            // must remain free of side walls. A shallow upward contact has a tested exit.
            if (foot != null && delta.lengthSqr() > 1e-14) {
                var later = new SurfaceMotion(b);
                var raw = p.getBoundingBox();
                if (later.intersects(raw.deflate(.003)) && later.footLift(raw) <= 0)
                    return "等待乘员同步";
            }
            if (hits(a,b,body.deflate(.003),delta)) return "玩家占用";
        }
        return null;
    }

    /** Relative motion reduces a translating obstacle to a fixed box and linearly moving vertices. */
    static boolean hits(ContactGrid<?> a, ContactGrid<?> b, AABB box, Vec3 obstacleMotion) {
        return hits(a,b,box,obstacleMotion,9);
    }

    // Contact replay uses a tighter foot clearance. Subdivide further there before treating
    // an unresolved interval as blocked, keeping the ordinary world sweep at its original cost.
    static boolean hits(ContactGrid<?> a, ContactGrid<?> b, AABB box, Vec3 obstacleMotion, int subdivisions) {
        if (a.cells != b.cells) throw new IllegalArgumentException("Use one material snapshot for both endpoints");
        if (!a.bounds.minmax(b.bounds.move(obstacleMotion.reverse())).intersects(box)) return false;
        if (new SurfaceMotion(a).intersects(box) || new SurfaceMotion(b).intersects(box.move(obstacleMotion))) return true;
        var cut = new TriangleClip();
        for (int i = 0; i < a.parts.size(); i++) {
            var from = a.parts.get(i);
            var to = b.parts.get(i);
            if (!from.bounds().minmax(to.bounds().move(obstacleMotion.reverse())).intersects(box)) continue;
            for (var face : from.cell().collision()) {
                var t = face.triangle();
                if (moving(cut,box,a.map.project(t.a()),a.map.project(t.b()),a.map.project(t.c()),
                        b.map.project(t.a()).subtract(obstacleMotion),b.map.project(t.b()).subtract(obstacleMotion),
                        b.map.project(t.c()).subtract(obstacleMotion),subdivisions)) return true;
            }
        }
        return false;
    }

    /** A point has fixed barycentric weights. Its displacement cannot exceed the largest vertex
     * displacement per axis. Clip against this expanded volume, then bisect any ambiguous interval. */
    private static boolean moving(TriangleClip cut, AABB box, Vec3 a, Vec3 b, Vec3 c, Vec3 u, Vec3 v, Vec3 w, int remaining) {
        double x = Math.max(Math.abs(a.x-u.x),Math.max(Math.abs(b.x-v.x),Math.abs(c.x-w.x)));
        double y = Math.max(Math.abs(a.y-u.y),Math.max(Math.abs(b.y-v.y),Math.abs(c.y-w.y)));
        double z = Math.max(Math.abs(a.z-u.z),Math.max(Math.abs(b.z-v.z),Math.abs(c.z-w.z)));
        if (!cut.intersects(a,b,c,box.inflate(x,y,z))) return false;
        Vec3 i = a.lerp(u,.5), j = b.lerp(v,.5), k = c.lerp(w,.5);
        if (remaining <= 0 || cut.intersects(i,j,k,box)) return true;
        return moving(cut,box,a,b,c,i,j,k,remaining-1) || moving(cut,box,i,j,k,u,v,w,remaining-1);
    }

    private SweepGuard() {}
}
