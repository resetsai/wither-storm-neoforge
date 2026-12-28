package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Accepted poses for the local player's ten-motion carry window, plus up to three ticks of latency.
 * Only material-bound contact replay uses this history, never free movement, aim or permissions. */
final class RideHistory {
    private static final double EPS = 1e-5;
    static final int MAX_BATCH = 10;
    static final int MAX_SPAN = 16;
    // Only trailing, exactly frozen projections can use this extra retention. They are
    // references to the same grid. The last real motion must still be within MAX_SPAN.
    static final int MAX_RAW_SPAN = 32;
    private static final int CAPACITY = MAX_RAW_SPAN + 4;

    /** A client-side chain marker. Dropping a baseline or a single version starts a new chain. */
    record Window(Object stream, long version, long lastMotion, long motions) {
        static Window first(long version) {
            return new Window(new Object(), version, version, 0);
        }

        Window next(long nextVersion, boolean moved) {
            if (nextVersion != version + 1) return first(nextVersion);
            return new Window(stream, nextVersion, moved ? nextVersion : lastMotion, motions + (moved ? 1 : 0));
        }

        boolean follows(Window old, boolean sameMaterial) {
            long span = version - old.version;
            return stream == old.stream && span > 0 && span <= MAX_RAW_SPAN
                    && lastMotion - old.version <= MAX_SPAN
                    && motions >= old.motions && motions - old.motions <= MAX_BATCH
                    && (span <= MAX_BATCH || sameMaterial);
        }
    }
    private final ArrayList<ContactGrid<?>> poses = new ArrayList<>(CAPACITY);

    void clear() { poses.clear(); }

    void accept(ContactGrid<?> next) {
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
            // The final copy of a stationary start gives the identical replay at a lower age.
            if (a == poses.get(i+1)) continue;
            // Do not widen the active search window. Extra old entries can only prove
            // an endpoint frozen until at least the last three ticks.
            if (i + MAX_SPAN < n - 4 && poses.get(i + MAX_SPAN) != poses.get(n-4)) continue;
            var before = new SurfaceMotion(a);
            if (before.support(box,EPS,EPS) == null || before.intersects(box.deflate(EPS))) continue;
            var carried = box;
            int motions = 0;
            for (int j = i+1; j < n && j <= i+MAX_SPAN; j++) {
                var old = poses.get(j-1);
                var b = poses.get(j);
                if (b == old) continue;
                if (++motions > MAX_BATCH) break;
                Vec3 lift = SurfaceMotion.carry(old,b,carried);
                var dest = carried.move(lift);
                var next = new SurfaceMotion(b);
                if (next.support(dest,EPS,EPS) == null || next.intersects(dest.deflate(EPS))
                        || SweepGuard.hits(old,b,carried.deflate(EPS),lift,12)) break;
                carried = dest;
                // A frozen suffix is still the exact current pose. Use the latest tick of that
                // same projection for freshness, without extending the moving contact window.
                if (j < n-4 && b != poses.get(n-4)) continue;
                if (next.support(end,EPS,EPS) == null || next.intersects(end.deflate(EPS))) continue;
                Vec3 walk = end.getCenter().subtract(carried.getCenter());
                if (walk.horizontalDistanceSqr() > .25 || Math.abs(walk.y) > .08) continue;
                Vec3 replay = next.collide(carried,new Vec3(walk.x,-.08,walk.z),Math.min(step,.08),true);
                if (replay.x == walk.x && replay.z == walk.z && Math.abs(replay.y-walk.y) <= EPS) return true;
            }
        }
        return false;
    }
}
