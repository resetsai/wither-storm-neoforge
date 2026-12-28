package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Accepted poses for the local player's six-frame carry window, plus up to three ticks of latency.
 * Only material-bound contact replay uses this history, never free movement, aim or permissions. */
final class RideHistory {
    private static final double EPS = 1e-5;
    private static final int CAPACITY = 10;
    static final int MAX_BATCH = 6;
    private final ArrayList<ProjectedGrid> poses = new ArrayList<>(CAPACITY);

    void clear() { poses.clear(); }

    void accept(ProjectedGrid next) {
        if (!poses.isEmpty() && poses.getLast().cells != next.cells) clear();
        if (poses.size() == CAPACITY) poses.removeFirst();
        poses.add(next);
    }

    /** Compare a packet with one or more genuine adjacent carries and a single final grounded walk. */
    boolean matches(AABB box, Vec3 delta, double step) {
        if (poses.size() < 2 || step <= 0 || delta.lengthSqr() > 1.8*1.8) return false;
        int n = poses.size();
        var end = box.move(delta);
        for (int i = n-2; i >= 0; i--) {
            var a = poses.get(i);
            var before = new SurfaceMotion(a);
            if (before.support(box,EPS,EPS) == null || before.intersects(box.deflate(EPS))) continue;
            var carried = box;
            for (int j = i+1; j < n && j <= i+MAX_BATCH; j++) {
                var old = poses.get(j-1);
                var b = poses.get(j);
                if (b == old) continue;
                Vec3 lift = SurfaceMotion.carry(old,b,carried);
                var dest = carried.move(lift);
                var next = new SurfaceMotion(b);
                if (next.support(dest,EPS,EPS) == null || next.intersects(dest.deflate(EPS))
                        || SweepGuard.hits(old,b,carried.deflate(EPS),lift)) break;
                carried = dest;
                if (j < n-4 || next.support(end,EPS,EPS) == null || next.intersects(end.deflate(EPS))) continue;
                Vec3 walk = end.getCenter().subtract(carried.getCenter());
                if (walk.horizontalDistanceSqr() > .25 || Math.abs(walk.y) > .08) continue;
                Vec3 replay = next.collide(carried,new Vec3(walk.x,-.08,walk.z),Math.min(step,.08),true);
                if (replay.x == walk.x && replay.z == walk.z && Math.abs(replay.y-walk.y) <= EPS) return true;
            }
        }
        return false;
    }
}
