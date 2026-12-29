package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.nio.file.Path;

/** Offline proof check against the actual unit-derived surface stream. */
public final class ExactBoundsAudit {
    private static void commonPlane(StormSpanBounds box,Matrix4f m) {
        // Independent homogeneous corner test. Z clipping is intentionally absent.
        int common=31;
        for (int j=0;j<8;j++) {
            double x=box.x+((j&1)==0?-box.u:box.u);
            double y=box.y+((j&2)==0?-box.v:box.v);
            double z=box.z+((j&4)==0?-box.w:box.w);
            double X=m.m00()*x+m.m10()*y+m.m20()*z+m.m30();
            double Y=m.m01()*x+m.m11()*y+m.m21()*z+m.m31();
            double W=m.m03()*x+m.m13()*y+m.m23()*z+m.m33();
            common&=(X< -W?1:0)|(X>W?2:0)|(Y< -W?4:0)|(Y>W?8:0)|(W<0?16:0);
        }
        if (common==0) throw new AssertionError("Rejected box crosses the viewing frustum");
    }

    private static Matrix4f look(float fov,float x,float y,float z,float tx,float ty,float tz) {
        Matrix4f proj=new Matrix4f();
        if (fov>0) proj.setPerspective((float)Math.toRadians(fov),16f/9,.05f,256);
        else proj.setOrtho(-96,96,-96,96,-256,256);
        return proj.lookAt(x,y,z,tx,ty,tz,0,1,0);
    }
    private static final Matrix4f[] VIEWS={
        look(48,150,-510,3300,0,-305,610),
        look(32,-1210,-277,1148,-374,-287,886),
        look(31,940,-356,1620,350,-270,876),
        look(57,-946.2f,-329.9f,248.5f,-948.5f,-333.6f,245.5f),
        look(57,-948.4f,-332.02f,245.6f,-948.1f,-334.9f,244.5f),
        look(64,2,-575,996,45,-600,958),
        look(64,2,-575,996,-127,-522,1120),
        look(67,0,5,0,0,8,-35),
        look(0,0,1110,1582,0,2,7),
        look(0,-3470,830,-380,0,0,0)
    };
    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var data=new StormExactData(rig);
        System.out.printf("build count=%d ms=%d+%d%n",data.pages,data.indexMs,data.packMs);
        int n=VIEWS.length;
        long[] before=new long[n],after=new long[n];
        long scanned=0,rejected=0;
        var point=new Vector3f();
        float[] controls=new float[48*16];
        var frames=new java.util.ArrayList<StormFrame>();
        frames.add(data.rest);
        for (int j=0;j<2;j++) {
            var cue=new StormScore.Cue(StormScore.Beat.BITE,834,j*2,6,9,2,824);
            for (double t:new double[]{889,947}) frames.add(rig.frame(StormScore.sample(t,cue)));
        }
        frames.add(rig.frame(StormScore.sample(39,StormScore.idle())));
        frames.add(rig.frame(StormScore.sample(495,new StormScore.Cue(StormScore.Beat.SWEEP,443,2,6,9,2,430))));
        frames.add(rig.frame(StormScore.sample(132,new StormScore.Cue(StormScore.Beat.HURT,100,2,-12,8,2,387))));
        // The middle mandible can have interior extrema along height AND depth.
        // Re-run the exact packed corners over a complete central bite, including both joins.
        int all=frames.size();
        var bite=new StormScore.Cue(StormScore.Beat.BITE,834,1,6,9,2,824);
        double low=1,high=0;
        for (int i=0;i<=StormScore.duration(StormScore.Beat.BITE);i++) {
            var pose=StormScore.sample(bite.start()+i,bite);
            low=Math.min(low,pose.head(1).gape());
            high=Math.max(high,pose.head(1).gape());
            frames.add(rig.frame(pose));
        }
        long middle=0;
        for (int index=0;index<frames.size();index++) {
            var frame=frames.get(index);
            boolean central=index>=all;
            long t=System.nanoTime();
            for (var batch:data.batches) if (batch.family>0 && (!central || batch.family==12)) for (var span:batch.spans) span.tight.update(frame);
            double ms=(System.nanoTime()-t)*1e-6;
            for (var batch:data.batches) {
                int[] w=batch.words;
                int family=batch.family;
                if (central && family!=12) continue;
                if (family>0) frame.palette(family,controls);
                for (var span:batch.spans) {
                    var ref=span.tight;
                    int count=span.end-span.first;
                    boolean dropped=false;
                    for (int v=0;v<n;v++) {
                        var clip=VIEWS[v];
                        if (family==0) {
                            if (span.visible(frame,clip)) {before[v]+=count;after[v]+=count;}
                            continue;
                        }
                        if (!span.reach.visible(frame,family,clip)) continue;
                        if (!central) before[v]+=count;
                        if (span.visible(frame,clip)) { if (!central) after[v]+=count; }
                        else {
                            commonPlane(ref,clip);
                            dropped=true;
                        }
                    }
                    if (family==0) continue;
                    if (!ref.update(frame) && count>0) throw new AssertionError("invalid box "+family);
                    if (dropped && !central) rejected+=4L*count;
                    for (int s=7*span.first;s<7*span.end;s+=7) {
                        int xy=w[s],p=w[s+1],axis=(p>>>25)&3,norm=(p>>>27)&1;
                        int x=(xy&8191)-4096,y=(xy>>>13&8191)-4096,z=(p&8191)-4096;
                        int u=(axis+2-norm)%3;
                        for (int j=0;j<4;j++) {
                            int i=(j==1||j==2)?(p>>>13&63)+1:0,k=j>=2?(p>>>19&63)+1:0;
                            point.set(x+(axis==0?norm:u==0?i:k),y+(axis==1?norm:u==1?i:k),z+(axis==2?norm:u==2?i:k));
                            int slot=w[s+2]>>>(8+6*j)&63;
                            StormStockSkin.deform(controls,slot*16,Float.intBitsToFloat(w[s+3+j]),point);
                            if (!(Math.abs(point.x-ref.x)<=ref.u && Math.abs(point.y-ref.y)<=ref.v && Math.abs(point.z-ref.z)<=ref.w)) {
                                throw new AssertionError("out "+span.family+" "+point+" center "+ref.x+","+ref.y+","+ref.z+" extent "+ref.u+","+ref.v+","+ref.w);
                            }
                            if (central) middle++;
                            else scanned++;
                        }
                    }
                }
            }
            if (!central) System.out.printf("TIGHT updateMs=%.3f sampled=%d rejected=%d%n",ms,scanned,rejected);
        }
        System.out.printf("MIDDLE frames=%d packedCorners=%d gape=%.5f..%.5f%n",frames.size()-all,middle,low,high);
        if (high-low<.40 || middle==0) throw new AssertionError("Missing centre bite");
        if (scanned==0 || rejected==0 || rejected>scanned)
            throw new AssertionError("No dynamic rejection measured");
        for (int v=0;v<n;v++) System.out.printf("view=%d %d -> %d (-%.2f%%)%n",v,before[v]/all,after[v]/all,before[v]>0?100.-100.*after[v]/before[v]:0);
    }
}
