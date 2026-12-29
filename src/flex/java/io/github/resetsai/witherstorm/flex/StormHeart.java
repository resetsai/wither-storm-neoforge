package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** The narrow radiant spine. A real coaxial volume in eye space; no camera-facing strip. */
final class StormHeart {
    static final int SIDES=12;
    float[] ends;
    private static final float[] WIDTH={9.8f,7.8f,6.1f,4.9f,3.9f,3.1f,2.45f,1.95f,1.55f,1.23f,1,.80f,.58f};
    private static final float[] OPACITY={.019f,.027f,.043f,.061f,.085f,.115f,.135f,.16f,.19f,.32f,.58f,.78f,.89f};
    private static final int[] TINT={0x9817fc,0xac15ff,0xd229ff,0xdf35ff,0xfa44ff,0xff51f4,0xff5bec,
            0xff6cee,0xff81f4,0xf7a2ff,0xfad3ff,0xfde9ff,0xfff0ff};
    private static final float[] STOPS={0,.0007f,.002f,.006f,.015f,.033f,.072f,.14f,.28f,.48f,.72f,.91f,1};
    static final int MAX_VERTICES=4*(STOPS.length-1)*SIDES*WIDTH.length;
    private final int[] rgba=new int[2*SIDES];
    private final float[] depth=new float[SIDES];
    private final float[] wall=new float[SIDES];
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

    static final int SHELLS=WIDTH.length;
    static float ratio(int layer) {
        return WIDTH[layer]*(.692f+.296f*smooth((WIDTH[layer]-1.05f)/5.5f));
    }

    // Keep the same through-transmission across a matched pair of surfaces.
    // With an opaque depth sample in between, only the nearer one contributes.
    // Signed bias is negative on the near wall and positive on the far wall.
    static float opacity(float a,float bias) {
        if (bias<=0) return a*(1+bias);
        return a+a*bias*(1-a)/(1-a*(1-bias));
    }

    void draw(StormLightShape beam,Matrix4fc project,float length,StormLightRings.Sink writer) {
        // A paid 1:1 contact has its own axial fade near collected material.
        // Do not combine it with the view-dependent split for ordinary cores.
        float relief=beam.contact() && beam.aperture()==beam.mouth().radii[0]
                ? smooth((180f-beam.length())/32f):0f;
        var m=beam.modelView();
        float cx=m.m30(),cy=m.m31(),cz=m.m32();
        double p=cx*m.m00()+cy*m.m01()+cz*m.m02();
        double q=cx*m.m10()+cy*m.m11()+cz*m.m12();
        float along=-(cx*m.m20()+cy*m.m21()+cz*m.m22());
        float start=.148f*beam.aperture();
        float slope=.0028f;
        float here=start+slope*Math.clamp(along,0f,length);
        float radius=(float)Math.hypot(p,q);
        // Full-size, near view only. Keep the survey silhouette, reduced-scale
        // previews and the independently tested paid-contact fade unchanged.
        float dz=along-Math.clamp(along,0f,beam.length());
        float range2=radius*radius+dz*dz;
        float balance=!beam.contact() && beam.aperture()==beam.mouth().radii[0]
                ?.91f*(1-smooth((range2-96*96)/(256*256-96*96))):0;
        float strength=smooth((beam.power()-.10f)*1.95f);
        if (strength<=.001f) return;
        for (int layer=0;layer<WIDTH.length;layer++) {
            float ratio=ratio(layer);
            float visibility=along>0 && along<length
                    ?.025f+.975f*smooth((radius/here-.64f)/(ratio*1.35f+.5f)):1;
            float weight=visibility*strength*OPACITY[layer];
            if (weight<.002f) continue;
            // The optical chord vanishes at tangency. Sampling that factor
            // around each shell suppresses visible concentric steps.
            double station=ratio*here;
            float outside=balance*smooth((radius/(float)station-1f)*2);
            // For a cone, the sign of (surface - camera) dot normal is
            // independent of the axial stop. Compute the facing once per rail.
            double tangent=ratio*(start+slope*along);
            for (int i=0;i<SIDES;i++) {
                double d=p*x[i]+q*y[i];
                double length2=p*p+q*q+station*(station+2*d);
                float factor=(float)Math.min(1,Math.abs(d+station)/Math.sqrt(Math.max(length2,1.e-6)));
                depth[i]=factor*(.44f+.56f*factor);
                wall[i]=Math.copySign(outside*smooth(factor*2.5f),(float)(d+tangent));
            }
            int first=0,second=SIDES;
            for (float t:STOPS) {
                float z=t*length;
                float r=ratio*(start+z*slope);
                float rise=smooth(z/(beam.aperture()*(layer<4?.70f:.24f)));
                float fade=1-smooth((t-.72f)/.28f);
                float flow=.94f+.06f*(float)Math.sin(beam.phase()*6+Math.log1p(t*30)*4+layer*.21);
                float intensity=weight*rise*fade*flow;

                for (int i=0;i<SIDES;i++) {
                    float stop=ends==null?z:Math.min(z,length*ends[layer*SIDES+i]);
                    float gate=relief>0 ? Math.fma(relief,
                            Math.max(.012f,smooth((Math.abs(stop-beam.length())-10f)/24f))-1,1):1;
                    // Retain the old rounding order on unsplit surfaces.
                    float alpha=wall[i]==0 ? 255*intensity*depth[i]*gate
                            :255*opacity(intensity*depth[i]*gate,wall[i]);
                    rgba[first+i]=TINT[layer]|Math.clamp(Math.round(alpha),0,255)<<24;
                    float rr=stop==z?r:ratio*(start+stop*slope);
                    var v=rings[first+i].set(x[i]*rr,y[i]*rr,stop);
                    StormDepth.project(project,m.transformPosition(v));
                }
                if (t>0) for (int i=0;i<SIDES;i++) {
                    int j=(i+1)%SIDES;
                    point(writer,rings[second+i],rgba[second+i]);
                    point(writer,rings[second+j],rgba[second+j]);
                    point(writer,rings[first+j],rgba[first+j]);
                    point(writer,rings[first+i],rgba[first+i]);
                }
                second=first;
                first=SIDES-first;
            }
        }
    }
}
