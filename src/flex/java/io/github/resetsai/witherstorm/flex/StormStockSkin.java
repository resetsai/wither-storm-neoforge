package io.github.resetsai.witherstorm.flex;

import org.joml.Vector3f;

/** Float shader arithmetic for the stock-renderer path, also verified offline. */
final class StormStockSkin {
    private StormStockSkin() {}

    // Same nlerp and translation as storm_body.vsh, without allocating per vertex.
    static void deform(float[] f,int i,float w,Vector3f p) {
        float a=1-w, s=f[i]*f[i+16]+f[i+1]*f[i+17]+f[i+2]*f[i+18]+f[i+3]*f[i+19]<0?-w:w;
        float qx=a*f[i]+s*f[i+16],qy=a*f[i+1]+s*f[i+17],qz=a*f[i+2]+s*f[i+18],qw=a*f[i+3]+s*f[i+19];
        float norm=2/(qx*qx+qy*qy+qz*qz+qw*qw);
        float x=p.x-(a*f[i+4]+w*f[i+20]), y=p.y-(a*f[i+5]+w*f[i+21]), z=p.z-(a*f[i+6]+w*f[i+22]);
        float u=qy*z-qz*y+qw*x,v=qz*x-qx*z+qw*y,t=qx*y-qy*x+qw*z;
        p.set(x+norm*(qy*t-qz*v)+(a*f[i+8]+w*f[i+24]),
              y+norm*(qz*u-qx*t)+(a*f[i+9]+w*f[i+25]),
              z+norm*(qx*v-qy*u)+(a*f[i+10]+w*f[i+26]));
    }
}
