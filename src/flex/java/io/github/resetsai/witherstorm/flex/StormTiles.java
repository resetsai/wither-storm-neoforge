package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/** Bounded, streaming stock-textured draw, also used by live unit-cell apertures. */
final class StormTiles implements AutoCloseable {
    private static final int LIMIT=16384;
    private static final boolean SLOPE=!Boolean.getBoolean("witherstorm.noTileSlope");
    private static final Matrix4f IDENTITY=new Matrix4f();
    private final Vector3f[] face={new Vector3f(),new Vector3f(),new Vector3f(),new Vector3f()};
    private final Vector3f normal=new Vector3f(),edge=new Vector3f();
    private final int[] shade=new int[4];
    // A single new hole may contain only four faces. Grow on demand,
    // also when Iris extends NEW_ENTITY for the loaded pack.
    private final ByteBufferBuilder scratch=new ByteBufferBuilder(256*1024);
    private final VertexBuffer stream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private final ByteBufferBuilder tintScratch=new ByteBufferBuilder(64*1024);
    private final VertexBuffer tintStream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private final int[] colors=new int[28*6*4];
    private BufferBuilder out,tint;
    private final ByteBufferBuilder flatScratch=new ByteBufferBuilder(64*1024);
    private final VertexBuffer flatStream=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private final int[] light=new int[28];
    private final int[] fade=new int[4];
    private final Matrix4f tintProjection=new Matrix4f();
    private BufferBuilder flat;
    private boolean wide;
    private static final Direction[] FACE={
            Direction.WEST,Direction.EAST,Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH
    };
    private static volatile int revision;
    private final StormRig rig;
    private final float[] uv=new float[28*6*8];
    private int generation=-1;

    StormTiles(StormRig rig) { this.rig=rig; }

    static void invalidate() { revision++; }

    private void readModels(float[] atlas) {
        var states=StormGenerator.states(rig.design().volume());
        var source=Minecraft.getInstance().getBlockRenderer();
        var random=RandomSource.create(0);
        int exact=0,simple=0;
        for (int s=1;s<states.length;s++) {
            if (!StormAtlas.material(s)) continue;
            var block=states[s];
            var model=source.getBlockModel(block);
            light[s]=LightTexture.pack(block.getLightEmission(EmptyBlockGetter.INSTANCE,BlockPos.ZERO),15);
            for (int side=0;side<6;side++) {
                int face=s*6+side;
                for (int a=0;a<4;a++)
                    colors[face*4+a]=StormBodyCompat.color(rig,s,side/2,(side&1)*2-1,255-39*a);
                random.setSeed(block.getSeed(BlockPos.ZERO));
                var quads=model.getQuads(block,FACE[side],random,ModelData.EMPTY,null);
                if (quads.size()==1 && !quads.getFirst().isTinted()
                        && StormAtlas.orient(side/2,side&1,quads.getFirst().getVertices(),uv,face*8)) {
                    exact++;
                } else {
                    // Same deterministic particle sprite as the authored shader.
                    simple++;
                    for (int j=0;j<4;j++) {
                        int bits=StormAtlas.uvBits(side/2,side&1,j);
                        uv[face*8+j*2]=StormAtlas.coord(atlas,s*4,(bits&1)!=0);
                        uv[face*8+j*2+1]=StormAtlas.coord(atlas,s*4+1,(bits&2)!=0);
                    }
                }
            }
        }
        generation=revision;
        com.mojang.logging.LogUtils.getLogger().debug("STORM_TILE_MODELS mapped={} simple={} generation={}",
                exact,simple,generation);
    }

    private Matrix4f model,projection;
    int submitted,draws,considered,tints;
    long bytes;

    void begin(float[] atlas,Matrix4f view,Matrix4f proj) {
        if (generation!=revision) readModels(atlas);
        model=view;
        projection=proj;
        submitted=draws=considered=tints=0;
        wide=Boolean.getBoolean("witherstorm.tileWide");
        // The pack's entity and colour programs can differ at the last bit of
        // clip depth. Advance the translucent colour by two D24 units only.
        // No change to either opaque depth, x/y, shadow or selection data.
        tintProjection.set(proj);
        if (proj.m23()==-1 && proj.m33()==0) tintProjection.m22(proj.m22()+4f*0x1p-24f);
        bytes=0;
    }

    private void vertex(int x,int y,int z,int axis,int side,int state,int ao,int j,
                        int index,float weight,float[] palette) {
        var point=face[j].set(x,y,z);
        shade[j]=ao;
        if (index!=255) StormStockSkin.deform(palette,index*16,weight,point);
        model.transformPosition(point);
        if (j<3) return;
        considered++;
        int outside=31,low=255,high=0;
        for (int v=0;v<4;v++) {
            var q=face[v];
            float w=projection.m03()*q.x+projection.m13()*q.y+projection.m23()*q.z+projection.m33();
            float px=projection.m00()*q.x+projection.m10()*q.y+projection.m20()*q.z+projection.m30();
            float py=projection.m01()*q.x+projection.m11()*q.y+projection.m21()*q.z+projection.m31();
            outside&=StormAtlas.outside(px,py,w);
            int f=fade[v]=StormAtlas.fade(q.length());
            low=Math.min(low,f);
            high=Math.max(high,f);
        }
        if (outside!=0 && !wide) return;
        if (low==255) {
            if (flat==null) flat=basic(flatScratch);
        } else {
            if (out==null) out=new BufferBuilder(scratch,VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
            normal(face,normal,edge);
            if (high>0) {
                if (tint==null) tint=basic(tintScratch);
                tints++;
            }
        }
        int sample=low==255?0:StormTileLight.ACTIVE.sample(face,normal,light[state]);
        for (int v=0;v<4;v++) {
            var p=StormDepth.project(projection,face[v]);
            if (high>0) {
                int rgb=colors[(state*6+axis*2+side)*4+Math.clamp((255-shade[v]+19)/39,0,3)];
                (low==255?flat:tint).addVertex(p.x,p.y,p.z).setColor(rgb&0xffffff|fade[v]<<24);
            }
            if (low==255) continue;
            int k=(state*6+axis*2+side)*8+2*v;
            out.addVertex(p.x,p.y,p.z,StormAtlas.light(shade[v]),uv[k],uv[k+1],OverlayTexture.NO_OVERLAY,sample,
                    normal.x,normal.y,normal.z);
        }
        if (++submitted%LIMIT==0) flush();
    }

    private static void normal(Vector3f[] f,Vector3f n,Vector3f edge) {
        f[1].sub(f[0],n).cross(f[2].sub(f[0],edge));
        if (n.lengthSquared()>1e-14f) n.normalize();
        else n.set(0,1,0);
    }

    void exact(StormExactData.Batch batch,StormExactData.Span span,float[] palette) {
        int[] words=batch.words;
        for (int k=7*span.first;k<7*span.end;k+=7) {
            int xy=words[k],z=words[k+1],slots=words[k+2],axis=(z>>>25)&3,side=(z>>>27)&1;
            int x0=(xy&8191)-4096,y0=(xy>>13&8191)-4096,z0=(z&8191)-4096;
            int u=(axis+2-side)%3,w=(z>>13&63)+1,h=(z>>19&63)+1,state=xy>>>26;
            // Rectangles are merged only when every AO value and skin is identical.
            // Expand here so the live atlas sprite repeats once per real unit face.
            for (int dv=0;dv<h;dv++) for (int du=0;du<w;du++) for (int j=0;j<4;j++) {
                int a=du+(j==1 || j==2?1:0),b=dv+(j>=2?1:0);
                int i=batch.owner<2?255:(slots>>>(8+j*6))&63,ao=255-39*((slots>>(2*j))&3);
                vertex(x0+(axis==0?side:u==0?a:b),y0+(axis==1?side:u==1?a:b),z0+(axis==2?side:u==2?a:b),
                       axis,side,state,ao,j,i,Float.intBitsToFloat(words[k+3+j]),palette);
            }
        }
    }

    void patch(int[] words,int[] attrs,int count,float[] palette) {
        for (int i=0;i<count;i+=4) {
            int xy=words[i],zw=words[i+1],flags=attrs[i/4];
            vertex((short)xy,(short)(xy>>>16),(short)zw,flags>>5&3,flags>>7&1,flags&31,flags>>>8,
                    i/4&3,zw>>>16&255,Float.intBitsToFloat(words[i+2]),palette);
        }
    }

    private static final net.minecraft.client.renderer.RenderType LAYER=
            net.minecraft.client.renderer.RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);

    private static final class State {
        private final int block=RenderSystem.getShaderTexture(0),overlay=RenderSystem.getShaderTexture(1),
                sky=RenderSystem.getShaderTexture(2);
        private final net.minecraft.client.renderer.ShaderInstance shader=RenderSystem.getShader();
        void restore() {
            RenderSystem.setShaderTexture(0,block);
            RenderSystem.setShaderTexture(1,overlay);
            RenderSystem.setShaderTexture(2,sky);
            RenderSystem.setShader(()->shader);
        }
    }

    // Vanilla's LEQUAL shard disables depth testing in its clear action.
    // Restore the body pass state before either another batch or a later mesh.
    private static void opaque() {
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private boolean slope;
    private float oldFactor,oldUnits;
    private void beginTint() {
        // Slight differences in subpixel sampling matter more at grazing
        // angles. Offset colour alone by at most a pixel of depth slope.
        slope=SLOPE && projection.m23()==-1 && projection.m33()==0
                && !GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
        if (slope) {
            oldFactor=GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR);
            oldUnits=GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS);
            RenderSystem.polygonOffset(-1,0);
            RenderSystem.enablePolygonOffset();
        }
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private void endTint() {
        if (slope) {
            RenderSystem.disablePolygonOffset();
            RenderSystem.polygonOffset(oldFactor,oldUnits);
        }
        RenderSystem.disableBlend();
        RenderSystem.depthMask(true);
    }

    private static BufferBuilder basic(ByteBufferBuilder storage) {
        return new BufferBuilder(storage,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
    }

    private void drawBasic(BufferBuilder data,VertexBuffer buffer,boolean mix) {
        if (data==null) return;
        var built=data.buildOrThrow();
        boolean tinting=false;
        try {
            bytes+=built.vertexBuffer().remaining();
            buffer.bind();
            buffer.upload(built);
            if (mix) { beginTint(); tinting=true; }
            buffer.drawWithShader(IDENTITY,mix?tintProjection:projection,
                    net.minecraft.client.renderer.GameRenderer.getPositionColorShader());
            draws++;
        } finally {
            if (tinting) endTint();
            VertexBuffer.unbind();
        }
    }

    void flush() {
        drawBasic(flat,flatStream,false);
        flat=null;
        if (out==null) return;
        var data=out.buildOrThrow();
        out=null;
        bytes+=data.vertexBuffer().remaining();
        var state=new State();
        try {
            LAYER.setupRenderState();
            RenderSystem.enableCull();
            stream.bind();
            stream.upload(data);
            stream.drawWithShader(IDENTITY,projection,RenderSystem.getShader());
            draws++;
        } finally {
            try {
                LAYER.clearRenderState();
            } finally {
                VertexBuffer.unbind();
                state.restore();
                opaque();
            }
        }
        drawBasic(tint,tintStream,true);
        tint=null;
    }

    @Override public void close() {
        stream.close();
        scratch.close();
        tintStream.close();
        tintScratch.close();
        flatStream.close();
        flatScratch.close();
    }
}
