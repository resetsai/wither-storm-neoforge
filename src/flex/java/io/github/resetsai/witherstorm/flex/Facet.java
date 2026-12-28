package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A triangle in rest coordinates contained in one affine region of the lattice. */
record Facet(Vec3 a, Vec3 b, Vec3 c) {
    private static final double EPS = 1e-10;

    Vec3 center() { return a.add(b).add(c).scale(1.0/3); }

    static List<Facet> box(AABB box, Direction normal) {
        double[] low = {box.minX,box.minY,box.minZ}, high = {box.maxX,box.maxY,box.maxZ};
        int d = normal.getAxis().ordinal();
        int u = (d+1)%3, v = (d+2)%3;
        if (normal.getAxisDirection() == Direction.AxisDirection.POSITIVE) low[d] = high[d];
        else { u = (d+2)%3; v = (d+1)%3; }
        Vec3 a = point(low);
        double start = low[u];
        low[u] = high[u];
        Vec3 b = point(low);
        low[v] = high[v];
        Vec3 c = point(low);
        low[u] = start;
        return cut(List.of(a,b,c,point(low)));
    }

    private static Vec3 point(double[] p) { return new Vec3(p[0],p[1],p[2]); }

    /**
     * Cut convex faces on integer grid planes and the coordinate-equality planes of the six
     * tetrahedra. This handles ladders and fractional models without sampling only the corners.
     */
    static List<Facet> cut(List<Vec3> polygon) {
        List<Facet> result = new ArrayList<>();
        partition(polygon, 0, result);
        return result;
    }

    private static double coordinate(Vec3 p, int axis) {
        return switch (axis) {
            case 0 -> p.x;
            case 1 -> p.y;
            case 2 -> p.z;
            case 3 -> p.x-p.y;
            case 4 -> p.x-p.z;
            default -> p.y-p.z;
        };
    }

    static void edge(Vec3 from, Vec3 to, java.util.function.BiConsumer<Vec3,Vec3> consumer) {
        var cuts = new java.util.TreeSet<Double>();
        for (int i = 0; i < 6; i++) {
            double a = coordinate(from,i), b = coordinate(to,i);
            for (int k = Mth.floor(Math.min(a,b))+1; k < Math.max(a,b); k++) {
                double f = (k-a)/(b-a);
                if (f > EPS && f < 1-EPS) cuts.add(f);
            }
        }
        Vec3 start = from;
        for (double f : cuts) {
            Vec3 end = from.lerp(to,f);
            consumer.accept(start,end);
            start = end;
        }
        consumer.accept(start,to);
    }

    private static void partition(List<Vec3> input, int start, List<Facet> result) {
        for (int axis = start; axis < 6; axis++) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (var p : input) {
                double d = coordinate(p,axis);
                lo = Math.min(lo,d);
                hi = Math.max(hi,d);
            }
            double plane = Mth.floor(lo+EPS) + 1;
            if (plane >= hi-EPS) continue;
            List<Vec3> left = new ArrayList<>(), right = new ArrayList<>();
            Vec3 a = input.getLast();
            double da = coordinate(a,axis) - plane;
            for (var b : input) {
                double db = coordinate(b,axis) - plane;
                if (da < -EPS && db > EPS || da > EPS && db < -EPS) {
                    var p = a.lerp(b, da/(da-db));
                    left.add(p);
                    right.add(p);
                }
                if (db <= EPS) left.add(b);
                if (db >= -EPS) right.add(b);
                a = b;
                da = db;
            }
            partition(left, axis+1, result);
            partition(right, axis, result);
            return;
        }
        for (int i = 1; i < input.size()-1; i++) {
            var a = input.getFirst();
            var b = input.get(i);
            var c = input.get(i+1);
            if (b.subtract(a).cross(c.subtract(a)).lengthSqr() > 1e-20) result.add(new Facet(a,b,c));
        }
    }
}
