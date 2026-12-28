package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Stock POSITION_COLOR path. Encode depth and a moving envelope without a custom program. */
final class StormLightRings {
    static final int SIDES=24;
    private static final float[] RADII={1,.87f,.49f};
    private static final float[] STOPS={0,.018f,.061f,.147f,.275f,.48f,.72f,1};
    static final int MAX_VERTICES=4*(SIDES*RADII.length*(STOPS.length-1)+2);
    private static final float[] X=new float[SIDES],Y=new float[SIDES];
    static {
        for (int i=0;i<SIDES;i++) {
            double theta=i*(Math.PI*2/SIDES);
            X[i]=(float)Math.cos(theta);
            Y[i]=(float)Math.sin(theta);
        }
    }

    interface Sink { void vertex(float x,float y,float z,int color); }

    private final Vector3f[] rings=new Vector3f[2*SIDES];
    private final int[] rgba=new int[2*SIDES];

    StormLightRings() {
        for (int i=0;i<rings.length;i++) rings[i]=new Vector3f();
    }

    private static int tint(int r,int g,int b,float a) {
        return Math.clamp(Math.round(a*255),0,255)<<24 | r<<16 | g<<8 | b;
    }

    private void emit(Sink sink,int i) {
        var p=rings[i];
        sink.vertex(p.x,p.y,p.z,rgba[i]);
    }

    void draw(StormLightShape beam,Matrix4fc projection,float length,Sink sink) {
        float aperture=beam.aperture(),slope=beam.spread()/beam.length();
        for (int layer=0;layer<RADII.length;layer++) {
            int top=0,bottom=SIDES;
            for (float t:STOPS) {
                float distance=t*length;
                float radius=(aperture+slope*distance)*RADII[layer];
                float lift=distance<beam.length() ? beam.boost() : 0;
                float frequency=.66f*(float)Math.log1p(t*12)*beam.turns();
                float flow=beam.phase()*(layer==1?7:5)+frequency+2*layer;
                float fade=t<.72f ? 1 : (1-t)/.28f;
                for (int i=0;i<SIDES;i++) {
                    int k=top+i;
                    var point=rings[k].set(X[i]*radius,Y[i]*radius,distance);
                    StormDepth.project(projection,beam.modelView().transformPosition(point));
                    float pulse=.5f+.5f*(float)Math.cos(flow+Y[i]*1.3f+X[i]*.72f);
                    float rib=.5f+.5f*(float)Math.sin(i*(float)(6*Math.PI/SIDES)+beam.phase());
                    float alpha=beam.power()*fade*(.088f+.05f*rib+.101f*pulse+.088f*lift);
                    int r=(int)(117+37*layer+27*pulse);
                    int g=(int)(26+27*pulse+(layer==0?35:0));
                    rgba[k]=tint(r,g,251,alpha);
                }
                if (t>0) for (int i=0;i<SIDES;i++) {
                    int j=(i+1)%SIDES;
                    emit(sink,bottom+i);
                    emit(sink,bottom+j);
                    emit(sink,top+j);
                    emit(sink,top+i);
                }
                top=bottom;
                bottom=SIDES-top;
            }
        }
        flash(beam,projection,.87f*aperture,0,sink);
        if (beam.contact()) flash(beam,projection,.45f,beam.length()-.001f,sink);
    }

    private void flash(StormLightShape beam,Matrix4fc projection,float radius,float z,Sink sink) {
        for (int i=0;i<4;i++) {
            var p=rings[0].set(i<2?-radius:radius,i==0 || i==3?-radius:radius,z);
            StormDepth.project(projection,beam.modelView().transformPosition(p));
            sink.vertex(p.x,p.y,p.z,tint(255,172,255,.39f*beam.power()));
        }
    }
}
