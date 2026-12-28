package io.github.resetsai.witherstorm.flex;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Conservative, client-independent predicates used by the renderer and the geometry tests. */
final class SurfaceLod {
    private static final Direction[] DIRECTIONS = Direction.values();

    private SurfaceLod() {}

    static boolean far(boolean wasFar, double distanceSquared) {
        return Double.isFinite(distanceSquared) && (wasFar ? distanceSquared > 36*36 : distanceSquared >= 48*48);
    }

    /** All positions are relative to the camera. Keep grazing views and uncertain winding. */
    static boolean hidden(Vec3 point, Vec3 outward) {
        double dot = outward.dot(point);
        double n2 = outward.lengthSqr();
        // One block of plane-distance margin plus an angular guard for distant silhouettes.
        return n2 > 1e-14 && dot > 0 && dot*dot > n2 * (1 + .0004 * point.lengthSqr());
    }

    /** Vanilla quarter-turn model rotations can leave coordinates a float ULP off the grid. */
    static Vec3 snap(Vec3 v) {
        double x = Math.round(v.x), y = Math.round(v.y), z = Math.round(v.z);
        double ulp = Math.ulp(1f);
        if (v.x == x && v.y == y && v.z == z) return v;
        return Math.abs(v.x-x) <= ulp && Math.abs(v.y-y) <= ulp && Math.abs(v.z-z) <= ulp ? new Vec3(x,y,z) : v;
    }

    /** Exact integer corners, no repeats, unit edges, outward winding on the named block face. */
    static boolean unitFace(BlockPos owner, Direction dir, Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
        if (!corner(owner,a) || !corner(owner,b) || !corner(owner,c) || !corner(owner,d)) return false;
        int offset = dir.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        var axis = dir.getAxis();
        if (a.get(axis) != owner.get(axis) + offset) return false;
        return a.distanceToSqr(b) == 1 && a.distanceToSqr(d) == 1 && a.distanceToSqr(c) == 2
                && b.distanceToSqr(c) == 1 && d.distanceToSqr(c) == 1
                && b.subtract(a).cross(d.subtract(a)).dot(Vec3.atLowerCornerOf(dir.getNormal())) == 1;
    }

    private static boolean corner(BlockPos p, Vec3 v) {
        return (v.x == p.getX() || v.x == p.getX()+1)
                && (v.y == p.getY() || v.y == p.getY()+1)
                && (v.z == p.getZ() || v.z == p.getZ()+1);
    }

    /**
     * A solid state alone cannot prove that a resource pack actually drew a closed shell.
     * Each side must have an emitted opaque unit face, or lead to another proven solid cell.
     * Propagate missing coverage through hidden internal faces until the remaining union is closed.
     */
    static final class Seal {
        private final Map<BlockPos,Integer> masks = new HashMap<>();

        Seal(CellGrid cells) {
            for (var cell : cells.occupied()) {
                var state = cell.state();
                var p = cell.pos();
                if (state.canOcclude() && state.isSolidRender(cells,p) && state.isCollisionShapeFullBlock(cells,p)
                        && cells.getBlockEntity(p) == null) masks.put(p,0);
            }
        }

        boolean candidate(BlockPos p) { return masks.containsKey(p); }

        void cover(BlockPos p, Direction side) {
            masks.put(p,masks.get(p) | 1 << side.get3DDataValue());
        }

        Set<BlockPos> finish() {
            var rejected = new ArrayDeque<BlockPos>();
            for (var p : masks.keySet()) {
                for (var dir : DIRECTIONS) if (missing(p,dir) && !candidate(p.relative(dir))) {
                    rejected.add(p);
                    break;
                }
            }
            while (!rejected.isEmpty()) {
                var p = rejected.remove();
                if (masks.remove(p) == null) continue;
                for (var dir : DIRECTIONS) {
                    var q = p.relative(dir);
                    if (candidate(q) && missing(q,dir.getOpposite())) rejected.add(q);
                }
            }
            return masks.keySet();
        }

        private boolean missing(BlockPos p, Direction dir) {
            return (masks.get(p) & 1 << dir.get3DDataValue()) == 0;
        }
    }
}
