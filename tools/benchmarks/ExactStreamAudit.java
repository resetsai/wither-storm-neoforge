package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormRig.Skin;
import io.github.resetsai.witherstorm.flex.skin.ExactQuadSink;
import java.nio.file.Path;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Compare the input to the production GPU decoder against the audited unit-grid
 * pages, including every float blend weight. Does not require Minecraft or GL. */
public final class ExactStreamAudit implements ExactQuadSink {
    private int[] words;
    private int start,end,segments,corners;
    private long area,windows;
    private int editedX,editedY,editedZ;
    private StormExactData.Batch editable;
    private final int[] pageAt=new int[65*65*65];
    private final Skin[] binding=new Skin[pageAt.length];
    private int token,x0,y0,z0,emitted,observed;
    private boolean dynamic;

    private int slot(int x,int y,int z) {
        if (x<x0 || y<y0 || z<z0 || x>x0+64 || y>y0+64 || z>z0+64)
            throw new AssertionError("Corner outside page");
        return x-x0+65*(y-y0+65*(z-z0));
    }

    @Override public void bound(int x,int y,int z,Skin skin) {
        int index=slot(x,y,z);
        pageAt[index]=token;
        binding[index]=skin;
        observed++;
    }


    private void corner(int slot,Skin k) {
        if ((words[start+2]>>>(8+slot*6)&63)!=k.first()
                || words[start+3+slot]!=Float.floatToRawIntBits((float)k.mix()))
            throw new AssertionError("Mismatched binding "+slot);
        corners++;
    }

    private void check(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                       Skin a,Skin b,Skin c,Skin d) {
        if (start>=end) throw new AssertionError("Missing surface");
        int xy=words[start],packed=words[start+1];
        if ((xy&8191)-4096!=x || ((xy>>>13)&8191)-4096!=y || (packed&8191)-4096!=z
                || ((packed>>>13)&63)+1!=w || ((packed>>>19)&63)+1!=h
                || ((packed>>>25)&3)!=axis || ((packed>>>27)&1)*2-1!=sign
                || xy>>>26!=state || (words[start+2]&255)!=ao)
            throw new AssertionError("Mismatched visible cell at "+x+","+y+","+z);
        corner(0,a);
        corner(1,b);
        corner(2,c);
        corner(3,d);
        start+=StormExactData.WORDS;
        area+=w*h;
        segments++;
    }

    private static boolean window(int x,int y,int z) {
        return StormWindows.CORE.owners.contains(x,y,z) || StormWindows.JAW.owners.contains(x,y,z);
    }

    @Override public void quad(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                               Skin a,Skin b,Skin c,Skin d) {
        int u=(axis+(sign<0?2:1))%3;
        if (dynamic) for (int j=0;j<4;j++) {
            int da=j==1 || j==2?w:0, db=j>=2?h:0, dc=sign>0?1:0;
            int i=slot(x+(axis==0?dc:u==0?da:db),
                       y+(axis==1?dc:u==1?da:db),
                       z+(axis==2?dc:u==2?da:db));
            Skin expected=switch (j) { case 0 -> a; case 1 -> b; case 2 -> c; default -> d; };
            if (pageAt[i]!=token || !expected.equals(binding[i]))
                throw new AssertionError("Corner missing from bound or using a different skin");
            emitted++;
        }
        boolean split=false;
        for (int j=0;j<h && !split;j++) for (int i=0;i<w;i++)
            if (window(x+(axis==0?0:u==0?i:j),y+(axis==1?0:u==1?i:j),z+(axis==2?0:u==2?i:j))) {
                split=true;
                break;
            }
        if (!split) {
            check(x,y,z,axis,sign,w,h,state,ao,a,b,c,d);
            return;
        }
        for (int j=0;j<h;j++) for (int i=0;i<w;i++) {
            int X=x+(axis==0?0:u==0?i:j),Y=y+(axis==1?0:u==1?i:j),Z=z+(axis==2?0:u==2?i:j);
            if (window(X,Y,Z)) windows++;
            else check(X,Y,Z,axis,sign,1,1,state,ao,a,b,c,d);
        }
    }

    private long countFaces() {
        long count=0;
        for (int j=0;j<editable.count*7;j+=7) {
            int p=editable.words[j+1];
            count+=((p>>>13&63)+1)*((p>>>19&63)+1);
        }
        return count;
    }

    private void run(StormExactData data) {
        for (var batch:data.batches) {
            words=batch.words;
            int at=0;
            for (int i=0;i<batch.spans.length;i++) {
                var span=batch.spans[i];
                if (span.first!=at) throw new AssertionError("Bad page boundary");
                start=span.first*7;
                end=span.end*7;
                token++;
                dynamic=batch.family!=0;
                x0=span.bounds.x0()&~63;
                y0=span.bounds.y0()&~63;
                z0=span.bounds.z0()&~63;
                batch.source.get(i).emitFast(this);
                if (start!=end) throw new AssertionError("Extra surface");
                at=span.end;
            }
            if (at!=batch.count) throw new AssertionError("Bad batch boundary");
            if (editable==null) for (int i=0;i<at*7;i+=7) {
                int p=words[i+1];
                if ((p>>>13&63)<4 || (p>>>19&63)<4) continue;
                int axis=p>>>25&3;
                editable=batch;
                editedX=(words[i]&8191)-4096+(axis==0?0:2);
                editedY=(words[i]>>>13&8191)-4096+(axis==1?0:2);
                editedZ=(p&8191)-4096+(axis==2?0:2);
                break;
            }
        }
        if (data.units!=44_712_048 || area+windows!=data.units || windows==0 || editable==null)
            throw new AssertionError("Wrong area");
        if (emitted==0 || observed==0 || observed>=emitted) throw new AssertionError("No bound reuse");
        System.out.printf("BOUND_CORNERS dynamic=%d evaluated=%d%n",emitted,observed);
        long intact=countFaces();
        int[] old=Arrays.copyOf(editable.words,editable.count*7);
        editable.pack((x,y,z)->x==editedX && y==editedY && z==editedZ);
        long removed=intact-countFaces();
        if (removed<1 || removed>6) throw new AssertionError("Edit invalidation");
        pause(data);
        if (data.restore()!=1 || data.restore()!=0) throw new AssertionError("Edit ownership");
        if (!Arrays.equals(old,0,old.length,editable.words,0,editable.count*7)) throw new AssertionError("Bad restore");
        System.out.printf("EXACT_STREAM pages=%d batches=%d units=%d windows=%d rectangles=%d corners=%d bytes=%d edit=%d%n",
                data.pages,data.batches.size(),area,windows,segments,corners,data.bytes,removed);
    }

    private static void pause(StormExactData data) {
        var id=java.util.UUID.randomUUID();
        var slot=new StormExactPause();
        var done=java.util.concurrent.CompletableFuture.completedFuture(data);
        long t=Long.MAX_VALUE-5; // monotonic clock wrap
        slot.offer(id,t,done);
        if (slot.take(id,t+StormExactPause.LIFETIME-1).join()!=data || slot.take(id,t)!=null)
            throw new AssertionError("One owner");
        slot.offer(id,t,done);
        if (slot.take(id,t+StormExactPause.LIFETIME)!=null) throw new AssertionError("Stale");
        slot.offer(id,t,done);
        if (slot.take(java.util.UUID.randomUUID(),t)!=null || slot.take(id,t)!=null)
            throw new AssertionError("Different stage");
        var work=new java.util.concurrent.CompletableFuture<StormExactData>();
        slot.offer(id,t,work);
        slot.clear();
        work.complete(data);
        if (slot.take(id,t)!=null) throw new AssertionError("Stops must invalidate unfinished work");
        work=new java.util.concurrent.CompletableFuture<>();
        slot.offer(id,t,work);
        var next=slot.take(id,t);
        if (next.isDone()) throw new AssertionError("Incorrect worker wait");
        work.complete(data);
        if (next.join()!=data) throw new AssertionError("Worker handoff");
        slot.offer(id,t,java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException()));
        if (slot.take(id,t).join()!=null) throw new AssertionError("Worker failure must cold start");
    }

    private static void lighting() {
        int n=0;
        var points=new Vector3f[]{new Vector3f(),new Vector3f(),new Vector3f(),new Vector3f()};
        var seen=new Vector3f();
        var normal=new Vector3f();
        var eye=new Vector3f(5.125f,-3.875f,.5f);
        for (int i=0;i<12;i++) {
            var view=new Matrix4f().translate(.03f,-.02f,.04f)
                    .rotateX((float)(Math.PI*(i-5)/13)).rotateY((float)(Math.PI*i/6)).rotateZ(.08f);
            var inverse=new Matrix4f(view).invert();
            for (int axis=0;axis<3;axis++) for (int side=0;side<2;side++) {
                int u=(axis+2-side)%3,v=3-axis-u;
                normal.zero().setComponent(axis,side*2-1);
                view.transformDirection(normal);
                for (int j=0;j<4;j++) {
                    points[j].zero().setComponent(axis,side).setComponent(u,j==1||j==2?1:0)
                            .setComponent(v,j<2?0:1).sub(eye);
                    view.transformPosition(points[j]);
                }
                if (!StormAtlas.lightPosition(inverse,points,normal,seen))
                    throw new AssertionError("Near face skipped");
                seen.add(eye);
                if ((int)Math.floor(seen.get(axis))!=side*2-1 || (int)Math.floor(seen.get(u))!=0
                        || (int)Math.floor(seen.get(v))!=0)
                    throw new AssertionError("Light lookup not beside the face "+seen);
                n++;
            }
        }
        for (float v:new float[]{Float.NaN, Float.POSITIVE_INFINITY, -32.005f, 128.5f}) {
            for (var point:points) point.set(v,0,0);
            if (StormAtlas.lightPosition(new Matrix4f(),points,normal.set(0,1,0),seen))
                throw new AssertionError("Invalid light sample reached the level");
        }
        System.out.println("HOST_LIGHT faceQueries="+n+" invalidRejected=4");
    }

    private static void atlas() {
        lighting();
        int directions=0;
        // Native cube orientation. U points to camera-right on vertical faces.
        // V points down, except for cap faces where it follows the +/-Z axis.
        for (int axis=0;axis<3;axis++) for (int side=0;side<2;side++) {
            int mask=0;
            for (int j=0;j<4;j++) {
                int u=(axis+2-side)%3;
                int[] p=new int[3];
                p[axis]=side;
                p[u]=j==1 || j==2?1:0;
                p[3-axis-u]=j>=2?1:0;
                int right=axis==0 ? side==0?p[2]:1-p[2] : axis==2 && side==0?1-p[0]:p[0];
                int down=axis!=1 ? 1-p[1] : side==1?p[2]:1-p[2];
                int uv=StormAtlas.uvBits(axis,side,j);
                if (uv!=(right|down<<1)) throw new AssertionError("Unexpected tile UV");
                mask|=1<<uv;
            }
            // Vary the baked stride and corner order. Two faces may use different
            // sprites or rotations even when they belong to the same vanilla state.
            for (int step:new int[]{6,8,12}) for (int phase=0;phase<4;phase++) {
                int[] raw=new int[step*4];
                float[] packed=new float[16];
                for (int j=0;j<4;j++) {
                    int i=step*((j+phase)&3),u=(axis+2-side)%3;
                    raw[i+axis]=Float.floatToIntBits(side);
                    raw[i+u]=Float.floatToIntBits(j==1 || j==2?1:0);
                    raw[i+3-axis-u]=Float.floatToIntBits(j>=2?1:0);
                    raw[i+4]=Float.floatToIntBits(j*.25f);
                    raw[i+5]=Float.floatToIntBits(1-j*.25f);
                }
                if (!StormAtlas.orient(axis,side,raw,packed,8))
                    throw new AssertionError("Rejected baked cube");
                for (int j=0;j<4;j++) if (packed[8+j*2]!=j*.25f || packed[9+j*2]!=1-j*.25f)
                    throw new AssertionError("Wrong baked UV order");
                System.arraycopy(raw,step,raw,0,step);
                if (StormAtlas.orient(axis,side,raw,packed,8))
                    throw new AssertionError("Duplicated vertex accepted");
                raw[axis]=Float.floatToIntBits(.5f);
                if (StormAtlas.orient(axis,side,raw,packed,8))
                    throw new AssertionError("Non-cube face accepted");
            }
            if (mask!=15) throw new AssertionError("Missing tile corner");
            directions++;
        }
        for (int state=0;state<=28;state++) {
            if (StormAtlas.material(state)!=(state>0 && state<28 && (state<14 || state>16)))
                throw new AssertionError("Unexpected eye or unsupported palette slot");
        }
        var samples=new float[]{.12f,.15f,.13f,.16f};
        for (int k=0;k<2;k++) {
            float first=StormAtlas.coord(samples,k,false),last=StormAtlas.coord(samples,k,true);
            if (!(samples[k]<first && first<last && last<samples[k+2]))
                throw new AssertionError("Tile escaped the sprite");
        }
        int old=0;
        for (int j=0;j<=5000;j++) {
            float d=j*.01f;
            int f=StormAtlas.fade(d);
            if (f<old || f>old+1 || (d<=13 && f!=0) || (d>=30 && f!=255))
                throw new AssertionError("Discontinuous tile shading at "+d);
            old=f;
        }
        int checked=0;
        var random=new java.util.Random(152449);
        for (int i=0;i<50_000;i++) {
            float[] x=new float[4],y=new float[4],w=new float[4];
            int common=31;
            for (int j=0;j<4;j++) {
                w[j]=random.nextFloat(-1024,1024);
                x[j]=random.nextFloat(-2048,2048);
                y[j]=random.nextFloat(-2048,2048);
                common&=StormAtlas.outside(x[j],y[j],w[j]);
            }
            if (common==0) continue;
            checked++;
            // Convexity test in homogeneous space, including quads crossing W=0.
            for (int t=0;t<=16;t++) for (int q=0;q<=16;q++) {
                float a=t/16f,b=q/16f;
                float[] weight={(1-a)*(1-b),a*(1-b),a*b,(1-a)*b};
                float X=0,Y=0,W=0;
                for (int j=0;j<4;j++) {
                    X+=x[j]*weight[j];
                    Y+=y[j]*weight[j];
                    W+=w[j]*weight[j];
                }
                if (Math.abs(X)<=W && Math.abs(Y)<=W)
                    throw new AssertionError("Rejected visible tile");
            }
        }
        if (checked<2000 || StormAtlas.outside(Float.NaN,0,1)!=0)
            throw new AssertionError("Bad clip guard");
        System.out.printf("EXACT_TILE directions=%d uvCorners=24 bakedCases=72 fadeSamples=5001 rejected=%d%n",directions,checked);
    }

    // Audit the same unit rectangles, using an independent, strictly smaller
    // camera clip. Any rejected face must be entirely outside a single plane.
    private static void camera(StormExactData data,String label,float fov,Vector3d eye,Vector3d target) {
        camera(data,label,fov,eye,target,data.rest);
    }

    private static void animated(StormExactData data,String label,int owner,StormFrame frame,Vector3d target) {
        var eye=new Vector3d(target).add(2.3,3.7,3.0);
        frame.deform(data.rig.bind(owner,eye.x,eye.y,eye.z),eye);
        frame.deform(data.rig.bind(owner,target.x,target.y,target.z),target);
        camera(data,label,57,eye,target,frame);
    }

    private static void camera(StormExactData data,String label,float fov,Vector3d eye,Vector3d target,StormFrame frame) {
        var controls=new float[StormRig.CAPACITY*16];
        var ref=new Vector3d();
        double error=0;
        var look=new Matrix4f().lookAt((float)eye.x,(float)eye.y,(float)eye.z,(float)target.x,(float)target.y,(float)target.z,0,1,0);
        var p=new Matrix4f().setPerspective((float)Math.toRadians(fov),16f/9,.05f,256);
        var clip=new Matrix4f(p).mul(look);
        var v=new Vector4f();
        var q=new Vector3f();
        int pages=0,rects=0,units=0,draw=0,nativeFaces=0,mixed=0;
        for (var batch:data.batches) for (var span:batch.spans) {
            if (!span.opaque || !StormAtlas.near(span.distance2(frame,eye)) || !span.visible(frame,clip)) continue;
            pages++;
            frame.palette(batch.family,controls);
            var w=batch.words;
            for (int k=7*span.first;k<7*span.end;k+=7) {
                int x=(w[k]&8191)-4096,y=(w[k]>>>13&8191)-4096,z=(w[k+1]&8191)-4096;
                int axis=w[k+1]>>>25&3,side=w[k+1]>>>27&1,u=(axis+2-side)%3;
                int width=1+(w[k+1]>>>13&63),height=1+(w[k+1]>>>19&63);
                if (!StormAtlas.material(w[k]>>>26)) throw new AssertionError("Eye in ordinary material span");
                if (width*height>1) for (int j=1;j<4;j++) {
                    if ((w[k+2]>>>(8+j*6)&63)!=(w[k+2]>>>8&63) || w[k+3]!=w[k+3+j] ||
                            (w[k+2]>>>(2*j)&3)!=(w[k+2]&3)) throw new AssertionError("Unsafe split");
                }
                rects++;
                for (int dv=0;dv<height;dv++) for (int du=0;du<width;du++) {
                    units++;
                    int raw=31,relaxed=31,min=255,max=0;
                    for (int j=0;j<4;j++) {
                        int a=du+(j==1 || j==2?1:0),b=dv+(j>=2?1:0);
                        q.set(x+(axis==0?side:u==0?a:b),y+(axis==1?side:u==1?a:b),z+(axis==2?side:u==2?a:b));
                        if (batch.owner>=2) {
                            var skin=new Skin(batch.family,(w[k+2]>>>(8+6*j))&63,Float.intBitsToFloat(w[k+3+j]));
                            frame.deform(skin,ref.set(q));
                            StormStockSkin.deform(controls,16*skin.first(),(float)skin.mix(),q);
                            error=Math.max(error,ref.distance(q.x,q.y,q.z));
                        }
                        int blend=StormAtlas.fade((float)eye.distance(q.x,q.y,q.z));
                        min=Math.min(min,blend);
                        max=Math.max(max,blend);
                        clip.transform(v.set(q,1));
                        raw&=(v.x< -v.w?1:0)|(v.x>v.w?2:0)|(v.y< -v.w?4:0)|(v.y>v.w?8:0)|(v.w<0?16:0);
                        p.transform(v.set(look.transformPosition(q),1));
                        relaxed&=StormAtlas.outside(v.x,v.y,v.w);
                    }
                    if (relaxed!=0 && (raw&relaxed)==0) throw new AssertionError("Rejected visible unit tile");
                    if (relaxed!=0) continue;
                    draw++;
                    if (min<255) nativeFaces++;
                    if (min<255 && max>0) mixed++;
                }
            }
        }
        if (pages==0 || draw==0 || nativeFaces==0 || draw==units) throw new AssertionError("Missing material coverage");
        if (!(error<.002)) throw new AssertionError("Off-axis tile vertex "+label+" error="+error);
        System.out.printf("EXACT_CAM %s pages=%d rects=%d units=%d visible=%d native=%d mixed=%d peak=%.7f%n",
                label,pages,rects,units,draw,nativeFaces,mixed,error);
    }

    private static void fingerprint(StormExactData data) throws java.security.NoSuchAlgorithmException {
        var hash=java.security.MessageDigest.getInstance("SHA-256");
        var bytes=java.nio.ByteBuffer.allocate(64*1024).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var words=bytes.asIntBuffer();
        for (var batch:data.batches) {
            int size=batch.count*StormExactData.WORDS;
            for (int from=0;from<size;from+=words.capacity()) {
                int n=Math.min(size-from,words.capacity());
                words.clear().put(batch.words,from,n);
                hash.update(bytes.array(),0,n*Integer.BYTES);
            }
        }
        System.out.println("EXACT_WORDS littleEndianSHA256="+java.util.HexFormat.of().formatHex(hash.digest()));
    }

    public static void main(String[] args) throws Exception {
        atlas();
        var data=new StormExactData(new StormRig(StormDesign.from(Path.of(args[0]))));
        fingerprint(data);
        // The real-world lighting control slab must use the same material
        // as the 13 x 13 patch directly under these camera positions.
        var volume=data.rig.design().volume();
        for (int x=-955;x<=-943;x++) for (int z=239;z<=251;z++) {
            int material=volume.stateAt(x,-334,z);
            if (volume.groupAt(x,-334,z)!=2 || volume.stateAt(x,-333,z)!=0
                    || !"minecraft:blackstone".equals(volume.palette().get(material)))
                throw new AssertionError("Near light control no longer matches this surface");
        }
        System.out.println("HOST_CONTROL group=2 blackstone=169");
        new ExactStreamAudit().run(data);
        camera(data,"near",57,new Vector3d(-946.2,-329.9,248.5),new Vector3d(-948.5,-333.6,245.5));
        camera(data,"side",43,new Vector3d(-946.45,-330.84,242.65),new Vector3d(-948.5,-332.48,245.5));
        camera(data,"transition",46,new Vector3d(-946.2,-309,248.5),new Vector3d(-948.5,-333,245.5));
        camera(data,"molar",64,new Vector3d(2,-575,996),new Vector3d(45,-600,958));
        var bite=new StormScore.Cue(StormScore.Beat.BITE,834,1,6,9,2,824);
        var sweep=new StormScore.Cue(StormScore.Beat.SWEEP,443,2,6,9,2,430);
        animated(data,"bite",13,data.rig.frame(StormScore.sample(889,bite)),new Vector3d(2,-578,996));
        animated(data,"sweep",2,data.rig.frame(StormScore.sample(495,sweep)),new Vector3d(-948.5,-333.6,245.5));
    }
}
