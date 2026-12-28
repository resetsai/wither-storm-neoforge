package io.github.resetsai.witherstorm.flex;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Stock POSITION_COLOR path. Encode depth and a moving envelope without a custom program. */
final class StormLightRings {
    static final int SIDES=StormMouth.SIDES;
    private static final float[] STOPS={0,.008f,.016f,.033f,.061f,.11f,.175f,.275f,.48f,.72f,1};
    private static final int[] ROOT={0x502580,0x8c15ca,0xd837f8,0xffcbff};
    private static final float[] FIELD={.43f,.78f,.845f,.79f,.69f};
    private static final float[] LIGHT={.08f,.48f,.53f,.41f};
    static final int FIBRES=80;
    static final int MAX_VERTICES=4*(SIDES*5*(STOPS.length+1)+4096+2*FIBRES+1);

    float[] ends;
    interface Sink { void vertex(float x,float y,float z,int color); }

    private final Vector3f[] rings=new Vector3f[2*SIDES];
    private final int[] rgba=new int[2*SIDES];

    private final Vector3f tip=new Vector3f();
    private final float[] sample=new float[STOPS.length+2];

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

    private static int tint(int rgb,float a) {
        return Math.clamp(Math.round(a*255),0,255)<<24 | rgb;
    }

    private void point(StormLightShape light,Matrix4fc projection,Sink sink,float x,float y,float z,int color) {
        StormDepth.project(projection,light.modelView().transformPosition(tip.set(x,y,z)));
        sink.vertex(tip.x,tip.y,tip.z,color);
    }

    private void cap(StormLightShape light,Matrix4fc p,Sink sink,StormMouth.Point pt,float scale,int color) {
        point(light,p,sink,pt.x()*scale,pt.y()*scale,pt.z()*scale,color);
    }

    void draw(StormLightShape beam,Matrix4fc projection,float length,Sink sink) {
        var m=beam.mouth();
        boolean rim=!"RIMLESS".equals(System.getProperty("witherstorm.optics"));
        boolean broad="BROAD".equals(System.getProperty("witherstorm.optics"));
        var camera=beam.modelView();
        float px=camera.m30()*camera.m00()+camera.m31()*camera.m01()+camera.m32()*camera.m02();
        float py=camera.m30()*camera.m10()+camera.m31()*camera.m11()+camera.m32()*camera.m12();
        float pz=camera.m30()*camera.m20()+camera.m31()*camera.m21()+camera.m32()*camera.m22();
        float range=Math.max(.001f,(float)Math.hypot(px,py));
        float aperture=beam.aperture(),slope=beam.spread()/beam.length();
        float scale=aperture/m.radii[0];
        for (var patch:m.patches) {
            int j=patch.band();
            if (!rim && j==0) continue;
            int color=tint(ROOT[j],LIGHT[j]*beam.power());
            cap(beam,projection,sink,patch.a(),scale,color);
            cap(beam,projection,sink,patch.b(),scale,color);
            cap(beam,projection,sink,patch.c(),scale,color);
            cap(beam,projection,sink,patch.d(),scale,color);
        }
        int count=STOPS.length;
        System.arraycopy(STOPS,0,sample,0,count);
        float bound=beam.length()/length;
        if (bound<1 && beam.boost()>0) {
            sample[count++]=bound*.89f;
            sample[count++]=bound;
            java.util.Arrays.sort(sample,0,count);
        }
        for (int layer=rim?0:1;layer<5;layer++) {
            int top=0,bottom=SIDES;
            for (int slot=0;slot<count;slot++) {
                float t=sample[slot],distance=t*length;
                float radius=aperture+slope*distance;
                float throat=Math.min(1,distance/(aperture*3.8f));
                float blend=throat*throat*(3-2*throat);
                float lift=Math.clamp((1-t/bound)/.11f,0f,1f)*beam.boost();
                float frequency=1.38f*(float)Math.log1p(t*12)*beam.turns();
                float flow=beam.phase()*(layer==1?7:5)+frequency+2*layer;
                float fade=t<.72f ? 1 : (1-t)/.28f;
                for (int i=0;i<SIDES;i++) {
                    var src=m.ray[layer][i];
                    int k=top+i;
                    float norm=(float)Math.sqrt(src.x()*src.x()+src.y()*src.y());
                    float d=distance, size=radius, curve=blend;
                    if (ends!=null && ends[SIDES*layer+i]<t) {
                        d=length*ends[SIDES*layer+i];
                        size=aperture+slope*d;
                        float f=Math.min(1,d/(aperture*3.8f));
                        curve=f*f*(3-2*f);
                    }
                    float factor=size*((1-curve)/m.radii[0]+curve*m.ratio(layer)/norm);
                    var p=rings[k].set(src.x()*factor,src.y()*factor,d+src.z()*scale*(1-curve));
                    StormDepth.project(projection,beam.modelView().transformPosition(p));
                    float pulse=.5f+.5f*(float)Math.cos(flow+(src.y()*1.3f+src.x()*.72f)/norm);
                    float rib=.5f+.5f*(float)Math.sin(i*(float)(6*Math.PI/SIDES)+beam.phase());
                    float alpha=beam.power()*fade*(.031f+.046f*rib+.122f*pulse*pulse+.067f*lift);
                    if (!broad) {
                        // Outward cone normal (cos, sin, -dr/dz) in the eye frame.
                        // A sheet viewed along its tangent should not outline a hard tube.
                        float radial=m.ratio(layer)*(aperture-pz*slope);
                        float facing=Math.abs((px*src.x()+py*src.y())/norm+radial)/Math.max(range,Math.abs(radial));
                        float a=Math.clamp((facing-.07f)/.69f,0,1);
                        float lamina=FIELD[layer]*((layer==0?.21f:.42f)+(layer==0?.94f:.71f)*a*a*(3-2*a));
                        // Optical depth and two-sided coverage both contribute.
                        alpha*=lamina*(1+.5f*(1-lamina)*alpha);
                    }
                    int r=(int)(98+20*layer+24*pulse);
                    int g=(int)(18+30*pulse+(layer==0?47:0));
                    if (!broad && layer>0) {
                        r=(int)(r*.72f+38+11*rib);
                        g+=3;
                    }
                    rgba[k]=slot==0 ? tint(ROOT[Math.min(3,layer)],beam.power()*(layer==0?.014f:.128f))
                        : tint(r,g,251,alpha);
                }
                if (slot>0) for (int i=0;i<SIDES;i++) {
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
        fibres(beam,projection,sink,length);
        if (beam.contact()) for (int i=0;i<4;i++) {
            point(beam,projection,sink,i<2?-.45f:.45f,i==0 || i==3?-.45f:.45f,
                    beam.length()-.001f,tint(255,172,255,.39f*beam.power()));
        }
    }
    // Narrow, pointed ribbons with distinct inward velocities. Zero opacity at
    // both ends of a cycle avoids pop-in at the far and near apertures.
    private void fibres(StormLightShape beam,Matrix4fc p,Sink sink,float length) {
        String style=System.getProperty("witherstorm.optics");
        int count="BROAD".equals(style)?17:FIBRES;
        var view=beam.modelView();
        for (int i=0;i<count;i++) {
            boolean trace=i>=17;
            boolean mote=i>=44;
            double phase=beam.phase();
            double q=i*.61803398875-(1+i%3)*phase/(Math.PI*2);
            q-=Math.floor(q);
            float alpha=(float)Math.sin(q*Math.PI)*.34f*beam.power();
            float t=(float)(.029+.76*q*q),span=.012f+.19f*t;
            if (trace) {
                t=(float)(.002+.81*q*q);
                span=mote?.00068f+.024f*t:.0072f+.31f*t;
                alpha*=mote?1.42f:1.80f;
            }
            double theta=i*2.4006+.5*Math.sin(phase+i);
            float x=(float)Math.cos(theta),y=(float)Math.sin(theta);
            float depth=.31f+.16f*(i%4);
            int side=Math.floorMod((int)Math.round(theta*(SIDES/(2*Math.PI))),SIDES);
            int sheet=i%4==0?4:i%4==3?2:3;
            float limit=ends==null?1:ends[sheet*SIDES+side];
            if (limit<t-span) continue;
            for (int j=0;j<8;j++) {
                int k=j/4+((j%4)>=2 ? 1:0);
                float z=Math.max(0,Math.min(t+(k-1)*span,limit))*length;
                float r=beam.aperture()+beam.spread()*z/beam.length();
                float half=r*(trace?.011f:.012f);
                if (trace && !mote) {
                    // Hold an approximately pixel-wide line on a 720p display. Stay
                    // bounded near the eye and on a long shot with a tiny silhouette.
                    float dz=view.m02()*r*x*depth + view.m12()*r*y*depth + view.m22()*z + view.m32();
                    half=Math.clamp(Math.abs(dz)*.00136f/Math.max(.01f,p.m11()),.006f*r,.020f*r);
                }
                float w=(j%4==0 || j%4==3?-half:half);
                point(beam,p,sink,r*x*depth+w*y,r*y*depth-w*x,z,tint(trace?(mote?218:230):255,trace?(mote?135:165):172,255,k==1?alpha:0));
            }
        }
    }
}
