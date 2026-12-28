package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Arrays;
import org.joml.Matrix4fc;

/** Bounded, uncut boxes of the two rigid trunk groups along an orthographic light column. */
final class StormSolarSlice implements StormVolume.Selection {
    // All six faces, outward winding. No sun direction, Z slab or camera assumptions.
    private static final int[] CORNERS={0,2,3,1, 4,5,7,6, 0,1,5,4, 2,6,7,3, 0,4,6,2, 1,3,7,5};
    private static final int LIMIT=8192, TESTS=32768;
    private static final double BAND=2.015625;
    private short[] boxes=new short[6*LIMIT],next=new short[6*LIMIT];
    private int size,n;
    private Matrix4fc clip;
    private boolean changed;

    boolean select(StormVolume volume,Matrix4fc clip) {
        this.clip=clip;
        n=0;
        var site=StormWindows.CORE.halo;
        // A true block window has a separate owner and mesh. Never draw the author's
        // boxes where the editable core might be sampled, including the guard band.
        if (clip==null || !clip.isFinite() || clip.m03()!=0 || clip.m13()!=0 ||
                clip.m23()!=0 || clip.m33()!=1 || Math.abs(clip.m30())>65536 || Math.abs(clip.m31())>65536 ||
                intersects(site.x0(),site.y0(),site.z0(),site.x1(),site.y1(),site.z1()) ||
                !volume.select(0,TESTS,this) || !volume.select(1,TESTS,this)) return false;
        changed=size!=n || !Arrays.equals(boxes,0,n,next,0,n);
        if (changed) {
            short[] swap=boxes;
            boxes=next;
            next=swap;
            size=n;
        }
        return true;
    }

    @Override public boolean intersects(int x,int y,int z,int a,int b,int c) {
        double i=(x+a)*.5,j=(y+b)*.5,k=(z+c)*.5,u=(a-x)*.5,v=(b-y)*.5,w=(c-z)*.5;
        var m=clip;
        return Math.abs(m.m00()*i+m.m10()*j+m.m20()*k+m.m30())
                        <=BAND+Math.abs(m.m00())*u+Math.abs(m.m10())*v+Math.abs(m.m20())*w
                && Math.abs(m.m01()*i+m.m11()*j+m.m21()*k+m.m31())
                        <=BAND+Math.abs(m.m01())*u+Math.abs(m.m11())*v+Math.abs(m.m21())*w;
    }

    @Override public boolean add(int x,int y,int z,int a,int b,int c,int state) {
        if (state==14 || state==15) return true;
        if (n==next.length) return false;
        next[n++]=(short)x; next[n++]=(short)y; next[n++]=(short)z;
        next[n++]=(short)a; next[n++]=(short)b; next[n++]=(short)c;
        return true;
    }

    boolean changed() { return changed; }
    int faces() { return size; }
    interface Writer { void vertex(int x,int y,int z); }

    void emit(Writer out) {
        for (int i=0;i<size;i+=6) for (int p:CORNERS)
            out.vertex(boxes[(p&1)==0?i:i+3],boxes[(p&2)==0?i+1:i+4],boxes[(p&4)==0?i+2:i+5]);
    }
}
