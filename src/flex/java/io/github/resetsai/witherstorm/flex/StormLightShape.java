package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaterniond;

/** A single optical frame. Coordinates are camera-relative world blocks, distances along +Z. */
record StormLightShape(Matrix4f modelView,float length,float aperture,float spread,boolean contact,
                       float power,float phase,float turns,float boost) {
    private static final int SIDES=24;
    private static final float[] SKINS={1f,.91f,.76f,.55f,.29f};
    private static final float[] STOPS={0,.125f,.25f,.5f,1};
    static final int VERTICES=4*(SKINS.length*(STOPS.length-1)*SIDES+2);

    static final double REACH=5200.;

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
        double power=intensity(state.charge(),head);
        if (!(power>0)) return null;
        double boost=surge?state.power():0;
        var eye=view.eye(head);
        // Preserve the eye plane's roll as well as its forward direction.
        var mount=view.rig().head(head);
        var rotation=new Quaternionf(new Quaterniond(view.rotation())
                .mul(view.orientation(mount.group(),1)).mul(mount.basis()).normalize());
        var matrix=new Matrix4f(camera).translate((float)(x+eye.x/divisor),
                (float)(y+eye.y/divisor),(float)(z+eye.z/divisor)).rotate(rotation);
        // Original glass windows have half-widths 16, 18, 16. Only the aperture
        // changes scale. The remote hit was measured in world coordinates.
        double aperture=(head==1 ? 18.:16.)*(.62+.14*power+.06*boost)/divisor;
        double spread=length*(.112+.024*power+.014*boost);
        double waves=Math.clamp(1.16*Math.log1p(REACH*.15/(aperture*divisor)),.15,8);
        // Clock harmonics have integer frequencies. A large server clock still
        // has continuous sub-tick motion after narrowing to shader floats.
        double phase=(pose.clock()%320)*(Math.PI/160)+head*2.33;
        return new StormLightShape(matrix,(float)length,(float)aperture,(float)spread,contact,
                (float)power,(float)phase,(float)waves,(float)boost);
    }

    @FunctionalInterface interface Writer {
        void vertex(float x,float y,float t,float layer,float radius);
    }

    /** One immutable mesh, outside inward. Each rail has a vertex at the depth split. */
    static void bake(Writer out) {
        for (int j=0;j<SKINS.length;j++) {
            for (int i=0;i<SIDES;i++) {
                double a=(2*Math.PI/SIDES)*i,b=(2*Math.PI/SIDES)*((i+1)%SIDES);
                float ax=(float)Math.cos(a),ay=(float)Math.sin(a);
                float bx=(float)Math.cos(b),by=(float)Math.sin(b);
                for (int k=0;k<STOPS.length-1;k++) {
                    out.vertex(ax,ay,STOPS[k],j,SKINS[j]);
                    out.vertex(bx,by,STOPS[k],j,SKINS[j]);
                    out.vertex(bx,by,STOPS[k+1],j,SKINS[j]);
                    out.vertex(ax,ay,STOPS[k+1],j,SKINS[j]);
                }
            }
        }
        // Thin light on the aperture and an optional impact flare on the near side of the hit.
        disk(out,5,0,1.18f);
        disk(out,6,1,.43f);
    }

    private static void disk(Writer out,int layer,int t,float width) {
        out.vertex(-1,-1,t,layer,width);
        out.vertex(1,-1,t,layer,width);
        out.vertex(1,1,t,layer,width);
        out.vertex(-1,1,t,layer,width);
    }
}
