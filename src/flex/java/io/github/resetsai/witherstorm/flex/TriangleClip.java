package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Sutherland–Hodgman in 3D. A triangle cut by six halfspaces needs at most nine corners. */
final class TriangleClip {
    private Vec3[] in = new Vec3[10], out = new Vec3[10];
    private int count;

    private void start(Vec3 a, Vec3 b, Vec3 c) {
        count = 3;
        in[0] = a;
        in[1] = b;
        in[2] = c;
    }

    /** Extremum of a triangle in the rectangular prism parallel to movement. */
    Vec3 limit(Vec3 a, Vec3 b, Vec3 c, int axis, AABB body, boolean positive) {
        start(a,b,c);
        if (!slab((axis+1)%3,body) || !slab((axis+2)%3,body)) return null;
        Vec3 best = in[0];
        for (int i = 1; i < count; i++) {
            double d = coord(in[i],axis) - coord(best,axis);
            if (positive ? d < 0 : d > 0) best = in[i];
        }
        return best;
    }

    boolean intersects(Vec3 a, Vec3 b, Vec3 c, AABB body) {
        start(a,b,c);
        return slab(0,body) && slab(1,body) && slab(2,body);
    }

    static double coord(Vec3 v, int axis) { return axis == 0 ? v.x : axis == 1 ? v.y : v.z; }
    static double low(AABB b, int axis) { return axis == 0 ? b.minX : axis == 1 ? b.minY : b.minZ; }
    static double high(AABB b, int axis) { return axis == 0 ? b.maxX : axis == 1 ? b.maxY : b.maxZ; }

    private boolean slab(int axis, AABB body) {
        return cut(axis,low(body,axis),1) && cut(axis,high(body,axis),-1);
    }

    private boolean cut(int axis, double plane, double sign) {
        Vec3 before = in[count-1];
        double d0 = sign*(coord(before,axis)-plane);
        int size = 0;
        for (int i = 0; i < count; i++) {
            Vec3 after = in[i];
            double d1 = sign*(coord(after,axis)-plane);
            if (d0 < 0 && d1 > 0 || d0 > 0 && d1 < 0) out[size++] = before.lerp(after,d0/(d0-d1));
            if (d1 >= 0) out[size++] = after;
            before = after;
            d0 = d1;
        }
        var tmp = in;
        in = out;
        out = tmp;
        count = size;
        return size > 0;
    }
}
