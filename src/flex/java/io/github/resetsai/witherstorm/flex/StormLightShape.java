package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaterniond;

/** A single optical frame. Coordinates are camera-relative world blocks, distances along +Z. */
record StormLightShape(Matrix4f modelView,float length,float aperture,float spread,boolean contact,
                       float power,float phase,float turns,float boost,StormMouth mouth) {
    private static final int SIDES=StormMouth.SIDES;
    static int vertices(StormMouth m) { return 4*(5*4*SIDES+1+m.patches.size()); }

    static final double REACH=5200.;
    // Bound the full beam in clip X/Y, never against the normal far plane. Both
    // the square source and circular end fit a linearly widening box; a linear
    // plane has its maximum at one of the two ends. Keep the beam when in doubt.
    boolean visible(Matrix4fc projection,float extent) {
        float near=1.6f*aperture+.72f;
        float far=near+.26f*extent;
        for (int p=0;p<4;p++) {
            int row=p>>1;
            int sign=(p&1)==0 ? -1:1;
            float a=projection.m03()+sign*projection.get(0,row);
            float b=projection.m13()+sign*projection.get(1,row);
            float c=projection.m23()+sign*projection.get(2,row);
            float d=projection.m33()+sign*projection.get(3,row);
            var m=modelView;
            float x=a*m.m00()+b*m.m01()+c*m.m02();
            float y=a*m.m10()+b*m.m11()+c*m.m12();
            float z=a*m.m20()+b*m.m21()+c*m.m22();
            float w=a*m.m30()+b*m.m31()+c*m.m32()+d;
            float center=w+Math.abs(z)*(aperture+.1f);
            float xy=Math.abs(x)+Math.abs(y);
            if (center+near*xy<-.05f && center+z*extent+far*xy<-.05f) return false;
        }
        return true;
    }


    /** Intensity is independent of permission. A hurt eye can fade completely. */
    static double intensity(double charge,int head) {
        double active=Math.clamp(charge/.064,0,1);
        return active*active*(3-2*active)*((head==1?.69:.58)+charge*.27);
    }

    static StormLightShape sample(StormFrame view,int head,double length,boolean contact,int divisor,
                                  Matrix4fc camera,double x,double y,double z,boolean surge) {
        var pose=view.action();
        if (pose==null || head<0 || head>2 || !(length>0 && length<=6144) || divisor<1 || divisor>128) return null;
        var state=pose.head(head);
        double charge=state.charge();
        boolean fallback=surge && !(charge>0);
        if (fallback) charge=1.;
        double power=intensity(charge,head);
        if (!(power>0)) return null;
        double boost=surge?(state.power()>0?state.power():fallback?1.:0):0;
        var eye=view.eye(head);
        // Preserve the eye plane's roll as well as its forward direction.
        var mount=view.rig().head(head);
        var rotation=new Quaternionf(new Quaterniond(view.rotation())
                .mul(view.orientation(mount.group(),1)).mul(mount.basis()).normalize());
        var matrix=new Matrix4f(camera).translate((float)(x+eye.x/divisor),
                (float)(y+eye.y/divisor),(float)(z+eye.z/divisor)).rotate(rotation);
        var mouth=StormMouth.of(view.rig(),head);
        double aperture=mouth.radii[0]/divisor;
        double spread=length*(.112+.024*power+.014*boost);
        double waves=Math.clamp(1.16*Math.log1p(REACH*.15/(aperture*divisor)),.15,8);
        // Clock harmonics have integer frequencies. A large server clock still
        // has continuous sub-tick motion after narrowing to shader floats.
        double phase=(pose.clock()%320)*(Math.PI/160)+head*2.33;
        return new StormLightShape(matrix,(float)length,(float)aperture,(float)spread,contact,
                (float)power,(float)phase,(float)waves,(float)boost,mouth);
    }

    @FunctionalInterface interface Writer {
        void vertex(float x,float y,float t,float layer,float radius);
    }

    // One static eye surface plus five rails per head. The vertex shader receives
    // actual SVOL-derived source points in eye coordinates divided by the outer radius.
    static void bake(StormMouth m,Writer out) {
        for (var patch:m.patches) {
            float layer=7+patch.band();
            write(out,m,patch.a(),layer,1);
            write(out,m,patch.b(),layer,1);
            write(out,m,patch.c(),layer,1);
            write(out,m,patch.d(),layer,1);
        }
        for (int j=0;j<5;j++) {
            float r=m.ratio(j);
            for (int i=0;i<SIDES;i++) {
                var a=m.ray[j][i];
                var b=m.ray[j][(i+1)%SIDES];
                for (int k=0;k<4;k++) {
                    float code=j+.125f*k;
                    write(out,m,a,code,r);
                    write(out,m,b,code,r);
                    write(out,m,b,code+.125f,r);
                    write(out,m,a,code+.125f,r);
                }
            }
        }
        out.vertex(-1,-1,1,6,1);
        out.vertex(1,-1,1,6,1);
        out.vertex(1,1,1,6,1);
        out.vertex(-1,1,1,6,1);
    }
    private static void write(Writer out,StormMouth m,StormMouth.Point p,float code,float ratio) {
        float inv=1/m.radii[0];
        out.vertex(p.x()*inv,p.y()*inv,p.z()*inv,code,ratio);
    }
}
