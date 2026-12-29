package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/** Short-lived, depth-tested display of accepted positions. No entity is added to a world. */
final class StormShotView implements AutoCloseable,StormShotShape.Sink {
    // Resource location used by WitherSkullRenderer.getTextureLocation for an ordinary shot.
    // Always resolve via Minecraft, including the player's selected pack and reloads.
    static final ResourceLocation SHOT=ResourceLocation.withDefaultNamespace("textures/entity/wither/wither.png");
    private static final StormShotTrack shots=new StormShotTrack();
    private static StormShotView active;
    private static final boolean ALLOW_LAYER=!Boolean.getBoolean("witherstorm.noShotLayer");
    private static boolean failed,layerFailed,reported;
    private MouthLayer layer;
    private final ByteBufferBuilder scratch=new ByteBufferBuilder(192*1024);
    private final VertexBuffer stream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private final Matrix4f identity=new Matrix4f();
    private final Vector3f point=new Vector3f(),eye=new Vector3f();
    private Boolean hasTexture;
    private final StormShotTrack.Sample[] samples=new StormShotTrack.Sample[3];
    private Matrix4f matrix,projection;
    private BufferBuilder out;
    private Vec3 offset,right,up,forward,camera;
    private double scale;
    private boolean textured;
    private int depthRange=1;
    private final int[] bands=new int[samples.length];
    private final double[] savedRange=new double[2];
    private final Matrix4f workingProjection=new Matrix4f();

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
        reload();
    }

    // A client resource reload invalidates buffers, not the server's flight.
    static void reload() {
        failed=layerFailed=reported=false;
        release();
    }

    @Override public void close() {
        if (layer!=null) layer.close();
        stream.close();
        scratch.close();
    }

    private void begin() {
        out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,
                textured?DefaultVertexFormat.POSITION_TEX_COLOR:DefaultVertexFormat.POSITION_COLOR);
    }

    private void draw() {
        var data=out.build();
        out=null;
        if (data==null) return;
        stream.bind();
        stream.upload(data);
        stream.drawWithShader(identity,depthRange==1?projection:workingProjection,
                textured?GameRenderer.getPositionTexColorShader():GameRenderer.getPositionColorShader());
    }

    private void project(double x,double y,double z) {
        point.set((float)x,(float)y,(float)z);
        StormDepth.project(projection,matrix.transformPosition(point));
    }

    private void emit(double x,double y,double z,int color) {
        project(x,y,z);
        out.addVertex(point.x,point.y,point.z).setColor(color);
    }

    private void local(double x,double y,double z) {
        project(offset.x+(x*right.x+y*up.x+z*forward.x)*scale,
                offset.y+(x*right.y+y*up.y+z*forward.y)*scale,
                offset.z+(x*right.z+y*up.z+z*forward.z)*scale);
    }

    @Override public void vertex(double x,double y,double z,int color) {
        local(x,y,z);
        var v=out.addVertex(point.x,point.y,point.z);
        if (textured) v.setUv(StormShotShape.u(x),StormShotShape.v(y));
        // The texture pass has no entity lighting. Neutral gain for the vanilla front view (daylight).
        v.setColor(textured?0xffbababa:color);
    }

    private static final Vec3 Y=new Vec3(0,1,0),Z=new Vec3(0,0,1);

    // Keep every hard corner inside the axis-aligned swept cube. Flight and
    // plume remain continuous even when the intended direction is diagonal.
    private void orient(StormShotTrack.Sample b) {
        var d=b.velocity();
        double x=Math.abs(d.x),y=Math.abs(d.y),z=Math.abs(d.z);
        forward=x>y && x>z?new Vec3(Math.signum(d.x),0,0):
                y>z?new Vec3(0,Math.signum(d.y),0):new Vec3(0,0,d.z<0?-1:1);
        right=(forward.y==0?Y:Z).cross(forward);
        up=forward.cross(right);
        offset=b.center().subtract(camera);
        scale=b.radius()/8.;
    }

    private int faces(double radius) {
        double x=eye.x-offset.x,y=eye.y-offset.y,z=eye.z-offset.z;
        return StormShotShape.visible(x*right.x+y*right.y+z*right.z,x*up.x+y*up.y+z*up.z,
                x*forward.x+y*forward.y+z*forward.z,radius);
    }

    // A pack can treat game entities and POSITION_TEX_COLOR very differently.
    // Share the ordinary skull material, but never its entity or its dimensions.
    private final class MouthLayer implements AutoCloseable,StormShotShape.Sink {
        private final RenderType layer=RenderType.entityTranslucent(SHOT);
        private final Vector3f normal=new Vector3f();
        private final BlockPos.MutableBlockPos cell=new BlockPos.MutableBlockPos();
        private final ByteBufferBuilder vertices=new ByteBufferBuilder(16*4*3*64);
        private final VertexBuffer buffer=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        private BufferBuilder builder;
        private int light;

        private int lighting(Vec3 center) {
            // WitherSkullRenderer supplies block light 15 and samples the local sky.
            // Distant shots can be outside the loaded world. Never request a column.
            var world=Minecraft.getInstance().level;
            if (world==null || !world.dimensionType().hasSkyLight()) return LightTexture.pack(15,0);
            cell.set(center.x,center.y,center.z);
            if (cell.getY()<world.getMinBuildHeight()) return LightTexture.pack(15,0);
            if (cell.getY()>=world.getMaxBuildHeight() ||
                    world.getChunkSource().getChunkNow(cell.getX()>>4,cell.getZ()>>4)==null ||
                    !world.getLightEngine().lightOnInSection(SectionPos.of(cell))) return LightTexture.FULL_BRIGHT;
            return LightTexture.pack(15,world.getBrightness(LightLayer.SKY,cell));
        }

        @Override public void vertex(double x,double y,double z,int color) {
            local(x,y,z);
            builder.addVertex(point.x,point.y,point.z,-1,StormShotShape.u(x),StormShotShape.v(y),
                    OverlayTexture.NO_OVERLAY,light,normal.x,normal.y,normal.z);
        }

        void render() {
            builder=new BufferBuilder(vertices,VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
            for (int i=0;i<samples.length;i++) if (bands[i]==depthRange) {
                orient(samples[i]);
                matrix.transformDirection(normal.set((float)forward.x,(float)forward.y,(float)forward.z)).normalize();
                light=lighting(samples[i].center());
                StormShotShape.emit(this,true);
            }
            var data=builder.buildOrThrow();
            builder=null;
            StormMaterialPass.draw(layer,buffer,data,depthRange==1?projection:workingProjection);
        }

        @Override public void close() {
            buffer.close();
            vertices.close();
        }
    }

    private void mouth(boolean pack) {
        if (pack && ALLOW_LAYER && !layerFailed) {
            try {
                if (layer==null) layer=new MouthLayer();
                layer.render();
                if (!reported) {
                    reported=true;
                    LogUtils.getLogger().debug("STORM_SHOT_LAYER material=entity_translucent depth={}",depthRange);
                }
                return;
            } catch (RuntimeException | LinkageError unavailable) {
                layerFailed=true;
                if (layer!=null) { layer.close();layer=null; }
                LogUtils.getLogger().warn("Storm shot using basic UVs until resource reload",unavailable);
            }
        }
        begin();
        for (int i=0;i<samples.length;i++) if (bands[i]==depthRange) {
            orient(samples[i]);
            StormShotShape.emit(this,true);
        }
        draw();
    }

    private void heads() {
        boolean flying=false;
        for (var b:samples) if (b!=null && b.hit()==null) flying=true;
        if (!flying) return;
        boolean cull=StormDepth.eye(projection,matrix,workingProjection,eye);
        int mouths=0;
        begin();
        for (int i=0;i<samples.length;i++) {
            var b=samples[i];
            if (b==null || b.hit()!=null) continue;
            orient(b);
            int mask=cull?faces(b.radius()):StormShotShape.ALL;
            if ((mask&StormShotShape.FRONT_BIT)!=0 && GameRenderer.getPositionTexColorShader()!=null) {
                // The view is discarded on reload. Never retain a GL texture ID.
                if (hasTexture==null) hasTexture=Minecraft.getInstance().getResourceManager().getResource(SHOT).isPresent();
                if (hasTexture) mouths|=1<<i;
            }
            StormShotShape.solid(this,mask,(mouths&1<<i)!=0);
        }
        draw();
        if (mouths==0) return;
        int previous=RenderSystem.getShaderTexture(0);
        try {
            RenderSystem.setShaderTexture(0,SHOT);
            textured=true;
            boolean adjust=StormPipeline.receiving();
            if (adjust) {
                GL11.glGetDoublev(GL11.GL_DEPTH_RANGE,savedRange);
                adjust=savedRange[0]==0 && savedRange[1]==1;
            }
            // Bands are powers of two. Equal corrections can share one draw.
            // A camera touching one shot must not disable fog correction on another.
            int pending=0;
            for (int i=0;i<samples.length;i++) {
                var b=samples[i];
                bands[i]=0;
                if ((mouths&1<<i)==0) continue;
                int band=1;
                if (adjust) {
                    var d=b.center().subtract(camera);
                    point.set((float)d.x,(float)d.y,(float)d.z);
                    band=StormDepth.band(projection,-matrix.transformPosition(point).z-2*b.radius());
                }
                bands[i]=band;
                pending|=band;
            }
            while (pending!=0) {
                // Process the unmodified band first, if present.
                depthRange=Integer.lowestOneBit(pending);
                pending^=depthRange;
                if (depthRange>1) {
                    StormDepth.subrange(projection,depthRange,workingProjection);
                    GL11.glDepthRange(1.-1./depthRange,1);
                }
                mouth(adjust && cull);
            }
        } finally {
            if (depthRange>1) GL11.glDepthRange(savedRange[0],savedRange[1]);
            depthRange=1;
            textured=false;
            RenderSystem.setShaderTexture(0,previous);
        }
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

    // Four to six screen-independent pixel clusters across. Each lobe has
    // capped, flat bands and detached hot flecks, with no tapered cone.
    private void firePixel(Vec3 c,Vec3 d,Vec3 u,Vec3 v,double offsetX,double offsetY,
                           double z0,double z1,double w,int color) {
        var a=c.add(u.scale(offsetX)).add(v.scale(offsetY)).subtract(d.scale(z0));
        var b=a.subtract(d.scale(z1-z0));
        taper(a,b,u,v,w,w,color,color);
        for (int end=0;end<2;end++)
            for (int j=0;j<4;j++) corner(end==0?a:b,u,v,j==0 || j==3?w:-w,j<2?w:-w,color);
    }

    private void flame(StormShotTrack.Sample b) {
        Vec3 d=b.velocity().normalize();
        if (d.lengthSqr()<.9) return;
        Vec3 u=(Math.abs(d.y)>.94?Z:Y).cross(d).normalize(),v=d.cross(u);
        double r=b.radius(),clock=b.age()+b.after();
        long seed=b.id().getLeastSignificantBits();
        var center=b.center().subtract(camera);
        double length=Math.min(b.travelled(),r*7.8),fade=Math.max(0,1-b.after()*.23);
        if (length>r && fade>0) {
            double pixel=r*.4;
            for (int x=-2;x<=2;x++) for (int y=-2;y<=2;y++) {
                int rim=x*x+y*y;
                if (rim>5) continue;
                long key=seed+129*x+29*y;
                double f=hash(key);
                double lobe=r*(6.9-.76*rim)*(.87+.25*Math.sin(clock*(.44+f*.42)+11*f));
                double end=Math.min(length,lobe),z=.83*r;
                for (int band=0;band<4 && z<end;band++) {
                    double lim=Math.min(end,z+r*(.67+f*.7+.29*band));
                    int color=switch (band) {
                        case 0 -> rim<=4?0xffef88:0xffca36;
                        case 1 -> rim<=4?0xffb52c:0xed4e0b;
                        case 2 -> rim<3?0xff7518:0xe5340d;
                        default -> 0xb52a14;
                    };
                    double half=pixel*(band<2?.50:band==2?.43:.32);
                    firePixel(center,d,u,v,x*pixel,y*pixel,z,lim,half,tint(color,fade*(.84-band*.12)));
                    z=lim;
                }
            }
            for (int j=0;j<17;j++) {
                double cycle=clock*(.083+.066*hash(seed+3*j))+hash(seed-5*j);
                double f=cycle-Math.floor(cycle),angle=6.28*hash((long)Math.floor(cycle)+seed+771*j);
                double radius=r*(.83+f*(.27+hash(seed-82*j)));
                double start=r+f*(length-r);
                firePixel(center,d,u,v,radius*Math.cos(angle),radius*Math.sin(angle),start,
                        Math.min(length,start+pixel*.66),pixel*(.25-.15*f),
                        tint(j%3==0?0xff6a14:0xffce39,fade*(1-f*f)));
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

    static void render(RenderLevelStageEvent event,long tick,long serverTime) {
        if (failed || StormPipeline.shadow() || GameRenderer.getPositionColorShader()==null) return;
        double now=tick+event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var world=Minecraft.getInstance().level;
        long frozenAt=world!=null && world.tickRateManager().isFrozen()?serverTime:-1;
        boolean any=false;
        for (int i=0;i<3;i++) {
            var sample=shots.sample(i,now,frozenAt);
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
            active.heads();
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
