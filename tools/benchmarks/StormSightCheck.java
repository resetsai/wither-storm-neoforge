package io.github.resetsai.witherstorm.flex;
import io.github.resetsai.witherstorm.flex.motion.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import org.joml.Vector3dc;
import java.nio.file.Path;
import java.util.*;
import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

/** 1280×720, 47° vertical field of view, 1:1, uncut design data, no terrain or post-process. */
public final class StormSightCheck {
    static final double[] WIDTH={9.8,7.8,6.1,4.9,3.9,3.1,2.45,1.95,1.55,1.23,1,.80,.58};
    static boolean soft;
    static double smooth(double t) { t=Math.clamp(t,0,1); return t*t*(3-2*t); }
    static int rails,roots,bodies,uncertain;

    static final Vector3d cam=new Vector3d(275,-540,2700);
    static final Vector3d axis=new Vector3d(0,-365,550).sub(cam).normalize();
    static final Vector3d right=new Vector3d(axis).cross(0,1,0).normalize(),up=new Vector3d(right).cross(axis);
    static final double focus=360/Math.tan(Math.toRadians(23.5));
    static int t;
    static String proj(Vector3dc v){
        var r=new Vector3d(v).sub(cam);
        return String.format(Locale.ROOT,"%.1f,%.1f",640+right.dot(r)*focus/axis.dot(r),360-up.dot(r)*focus/axis.dot(r));
    }
    static String vec(Vector3dc v){return String.format(Locale.ROOT,"%.3f,%.3f,%.3f",v.x(),v.y(),v.z());}
    static boolean wanted(int clock){return switch(clock){case 475,495,535,595,635->true;default->false;};}
    static int total,blocked,unknown,hidden,behind;
    static String fmt(StormSpatial.Result r){
        if(r.hit()==null) return r.status().name();
        var h=r.hit();return String.format(Locale.ROOT,"g%d:%d,%d,%d:%.2f",h.group(),h.x(),h.y(),h.z(),h.distance());
    }
    static Vector3d pt(Vector3dc eye,Vector3dc dir,double d){return new Vector3d(eye).fma(d,dir);}
    static void axes(StormFrame f,int i,boolean detail){
        Vector3d eye=f.eye(i),d=f.forward(i);
        var r=StormSpatial.beam(f,pt(eye,d,.0001),pt(eye,d,5200));
        total++;
        if(r.hit()!=null)blocked++;
        if(r.status()==StormSpatial.Status.UNKNOWN)unknown++;
        if(detail||!r.clear())System.out.printf("AXIS t=%d i=%d eye=%s screen=%s at250=%s vec=%s toBody=%s%n",t,i,vec(eye),proj(eye),proj(pt(eye,d,250)),vec(d),fmt(r));
        if(!detail)return;
        Set<Integer> seen=new HashSet<>();
        for(int z=25;z<=1200;z+=25){
            var v=pt(eye,d,z);
            var view=new Vector3d(v).sub(cam).normalize();
            if(axis.dot(view)<.69)continue;
            var near=StormSpatial.beam(f,cam,v);
            var back=StormSpatial.beam(f,v,pt(v,view,950));
            if(!near.clear())hidden++;
            if(back.hit()!=null)behind++;
            if(!near.clear()||back.hit()!=null && seen.add(back.hit().group()))
                System.out.printf("SIGHT t=%d i=%d advance=%d screen=%s depth=%.1f near=%s beyond=%s%n",t,i,z,proj(v),cam.distance(v),fmt(near),fmt(back));
        }
    }
    static void sample(StormFrame f,int i,boolean field) {
        var eye=f.eye(i);var d=f.forward(i);
        var h=f.rig().head(i);
        var q=new Quaterniond(f.rotation()).mul(f.orientation(h.group(),1)).mul(h.basis());
        var m=StormMouth.of(f.rig(),i);
        double radius=m.radii[0],slope=.112+.024*StormLightShape.intensity(f.action().head(i).charge(),i);
        int tests=0,hits=0,self=0,ambiguous=0;
        Set<Integer> gs=new TreeSet<>();
        for(int layer=0;layer<(field?5:WIDTH.length);layer++) for(int j=0;j<(field?24:12);j++) {
            double theta=j*Math.PI/6,ratio=WIDTH[layer];
            if (soft) ratio*=.692+.296*smooth((ratio-1.05)/5.5);
            // The core is an axial frustum. The field starts square and rounds in two sections.
            var mark=m.ray[field?layer:0][j];
            Vector3d start=null;
            for(double z:field?new double[]{.0005,radius*1.9,radius*3.8,5200}:new double[]{.0005,5200}){
                double k=m.ratio(field?layer:0)/Math.hypot(mark.x(),mark.y());
                double a=Math.clamp((z/(3.8*radius)-.04)/.96,0,1);
                double b=a*a*(3-2*a);
                double r=(radius+slope*z)*((1-b)/radius+b*k);
                double cr=ratio*(.148*radius+z*.0028);
                var p=field?new Vector3d(mark.x()*r,mark.y()*r,z+mark.z()*(1-b)):new Vector3d(Math.cos(theta)*cr,Math.sin(theta)*cr,z);
                q.transform(p).add(eye);
                if(start!=null) {
                    var r1=StormSpatial.beam(f,start,p);
                    tests++;
                    if(r1.status()==StormSpatial.Status.UNKNOWN)ambiguous++;
                    if(r1.hit()!=null){
                        hits++;
                        if(r1.hit().group()==h.group() && r1.hit().distance()<4) {
                            // The authored eye has a stepped lip. Do not let a near-root hit
                            // mask a crossing of another head farther along the same rail.
                            self++;
                            var away=new Vector3d(p).sub(start).normalize();
                            var r2=StormSpatial.beam(f,pt(start,away,4),p);
                            if(r2.status()==StormSpatial.Status.UNKNOWN)ambiguous++;
                            if(r2.hit()!=null) {
                                hits++;
                                System.out.printf("BEYOND t=%d i=%d field=%b layer=%d rail=%d hit=%s%n",
                                        t,i,field,layer,j,fmt(r2));
                            }
                        }
                        if(gs.add(r1.hit().group()))System.out.printf("BLOCK t=%d i=%d field=%b layer=%d rail=%d start=%s hit=%s%n",t,i,field,layer,j,vec(start),fmt(r1));
                    }
                }
                start=p;
            }
        }
        rails+=tests; roots+=self; bodies+=hits-self; uncertain+=ambiguous;
        System.out.printf("SHELL t=%d i=%d field=%b tests=%d contacts=%d nearSelf=%d unknown=%d%n",t,i,field,tests,hits,self,ambiguous);
    }
    public static void main(String[] args) throws Exception {
        soft=args[0].equals("soft");
        var rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        var cue=new Cue(Beat.SWEEP,443,2,6,9,2,430);
        for(t=430;t<=656;t++) {
            var f=rig.frame(StormScore.sample(t,cue));
            for(int i=0;i<3;i++)axes(f,i,wanted(t));
        }
        System.out.printf("TOTAL checks=%d blocked=%d unknown=%d near=%d behind=%d%n",total,blocked,unknown,hidden,behind);
        for(t=430;t<=656;t++)if(wanted(t)){
            var f=rig.frame(StormScore.sample(t,cue));
            for(int i=0;i<3;i++){sample(f,i,false);sample(f,i,true);}
        }
        System.out.printf("SECTION profile=%s segments=%d roots=%d otherHits=%d unknown=%d%n",
                args[0],rails,roots,bodies,uncertain);
    }
}
