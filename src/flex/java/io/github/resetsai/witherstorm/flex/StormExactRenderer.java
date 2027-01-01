package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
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
    private static final int SLOTS=StormUnpack.SLOTS;
    private static final int BUDGET_MB=Math.clamp(Integer.getInteger("witherstorm.exactMiB",512),32,1024);
    private final StormExactData data;
    private final int[] rgba=new int[32*6*4];
    private final int[] vao=new int[2];
    private final StormExactData.Batch[] qBatch=new StormExactData.Batch[SLOTS];
    private final int[] qSource=new int[SLOTS], qFirst=new int[SLOTS], qLocalFirst=new int[SLOTS], qCount=new int[SLOTS];
    private final OwnerPool[] pools=new OwnerPool[32];
    private final int[] poolIndexOfBatch;
    private final long totalPoolBytes, maxOwnerPoolBytes;
    private boolean pooled;
    private int output, elements, queued, survived, activePoolBuffer;
    private StormUnpack gpu;
    private boolean tried;
    private static volatile int revision;
    private int generation=revision;
    static void invalidate() { revision++; }
    private ByteBuffer cpu;
    private long[] lastHoles=new long[0];
    private HashSet<Long> lastPages=new HashSet<>();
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

    private static final class OwnerPool {
        int buffer;
        long cost;
        final int[] batches, baseFaces, capWords, versions;
        OwnerPool(int count) { batches=new int[count]; baseFaces=new int[count]; capWords=new int[count]; versions=new int[count]; }
    }

    StormExactRenderer(StormExactData data) {
        this.data=data;
        cache=new Slot[data.batches.size()];
        Arrays.setAll(cache,k->new Slot());
        poolIndexOfBatch=new int[data.batches.size()];
        int[] counts=new int[32];
        long[] ownerBytes=new long[32];
        for (var b:data.batches) {
            counts[b.owner]++;
            ownerBytes[b.owner]+=b.words.length*4L;
        }
        long total=0, worst=0;
        for (int o=0;o<32;o++) if (counts[o]>0) {
            pools[o]=new OwnerPool(counts[o]);
            total+=ownerBytes[o];
            if (ownerBytes[o]>worst) worst=ownerBytes[o];
        }
        totalPoolBytes=total;
        maxOwnerPoolBytes=worst;
        int[] fill=new int[32];
        for (int i=0;i<data.batches.size();i++) {
            int o=data.batches.get(i).owner;
            int idx=fill[o]++;
            pools[o].batches[idx]=i;
            poolIndexOfBatch[i]=idx;
        }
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

    private int repackPages(Set<Long> pages,StormPatch.Owners omit) {
        if (pages.isEmpty()) return 0;
        int touched=0;
        for (var batch:data.batches) for (var span:batch.spans) {
            var b=span.bounds;
            if (pages.contains(key(b.x0(),b.y0(),b.z0()))) { batch.pack(omit); touched++; break; }
        }
        return touched;
    }
    void repack(Collection<StormEdits.Section> dirtySections,StormPatch.Owners omit) {
        var pages=new HashSet<Long>();
        for (var s:dirtySections) for (int dx=-1;dx<=1;dx++) for (int dy=-1;dy<=1;dy++) for (int dz=-1;dz<=1;dz++)
            pages.add(key((s.x()<<4)+dx*16,(s.y()<<4)+dy*16,(s.z()<<4)+dz*16));
        int touched=repackPages(pages,omit); lastHoles=null; lastPages.addAll(pages); if (omit instanceof StormHoleMask m) { if (m.pageCount()==0) lastPages.clear(); else lastPages.removeIf(pk->!m.hasPageNear(pk)); }
        LogUtils.getLogger().info("STORM_EXACT_EDIT sections={} pages={} batches={}",dirtySections.size(),pages.size(),touched);
    }
    void holes(long[] holes) {
        if (lastHoles!=null && Arrays.equals(lastHoles,holes)) return;
        var dirty=new Dirty(holes); var all=new HashSet<>(lastPages); all.addAll(dirty.byPage.keySet());
        int touched=repackPages(all,dirty); lastHoles=holes.clone(); lastPages=new HashSet<>(dirty.byPage.keySet());
        LogUtils.getLogger().info("STORM_EXACT_EDIT holes={} batches={}",holes.length,touched);
    }

    private void prepare() {
        if (generation!=revision) { reload(); generation=revision; }
        if (output==0) {
            output=glGenBuffers();
            glBindBuffer(GL_ARRAY_BUFFER,output);
            glBufferData(GL_ARRAY_BUFFER,(long)SLOTS*MAX*112L,GL_STREAM_DRAW);
            int[] indices=new int[MAX*6];
            for (int i=0;i<MAX;i++) {
                int k=i*6;
                indices[k]=indices[k+5]=i*4;
                indices[k+1]=i*4+1;
                indices[k+2]=indices[k+3]=i*4+2;
                indices[k+4]=i*4+3;
            }
            elements=glGenBuffers();
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,elements);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER,indices,GL_STATIC_DRAW);
            for (int i=0;i<2;i++) {
                glBindVertexArray(vao[i]=glGenVertexArrays());
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,elements);
                glBindBuffer(GL_ARRAY_BUFFER,output);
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
        pooled=gpu!=null && totalPoolBytes<=((long)BUDGET_MB<<20) && maxOwnerPoolBytes<=gpu.maxSsboBytes();
        LogUtils.getLogger().info("STORM_EXACT_BACKEND compute={} capable={} pooled={} gl={} renderer={} sourceBudgetMiB={}",
                gpu!=null,capable,pooled,glGetString(GL_VERSION),glGetString(GL_RENDERER),BUDGET_MB);
    }

    private void releasePool(OwnerPool pool) {
        if (pool==null || pool.buffer==0) return;
        glDeleteBuffers(pool.buffer);
        pool.buffer=0;
        resident-=pool.cost;
        pool.cost=0;
    }

    private void releaseAllSources() {
        for (var slot:cache) release(slot);
        for (var pool:pools) releasePool(pool);
        activePoolBuffer=0;
    }

    private int bindPool(int owner) {
        var pool=pools[owner];
        if (pool.buffer!=0) {
            boolean grow=false;
            for (int k=0;k<pool.batches.length;k++) {
                var b=data.batches.get(pool.batches[k]);
                if (pool.versions[k]!=b.version && b.words.length>pool.capWords[k]) { grow=true; break; }
            }
            if (!grow) {
                for (int k=0;k<pool.batches.length;k++) {
                    var b=data.batches.get(pool.batches[k]);
                    if (pool.versions[k]!=b.version) {
                        glBindBuffer(GL_ARRAY_BUFFER,pool.buffer);
                        glBufferSubData(GL_ARRAY_BUFFER,(long)pool.baseFaces[k]*28L,b.words);
                        pool.versions[k]=b.version; uploaded+=b.words.length*4L;
                    }
                }
                return pool.buffer;
            }
            releasePool(pool);
        }
        int baseFace=0, maxAligned=(Integer.MAX_VALUE/4/StormExactData.WORDS)*StormExactData.WORDS;
        long bytes=0, budgetBytes=(long)BUDGET_MB<<20, ssboLimit=gpu.maxSsboBytes(), reserve=0;
        for (int o=0;o<32;o++) if (o!=owner && pools[o]!=null && pools[o].buffer==0)
            for (int idx:pools[o].batches) reserve+=data.batches.get(idx).words.length*4L;
        long softLimit=Math.min(ssboLimit,Math.max(0L,budgetBytes-resident-reserve));
        for (int k=0;k<pool.batches.length;k++) {
            int need=data.batches.get(pool.batches[k]).words.length, prev=pool.capWords[k];
            long pad=Math.max(256L*StormExactData.WORDS,need/4L), cap=prev==0 || need>prev ? Math.max(prev*2L,need+pad) : prev;
            cap-=cap%StormExactData.WORDS;
            pool.capWords[k]=Math.max(need,(int)Math.min(cap,maxAligned)); bytes+=pool.capWords[k]*4L;
        }
        if (bytes>softLimit) {
            bytes=0;
            for (int k=0;k<pool.batches.length;k++) bytes+=(pool.capWords[k]=data.batches.get(pool.batches[k]).words.length)*4L;
        }
        if (bytes>ssboLimit || resident+bytes>budgetBytes) { releaseAllSources(); pooled=false; return 0; }
        for (int k=0;k<pool.batches.length;k++) { pool.baseFaces[k]=baseFace; baseFace+=pool.capWords[k]/StormExactData.WORDS; }
        pool.buffer=glGenBuffers(); glBindBuffer(GL_ARRAY_BUFFER,pool.buffer); glBufferData(GL_ARRAY_BUFFER,bytes,GL_STATIC_DRAW);
        if (glGetBufferParameteri64(GL_ARRAY_BUFFER,GL_BUFFER_SIZE)!=bytes) { releasePool(pool); throw new IllegalStateException("Exact pool allocation refused"); }
        for (int k=0;k<pool.batches.length;k++) {
            var b=data.batches.get(pool.batches[k]);
            glBufferSubData(GL_ARRAY_BUFFER,(long)pool.baseFaces[k]*28L,b.words);
            pool.versions[k]=b.version; uploaded+=b.words.length*4L;
        }
        pool.cost=bytes; resident+=bytes;
        return pool.buffer;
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
            float pad=(w>1 || h>1)?0.0078125f:0f;
            for (int j=0;j<4;j++) {
                float a=(j==1 || j==2)?w+pad:-pad,b=j>=2?h+pad:-pad;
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
                        rgba8=0xff000000|Math.min(255,(rgba8&255)+hot*48/100)
                                |Math.min(255,(rgba8>>8&255)+hot*12/100)<<8
                                |Math.min(255,(rgba8>>16&255)+hot*46/100)<<16;
                    }
                    cpu.putFloat(point.x).putFloat(point.y).putFloat(point.z).putInt(rgba8);
                }
            }
        }
        cpu.flip();
        if (!send) return;
        glBindBuffer(GL_ARRAY_BUFFER,output);
        glBufferSubData(GL_ARRAY_BUFFER,0L,cpu);
        uploaded+=cpu.remaining();
    }

    // Deliberately synchronous, small opt-in diagnostic. Never read a running
    // player's framebuffer. Compare a compact test span with the CPU decoder.
    private final BitSet verified=new BitSet();
    private void verify(int buffer,StormExactData.Batch batch,int first,int count,Matrix4f m,Matrix4f p,float[] controls) {
        if (!Boolean.getBoolean("witherstorm.exactVerify")) return;
        int key=batch.owner+pass*32;
        if (verified.get(key)) return;
        int n=Math.min(count,128);
        expand(batch,first,n,m,p,controls,false);
        ByteBuffer observed=MemoryUtil.memAlloc(cpu.remaining());
        int step=pass==0?28:16;
        try {
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
            glBindBuffer(GL_ARRAY_BUFFER,buffer);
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

    private void flush(Matrix4f applied,Matrix4f model,Matrix4f projection,ShaderInstance shader,
                       boolean stock,boolean cull,boolean doVerify,boolean trace,float[] controls) {
        if (queued==0) return;
        int passKind=stock?1:0;
        int count=queued;
        queued=0;
        if (gpu!=null) {
            try {
                gpu.beginBatch();
                if (pooled) {
                    gpu.dispatchPooled(activePoolBuffer,count,qFirst,qCount);
                } else {
                    for (int s=0;s<count;s++) gpu.dispatchSingle(s,qSource[s],qLocalFirst[s],qCount[s]);
                }
                gpu.finishBatch(count);
                if (doVerify) verify(output,qBatch[0],qLocalFirst[0],qCount[0],model,projection,controls);
                try {
                    shader.apply();
                    glBindVertexArray(vao[passKind]);
                    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,cull?gpu.cullElements():elements);
                    if (cull) {
                        glMultiDrawElementsIndirect(GL_TRIANGLES,GL_UNSIGNED_INT,0L,count,0);
                        for (int s=0;s<count;s++) faces+=qCount[s];
                        draws++;
                    } else {
                        for (int s=0;s<count;s++) {
                            glDrawElementsBaseVertex(GL_TRIANGLES,qCount[s]*6,GL_UNSIGNED_INT,0L,s*MAX*4);
                            faces+=qCount[s];
                            draws++;
                        }
                    }
                } finally {
                    shader.clear();
                }
                if (cull && trace) survived+=gpu.readCulledFaces(count);
                return;
            } catch (RuntimeException failure) {
                gpu.end();
                gpu.close();
                gpu=null;
                pooled=false;
                releaseAllSources();
                LogUtils.getLogger().warn("STORM_EXACT reverting to CPU decoding",failure);
            }
        }
        glBindVertexArray(vao[passKind]);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,elements);
        for (int s=0;s<count;s++) {
            expand(qBatch[s],qLocalFirst[s],qCount[s],model,projection,controls,true);
            shader.setDefaultUniforms(VertexFormat.Mode.QUADS,applied,projection,Minecraft.getInstance().getWindow());
            try {
                shader.apply();
                glDrawElements(GL_TRIANGLES,qCount[s]*6,GL_UNSIGNED_INT,0L);
            } finally {
                shader.clear();
            }
            faces+=qCount[s];
            draws++;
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
        boolean doVerify=Boolean.getBoolean("witherstorm.exactVerify");
        boolean trace=Boolean.getBoolean("witherstorm.exactTrace");
        boolean cull=false, subpixel=false;
        int flushLimit=doVerify?1:SLOTS;
        queued=0;
        survived=0;
        try {
            prepare();
            cull=gpu!=null && pass!=2 && !Boolean.getBoolean("witherstorm.exactNoCull") && !doVerify
                    && glIsEnabled(GL_CULL_FACE)
                    && projection.m00()>0f && projection.m11()>0f
                    && projection.m23()==-1f && projection.m33()==0f;
            int vpW=0, vpH=0;
            if (cull) {
                try (var stack=org.lwjgl.system.MemoryStack.stackPush()) {
                    var vp=stack.mallocInt(4);
                    glGetIntegerv(GL_VIEWPORT,vp);
                    vpW=vp.get(2);
                    vpH=vp.get(3);
                }
                // Restrict subpixel culling to pass==0 where our vertex shader owns gl_Position without pack TAA jitter.
                subpixel=pass==0 && !Boolean.getBoolean("witherstorm.exactNoSubpixel")
                        && vpW>0 && vpH>0 && glGetInteger(GL_SAMPLES)==0;
            }
            glBindVertexArray(vao[stock?1:0]);
            shader.setDefaultUniforms(VertexFormat.Mode.QUADS,applied,projection,Minecraft.getInstance().getWindow());
            faces=pages=draws=0;
            uploaded=0;
            int owner=-1;
            if (gpu!=null) gpu.begin(output,pass,cull,subpixel,vpW,vpH,viewer,clip,model,projection,rgba);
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
                        flush(applied,model,projection,shader,stock,cull,doVerify,trace,controls);
                        owner=batch.owner;
                        hot=frame.action()!=null && owner>=10 && owner<16
                                ?(int)(frame.action().head((owner-10)/2).charge()*255):0;
                        if (owner>=10 && owner<16 && StormLightView.eyeDark((owner-10)/2)) hot=-1;
                        if (owner>=2) {
                            frame.palette(batch.family,controls);
                            if (!stock) shader.safeGetUniform("Frames").set(controls);
                        }
                        if (gpu!=null) {
                            gpu.select(owner,controls,hot);
                            if (pooled) {
                                try {
                                    activePoolBuffer=bindPool(owner);
                                } catch (RuntimeException failure) {
                                    gpu.end();
                                    gpu.close();
                                    gpu=null;
                                    pooled=false;
                                    releaseAllSources();
                                    LogUtils.getLogger().warn("STORM_EXACT reverting to CPU decoding",failure);
                                }
                            }
                        }
                    }
                    for (int first=start;first<end;first+=MAX) {
                        int n=Math.min(MAX,end-first);
                        if (gpu!=null && !pooled) {
                            try {
                                if (source==0) source=bindSource(i,batch);
                            } catch (RuntimeException failure) {
                                flush(applied,model,projection,shader,stock,cull,doVerify,trace,controls);
                                if (gpu!=null) {
                                    gpu.end();
                                    gpu.close();
                                    gpu=null;
                                    pooled=false;
                                    releaseAllSources();
                                    LogUtils.getLogger().warn("STORM_EXACT reverting to CPU decoding",failure);
                                }
                            }
                        }
                        qBatch[queued]=batch;
                        qSource[queued]=source;
                        qLocalFirst[queued]=first;
                        qFirst[queued]=pooled && gpu!=null ? pools[owner].baseFaces[poolIndexOfBatch[i]]+first : first;
                        qCount[queued]=n;
                        queued++;
                        if (queued>=flushLimit || gpu==null)
                            flush(applied,model,projection,shader,stock,cull,doVerify,trace,controls);
                    }
                    start=-1;
                }
            }
            flush(applied,model,projection,shader,stock,cull,doVerify,trace,controls);
        } finally {
            queued=0;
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
        if (serial<=4 || pass!=2 && (priorPass!=pass || mainCount%240==0) || trace) {
            if (trace && cull)
                LogUtils.getLogger().info("STORM_EXACT_DRAW pass={} compute={} cull={} subpixel={} survived={} pages={}/{} faces={} draws={} resident={} upload={} cpuUs={} tiles={} considered={} visible={} tints={} tileBytes={}",
                        pass,gpu!=null,true,subpixel,survived,pages,data.pages,faces,draws,resident,uploaded,(System.nanoTime()-started)/1000,
                        nearPages.size(),considered,visible,tints,tilesBytes);
            else
                LogUtils.getLogger().info("STORM_EXACT_DRAW pass={} compute={} cull={} subpixel={} pages={}/{} faces={} draws={} resident={} upload={} cpuUs={} tiles={} considered={} visible={} tints={} tileBytes={}",
                        pass,gpu!=null,cull,subpixel,pages,data.pages,faces,draws,resident,uploaded,(System.nanoTime()-started)/1000,
                        nearPages.size(),considered,visible,tints,tilesBytes);
        }
        if (pass!=2) priorPass=pass;
    }

    void dropTiles() {
        if (tiles!=null) tiles.close();
        tiles=null;
    }

    void reload() {
        dropTiles(); verified.clear(); releaseAllSources(); pooled=false;
        if (gpu!=null) gpu.close();
        gpu=null; tried=false;
        if (output!=0) {
            glDeleteBuffers(output);
            output=0;
            for (int i=0;i<2;i++) {
                if (vao[i]!=0) glDeleteVertexArrays(vao[i]);
                vao[i]=0;
            }
            if (elements!=0) glDeleteBuffers(elements);
            elements=0;
        }
    }

    @Override public void close() {
        reload();
        if (cpu!=null) MemoryUtil.memFree(cpu);
        cpu=null;
        releaseAllSources();
        LogUtils.getLogger().debug("STORM_EXACT_CLOSED sourceBytes={}",resident);
    }
}
