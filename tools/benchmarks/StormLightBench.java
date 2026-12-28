package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Offline check against the actual authoring chart. Optional second argument exports the GPU input. */
public final class StormLightBench {
    private static double startError,endError;
    private static int checked,off;

    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static void inspect(StormFrame frame,int head,int scale,double length,boolean contact) {
        var camera=new Matrix4f().rotateX(-.293f).rotateY(1.71f);
        var offset=new Vector3d(393.1234,-185.25,143.82);
        var light=StormLightShape.sample(frame,head,length,contact,scale,camera,offset.x,offset.y,offset.z);
        double power=frame.action()==null ? 0 : frame.action().head(head).power();
        if (power<=0 || length<=0 || length>6144) {
            require(light==null,"Inactive or invalid beam");
            off++;
            return;
        }
        require(light!=null && light.contact()==contact && Math.abs(light.power()-power)<1.e-6,"Gate mismatch");
        require(light.length()==(float)length && light.aperture()>0 && light.spread()>0,"Invalid envelope");
        var expected=frame.eye(head).div(scale).add(offset);
        var actual=light.modelView().transformPosition(new Vector3f());
        startError=Math.max(startError,actual.distance(camera.transformPosition(expected.get(new Vector3f()))));
        var end=expected.fma(length,frame.forward(head));
        var last=light.modelView().transformPosition(new Vector3f(0,0,(float)length));
        endError=Math.max(endError,last.distance(camera.transformPosition(end.get(new Vector3f()))));
        checked++;
    }

    public static void main(String[] args) throws Exception {
        var data=ByteBuffer.allocate(StormLightShape.VERTICES*20).order(ByteOrder.nativeOrder());
        StormLightShape.bake((x,y,t,layer,radius)->{
            require(layer>=0 && layer<=6 && t>=0 && t<=1 && radius>0,"Invalid topology");
            if (layer<5) require(Math.abs(x*x+y*y-1)<1.e-5,"Open rail");
            data.putFloat(x).putFloat(y).putFloat(t).putFloat(layer).putFloat(radius);
        });
        require(!data.hasRemaining(),"Vertex count");
        if (args.length>1) Files.write(Path.of(args[1]),data.array());
        var rig=new StormRig(StormDesign.from(Path.of(args.length==0?"models/storm-v1/data":args[0])));
        inspect(rig.rest(),1,1,1,true);
        for (int h=0;h<3;h++) for (var beat:new Beat[]{Beat.PULL,Beat.SWEEP}) {
            var cue=new Cue(beat,3_200_000_229L,h,h==2?-12:16,-7,-1,125);
            for (double t=0;t<=duration(beat);t+=.5) {
                var f=rig.frame(sample(cue.start()+t,cue));
                for (int d:new int[]{1,24,32,128})
                    for (double reach:new double[]{.03125,44,768,6144}) inspect(f,h,d,reach,t%1==0);
                inspect(f,(h+1)%3,1,160,true);
            }
            var active=rig.frame(sample(cue.start()+98,cue));
            inspect(active,h,1,6145,true);
            inspect(active,h,1,0,false);
            var hurt=new Cue(Beat.HURT,cue.start()+98,h,0,0,h*2+10,1);
            inspect(rig.frame(interrupt(hurt.start(),cue,hurt)),h,1,144,true);
        }
        require(checked>1000 && startError<.001 && endError<.004,"Optical alignment");
        System.out.printf(Locale.ROOT,"STORM_LIGHT vertices=%d bytes=%d active=%d off=%d start=%.7f end=%.7f%n",
                StormLightShape.VERTICES,data.capacity(),checked,off,startError,endError);
    }
}
