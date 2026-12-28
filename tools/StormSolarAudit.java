package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.skin.StormScarIndex;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Independent flat solar-depth reference. Do not use a pack with custom shadow distortion. */
public final class StormSolarAudit {
    private static final int GROUP=16*StormRig.CAPACITY;
    private static final int[] FACES={0,1,3,2,4,5,7,6,0,1,5,4,2,3,7,6,0,2,6,4,1,3,7,5};
    private final class Streams implements SurfacePages.Writer {
        final Stream[] groups=new Stream[SurfacePages.COUNT];
        final boolean base;
        Streams(boolean base) { this.base=base; }
        @Override public void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int ao,int owner,StormRig.Skin skin) {
            if (base) scars.vertex(batch,x,y,z,axis,sign);
            var p=groups[batch];
            if (p==null) groups[batch]=p=new Stream();
            if (p.data.length==p.n) p.data=Arrays.copyOf(p.data,p.n*2);
            p.data[p.n++]=(x&65535)|(y<<16);
            p.data[p.n++]=(z&65535)|(skin.first()<<16)|(skin.group()<<24)|(state==14||state==15?1<<31:0);
            p.data[p.n++]=Float.floatToIntBits((float)skin.mix());
        }
        void draw(BitSet[] rejected) {
            for (int j=0;j<groups.length;j++) {
                var s=groups[j];
                if (s==null || base && sliced && trunk[j]) continue;
                int[] v=s.data;
                for (int i=0;i<s.n;i+=12) {
                    if (v[i+1]<0 || rejected!=null && rejected[j]!=null && rejected[j].get(i/12)) continue;
                    for (int k=0;k<4;k++) {
                        int n=i+3*k, xy=v[n], zw=v[n+1];
                        temp.set((short)xy,(short)(xy>>>16),(short)zw);
                        if (animated && (zw>>>24)>1) deform((zw>>>24)*GROUP+16*(zw>>>16&255),Float.intBitsToFloat(v[n+2]));
                        project(k,temp.x,temp.y,temp.z);
                    }
                    quad(0,1,2,3);
                }
            }
        }
    }
    private static final class Stream { int[] data=new int[192];int n; }
    private final StormRig rig;
    private final StormScarIndex scars;
    private final Streams surface;
    private final double[] knots=new double[GROUP*21],clip=new double[16],x=new double[8],y=new double[8],z=new double[8];
    private final Quaterniond q=new Quaterniond();
    private final Vector3d temp=new Vector3d();
    private int w,h;
    private float[] before,after,reference;
    private boolean animated,sliced,checkSlice;
    private final boolean[] trunk=new boolean[SurfacePages.COUNT];
    private int[][] holes;
    private final int[] limits=new int[6];

    private final VolumeSurface.Detail detail;
    private StormSolarAudit(Path model,VolumeSurface.Detail detail) throws IOException {
        this.detail=detail;
        rig=new StormRig(StormDesign.from(model));
        var volume=new VolumeSurface(rig,detail==null?VolumeSurface.Detail.STANDARD:detail);
        surface=new Streams(true);
        var pages=new SurfacePages(rig,surface);
        scars=new StormScarIndex(volume.nativeArea());
        volume.bake(StormWindows.outside(pages));
        var list=pages.finish();
        for (int i=0;i<list.length;i++) trunk[i]=list[i]!=null && list[i].family()==0;
    }

    private void deform(int k,double b) {
        double a=1-b,sign=0;
        var f=knots;
        for (int j=0;j<4;j++) sign+=f[k+j]*f[k+16+j];
        double w=sign<0?-b:b;
        q.set(a*f[k]+w*f[k+16],a*f[k+1]+w*f[k+17],a*f[k+2]+w*f[k+18],a*f[k+3]+w*f[k+19]).normalize();
        for (int j=0;j<3;j++) temp.setComponent(j,temp.get(j)-(a*f[k+4+j]+b*f[k+20+j]));
        q.transform(temp);
        for (int j=0;j<3;j++) temp.setComponent(j,temp.get(j)+(a*f[k+8+j]+b*f[k+24+j]));
    }
    private void project(int i,double a,double b,double c) {
        var m=clip;
        x[i]=(m[0]*a+m[4]*b+m[8]*c+m[12]+1)*w*.5-.5;
        y[i]=(m[1]*a+m[5]*b+m[9]*c+m[13]+1)*h*.5-.5;
        z[i]=(m[2]*a+m[6]*b+m[10]*c+m[14]+1)*.5;
    }

    private void quad(int a,int b,int c,int d) { triangle(a,b,c); triangle(c,d,a); }
    private void triangle(int a,int b,int c) {
        double x0=x[a],y0=y[a],z0=z[a];
        int xMin=Math.max(0,(int)Math.ceil(Math.min(x0,Math.min(x[b],x[c]))));
        int xMax=Math.min(w-1,(int)Math.floor(Math.max(x0,Math.max(x[b],x[c]))));
        if (xMax<xMin) return;
        int yMin=Math.max(0,(int)Math.ceil(Math.min(y0,Math.min(y[b],y[c]))));
        int yMax=Math.min(h-1,(int)Math.floor(Math.max(y0,Math.max(y[b],y[c]))));
        if (yMax<yMin) return;
        double dx=x[b]-x0,dy=y[b]-y0,ex=x[c]-x0,ey=y[c]-y0;
        double det=dx*ey-dy*ex;
        if (Math.abs(det)<1.e-10) return;
        dy/=det; dx/=det; ex/=det; ey/=det;
        for (int j=yMin;j<=yMax;j++) for (int i=xMin;i<=xMax;i++) {
            double u=(i-x0)*ey-(j-y0)*ex,v=(j-y0)*dx-(i-x0)*dy;
            if (u<0 || v<0 || u+v>1) continue;
            float depth=(float)Math.max(0,z0+u*(z[b]-z0)+v*(z[c]-z0));
            int p=i+j*w;
            if (depth<reference[p]) reference[p]=depth;
        }
    }

    /** Direct SVOL control. Subtract the entire box of the rectangular cut only when
     * every originally occupied cell in that box is on the recorded hole list. */
    private void original(int a,int b,int c,int d,int e,int f,int state,int group) {
        if (state==14 || state==15) return;
        int i=limits[0],j=limits[1],k=limits[2],u=limits[3],v=limits[4],w=limits[5];
        if (holes.length==0 || i>=d || j>=e || k>=f || u<=a || v<=b || w<=c) {
            box(a,b,c,d,e,f);
            return;
        }
        box(a,b,c,Math.min(i,d),e,f);
        box(Math.max(a,u),b,c,d,e,f);
        a=Math.max(i,a);d=Math.min(d,u);
        box(a,b,c,d,Math.min(e,j),f);
        box(a,Math.max(b,v),c,d,e,f);
        b=Math.max(b,j);e=Math.min(e,v);
        box(a,b,c,d,e,Math.min(f,k));
        box(a,b,Math.max(c,w),d,e,f);
    }
    private void box(int a,int b,int c,int d,int e,int f) {
        if (a>=d || b>=e || c>=f) return;
        int rejected=15;
        for (int i=0;i<8;i++) {
            project(i,(i&1)==0?a:d,(i&2)==0?b:e,(i&4)==0?c:f);
            rejected&=(x[i]<0?1:0)|(x[i]>=w?2:0)|(y[i]<0?4:0)|(y[i]>=h?8:0);
        }
        if (rejected!=0) return;
        for (int j=0;j<FACES.length;j+=4) quad(FACES[j],FACES[j+1],FACES[j+2],FACES[j+3]);
    }

    private void verifySlice(Path input) {
        var query=new StormSolarSlice();
        var volume=rig.design().volume();
        float[] raw=new float[16];
        for (int i=0;i<16;i++) raw[i]=(float)clip[i];
        var matrix=new org.joml.Matrix4f().set(raw);
        if (!query.select(volume,matrix)) throw new AssertionError("Unexpected fallback");
        int[] boxes={0};
        for (int group=0;group<2;group++)
            volume.forGroup(group,(a,b,c,d,e,f,state,id)->{
                if (state==14 || state==15) return;
                int out=15;
                for (int i=0;i<8;i++) {
                    double u=(i&1)==0?a:d,v=(i&2)==0?b:e,w=(i&4)==0?c:f;
                    double x=clip[0]*u+clip[4]*v+clip[8]*w+clip[12];
                    double y=clip[1]*u+clip[5]*v+clip[9]*w+clip[13];
                    out&=(x>2.015625?1:0)|(x< -2.015625?2:0)|(y>2.015625?4:0)|(y< -2.015625?8:0);
                }
                if (out==0) boxes[0]++;
            });
        if (boxes[0]*6!=query.faces() || !query.select(volume,matrix) || query.changed())
            throw new AssertionError("Light-space box selection or cache mismatch");
        if (volume.select(0,0,query) || query.select(volume,new org.joml.Matrix4f().translation(-8,-389,-5))
                || query.select(volume,new org.joml.Matrix4f().perspective(1,1,.1f,512))
                || query.select(volume,new org.joml.Matrix4f().translation(-2.04f,0,0).scale(.001f)))
            throw new AssertionError("Expected bounded fallback");
        long[] times=new long[129];
        for (int i=-64;i<times.length;i++) {
            long start=System.nanoTime();
            if (!query.select(volume,matrix) || query.changed())
                throw new AssertionError("Cache was poisoned by failed selection");
            if (i>=0) times[i]=System.nanoTime()-start;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"SUN_SELECT %s boxes=%d vertices=%d bytes=%d p50_us=%.2f p95_us=%.2f%n",
                input.getFileName(),boxes[0],query.faces()*4,query.faces()*64,times[64]*.001,times[122]*.001);
    }

    private boolean originalSupported() {
        if (animated) return false;
        if (holes.length==0) return true;
        long cells=1;
        for (int i=0;i<3;i++) {
            limits[i]=Integer.MAX_VALUE;
            limits[i+3]=Integer.MIN_VALUE;
            for (var p:holes) {
                limits[i]=Math.min(limits[i],p[i]);
                limits[i+3]=Math.max(limits[i+3],p[i]+1);
            }
            cells*=limits[i+3]-limits[i];
        }
        if (cells>8192) return false;
        int n=0;
        for (int i=limits[0];i<limits[3];i++)
            for (int j=limits[1];j<limits[4];j++)
                for (int k=limits[2];k<limits[5];k++)
                    if (rig.design().volume().stateAt(i,j,k)!=0) n++;
        return n==holes.length;
    }

    private float[] read(DataInputStream data) throws IOException {
        var result=new float[w*h];
        for (int i=0;i<result.length;i++) {
            float v=data.readFloat();
            if (!(v>=0 && v<=1)) throw new IOException("Invalid depth");
            result[i]=v;
        }
        return result;
    }

    private void run(Path input) throws IOException {
        try (var data=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(input))))) {
            int version=data.readInt();
            if (version!=0x53554e31 && version!=0x53554e32) throw new IOException("Wrong capture format");
            w=data.readInt(); h=data.readInt();
            if (w<16 || h<16 || w>2048 || h>2048) throw new IOException("Invalid viewport");
            animated=data.readBoolean();
            sliced=version==0x53554e32 && data.readBoolean() && detail==null;
            for (int i=0;i<clip.length;i++) clip[i]=data.readFloat();
            for (int i=0;i<knots.length;i++) knots[i]=data.readFloat();
            if (clip[3]!=0 || clip[7]!=0 || clip[11]!=0 || clip[15]!=1
                    || !Arrays.stream(clip).allMatch(Double::isFinite) || !Arrays.stream(knots).allMatch(Double::isFinite))
                throw new IOException("Not an orthographic frame");
            int n=data.readInt();
            if (n<0 || n>2048) throw new IOException("Unexpected edit count");
            holes=new int[n][];
            for (int i=0;i<n;i++) {
                long p=data.readLong();
                holes[i]=new int[]{(int)(p>>38),(int)(p<<52>>52),(int)(p<<26>>38)};
            }
            before=read(data);
            after=read(data);
            if (data.read()!=-1) throw new IOException("Unexpected tail");
        }
        if (detail!=null && !originalSupported()) return;
        var plan=scars.plan(rig,(x,y,z)->!StormWindows.CORE.owners.contains(x,y,z)
                && !StormWindows.JAW.owners.contains(x,y,z));
        for (int[] hole:holes)
            if (!plan.add(hole[0],hole[1],hole[2])) throw new IOException("Unsupported hole");
        var extra=new Streams(false);
        var pages=new SurfacePages(rig,extra);
        plan.bake(pages);
        var cells=new StormEdits(rig.design().volume());
        for (var p:holes) cells.dig(p[0],p[1],p[2]);
        for (var site:StormWindows.values()) StormPatch.bake(rig,cells.window(site.halo),site.owners,pages);
        pages.finish();
        reference=before.clone();
        surface.draw(plan.hide());
        if (sliced) {
            verifySlice(input);
            if (holes.length!=0) throw new IOException("Unexpected trunk substitution with known cuts");
            // Draw the complete sparse source, with no visibility or work-budget
            // selection. This is intentionally independent of the runtime box query.
            for (int g=0;g<2;g++) rig.design().volume().forGroup(g,this::original);
        }
        extra.draw(null);
        if (detail!=null) {
            var estimated=mask(reference);
            reference=before.clone();
            rig.design().volume().forEach(this::original);
            lod(input,estimated,mask(reference));
            return;
        }
        stats(input,"geometry");
        Trial trial=null;
        String file=input.getFileName().toString();
        String prefix=checkSlice?"Seven":"Six";
        if (file.startsWith(prefix)) {
            String name=file.substring(prefix.length()).replace(".sun","");
            if (checkSlice && java.util.Set.of("Far","Repeat","Tilt","Afternoon").contains(name) && !sliced)
                throw new AssertionError("Trunk substitution inactive");
            if (java.util.Set.of("Far","Repeat","TwiceDiagA","TwiceDiagB","ReuseDiagA","Move2","Move3","Full","Open","Restore","Up").contains(name)) {
                trial=new Trial(mask(reference),mask(after),after,before,clip.clone(),knots.clone());
                trials.put(name,trial);
            }
        }
        if (originalSupported()) {
            reference=before.clone();
            rig.design().volume().forEach(this::original);
            stats(input,"svol");
            if (trial!=null) trial.original=mask(reference);
            if (checkSlice && (!mask(reference).equals(mask(after)) || file.equals("SevenFar.sun") && mask(after).isEmpty()))
                throw new AssertionError("Incorrect SVOL silhouette");
        } else if (checkSlice) {
            throw new AssertionError("Expected static source");
        }
    }

    /** Exact 2D nearest filled texel distances at mismatches, in source blocks.
     * Each row is solved by two linear sweeps. Search the aligned column of
     * those row minima, stopping once no further row can beat the current best. */
    private int distances(BitSet from,BitSet target,double[] samples,int n,double pitch) {
        int[] row=new int[w*h];
        for (int j=0;j<h;j++) {
            int near=-2*w;
            for (int i=0;i<w;i++) {
                int p=j*w+i;
                if (target.get(p)) near=i;
                row[p]=near<0?Integer.MAX_VALUE:(i-near)*(i-near);
            }
            near=2*w;
            for (int i=w-1;i>=0;i--) {
                int p=j*w+i;
                if (target.get(p)) near=i;
                if (near<w) row[p]=Math.min(row[p],(i-near)*(i-near));
            }
        }
        for (int p=from.nextSetBit(0);p>=0;p=from.nextSetBit(p+1)) {
            if (target.get(p)) continue;
            long d=row[p];
            for (int dy=1;dy<h && dy*dy<d;dy++) {
                if (p>=dy*w) d=Math.min(d,(long)row[p-dy*w]+dy*dy);
                if (p+dy*w<w*h) d=Math.min(d,(long)row[p+dy*w]+dy*dy);
            }
            samples[n++]=d==Integer.MAX_VALUE?Double.POSITIVE_INFINITY:pitch*Math.sqrt(d);
        }
        return n;
    }

    private void lod(Path input,BitSet estimated,BitSet source) {
        double u=2./w/Math.sqrt(clip[0]*clip[0]+clip[4]*clip[4]+clip[8]*clip[8]);
        double v=2./h/Math.sqrt(clip[1]*clip[1]+clip[5]*clip[5]+clip[9]*clip[9]);
        double dot=clip[0]*clip[1]+clip[4]*clip[5]+clip[8]*clip[9];
        if (!Double.isFinite(u) || Math.abs(u-v)>u*1.e-5 || Math.abs(dot)>1.e-5*4/(w*h*u*v))
            throw new IllegalArgumentException("Expected square texels with perpendicular axes");
        var changed=change(source,estimated);
        double[] d=new double[changed.cardinality()+1];
        int missed=distances(source,estimated,d,0,u);
        int n=distances(estimated,source,d,missed,u);
        Arrays.sort(d,0,n);
        var tile=new int[256];
        for (int i=changed.nextSetBit(0);i>=0;i=changed.nextSetBit(i+1))
            tile[((i/w)*16/h)*16+(i%w)*16/w]++;
        int hot=0;
        for (int i=1;i<tile.length;i++) if (tile[i]>tile[hot]) hot=i;
        System.out.printf(Locale.ROOT,"SUN_LOD %s %s source=%d miss=%d extra=%d changed=%.4f%% pitch=%.5f p95=%.3f max=%.3f peakTile=%d,%d count=%d%n",
                input.getFileName(),detail,source.cardinality(),missed,n-missed,100.0*n/(w*h),u,
                d[Math.max(0,(int)Math.ceil(n*.95)-1)],d[Math.max(0,n-1)],hot%16,hot/16,tile[hot]);
    }


    private BitSet mask(float[] depth) {
        var bits=new BitSet(depth.length);
        for (int p=0;p<depth.length;p++) if (depth[p]<before[p]-2.e-6) bits.set(p);
        return bits;
    }
    private static BitSet change(BitSet a,BitSet b) {
        var delta=(BitSet)a.clone();
        delta.xor(b);
        return delta;
    }
    private static final class Trial {
        final BitSet geometry,actual;
        final double[] clip,knots;
        final float[] depth,start;
        BitSet original;
        Trial(BitSet geometry,BitSet actual,float[] depth,float[] start,double[] clip,double[] knots) {
            this.geometry=geometry;
            this.actual=actual;
            this.depth=depth;
            this.start=start;
            this.clip=clip;
            this.knots=knots;
        }
    }
    private final java.util.Map<String,Trial> trials=new java.util.HashMap<>();
    private void compare(String left,String right) {
        Trial a=trials.get(left),b=trials.get(right);
        if (a==null || b==null || a.depth.length!=b.depth.length) return;
        boolean aligned=Arrays.equals(a.clip,b.clip) && Arrays.equals(a.knots,b.knots);
        int n=0;
        float max=0;
        for (int i=0;i<a.depth.length;i++) if (a.depth[i]!=b.depth[i]) {
            n++;
            max=Math.max(max,Math.abs(a.depth[i]-b.depth[i]));
        }
        var actual=change(a.actual,b.actual);
        var geometry=change(a.geometry,b.geometry);
        System.out.printf(Locale.ROOT,"SUN_DELTA %s->%s sameTransform=%b sameBackground=%b geometry=%d actual=%d error=%d changedDepth=%d maxDelta=%.7g",
                left,right,aligned,Arrays.equals(a.start,b.start),geometry.cardinality(),actual.cardinality(),
                change(actual,geometry).cardinality(),n,max);
        if (a.original!=null && b.original!=null) {
            var raw=change(a.original,b.original);
            System.out.printf(Locale.ROOT," rawChange=%d rawError=%d",raw.cardinality(),change(raw,actual).cardinality());
        }
        System.out.println();
        if (left.equals("Far") && (!aligned || n!=0 || !Arrays.equals(a.start,b.start)))
            throw new AssertionError("Unstable repeated solar projection");
        if (left.equals("Full")) {
            if (!aligned || !Arrays.equals(a.start,b.start) || a.original==null || b.original==null ||
                    !actual.equals(change(a.original,b.original)) ||
                    (right.equals("Open") ? actual.isEmpty() : n!=0))
                throw new AssertionError("The opening or restoration differs from the original volume");
        }
        if (left.equals("TwiceDiagA") && (!aligned || !Arrays.equals(a.start,b.start) ||
                (right.equals("TwiceDiagB") ? n!=0 : actual.cardinality()>16 || max>1.e-4)))
            throw new AssertionError("Unstable repeated solar projection");
    }
    private void compare() {
        if (checkSlice) compare("Far","Repeat");
        compare("Full","Open");
        compare("Full","Restore");
        compare("Open","Up");
        compare("TwiceDiagA","TwiceDiagB");
        compare("TwiceDiagA","ReuseDiagA");
        compare("TwiceDiagB","Move2");
        compare("Move2","Move3");
    }

    private boolean lit(int p) { return reference[p]>=before[p]-2.e-6; }
    private void stats(Path input,String source) {
        int wanted=0,actual=0,missing=0,extra=0,interior=0,deep=0,overwritten=0;
        var errors=new float[reference.length];
        int n=0;
        for (int p=0;p<reference.length;p++) {
            boolean a=!lit(p), b=after[p]<before[p]-2.e-6;
            if (a) wanted++;
            if (b) actual++;
            if (a!=b) {
                if (a) missing++; else extra++;
                int i=p%w,j=p/w;
                boolean edge=false;
                for (int u=Math.max(i-1,0);u<=Math.min(w-1,i+1);u++)
                    for (int v=Math.max(j-1,0);v<=Math.min(h-1,j+1);v++)
                        if (lit(u+v*w)==a) edge=true;
                if (!edge) interior++;
            }
            if (after[p]>before[p]+1.e-6) overwritten++;
            if (a && b) {
                errors[n]=Math.abs(reference[p]-after[p]);
                if (errors[n++]>1.e-4) deep++;
            }
        }
        Arrays.sort(errors,0,n);
        System.out.printf(Locale.ROOT,
                "SUN_COMPARE %s %s expected=%d actual=%d miss=%d extra=%d interior=%d overwritten=%d depthP99=%.7g depthOutliers=%d%n",
                input.getFileName(),source,wanted,actual,missing,extra,interior,overwritten,errors[(int)(n*.99)],deep);
        if (source.equals("geometry") && (interior!=0 || overwritten!=0 || missing+extra>Math.max(4,wanted/5000)))
            throw new AssertionError("Mismatched geometry or a different shader projection");
    }

    public static void main(String[] args) throws IOException {
        try (var stream=Files.list(Path.of(args[1]))) {
            var names=stream.filter(p->p.getFileName().toString().endsWith(".sun")).sorted().toList();
            if (names.isEmpty() || names.size()>64) throw new IOException("Expected 1..64 isolated captures");
            var tiers=args.length>2 && args[2].equals("tiers") ? VolumeSurface.Detail.values() : new VolumeSurface.Detail[]{null};
            for (var detail:tiers) {
                var test=new StormSolarAudit(Path.of(args[0]),detail);
                test.checkSlice=args.length>2 && args[2].equals("slice");
                for (var input:names)
                    if (!test.checkSlice || input.getFileName().toString().startsWith("Seven")) test.run(input);
                test.compare();
            }
        }
    }
}
