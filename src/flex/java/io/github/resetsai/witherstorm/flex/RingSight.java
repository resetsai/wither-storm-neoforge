package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Ring cubes stay visible out to a tunable see-distance. Vanilla fog end and
 * user render distance are left unchanged; only these cubes ignore that fog.
 */
final class RingSight {
    static boolean visible(double distance,double fogEnd,double seeDistance) {
        return Double.isFinite(distance) && Double.isFinite(seeDistance) && distance<=seeDistance;
    }

    static boolean inFront(Vec3 eye,Vec3 look,Vec3 center) {
        return center.subtract(eye).dot(look)>0;
    }

    /** Stretch only the ring-cube far plane. Returns null when the current far plane already covers it. */
    static Matrix4f extendFar(Matrix4f projection,float far) {
        if (projection==null || !projection.isFinite() || !Float.isFinite(far) || far<=1) return null;
        if (projection.m23()!=-1 || projection.m33()!=0 || projection.m32()>=0 || projection.m22()>-1) return null;
        float near=projection.m32()/(projection.m22()-1);
        float current=projection.m32()/(projection.m22()+1);
        if (!Float.isFinite(near) || !Float.isFinite(current) || near<=0 || current<=near || current>=far) return null;
        var next=new Matrix4f(projection);
        next.m22((far+near)/(near-far));
        next.m32(2*far*near/(near-far));
        return next;
    }

    private RingSight() {}
}
