package io.github.resetsai.witherstorm.flex;

/**
 * Texture coordinates come from the undeformed quad. Lighting uses the
 * skinned surface in the active camera view.
 */
final class StormAtlas {
    private static final double RANGE=32;

    // Alpha of the distant palette over its own opaque face. The page cutoff
    // has two extra cells so a frustum or page boundary cannot fade a tile in.
    static int fade(float distance) {
        float t=Math.clamp((distance-13f)/17f,0f,1f);
        return Math.round(t*t*t*(10f+t*(6f*t-15f))*255f);
    }

    // Allow camera jitter and small differences between transforms. Opposite
    // sides must never combine to reject a quad that crosses the viewport.
    static int outside(float x,float y,float w) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(w)) return 0;
        float bound=w+1+Math.abs(w)*.05f;
        return (x< -bound?1:0)|(x>bound?2:0)|(y< -bound?4:0)|(y>bound?8:0)|(bound<0?16:0);
    }

    private StormAtlas() {}

    // Apply the inverse render camera, not the model transform. The input
    // corners include the actual bone deformation and projection offset.
    static boolean lightPosition(org.joml.Matrix4fc inverse,org.joml.Vector3f[] face,
                                 org.joml.Vector3fc normal,org.joml.Vector3f result) {
        result.set(face[0]).add(face[1]).add(face[2]).add(face[3]).mul(.25f).fma(.0625f,normal);
        inverse.transformPosition(result);
        return near(result.lengthSquared());
    }

    static boolean near(double squared) { return squared<=RANGE*RANGE; }
    static boolean material(int state) { return state>0 && state<28 && (state<14 || state>16); }

    static int light(int ao) { return 0xff000000|0x010101*ao; }
    static int uvBits(int axis,int side,int j) {
        int u=(axis+2-side)%3;
        boolean horizontal=u==(axis==0?2:0),a=j==1 || j==2,b=j>=2;
        // Same corner orientation as FaceInfo for Minecraft's six cube faces.
        boolean right=(horizontal?a:b)^(axis==0 && side==1 || axis==2 && side==0);
        boolean bottom=(horizontal?b:a)^(axis!=1 || side==0);
        return (right?1:0)|(bottom?2:0);
    }
    // BakedQuad entries start with float x/y/z and packed colour, then atlas u/v.
    // Accept only a complete unit face. Resource packs may choose another model,
    // draw several layers or depend on block neighbours; never invent such geometry.
    static boolean orient(int axis,int side,int[] raw,float[] into,int start) {
        if (raw.length%4!=0 || raw.length<24) return false;
        int mask=0,step=raw.length/4,u=(axis+2-side)%3,v=3-axis-u;
        for (int j=0;j<4;j++) {
            int base=j*step;
            float a=Float.intBitsToFloat(raw[base+u]),b=Float.intBitsToFloat(raw[base+v]);
            float x=Float.intBitsToFloat(raw[base+4]),y=Float.intBitsToFloat(raw[base+5]);
            if (Float.intBitsToFloat(raw[base+axis])!=side || (a!=0 && a!=1) || (b!=0 && b!=1)
                    || !(x>=0 && x<=1 && y>=0 && y<=1)) return false;
            int i=b==0?(int)a:3-(int)a;
            mask|=1<<i;
            into[start+2*i]=x;
            into[start+2*i+1]=y;
        }
        return mask==15;
    }

    static float coord(float[] table,int pair,boolean high) {
        return table[pair]+(table[pair+2]-table[pair])*(high?.985f:.015f);
    }
}
