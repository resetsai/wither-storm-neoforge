package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Convert eye-space points for a stock, symmetric Minecraft perspective projection. */
final class StormDepth {
    private StormDepth() {}

    // Positive scaling along the camera ray preserves screen x/w and y/w.
    // After ordinary perspective division, z/w becomes 1 - gap/w, just as
    // in the distant branch in storm_body.vsh and storm_light.vsh.
    static Vector3f project(Matrix4fc proj,Vector3f v) {
        float a=1+proj.m22(),b=proj.m32();
        if (a>=0 || b>=0 || proj.m23()!=-1 || proj.m33()!=0) return v;
        float split=.65f*b/a,w=-v.z;
        if (w>split && split>0) {
            float gap=split*a-b;
            v.mul(b/(a*w-gap));
        }
        return v;
    }
}
