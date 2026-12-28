package io.github.resetsai.witherstorm;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Indexed lattice shared by rendering and server picking. Y follows the spine. */
public final class TendrilMesh {
    public static final int MAX_CELLS = 36 * 25;
    public record Face(int cell, int side, boolean wound, Vec3 a, Vec3 b, Vec3 c, Vec3 d) {}
    public record Hit(int cell, Vec3 point) {}
    private final Vec3[] grid;
    private final BitSet solid = new BitSet(MAX_CELLS);
    private final List<Face> faces = new ArrayList<>();
    private final int length;

    public TendrilMesh(int length, double bend, double stretch, double ticks, BitSet removed) {
        this(length, bend, stretch, ticks, removed, 1);
    }

    TendrilMesh(int length, double bend, double stretch, double ticks, BitSet removed, double tipFraction) {
        this(curve(length, bend, stretch, ticks, tipFraction), ticks, removed, tipFraction);
    }

    /** One position per ring including both ends. Physics rigs can supply this directly. */
    public TendrilMesh(Vec3[] spine, double ticks, BitSet removed) {
        this(spine, ticks, removed, 1);
    }

    private static Vec3[] curve(int length, double bend, double stretch, double ticks, double tipFraction) {
        double scale = stretch / 100;
        double extent = length - 1 + tipFraction;
        // Bound rotation per metre to keep the thick inside of the bend from inverting.
        double turn = Math.min(Math.toRadians(bend), extent * scale * 0.145);
        double time = ticks * 0.045;
        Vec3[] spine = new Vec3[length + 1];
        spine[0] = Vec3.ZERO;
        for (int i = 1; i <= length; i++) {
            double step = i == length ? tipFraction : 1;
            double t = (i - 1 + step * 0.5) / extent;
            double angle = turn * (t - 0.115 * Math.sin(2 * Math.PI * t)
                    + 0.085 * t * Math.sin(time - t * 5));
            double sway = 0.13 * t * Math.sin(time * 0.68 - 4 * t);
            double ca = Math.cos(angle), sa = Math.sin(angle), cs = Math.cos(sway), ss = Math.sin(sway);
            Vec3 tangent = new Vec3(sa * cs, ca * cs, ss);
            spine[i] = spine[i - 1].add(tangent.scale(scale * step));
        }
        return spine;
    }

    private TendrilMesh(Vec3[] spine, double ticks, BitSet removed, double tipFraction) {
        length = spine.length - 1;
        if (length < 1 || length * 25 > MAX_CELLS) throw new IllegalArgumentException("Invalid spine length");
        grid = new Vec3[(length + 1) * 36];
        double time = ticks * 0.045;
        double extent = length - 1 + tipFraction;
        Vec3 right = new Vec3(1, 0, 0);
        for (int i = 0; i <= length; i++) {
            double distance = Math.min(i, extent);
            double t = distance / extent;
            Vec3 pos = spine[i];
            Vec3 tangent = spine[Math.min(length, i + 1)].subtract(spine[Math.max(0, i - 1)]).normalize();
            // Transport the last frame instead of crossing with world up at every sample.
            if (Math.abs(tangent.dot(right)) > 0.999) right = new Vec3(0, 1, 0);
            right = right.subtract(tangent.scale(right.dot(tangent))).normalize();
            Vec3 front = right.cross(tangent);
            double roll = 0.23 * Math.sin(t * 5 - time * 0.5) * t;
            double r = (1.13 - 0.32 * t - 0.45 * Math.pow(t, 5))
                    * (1 + 0.036 * Math.sin(distance * 1.55 - time * 1.4));
            Vec3 u = right.scale(Math.cos(roll)).add(front.scale(Math.sin(roll))).scale(r);
            Vec3 v = front.scale(Math.cos(roll)).subtract(right.scale(Math.sin(roll))).scale(r);
            for (int z = 0; z < 6; z++) for (int x = 0; x < 6; x++)
                grid[i * 36 + z * 6 + x] = pos.add(u.scale(x - 2.5)).add(v.scale(z - 2.5));
        }
        for (int cell = 0; cell < length * 25; cell++) {
            int y = cell / 25, x = cell % 5 - 2, z = cell / 5 % 5 - 2;
            int left = length - y;
            int radius = left == 1 ? 0 : left < 4 ? 2 : left < 7 ? 4 : 5;
            boolean skin = x * x + z * z <= radius;
            if (x == -2 && y % 3 == 2) skin = false;
            if (left > 6 && Math.abs(z) == 2 && x == 1 && y % 2 == 1) skin = false;
            if (skin && !removed.get(cell)) solid.set(cell);
        }
        for (int cell = solid.nextSetBit(0); cell >= 0; cell = solid.nextSetBit(cell + 1)) {
            int y = cell / 25, x = cell % 5, z = cell / 5 % 5;
            int p = 36 * y + 6 * z + x;
            side(cell, 0, x == 0 ? -1 : cell - 1, p, 6, 36, removed);
            side(cell, 1, x == 4 ? -1 : cell + 1, p + 1, 36, 6, removed);
            side(cell, 2, y == 0 ? -1 : cell - 25, p, 1, 6, removed);
            side(cell, 3, y == length - 1 ? -1 : cell + 25, p + 36, 6, 1, removed);
            side(cell, 4, z == 0 ? -1 : cell - 5, p, 36, 1, removed);
            side(cell, 5, z == 4 ? -1 : cell + 5, p + 6, 1, 36, removed);
        }
    }

    private void side(int cell, int side, int neighbor, int p, int a, int b, BitSet removed) {
        if (occupied(neighbor)) return;
        faces.add(new Face(cell, side, neighbor >= 0 && removed.get(neighbor),
                grid[p], grid[p + a], grid[p + a + b], grid[p + b]));
    }

    public List<Face> faces() { return faces; }
    public boolean occupied(int cell) { return cell >= 0 && cell < length * 25 && solid.get(cell); }

    public Vec3 center(int cell) {
        int base = (cell / 25) * 36 + (cell / 5 % 5) * 6 + cell % 5;
        Vec3 sum = Vec3.ZERO;
        for (int i = 0; i < 8; i++) sum = sum.add(grid[base + (i & 1) + (i >> 1 & 1) * 6 + (i >> 2) * 36]);
        return sum.scale(0.125);
    }

    public Hit hit(Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        double best = Double.POSITIVE_INFINITY;
        int cell = -1;
        for (Face f : faces) {
            double t = Math.min(triangle(from, d, f.a, f.b, f.c), triangle(from, d, f.a, f.c, f.d));
            if (t <= 1 && t < best) {
                best = t;
                cell = f.cell;
            }
        }
        return cell < 0 ? null : new Hit(cell, from.add(d.scale(best)));
    }

    private static double triangle(Vec3 origin, Vec3 dir, Vec3 a, Vec3 b, Vec3 c) {
        Vec3 ab = b.subtract(a), ac = c.subtract(a);
        Vec3 p = dir.cross(ac);
        double det = ab.dot(p);
        if (Math.abs(det) < 1E-10) return Double.POSITIVE_INFINITY;
        Vec3 rel = origin.subtract(a);
        double u = rel.dot(p) / det;
        if (u < -1E-8 || u > 1.00000001) return Double.POSITIVE_INFINITY;
        Vec3 q = rel.cross(ab);
        double v = dir.dot(q) / det;
        if (v < -1E-8 || u + v > 1.00000001) return Double.POSITIVE_INFINITY;
        double t = ac.dot(q) / det;
        return t >= 0 ? t : Double.POSITIVE_INFINITY;
    }
}
