package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Short-lived, depth-tested display of accepted positions. No entity is added to a world. */
final class StormShotView implements AutoCloseable,StormShotShape.Sink {
    private static final StormShotTrack shots=new StormShotTrack();
    private static StormShotView active;
    private static boolean failed;
    private final ByteBufferBuilder scratch=new ByteBufferBuilder(192*1024);
    private final VertexBuffer stream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private final Matrix4f identity=new Matrix4f();
    private final Vector3f point=new Vector3f();
    private final StormShotTrack.Sample[] samples=new StormShotTrack.Sample[3];
    private Matrix4f matrix,projection;
    private BufferBuilder out;
    private Vec3 offset,right,up,forward,camera;
    private double scale;

    private StormShotView() {}

    static void offer(StormShotPacket packet,long tick) { shots.accept(packet,tick); }

    static void release() {
        var old=active;
        active=null;
        if (old!=null) {
            if (RenderSystem.isOnRenderThread()) old.close();
            else RenderSystem.recordRenderCall(old::close);
        }
    }

    static void clear() {
        shots.reset();
        failed=false;
        release();
    }

    @Override public void close() {
        stream.close();
        scratch.close();
    }

    private void begin() {
        out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
    }

    private void draw() {
        var data=out.build();
        out=null;
        if (data==null) return;
        stream.bind();
        stream.upload(data);
        stream.drawWithShader(identity,projection,GameRenderer.getPositionColorShader());
    }

    private void emit(double x,double y,double z,int color) {
        point.set((float)x,(float)y,(float)z);
        StormDepth.project(projection,matrix.transformPosition(point));
        out.addVertex(point.x,point.y,point.z).setColor(color);
    }

    @Override public void vertex(double x,double y,double z,int color) {
        emit(offset.x+(x*right.x+y*up.x+z*forward.x)*scale,
             offset.y+(x*right.y+y*up.y+z*forward.y)*scale,
             offset.z+(x*right.z+y*up.z+z*forward.z)*scale,color);
    }

    private static final Vec3 Y=new Vec3(0,1,0),Z=new Vec3(0,0,1);

    // Keep every hard corner inside the axis-aligned swept cube. Flight and
    // plume remain continuous even when the intended direction is diagonal.
    private void head(StormShotTrack.Sample b) {
        var d=b.velocity();
        double x=Math.abs(d.x),y=Math.abs(d.y),z=Math.abs(d.z);
        forward=x>y && x>z?new Vec3(Math.signum(d.x),0,0):
                y>z?new Vec3(0,Math.signum(d.y),0):new Vec3(0,0,d.z<0?-1:1);
        right=(forward.y==0?Y:Z).cross(forward);
        up=forward.cross(right);
        offset=b.center().subtract(camera);
        scale=b.radius()/8.;
        StormShotShape.emit(this,.55+.45*Math.sin(b.age()*2.2));
    }

    private static int tint(int rgb,double alpha) {
        return rgb|((int)Math.clamp(alpha*255,0,255)<<24);
    }

    private void corner(Vec3 a,Vec3 u,Vec3 v,double dx,double dy,int color) {
        emit(a.x+dx*u.x+dy*v.x,a.y+dx*u.y+dy*v.y,a.z+dx*u.z+dy*v.z,color);
    }

    // Four non-coplanar sides, with the brighter end facing the projectile.
    private void taper(Vec3 a,Vec3 b,Vec3 u,Vec3 v,double base,double tip,int first,int last) {
        for (int j=0;j<4;j++) {
            double x=(j==0 || j==3)?1:-1,y=j<2?1:-1;
            corner(a,u,v,x*base,y*base,first);
            corner(a,u,v,-y*base,x*base,first);
            corner(b,u,v,-y*tip,x*tip,last);
            corner(b,u,v,x*tip,y*tip,last);
        }
    }

    private static double hash(long n) {
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        return ((n^(n>>>31))>>>11)*0x1.0p-53;
    }

    private void flame(StormShotTrack.Sample b) {
        Vec3 d=b.velocity().normalize();
        if (d.lengthSqr()<.9) return;
        Vec3 u=(Math.abs(d.y)>.94?Z:Y).cross(d).normalize(),v=d.cross(u);
        double r=b.radius(),clock=b.age()+b.after();
        long seed=b.id().getLeastSignificantBits();
        var center=b.center().subtract(camera);
        double length=Math.min(b.travelled(),r*10.5),fade=Math.max(0,1-b.after()*.23);
        if (length>r*.8 && fade>0) {
            for (int j=0;j<18;j++) {
                double angle=j*2.39996323+.06*Math.sin(clock*.85+j);
                double shell=j<4?.27:j<10?.63:.90, width=j<4?.32:j<10?.27:.22;
                Vec3 l=u.scale(Math.cos(angle)).add(v.scale(Math.sin(angle)));
                double f=hash(seed+47*j);
                double size=length*(1.-shell*.43)*(.82+.16*Math.sin(clock*(1.+f)+3.6*j));
                Vec3 a=center.add(l.scale(r*shell)).subtract(d.scale(r*.51));
                Vec3 m=center.add(l.scale(r*(shell+.24))).subtract(d.scale(size*.55));
                Vec3 c=center.add(l.scale(r*(shell*.66+.18*Math.sin(clock+j)))).subtract(d.scale(size));
                int white=tint(j<4?0xfff1a2:j<10?0xffbd3d:0xff7c1c,fade*(1-shell*.38));
                int orange=tint(j<4?0xffb629:j<10?0xff7214:0xd43b13,fade*(.89-shell*.51));
                taper(m,c,u,v,width*r,.008*r,orange,tint(0x891627,0));
                taper(a,m,u,v,width*r*.91,width*r,white,orange);
            }
            for (int j=0;j<41;j++) {
                double cycle=clock*(.11+.086*hash(seed+3*j))+hash(seed-5*j);
                double f=cycle-Math.floor(cycle),angle=6.28*hash((long)Math.floor(cycle)+seed+771*j);
                double radius=r*(.83+f*(.57+hash(seed-82*j)));
                var start=center.add(u.scale(radius*Math.cos(angle))).add(v.scale(radius*Math.sin(angle))).subtract(d.scale(f*length));
                double tail=Math.min(.75*r,length*(1-f));
                taper(start,start.subtract(d.scale(tail)),u,v,r*(1-f)*.082,.013*r,tint(0xffde55,fade*(1-f)),tint(0xff6617,0));
            }
        }
        if (b.hit()!=null) impact(b,d,u,v,seed);
    }
    // Impact sparks are cosmetic and stay on the incoming side. Terrain changes
    // and any real explosion are provided separately by the server.
    private void impact(StormShotTrack.Sample b,Vec3 d,Vec3 u,Vec3 v,long seed) {
        double f=Math.clamp(b.after()/7.,0.,1.),r=b.radius();
        var contact=b.hit().subtract(camera);
        for (int j=0;j<39;j++) {
            double theta=j*2.39996323;
            double radius=r*(.52+1.9*hash(seed+18*j))*(1-(1-f)*(1-f));
            var step=u.scale(Math.cos(theta)).add(v.scale(Math.sin(theta))).subtract(d.scale(.15+.81*hash(seed+j)));
            var target=contact.add(step.scale(radius)).subtract(0,r*f*f*.86,0);
            var prior=target.subtract(step.scale(r*(.18+.31*hash(seed-17*j))));
            taper(target,prior,u,v,r*(1-f)*.12,.01*r,tint(0xffdf6c,1-f),tint(0xff5720,0));
        }
    }

    static void render(RenderLevelStageEvent event,long tick) {
        if (failed || StormPipeline.shadow() || GameRenderer.getPositionColorShader()==null) return;
        double now=tick+event.getPartialTick().getGameTimeDeltaPartialTick(false);
        boolean any=false;
        for (int i=0;i<3;i++) {
            var sample=shots.sample(i,now);
            if (sample!=null && active==null) active=new StormShotView();
            if (active!=null) active.samples[i]=sample;
            any|=sample!=null;
        }
        if (!any) { release(); return; }
        try {
            active.camera=event.getCamera().getPosition();
            active.projection=event.getProjectionMatrix();
            active.matrix=event.getModelViewMatrix();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            active.begin();
            for (var b:active.samples) if (b!=null && b.hit()==null) active.head(b);
            active.draw();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            active.begin();
            for (var b:active.samples) if (b!=null) active.flame(b);
            active.draw();
        } catch (RuntimeException error) {
            failed=true;
            release();
            LogUtils.getLogger().warn("Storm projectile display paused until reset",error);
        } finally {
            VertexBuffer.unbind();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
        }
    }
}
