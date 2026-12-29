package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Convert eye-space points for a stock, symmetric Minecraft perspective projection. */
final class StormDepth {
    private StormDepth() {}

    // A pack may reconstruct fog from clip z even if the adjacent untextured
    // faces have none. Remap just the material draw to a depth subrange.
    // z' = n*z + (1-n)*w. The following glDepthRange(1-1/n,1) changes
    // (z'/w+1)/2 back to the original window depth, without a second depth write.
    static int band(Matrix4fc p,double nearest) {
        if (p.m23()!=-1 || p.m33()!=0 || p.m32()>=0 || p.m22()>-1 || p.m02()!=0 || p.m12()!=0
                || nearest<=0 || !Double.isFinite(nearest) || !p.isFinite()) return 1;
        int n=64;
        // z' must stay inside the near plane. Keep a safety margin for TAA jitter.
        while (n>1 && nearest < -n*p.m32()) n>>=1;
        return n;
    }

    static void subrange(Matrix4fc p,int band,Matrix4f target) {
        target.set(p).m22((1+p.m22())*band-1).m32(p.m32()*band);
    }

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
