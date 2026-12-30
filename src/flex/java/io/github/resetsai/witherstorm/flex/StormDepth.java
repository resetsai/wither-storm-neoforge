package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Convert eye-space points for a stock, symmetric Minecraft perspective projection. */
final class StormDepth {
    private StormDepth() {}

    // Project() only moves points along camera rays. It therefore preserves
    // the outward-facing half spaces of a cube in a regular perspective view.
    // Fallbacks include mirrors, orthographic cameras, and unusual pack matrices.
    static boolean eye(Matrix4fc p,Matrix4fc view,Matrix4f work,Vector3f result) {
        if (p.m23()!=-1 || p.m33()!=0 || p.m32()>=0 || p.m22()>-1
                || p.m00()<=0 || p.m11()<=0 || p.m01()!=0 || p.m10()!=0
                || p.m30()!=0 || p.m31()!=0 || p.m03()!=0 || p.m13()!=0
                || p.m02()!=0 || p.m12()!=0 || !p.isFinite() || !view.isAffine() || !view.isFinite())
            return false;
        if (Math.abs(view.determinant3x3()-1)>.001f) return false;
        view.invertAffine(work).getTranslation(result);
        return result.lengthSquared()<16;
    }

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

    // Shared C0-continuous monotonic log mapping beyond 50% of the far plane
    // (always > sqrt(2)*renderDistance), preserving far D24 depth resolution.
    // Return r = 1 - ndcZ directly so FP32 callers avoid 1 - (1 - r) cancellation.
    static float farGap(float a,float b,float split,float w) {
        float rem=a-b/split;
        float t=(float)(Math.log(w/split)*(0.2/Math.log(2.0)));
        float s=t<=1f ? 0.95f*t : 0.95f+0.05f*(1f-1f/(1f+(t-1f)));
        return rem*(1f-s);
    }

    static float farNdc(float a,float b,float split,float w) {
        return 1f-farGap(a,b,split,w);
    }

    // Positive scaling along the camera ray preserves screen x/w and y/w.
    // After ordinary perspective division, z/w matches the distant branch in
    // storm_body.vsh, storm_light.vsh, and storm_unpack.glsl.
    static Vector3f project(Matrix4fc proj,Vector3f v) {
        float a=1+proj.m22(),b=proj.m32();
        if (a>=0 || b>=0 || proj.m23()!=-1 || proj.m33()!=0) return v;
        float split=.50f*b/a,w=-v.z;
        if (w>split && split>0) {
            float r=farGap(a,b,split,w);
            v.mul(b/(w*(a-r)));
        }
        return v;
    }
}
