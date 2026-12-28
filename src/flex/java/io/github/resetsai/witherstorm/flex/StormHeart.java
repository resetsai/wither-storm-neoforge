package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** The narrow radiant spine. A real coaxial volume in eye space; no camera-facing strip. */
final class StormHeart {
    private static final int SIDES=12;
    private static final float[] WIDTH={9.8f,7.8f,6.1f,4.9f,3.9f,3.1f,2.45f,1.95f,1.55f,1.23f,1,.80f,.58f};
    private static final float[] OPACITY={.019f,.027f,.043f,.061f,.085f,.115f,.135f,.16f,.19f,.32f,.58f,.78f,.89f};
    private static final int[] TINT={0x9817fc,0xac15ff,0xd229ff,0xdf35ff,0xfa44ff,0xff51f4,0xff5bec,
            0xff6cee,0xff81f4,0xffabfa,0xffdeff,0xfff0ff,0xfff8ff};
    private static final float[] STOPS={0,.0007f,.002f,.006f,.015f,.033f,.072f,.14f,.28f,.48f,.72f,.91f,1};
    static final int MAX_VERTICES=4*(STOPS.length-1)*SIDES*WIDTH.length;
    private final Vector3f[] rings=new Vector3f[SIDES*2];
    private final float[] x=new float[SIDES],y=new float[SIDES];
    StormHeart() {
        for (int i=0;i<rings.length;i++) rings[i]=new Vector3f();
        for (int i=0;i<SIDES;i++) {
            double a=2*Math.PI*i/SIDES;
            x[i]=(float)Math.cos(a);
            y[i]=(float)Math.sin(a);
        }
    }
    private static void point(StormLightRings.Sink writer,Vector3f p,int argb) {
        writer.vertex(p.x,p.y,p.z,argb);
    }
    private static float smooth(float s) {
        float t=Math.clamp(s,0f,1f);
        return t*t*(3-2*t);
    }

    void draw(StormLightShape beam,Matrix4fc project,float length,StormLightRings.Sink writer) {
        var m=beam.modelView();
        float cx=m.m30(),cy=m.m31(),cz=m.m32();
        double p=cx*m.m00()+cy*m.m01()+cz*m.m02();
        double q=cx*m.m10()+cy*m.m11()+cz*m.m12();
        float along=-(cx*m.m20()+cy*m.m21()+cz*m.m22());
        float start=.148f*beam.aperture();
        float slope=.0028f;
        float here=start+slope*Math.clamp(along,0f,length);
        float radius=(float)Math.hypot(p,q);
        float strength=smooth((beam.power()-.10f)*1.95f);
        if (strength<=.001f) return;
        for (int layer=0;layer<WIDTH.length;layer++) {
            float ratio=WIDTH[layer];
            float visibility=along>0 && along<length
                    ?.025f+.975f*smooth((radius/here-.64f)/(ratio*1.35f+.5f)):1;
            float weight=visibility*strength*OPACITY[layer];
            if (weight<.002f) continue;
            int first=0,second=SIDES,prev=0;
            for (float t:STOPS) {
                float z=t*length;
                float r=ratio*(start+z*slope);
                float rise=smooth(z/(beam.aperture()*(layer<4?.70f:.24f)));
                float fade=1-smooth((t-.72f)/.28f);
                float flow=.94f+.06f*(float)Math.sin(beam.phase()*6+Math.log1p(t*30)*4+layer*.21);
                float intensity=weight*rise*fade*flow;
                int color=TINT[layer]|Math.clamp(Math.round(255*intensity),0,255)<<24;
                for (int i=0;i<SIDES;i++) {
                    var v=rings[first+i].set(x[i]*r,y[i]*r,z);
                    StormDepth.project(project,m.transformPosition(v));
                }
                if (t>0 && ((color|prev)>>>24)>0) for (int i=0;i<SIDES;i++) {
                    int j=(i+1)%SIDES;
                    point(writer,rings[second+i],prev);
                    point(writer,rings[second+j],prev);
                    point(writer,rings[first+j],color);
                    point(writer,rings[first+i],color);
                }
                second=first;
                first=SIDES-first;
                prev=color;
            }
        }
    }
}
