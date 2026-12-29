package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import java.util.Arrays;
import java.util.BitSet;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Pack-active path. Use stock position/colour, and the native block atlas near a real aperture. */
final class StormBodyCompat implements SurfacePages.Writer, AutoCloseable {
    private final StormRig rig;
    private final Page[] cache=new Page[SurfacePages.COUNT];
    private ByteBufferBuilder scratch;
    private VertexBuffer stream;
    private boolean first=true;
    private static final long LIMIT=24L<<20;
    private long allocated;
    private final StormBulk bulk=new StormBulk(8192);
    static boolean sharing=Boolean.getBoolean("witherstorm.sunReuse") || Boolean.getBoolean("witherstorm.bulk");
    static long serial;
    static final Counter stats=new Counter();

    static final class Counter {
        int uploaded,reused,drawn,stationary,shadow,main,bulk;
        long allocated;
        void reset() { uploaded=reused=drawn=stationary=shadow=main=bulk=0; allocated=0; }
    }


    private final boolean patch;
    private StormTiles tiles;
    StormBodyCompat(StormRig rig) { this(rig,false); }
    StormBodyCompat(StormRig rig,boolean patch) { this.rig=rig; this.patch=patch; }

    private static final class Page {
        int size, rigid=-2;
        boolean eyes;
        VertexBuffer baked,prepared;
        long generation=-1;
        float minX,minY,minZ,maxX,maxY,maxZ;
        int animatedFaces;
        Matrix4f sharedProjection(Matrix4f model,Matrix4f projection) {
            float a=1+projection.m22(),b=projection.m32();
            if (!(a<0 && b<0 && projection.m23()==-1 && projection.m33()==0)) return null;
            float split=.65f*b/a;
            float x=-model.m02(),y=-model.m12(),z=-model.m22();
            float far=(x>0?maxX:minX)*x+(y>0?maxY:minY)*y+(z>0?maxZ:minZ)*z-model.m32();
            float near=(x>0?minX:maxX)*x+(y>0?minY:maxY)*y+(z>0?minZ:maxZ)*z-model.m32();
            if (near>split+.01f) return new Matrix4f(projection).m22(-1).m32(b-split*a);
            return far<split-.01f?projection:null;
        }

        BitSet hidden,glass;
        int x0=32767,y0=32767,z0=32767,x1=-32768,y1=-32768,z1=-32768;
        int[] words=new int[256];
        int[] attrs;

        boolean near(Vector3dc viewer,float[] controls,Vector3f point) {
            for (int i=0;i<size;i+=4) {
                int xy=words[i],zw=words[i+1],slot=zw>>>16&255;
                point.set((short)xy,(short)(xy>>>16),(short)zw);
                if (slot!=255) StormStockSkin.deform(controls,16*slot,Float.intBitsToFloat(words[i+2]),point);
                if (StormAtlas.near(viewer.distanceSquared(point.x,point.y,point.z))) return true;
            }
            return false;
        }

        void add(int x,int y,int z,int first,float mix,int rgb,boolean eye) {
            int frame=first==255?255:mix==1?first:-1;
            if (rigid==-2) rigid=frame;
            else if (rigid!=frame) rigid=-1;
            eyes|=eye;
            x0=Math.min(x,x0); y0=Math.min(y,y0); z0=Math.min(z,z0);
            x1=Math.max(x,x1); y1=Math.max(y,y1); z1=Math.max(z,z1);
            if (words.length==size) words=Arrays.copyOf(words,size*2);
            words[size++]=(x&65535)|(y<<16);
            words[size++]=(z&65535)|(first<<16)|(eye?1<<24:0);
            words[size++]=Float.floatToIntBits(mix);
            words[size++]=rgb;
        }

        // Only pages with one exact transform and one side of the depth split can
        // use a cached, immutable VBO. For w>split, z'=w-gap is itself linear.
        boolean cached(StormFrame frame,int family,int hot,Matrix4f model,Matrix4f projection,
                       ByteBufferBuilder scratch,net.minecraft.client.renderer.ShaderInstance shader) {
            if (eyes && hot!=0 || frame.action()!=null && rigid<0) return false;
            if (frame.action()!=null && rigid!=255) {
                var anchor=frame.deform(new StormRig.Skin(family,rigid,1),new Vector3d());
                var rotation=new Quaternionf(frame.orientation(family,rigid+1));
                model=new Matrix4f(model).translate((float)anchor.x,(float)anchor.y,(float)anchor.z).rotate(rotation);
            }
            float a=1+projection.m22(),b=projection.m32();
            if (a<0 && b<0 && projection.m23()==-1 && projection.m33()==0) {
                float split=.65f*b/a;
                float x=-model.m02(),y=-model.m12(),z=-model.m22();
                float far=(x>0?x1:x0)*x+(y>0?y1:y0)*y+(z>0?z1:z0)*z-model.m32();
                float near=(x>0?x0:x1)*x+(y>0?y0:y1)*y+(z>0?z0:z1)*z-model.m32();
                if (near>split+.01f)
                    projection=new Matrix4f(projection).m22(-1).m32(b-split*a);
                else if (far>split-.01f) return false;
            }
            if (baked==null) {
                var out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
                for (int i=0;i<size;i+=4) {
                    int xy=words[i];
                    out.addVertex((short)xy,(short)(xy>>>16),(short)words[i+1]).setColor(0xff000000|words[i+3]);
                }
                baked=new VertexBuffer(VertexBuffer.Usage.STATIC);
                baked.bind();
                baked.upload(out.buildOrThrow());
                if (hidden!=null) {
                    StormScarView.mask(baked,size/16,hidden);
                    baked.bind();
                }
            } else baked.bind();
            baked.drawWithShader(model,projection,shader);
            return true;
        }
    }

    private static int channel(double c) {
        return Math.clamp((int)(255*c+.5),0,255);
    }

    @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin) {
        var page=cache[batch];
        if (page==null) cache[batch]=page=new Page();
        int rgb=color(rig,state,axis,sign,ao);
        boolean eye=state>=14 && state<=16;
        if (state==14 || state==15) {
            if (page.glass==null) page.glass=new BitSet();
            page.glass.set(page.size/16);
        }
        page.add(x,y,z,owner<2?255:skin.first(),(float)skin.mix(),rgb,eye);
        if (patch) {
            if (page.attrs==null) page.attrs=new int[page.words.length/4];
            if (page.attrs.length<page.size/4) page.attrs=Arrays.copyOf(page.attrs,page.words.length/4);
            page.attrs[page.size/4-1]=state|(axis<<5)|((sign>0?1:0)<<7)|(ao<<8);
        }
    }

    static int color(StormRig rig,int state,int axis,int sign,int ao) {
        var paint=rig.design().pigment(state);
        double key=Math.max(0,sign*(axis==0?-.55:axis==1?.75:.36));
        double sky=.5+(axis==1?.5*sign:0), ambient=ao/255.;
        double r=(paint.rgb()>>>16&255)/255.,g=(paint.rgb()>>>8&255)/255.,b=(paint.rgb()&255)/255.;
        boolean eye=state>=14 && state<=16;
        if (eye) {
            double pane=state==15?1:.52, a=.78+.22*ambient, k=.97+.16*pane;
            r=a*(r*k+.04*pane); g=a*(g*k+.087*pane); b=a*(b*k+.078*pane);
        } else if (state==17) {
            double a=(.71+.22*key+(axis==2 && sign>0?.07:0))*(.49+.51*ambient);
            r=r*a+.024; g=g*a+.012; b=b*a+.042;
        } else {
            double k=paint.emission()>.4?1.17:paint.emission()*.7;
            double a=paint.emission()>.4?0:ambient;
            r*=k+a*(.37+.51*sky+.68*key);
            g*=k+a*(.40+.46*sky+.62*key);
            b*=k+a*(.55+.58*sky+.65*key);
        }
        return (channel(r*1.08)<<16)|(channel(g*1.08)<<8)|channel(b*1.08);
    }

    void hide(int batch,BitSet mask) {
        var page=cache[batch];
        page.hidden=mask;
        page.generation=-1;
        if (page.baked!=null) StormScarView.mask(page.baked,page.size/16,mask);
    }

    private static final boolean REFINE=Boolean.parseBoolean(System.getProperty("witherstorm.sunSlice","true"));
    private StormSolarSlice slice;
    private VertexBuffer shell;
    private boolean reported;

    private boolean drawShell(Matrix4f clip,Matrix4f model,Matrix4f projection,
                              net.minecraft.client.renderer.ShaderInstance shader) {
        if (slice==null) slice=new StormSolarSlice();
        if (!slice.select(rig.design().volume(),clip)) return false;
        int n=slice.faces();
        if (n==0) return true;
        boolean upload=shell==null || slice.changed();
        if (upload) {
            var out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            slice.emit((x,y,z)->out.addVertex(x,y,z).setColor(0xff17151f));
            if (shell==null) shell=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            shell.bind();
            shell.upload(out.buildOrThrow());
            stats.uploaded+=n;
        } else shell.bind();
        shell.drawWithShader(model,projection,shader);
        stats.drawn+=n;
        stats.shadow+=n;
        StormShadow.submitted+=n;
        StormShadow.draws++;
        if (!reported) {
            LogUtils.getLogger().info("STORM_SOLAR_SLICE boxes={} faces={} bytes={}",n/6,n,n*64);
            reported=true;
        }
        return true;
    }

    void draw(SurfacePages.Page[] pages,StormFrame frame,Vector3dc viewer,Matrix4f clip,
              Matrix4f model,Matrix4f projection,float[] controls,boolean refine,float[] atlas) {
        var shader=GameRenderer.getPositionColorShader();
        if (shader==null) return;
        if (stream==null) {
            scratch=new ByteBufferBuilder(16384);
            stream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        var point=new Vector3f();
        var identity=new Matrix4f();
        int submitted=0,reused=0;
        boolean shadow=StormPipeline.shadowCasting();
        try {
            if (!shadow) {
                RenderSystem.enableDepthTest();
                RenderSystem.depthMask(true);
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
            }
            boolean precise=shadow && refine && REFINE && drawShell(clip,model,projection,shader);
            if (precise) StormShadow.sliced=true;
            for (int j=0;j<cache.length;j++) {
                var page=cache[j];
                if (page==null) continue;
                if (shadow) {
                    if (precise && pages[j].family()==0 || !pages[j].lightVisible(frame,clip)) continue;
                    StormShadow.submitted+=page.size/16;
                    StormShadow.draws++;
                } else if (!StormView.visible(pages[j],frame,viewer,clip,j)) continue;
                stats.drawn+=page.size/16;
                if (shadow) stats.shadow+=page.size/16;
                else stats.main+=page.size/16;
                int family=pages[j].family();
                frame.palette(family,controls);
                var pose=frame.action();
                int hot=pose!=null && family>=10 && family<16?(int)(pose.head((family-10)/2).charge()*255):0;
                if (family>=10 && family<16 && StormLightView.eyeDark((family-10)/2)) hot=-1;
                if (!shadow && atlas!=null && page.attrs!=null && !page.eyes && page.hidden==null
                        && page.near(viewer,controls,point)) {
                    if (tiles==null) tiles=new StormTiles(rig);
                    tiles.begin(atlas,model,projection);
                    tiles.patch(page.words,page.attrs,page.size,controls);
                    tiles.flush();
                    stats.uploaded+=tiles.submitted;
                    submitted+=tiles.submitted;
                    continue;
                }
                if ((!shadow || page.glass==null) && page.cached(frame,family,hot,model,projection,scratch,shader)) {
                    submitted+=page.size/16;
                    reused+=page.size/16;
                    stats.stationary+=page.size/16;
                    continue;
                }
                if (sharing && pose!=null && page.rigid<0 && !page.eyes) {
                    if (!shadow && page.generation==serial && page.prepared!=null) {
                        var shared=page.sharedProjection(model,projection);
                        if (shared!=null) {
                            page.prepared.bind();
                            page.prepared.drawWithShader(model,shared,shader);
                            stats.reused+=page.animatedFaces;
                            submitted+=page.animatedFaces;
                            continue;
                        }
                    }
                    if (shadow && (page.prepared!=null || allocated+4L*page.size<=LIMIT)) {
                        prepare(page,point,controls);
                        if (page.animatedFaces>0) {
                            page.prepared.bind();
                            page.prepared.drawWithShader(model,projection,shader);
                            submitted+=page.animatedFaces;
                        }
                        continue;
                    }
                }
                var b=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
                var data=page.words;
                for (int i=0;i<page.size;i+=4) {
                    if (page.hidden!=null && page.hidden.get(i>>4) || shadow && page.glass!=null && page.glass.get(i>>4)) { i+=12; continue; }
                    int xy=data[i],zw=data[i+1],a=zw>>>16&255;
                    point.set((short)xy,(short)(xy>>>16),(short)zw);
                    if (a!=255 && pose!=null) StormStockSkin.deform(controls,16*a,Float.intBitsToFloat(data[i+2]),point);
                    model.transformPosition(point);
                    if (!shadow) StormDepth.project(projection,point);
                    int rgb=data[i+3];
                    if (hot<0 && page.glass!=null && page.glass.get(i>>4)) rgb=StormLightView.unlit(rgb);
                    else if (hot>0 && (zw>>>24)!=0) {
                        rgb=(Math.min(255,(rgb>>>16)+hot*17/100)<<16)
                                |(Math.min(255,(rgb>>>8&255)+hot*48/100)<<8)
                                |Math.min(255,(rgb&255)+hot*28/100);
                    }
                    b.addVertex(point.x,point.y,point.z).setColor(0xff000000|rgb);
                }
                var built=b.build();
                if (built==null) continue;
                stream.bind();
                stats.uploaded+=built.drawState().vertexCount()/4;
                stream.upload(built);
                stream.drawWithShader(identity,projection,shader);
                submitted+=page.size/16;
            }
        } finally { VertexBuffer.unbind(); }
        if (!shadow) stats.allocated+=allocated;
        if (first && !shadow) {
            first=false;
            LogUtils.getLogger().info("STORM_BODY_STOCK shader={} faces={} cached={}",shader.getName(),submitted,reused);
        }
    }

    /** Deform in model space once for both cameras. The camera's depth split
     * is applied only where a single linear projection covers the complete page. */
    private void prepare(Page page,Vector3f point,float[] controls) {
        try {
            upload(page,point,controls,true);
        } catch (StormBulk.FailedBatch interrupted) {
            // Discard the partial builder before replay. No completed mesh refers to this memory.
            scratch.close();
            scratch=new ByteBufferBuilder(16384);
            upload(page,point,controls,false);
        }
    }

    private void upload(Page page,Vector3f point,float[] controls,boolean allowBulk) {
        var b=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        var data=page.words;
        boolean fast=allowBulk && bulk.begin(b);
        float x0=Float.POSITIVE_INFINITY,y0=x0,z0=x0,x1=-x0,y1=x1,z1=x1;
        for (int i=0;i<page.size;i+=4) {
            if (page.hidden!=null && page.hidden.get(i>>4)) { i+=12;continue; }
            int xy=data[i],zw=data[i+1],a=zw>>>16&255;
            point.set((short)xy,(short)(xy>>>16),(short)zw);
            if (a!=255) StormStockSkin.deform(controls,16*a,Float.intBitsToFloat(data[i+2]),point);
            float x=point.x,y=point.y,z=point.z;
            x0=Math.min(x,x0);x1=Math.max(x,x1);
            y0=Math.min(y,y0);y1=Math.max(y,y1);
            z0=Math.min(z,z0);z1=Math.max(z,z1);
            if (fast) bulk.vertex(x,y,z,0xff000000|data[i+3]);
            else b.addVertex(x,y,z).setColor(0xff000000|data[i+3]);
        }
        if (fast) bulk.end();
        var built=b.build();
        page.animatedFaces=0;
        page.generation=-1;
        if (built==null) return;
        if (page.prepared==null) {
            page.prepared=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            allocated+=4L*page.size;
        }
        page.prepared.bind();
        page.animatedFaces=built.drawState().vertexCount()/4;
        page.prepared.upload(built);
        page.minX=x0; page.minY=y0; page.minZ=z0;
        page.maxX=x1; page.maxY=y1; page.maxZ=z1;
        page.generation=serial;
        stats.uploaded+=page.animatedFaces;
        if (fast) stats.bulk+=page.animatedFaces;
    }

    void dropTiles() {
        if (tiles!=null) tiles.close();
        tiles=null;
    }

    @Override public void close() {
        int count=0,remaining=0;
        for (var page:cache) if (page!=null && page.baked!=null) {
            page.baked.close();
            count++;
            if (!page.baked.isInvalid()) remaining++;
        }
        for (var page:cache) if (page!=null && page.prepared!=null) {
            page.prepared.close();
            count++;
            if (!page.prepared.isInvalid()) remaining++;
        }
        if (shell!=null) {
            shell.close();
            count++;
            if (!shell.isInvalid()) remaining++;
        }
        bulk.close();
        if (stream!=null) {
            stream.close();
            count++;
            if (!stream.isInvalid()) remaining++;
        }
        dropTiles();
        if (scratch!=null) scratch.close();
        LogUtils.getLogger().debug("STORM_MESH_CLOSED stock=true vbos={} remaining={}",count,remaining);
    }
}
