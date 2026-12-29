package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL43C.*;

/** Renderer of a complete, unit-derived skin. The two consumers share neither
 * decisions about camera visibility nor ownership of the game render target. */
final class StormExactRenderer implements AutoCloseable {
    private static final int MAX=StormExactData.LIMIT;
    private static final int BUDGET_MB=Math.clamp(Integer.getInteger("witherstorm.exactMiB",512),32,1024);
    private final StormExactData data;
    private final int[] rgba=new int[32*6*4];
    private final int[] vao=new int[2];
    private int output,elements;
    private StormUnpack gpu;
    private boolean tried;
    private static volatile int revision;
    private int generation=revision;
    static void invalidate() { revision++; }
    private ByteBuffer cpu;
    private long[] lastHoles=new long[0];
    private final Vector3f point=new Vector3f();
    private final Slot[] cache;
    private long resident,uploaded,serial;
    private int pass,draws,pages,faces,hot;
    private long mainCount;
    private int priorPass=-1;
    private StormTiles tiles;
    private final java.util.ArrayList<StormExactData.Batch> nearBatches=new java.util.ArrayList<>();
    private final java.util.ArrayList<StormExactData.Span> nearPages=new java.util.ArrayList<>();

    private static final class Slot {
        int buffer,version;
        long cost,used;
    }

    StormExactRenderer(StormExactData data) {
        this.data=data;
        cache=new Slot[data.batches.size()];
        Arrays.setAll(cache,k->new Slot());
        int n=data.rig.design().volume().palette().size();
        for (int s=1;s<n;s++) for (int side=0;side<6;side++) for (int a=0;a<4;a++) {
            int c=StormBodyCompat.color(data.rig,s,side/2,(side&1)*2-1,255-39*a);
            rgba[(s*6+side)*4+a]=0xff000000|(c&255)<<16|(c&0xff00)|c>>16;
        }
    }

    StormExactData source() { return data; }

    private static long key(int x,int y,int z) { return BlockPos.asLong(x>>6,y>>6,z>>6); }

    private static final class Dirty implements StormPatch.Owners {
        final HashMap<Long,BitSet> byPage=new HashMap<>();
        static int index(int x,int y,int z) { return (x&63)|((y&63)<<6)|((z&63)<<12); }
        Dirty(long[] holes) {
            for (long p:holes) {
                int x=BlockPos.getX(p),y=BlockPos.getY(p),z=BlockPos.getZ(p);
                for (int i=x-1;i<=x+1;i++) for (int j=y-1;j<=y+1;j++) for (int k=z-1;k<=z+1;k++) {
                    byPage.computeIfAbsent(key(i,j,k),l->new BitSet()).set(index(i,j,k));
                }
            }
        }
        @Override public boolean include(int x,int y,int z) {
            var set=byPage.get(key(x,y,z));
            return set!=null && set.get(index(x,y,z));
        }
    }

    void holes(long[] holes) {
        if (Arrays.equals(lastHoles,holes)) return;
        var dirty=new Dirty(holes);
        var all=new Dirty(lastHoles).byPage;
        all.putAll(dirty.byPage);
        int touched=0;
        for (var batch:data.batches) for (var span:batch.spans) {
            var b=span.bounds;
            if (all.containsKey(key(b.x0(),b.y0(),b.z0()))) {
                batch.pack(dirty);
                touched++;
                break;
            }
        }
        lastHoles=holes.clone();
        LogUtils.getLogger().info("STORM_EXACT_EDIT holes={} batches={}",holes.length,touched);
    }

    private void prepare() {
        if (generation!=revision) { reload(); generation=revision; }
        if (output==0) {
            output=glGenBuffers();
            glBindBuffer(GL_ARRAY_BUFFER,output);
            glBufferData(GL_ARRAY_BUFFER,(long)MAX*112,GL_STREAM_DRAW);
            int[] indices=new int[MAX*6];
            for (int i=0;i<MAX;i++) {
                int k=i*6;
                indices[k]=indices[k+5]=i*4;
                indices[k+1]=i*4+1;
                indices[k+2]=indices[k+3]=i*4+2;
                indices[k+4]=i*4+3;
            }
            elements=glGenBuffers();
            for (int i=0;i<2;i++) {
                glBindVertexArray(vao[i]=glGenVertexArrays());
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,elements);
                if (i==0) glBufferData(GL_ELEMENT_ARRAY_BUFFER,indices,GL_STATIC_DRAW);
                (i==0?DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL:DefaultVertexFormat.POSITION_COLOR).setupBufferState();
            }
        }
        if (tried) return;
        tried=true;
        boolean capable=StormUnpack.supported();
        if (capable && !Boolean.getBoolean("witherstorm.exactCpu")) {
            try { gpu=new StormUnpack(); }
            catch (Exception failure) {
                LogUtils.getLogger().warn("STORM_EXACT CPU decoder until resource reload",failure);
            }
        }
        LogUtils.getLogger().info("STORM_EXACT_BACKEND compute={} capable={} gl={} renderer={} sourceBudgetMiB={}",
                gpu!=null,capable,glGetString(GL_VERSION),glGetString(GL_RENDERER),BUDGET_MB);
    }

    private void release(Slot slot) {
        if (slot.buffer==0) return;
        glDeleteBuffers(slot.buffer);
        slot.buffer=0;
        resident-=slot.cost;
        slot.cost=0;
    }

    private int bindSource(int index,StormExactData.Batch batch) {
        Slot slot=cache[index];
        slot.used=serial;
        if (slot.buffer!=0 && slot.version==batch.version) return slot.buffer;
        release(slot);
        long bytes=batch.words.length*4L;
        while (resident+bytes>((long)BUDGET_MB<<20)) {
            Slot oldest=null;
            for (var candidate:cache) if (candidate.buffer!=0 && (oldest==null || candidate.used<oldest.used))
                oldest=candidate;
            if (oldest==null) throw new IllegalStateException("Single page exceeds exact buffer budget");
            release(oldest);
        }
        slot.buffer=glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER,slot.buffer);
        glBufferData(GL_ARRAY_BUFFER,batch.words,GL_STATIC_DRAW);
        if (glGetBufferParameteri(GL_ARRAY_BUFFER,GL_BUFFER_SIZE)!=bytes) {
            release(slot);
            throw new IllegalStateException("Exact buffer allocation refused");
        }
        slot.version=batch.version;
        slot.cost=bytes;
        uploaded+=bytes;
        resident+=bytes;
        return slot.buffer;
    }

    private void expand(StormExactData.Batch batch,int first,int count,Matrix4f m,Matrix4f p,float[] controls,boolean send) {
        if (cpu==null) cpu=MemoryUtil.memAlloc(MAX*112);
        cpu.clear();
        var in=batch.words;
        for (int k=first*7;k<(first+count)*7;k+=7) {
            int xy=in[k],z=in[k+1],slots=in[k+2],axis=(z>>>25)&3,side=(z>>>27)&1;
            int x0=(xy&8191)-4096,y0=(xy>>13&8191)-4096,z0=(z&8191)-4096;
            int u=(axis+2-side)%3,w=(z>>13&63)+1,h=(z>>19&63)+1,s=xy>>>26;
            for (int j=0;j<4;j++) {
                int a=(j==1 || j==2)?w:0,b=j>=2?h:0;
                point.set(x0+(axis==0?side:u==0?a:b),y0+(axis==1?side:u==1?a:b),z0+(axis==2?side:u==2?a:b));
                int i=(slots>>>(8+j*6))&63,ao=(slots>>(2*j))&3;
                float mix=Float.intBitsToFloat(in[k+3+j]);
                if (pass==0) {
                    cpu.putFloat(point.x).putFloat(point.y).putFloat(point.z).putFloat(i).putFloat(mix);
                    cpu.putInt(s|((255-39*ao)<<8)|(batch.owner<<16)|0xff000000);
                    cpu.putInt((side==1?127:129)<<(8*axis));
                } else {
                    if (batch.owner>=2) StormStockSkin.deform(controls,i*16,mix,point);
                    if (pass==1) StormDepth.project(p,m.transformPosition(point));
                    else if (s==14 || s==15) point.zero();
                    int rgba8=rgba[(s*6+axis*2+side)*4+ao];
                    if (hot<0 && (s==14 || s==15)) rgba8=StormLightView.unlit(rgba8);
                    else if (hot>0 && s>=14 && s<=16) {
                        rgba8=0xff000000|Math.min(255,(rgba8&255)+hot*17/100)
                                |Math.min(255,(rgba8>>8&255)+hot*48/100)<<8
                                |Math.min(255,(rgba8>>16&255)+hot*28/100)<<16;
                    }
                    cpu.putFloat(point.x).putFloat(point.y).putFloat(point.z).putInt(rgba8);
                }
            }
        }
        cpu.flip();
        if (!send) return;
        glBindBuffer(GL_ARRAY_BUFFER,output);
        glBufferData(GL_ARRAY_BUFFER,cpu,GL_STREAM_DRAW);
        uploaded+=cpu.remaining();
    }

    // Deliberately synchronous, small opt-in diagnostic. Never read a running
    // player's framebuffer. Compare a compact test span with the CPU decoder.
    private final BitSet verified=new BitSet();
    private void verify(StormExactData.Batch batch,int first,int count,Matrix4f m,Matrix4f p,float[] controls) {
        if (!Boolean.getBoolean("witherstorm.exactVerify")) return;
        int key=batch.owner+pass*32;
        if (verified.get(key)) return;
        int n=Math.min(count,128);
        expand(batch,first,n,m,p,controls,false);
        ByteBuffer observed=MemoryUtil.memAlloc(cpu.remaining());
        int step=pass==0?28:16;
        try {
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
            glBindBuffer(GL_ARRAY_BUFFER,output);
            glGetBufferSubData(GL_ARRAY_BUFFER,0L,observed);
            float worst=0;
            for (int i=0;i<observed.limit();i+=4) {
                if (i%step<12 && pass!=0)
                    worst=Math.max(worst,Math.abs(observed.getFloat(i)-cpu.getFloat(i)));
                else if (observed.getInt(i)!=cpu.getInt(i))
                    throw new IllegalStateException("Mismatch in exact decoder at byte "+i);
            }
            if (!(worst<.01f)) throw new IllegalStateException("Exact position differing by "+worst);
            verified.set(key);
            LogUtils.getLogger().info("STORM_EXACT_VERIFY pass={} owner={} vertices={} peak={}",pass,batch.owner,n*4,worst);
        } finally {
            MemoryUtil.memFree(observed);
        }
    }


    void draw(StormFrame frame,Matrix4f clip,Matrix4f model,Matrix4f projection,
              ShaderInstance shader,boolean stock,float[] controls,org.joml.Vector3dc viewer,float[] atlas) {
        if (shader==null) return;
        long started=System.nanoTime();
        nearPages.clear();
        nearBatches.clear();
        serial++;
        pass=stock ? StormPipeline.shadowCasting()?2:1 : 0;
        var applied=pass==1?new Matrix4f():model;
        int previous=glGetInteger(GL_CURRENT_PROGRAM),array=glGetInteger(GL_ARRAY_BUFFER_BINDING);
        int vertexArray=glGetInteger(GL_VERTEX_ARRAY_BINDING);
        try {
            prepare();
            glBindVertexArray(vao[stock?1:0]);
            faces=pages=draws=0;
            uploaded=0;
            int owner=-1;
            if (gpu!=null) gpu.begin(output,pass,model,projection,rgba);
            for (int i=0;i<data.batches.size();i++) {
                var batch=data.batches.get(i);
                int start=-1,end=0,source=0;
                for (int q=0;q<=batch.spans.length;q++) {
                    if (q<batch.spans.length) {
                        var span=batch.spans[q];
                        if (span.end==span.first) continue;
                        if (span.visible(frame,clip)) {
                            pages++;
                            if (pass==1 && atlas!=null && span.opaque && StormAtlas.near(span.distance2(frame,viewer))) {
                                nearBatches.add(batch);
                                nearPages.add(span);
                            } else {
                                if (start<0) start=span.first;
                                end=span.end;
                                continue;
                            }
                        }
                    }
                    if (start<0) continue;
                    if (owner!=batch.owner) {
                        owner=batch.owner;
                        frame.palette(batch.family,controls);
                        hot=frame.action()!=null && owner>=10 && owner<16
                                ?(int)(frame.action().head((owner-10)/2).charge()*255):0;
                        if (owner>=10 && owner<16 && StormLightView.eyeDark((owner-10)/2)) hot=-1;
                        if (!stock) shader.safeGetUniform("Frames").set(controls);
                        if (gpu!=null) gpu.select(owner,controls,hot);
                    }
                    for (int first=start;first<end;first+=MAX) {
                        int n=Math.min(MAX,end-first);
                        if (gpu!=null) {
                            try {
                                if (source==0) source=bindSource(i,batch);
                                gpu.decode(source,first,n);
                                verify(batch,first,n,model,projection,controls);
                            } catch (RuntimeException failure) {
                                gpu.end();
                                gpu.close();
                                gpu=null;
                                for (var slot:cache) release(slot);
                                LogUtils.getLogger().warn("STORM_EXACT reverting to CPU decoding",failure);
                            }
                        }
                        if (gpu==null) expand(batch,first,n,model,projection,controls,true);
                        shader.setDefaultUniforms(VertexFormat.Mode.QUADS,applied,projection,Minecraft.getInstance().getWindow());
                        try {
                            shader.apply();
                            glDrawElements(GL_TRIANGLES,n*6,GL_UNSIGNED_INT,0L);
                        } finally {
                            shader.clear();
                        }
                        faces+=n;
                        draws++;
                    }
                    start=-1;
                }
            }
        } finally {
            if (gpu!=null) gpu.end();
            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER,array);
            glUseProgram(previous);
        }
        long tilesBytes=0;
        int considered=0,visible=0,tints=0;
        if (!nearPages.isEmpty()) {
            if (tiles==null) tiles=new StormTiles(data.rig);
            tiles.begin(atlas,model,projection);
            int last=-1;
            for (int i=0;i<nearPages.size();i++) {
                var batch=nearBatches.get(i);
                if (batch.family!=last) frame.palette(last=batch.family,controls);
                tiles.exact(batch,nearPages.get(i),controls);
            }
            tiles.flush();
            tilesBytes=tiles.bytes;
            uploaded+=tilesBytes;
            considered=tiles.considered;
            visible=tiles.submitted;
            tints=tiles.tints;
            faces+=visible+tints;
            draws+=tiles.draws;
        }
        if (pass==2) {
            StormShadow.submitted+=faces;
            StormShadow.draws+=draws;
        } else {
            StormView.submitted+=faces;
            StormView.batches+=draws;
            mainCount++;
        }
        if (serial<=4 || pass!=2 && (priorPass!=pass || mainCount%240==0) || Boolean.getBoolean("witherstorm.exactTrace"))
            LogUtils.getLogger().info("STORM_EXACT_DRAW pass={} compute={} pages={}/{} faces={} draws={} resident={} upload={} cpuUs={} tiles={} considered={} visible={} tints={} tileBytes={}",
                    pass,gpu!=null,pages,data.pages,faces,draws,resident,uploaded,(System.nanoTime()-started)/1000,
                    nearPages.size(),considered,visible,tints,tilesBytes);
        if (pass!=2) priorPass=pass;
    }

    void dropTiles() {
        if (tiles!=null) tiles.close();
        tiles=null;
    }

    void reload() {
        dropTiles();
        verified.clear();
        if (gpu!=null) gpu.close();
        gpu=null;
        tried=false;
        if (output!=0) {
            glDeleteBuffers(output);
            output=0;
            glDeleteBuffers(elements);
            for (int id:vao) glDeleteVertexArrays(id);
        }
    }

    @Override public void close() {
        reload();
        if (cpu!=null) MemoryUtil.memFree(cpu);
        cpu=null;
        for (var slot:cache) release(slot);
        LogUtils.getLogger().debug("STORM_EXACT_CLOSED sourceBytes={}",resident);
    }
}
