package io.github.resetsai.witherstorm.flex;

import org.joml.Vector3f;

/** Float shader arithmetic for the stock-renderer path, also verified offline. */
final class StormStockSkin {
    private StormStockSkin() {}

    // Same nlerp and C1 Cubic Hermite evaluation as storm_body.vsh / storm_unpack.glsl, without allocating per vertex.
    static void deform(float[] f,int i,float w,Vector3f p) {
        float a=1-w, s=f[i]*f[i+16]+f[i+1]*f[i+17]+f[i+2]*f[i+18]+f[i+3]*f[i+19]<0?-w:w;
        float qx=a*f[i]+s*f[i+16],qy=a*f[i+1]+s*f[i+17],qz=a*f[i+2]+s*f[i+18],qw=a*f[i+3]+s*f[i+19];
        float normSq=qx*qx+qy*qy+qz*qz+qw*qw;
        float invLen=1f/(float)Math.sqrt(normSq);
        qx*=invLen; qy*=invLen; qz*=invLen; qw*=invLen;
        float w2=w*w, w3=w2*w;
        float h00=2f*w3-3f*w2+1f, h10=w3-2f*w2+w, h01=-2f*w3+3f*w2, h11=w3-w2;
        float rx=h00*f[i+4]+h10*f[i+7]+h01*f[i+20]+h11*f[i+23];
        float ry=h00*f[i+5]+h10*f[i+11]+h01*f[i+21]+h11*f[i+27];
        float rz=h00*f[i+6]+h10*f[i+15]+h01*f[i+22]+h11*f[i+31];
        float nx=h00*f[i+8]+h10*f[i+12]+h01*f[i+24]+h11*f[i+28];
        float ny=h00*f[i+9]+h10*f[i+13]+h01*f[i+25]+h11*f[i+29];
        float nz=h00*f[i+10]+h10*f[i+14]+h01*f[i+26]+h11*f[i+30];
        if (qw==1f && qx==0f && qy==0f && qz==0f && rx==nx && ry==ny && rz==nz) return;
        float x=p.x-rx, y=p.y-ry, z=p.z-rz;
        float u=qy*z-qz*y+qw*x,v=qz*x-qx*z+qw*y,t=qx*y-qy*x+qw*z;
        p.set(x+2f*(qy*t-qz*v)+nx,
              y+2f*(qz*u-qx*t)+ny,
              z+2f*(qx*v-qy*u)+nz);
    }
}
