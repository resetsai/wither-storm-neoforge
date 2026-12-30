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
import org.joml.Vector4f;

/** Offline check against the actual authoring chart. Optional second argument exports the GPU input. */
public final class StormLightBench {
    private static void stockDepth() {
        double max=0;
        int n=0;
        for (float far:new float[]{32,96,160,256,512,1024,4096}) {
            var m=new Matrix4f().perspective(1.05f,1.66f,.05f,far);
            float a=1+m.m22(),b=m.m32(),split=.50f*b/a;
            float prevExpected=-2f,prevZ=-2f;
            for (float w=.05f;w<18000;w*=1.001f) {
                var v=StormDepth.project(m,new Vector3f(-w*.124f,w*.96f,-w));
                float expected=w>split ? StormDepth.farNdc(a,b,split,w) : b/w-m.m22();
                var clip=new Vector4f(v,1f).mul(m);
                float ndcZ=clip.z/clip.w;
                float ndcX=clip.x/clip.w;
                require(expected>=prevExpected && expected<1f,"远景对数深度公式出现非单调或远平面裁切");
                require(ndcZ<1f && ndcZ>=prevZ-Math.ulp(prevZ),"远景透视除法深度发生裁切或超出 1 ULP 舍入上界");
                prevExpected=expected;
                prevZ=ndcZ;
                max=Math.max(max,Math.max(Math.abs(ndcZ-expected),Math.abs(ndcX+m.m00()*.124f)));
                n++;
            }
        }
        require(max<1e-6,"标准路径与自研远景深度路径偏差超出 1e-6 上限");
        System.out.printf(Locale.ROOT,"STORM_DEPTH n=%d maxNdcError=%.9f%n",n,max);
    }

    private static final class Probe implements StormLightRings.Sink {
        int count;
        long hash;

        @Override public void vertex(float x,float y,float z,int color) {
            require(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z),"Invalid fallback vertex");
            hash=hash*31+color;
            count++;
        }
    }
    private static void stockMesh(StormRig rig) {
        var probe=new Probe();
        var rings=new StormLightRings();
        var camera=new Matrix4f().rotateX(-.293f).rotateY(1.71f);
        var perspective=new Matrix4f().perspective(1.05f,1.66f,.05f,160);
        var frame=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var beams=new StormLightShape[3];
        for (int i=0;i<3;i++)
            beams[i]=StormLightShape.sample(frame,i,4200,i==1,1,camera,393,-185,144,i==1);
        for (int i=0;i<900;i++) for (var b:beams) rings.draw(b,perspective,5200,probe);
        long t=System.nanoTime();
        probe.count=0;
        for (int i=0;i<1000;i++) for (var b:beams) rings.draw(b,perspective,5200,probe);
        double ms=(System.nanoTime()-t)*1e-9;
        require(probe.count<=1000*(3*StormLightRings.MAX_VERTICES) && probe.count>18000000,"Unexpected fallback vertex count");
        System.out.printf(Locale.ROOT,"STORM_RINGS vertices=%d bytes=%d hash=%x geometryMs=%.4f%n",
                probe.count/1000,probe.count/1000*16,probe.hash,ms);
    }

    private static double startError,endError;
    private static int checked,off;
    private static void transmission(StormRig rig) {
        double worst=0;
        for (int i=0;i<=255;i++) for (int j=0;j<=91;j++) {
            float a=i/255f,bias=j/100f;
            float near=StormHeart.opacity(a,-bias),far=StormHeart.opacity(a,bias);
            require(near>=0 && near<=a && a<=far && far<=1,"Invalid near/far optical split");
            worst=Math.max(worst,Math.abs((1-near)*(1-far)-(1-a)*(1-a)));
        }
        require(worst<2.e-7,"Total through-light changed");
        var frame=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var heart=new StormHeart();
        var beam=StormLightShape.sample(frame,1,4200,false,1,new Matrix4f(),0,0,0,true);
        double total=-1;
        for (int distance:new int[]{350,60,-60}) {
            beam.modelView().identity().translate(distance,0,-110);
            var points=new java.util.TreeMap<Float,Integer>();
            heart.draw(beam,new Matrix4f(),4200,(x,y,z,rgba)->{
                if (Math.abs(z-28.6f)<.001f && Math.abs(y)<.001f) points.put(x,rgba>>>24);
            });
            require(points.size()==2*StormHeart.SHELLS,"Missing ring or duplicated optical sample");
            double near=1,far=1;
            for (var e:points.entrySet()) {
                double transmission=1-e.getValue()/255.;
                if (Math.abs(e.getKey())<Math.abs(distance)) near*=transmission;
                else far*=transmission;
            }
            if (distance==350) {
                total=near*far;
                require(Math.abs(near-far)<1.e-8 && near<.05,"Distant profile changed");
            } else require(near>.6 && Math.abs(near*far-total)<.001,
                    "Close actor unreadable or clear core depleted");
            System.out.printf(Locale.ROOT,"STORM_TRANSMISSION x=%d near=%.6f through=%.7f maxPairError=%.9g%n",
                    distance,near,near*far,worst);
        }
        for (boolean contact:new boolean[]{false,true}) for (int size:new int[]{1,8,32}) {
            if (!contact && size==1) continue;
            var other=StormLightShape.sample(frame,1,124,contact,size,new Matrix4f(),0,0,0,true);
            other.modelView().identity().translate(60,0,-110);
            var values=new java.util.TreeMap<Float,Integer>();
            heart.draw(other,new Matrix4f(),4200,(x,y,z,rgba)->{
                if (Math.abs(z-28.6f)<.001f && Math.abs(y)<.001f) values.put(x,rgba>>>24);
            });
            require(values.size()==2*StormHeart.SHELLS,"Incomplete contact or preview core");
            var alphas=values.values().toArray(Integer[]::new);
            for (int i=0;i<StormHeart.SHELLS;i++)
                require(alphas[i].equals(alphas[alphas.length-1-i]),"Biased a paid or scaled beam");
        }
    }

    private static void narrow(StormRig rig) {
        transmission(rig);
        var heart=new StormHeart();
        var p=new Matrix4f().perspective(.85f,1.77f,.05f,96);
        var probe=new Probe();
        var frame=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var beams=new StormLightShape[3];
        for (int i=0;i<3;i++) {
            var b=StormLightShape.sample(frame,i,4200,i==1,1,new Matrix4f(),0,0,0,i==1);
            beams[i]=b;
            b.modelView().identity().translate(20,30,-2200);
            probe.count=0;
            heart.draw(b,p,5200,probe);
            require(probe.count<=StormHeart.MAX_VERTICES && probe.count>0 && probe.count%4==0,"Core geometry budget");
            b.modelView().identity().translate(0,0,-300);
            final int[] brightest={0};
            heart.draw(b,p,5200,(x,y,z,rgba)->brightest[0]=Math.max(brightest[0],rgba>>>24));
            require(brightest[0]<10,"Axial view blown out");
            b.modelView().identity().translate(170,30,-2200);
        }
        for (int i=0;i<600;i++) for (var b:beams) heart.draw(b,p,5200,probe);
        long start=System.nanoTime();
        probe.count=0;
        for (int i=0;i<1000;i++) for (var b:beams) heart.draw(b,p,5200,probe);
        double ms=(System.nanoTime()-start)*1e-9;
        System.out.printf(Locale.ROOT,"STORM_HEART vertices=%d bytes=%d hash=%x geometryMs=%.4f%n",
                probe.count/1000,probe.count/1000*16,probe.hash,ms);
    }

    // Track the two centre vertices of every tapered stroke in the actual
    // stock path. A wrapped stroke may travel outward only while invisible.
    private static void streams(StormRig rig) {
        var shell=new StormLightRings();
        var p=new Matrix4f();
        var f=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var beam=StormLightShape.sample(f,1,5200,false,1,p,0,0,0,false);
        var vertices=new float[StormLightRings.MAX_VERTICES];
        var alpha=new int[vertices.length];
        var cursor=new int[1];
        var previous=new float[StormLightRings.FIBRES];
        var prior=new int[StormLightRings.FIBRES];
        int moving=0,wrapped=0;
        for (int tick=0;tick<=320;tick++) {
            cursor[0]=0;
            var pulse=new StormLightShape(p,5200,beam.aperture(),beam.spread(),false,beam.power(),
                    (float)(tick*Math.PI/160),beam.turns(),0,beam.mouth());
            shell.draw(pulse,p,5200,(x,y,z,rgba)->{
                vertices[cursor[0]]=z;
                alpha[cursor[0]++]=rgba>>>24;
            });
            for (int i=0;i<previous.length;i++) {
                int start=cursor[0]-8*(previous.length-i);
                float mid=vertices[start+2];
                int level=alpha[start+2];
                require(mid>=0 && mid<=5200 && alpha[start]==0 && alpha[start+7]==0,"Invalid stroke");
                if (tick>0 && mid>previous[i]) {
                    require(level<=4 && prior[i]<=4,"Visible wrap");
                    wrapped++;
                } else if (tick>0 && level>5 && prior[i]>5) {
                    require(mid<previous[i],"Outward stroke");
                    moving++;
                }
                previous[i]=mid;
                prior[i]=level;
            }
        }
        require(moving>23000 && wrapped>=158 && wrapped<=160,"Incomplete flow cycle");
        System.out.printf("STORM_INFLOW activeSteps=%d invisibleWraps=%d%n",moving,wrapped);
    }

    private static void clipped(StormRig rig) {
        var shell=new StormLightRings();
        var core=new StormHeart();
        var p=new Matrix4f();
        var frame=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var beam=StormLightShape.sample(frame,1,5200,false,1,p,0,0,0,false);
        beam.modelView().identity();
        shell.ends=new float[StormLightRings.SIDES*5+1];
        core.ends=new float[StormHeart.SIDES*StormHeart.SHELLS];
        for (int pass=0;pass<3;pass++) {
            java.util.Arrays.fill(shell.ends,.011f);
            java.util.Arrays.fill(core.ends,.011f);
            if (pass==1) {
                shell.ends[0]=1;
                core.ends[0]=1;
            } else if (pass==2) {
                java.util.Arrays.fill(shell.ends,1);
                java.util.Arrays.fill(core.ends,1);
            }
            int[] beyond=new int[2];
            float[] far=new float[2];
            shell.draw(beam,p,5200,(x,y,z,rgba)->{
                if (z>60.1) beyond[0]++;
                far[0]=Math.max(z,far[0]);
            });
            core.draw(beam,p,5200,(x,y,z,rgba)->{
                if (z>60.1) beyond[1]++;
                far[1]=Math.max(z,far[1]);
            });
            for (int j=0;j<2;j++) {
                require((pass==0)==(beyond[j]==0),"Full and partial occlusion");
                require(pass==1?beyond[j]<200:pass!=2 || beyond[j]>1000,"Rail isolation");
            }
            System.out.printf("STORM_RAIL pass=%d shell=%d core=%d max=%.1f,%.1f%n",
                    pass,beyond[0],beyond[1],far[0],far[1]);
        }
    }

    private static void frustum(StormRig rig) {
        var random=new java.util.Random(24071);
        var rings=new StormLightRings();
        var frame=rig.frame(sample(91,new Cue(Beat.PULL,0,1,1,-7,-1,125)));
        var p=new Matrix4f().perspective(1.05f,1.66f,.05f,160);
        int rejected=0,n=1200;
        var count=new int[1];
        StormLightRings.Sink invisible=(x,y,z,rgba)->{
            require(-z<Math.max(Math.abs(x*p.m00()),Math.abs(y*p.m11())),"False cull");
            count[0]++;
        };
        for (int i=0;i<n;i++) {
            var camera=new Matrix4f().rotateX(random.nextFloat()*6).rotateY(random.nextFloat()*6);
            int k=1<<(i%8);
            float scale=i%3==0?7:1700;
            var l=StormLightShape.sample(frame,i%3,1300./k,true,k,camera,scale*random.nextGaussian(),
                    scale*random.nextGaussian(),scale*random.nextGaussian(),true);
            if (!l.visible(p,5200f/k)) {
                ++rejected;
                rings.draw(l,p,5200f/k,invisible);
            }
            l.modelView().identity().translate(0,0,-2600f/k);
            require(l.visible(p,5200f/k),"Eye behind camera while standing inside beam");
        }
        require(rejected>n/3,"Expected some off-camera beams");
        System.out.printf("STORM_FRUSTUM n=%d rejected=%d validatedVertices=%d%n",n,rejected,count[0]);
    }


    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static void inspect(StormFrame frame,int head,int scale,double length,boolean contact) {
        var camera=new Matrix4f().rotateX(-.293f).rotateY(1.71f);
        var offset=new Vector3d(393.1234,-185.25,143.82);
        var state=frame.action()==null ? null:frame.action().head(head);
        boolean surge=state!=null && state.power()>0;
        var light=StormLightShape.sample(frame,head,length,contact&&surge,scale,camera,offset.x,offset.y,offset.z,surge);
        if (state==null || state.charge()<=0 || length<=0 || length>6144) {
            require(light==null,"Inactive or invalid beam");
            off++;
            return;
        }
        require(light!=null && light.contact()==(contact&&surge)
                && Math.abs(light.boost()-state.power())<1.e-6
                && light.power()>0 && light.power()<=1,"Gate mismatch");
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
        var rig=new StormRig(StormDesign.from(Path.of(args.length==0?"models/storm-v1/data":args[0])));
        int vertices=0;
        for (int h=0;h<3;h++) {
            var m=StormMouth.of(rig,h);
            var n=StormLightShape.vertices(m);
            System.out.printf("STORM_APERTURE head=%d radii=%s count=%s spans=%d vertices=%d%n",
                h,java.util.Arrays.toString(m.radii),java.util.Arrays.toString(m.count),m.patches.size(),n);
            var data=ByteBuffer.allocate(n*20).order(ByteOrder.nativeOrder());
            StormLightShape.bake(m,(x,y,z,layer,radius)->{
                require(layer>=0 && layer<=10 && Math.abs(z)<=1.01 && radius>0,"Invalid topology");
                data.putFloat(x).putFloat(y).putFloat(z).putFloat(layer).putFloat(radius);
            });
            require(!data.hasRemaining(),"Vertex count");
            if (h==1 && args.length>1) Files.write(Path.of(args[1]),data.array());
            vertices+=n;
        }
        stockDepth();
        stockMesh(rig);
        narrow(rig);
        streams(rig);
        clipped(rig);
        frustum(rig);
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
            for (int i=0;i<3;i++) {
                var shot=rig.frame(interrupt(hurt.start()+23,cue,hurt));
                require((shot.action().head(i).charge()==0)==(i==h),"Eye damage isolation");
                inspect(shot,i,1,5200,false);
            }
        }
        require(checked>1000 && startError<.001 && endError<.004,"Optical alignment");
        System.out.printf(Locale.ROOT,"STORM_LIGHT vertices=%d bytes=%d active=%d off=%d start=%.7f end=%.7f%n",
                vertices,vertices*20,checked,off,startError,endError);
    }
}
