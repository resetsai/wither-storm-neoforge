package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

public final class ExactAudit {
    private static final int N=66, PLANE=N*N, SIZE=N*PLANE;
    private static final int[] STEP={1,N,PLANE};
    private final short[] grid=new short[SIZE];
    private final byte[] mask=new byte[SIZE];
    private final StormRig rig;
    private final int[] perGroup=new int[21],units=new int[21],quads=new int[21],peak=new int[21];
    private int x0,y0,z0,group,area,n,tested,joins;
    private long surface,glass,seam;
    private Bounds bounds;
    private ExactAudit(StormRig rig) { this.rig=rig; }

    private void begin(ExactPage page) {
        bounds=page.bounds();
        x0=bounds.x0()&~63;
        y0=bounds.y0()&~63;
        z0=bounds.z0()&~63;
        area=n=0;
        group=page.group();
        Arrays.fill(grid,(short)0);
        Arrays.fill(mask,(byte)0);
        var region=new Bounds(x0-1,y0-1,z0-1,x0+65,y0+65,z0+65);
        rig.design().volume().forEach(region,(a,b,c,A,B,C,state,owner)->{
            for (int z=c;z<C;z++) for (int y=b;y<B;y++) {
                int row=at(x0,y,z);
                Arrays.fill(grid,row+a-x0,row+A-x0,(short)((owner<<8)|state));
            }
        });
    }
    private int at(int x,int y,int z) { return x-x0+1+(y-y0+1)*N+(z-z0+1)*PLANE; }
    private static boolean glass(int state) { return state==14 || state==15; }
    private boolean solid(int i) { return grid[i]!=0 && !glass(grid[i]&255); }

    private void quad(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                      StormRig.Skin a,StormRig.Skin b,StormRig.Skin c,StormRig.Skin d) {
        int u=(axis+(sign>0?1:2))%3,v=3-u-axis;
        int direction=1<<(2*axis+(sign>0?1:0));
        if (group>=2 && w*h!=1) throw new AssertionError("Skinned rectangle");
        for (int j=0;j<h;j++) for (int i=0;i<w;i++) {
            int p=at(x,y,z)+i*STEP[u]+j*STEP[v];
            int q=p+sign*STEP[axis];
            int other=grid[q]&255;
            if (grid[p]!=(group<<8|state) || (mask[p]&direction)!=0)
                throw new AssertionError("Wrong or repeated material");
            mask[p]|=(byte)direction;
            if (other==0) surface++;
            else if (!glass(other) || other==state) throw new AssertionError("Buried face");
            else if (glass(state)) seam++;
            else glass++;
            for (int k=0;k<4;k++) {
                int U=(k==1 || k==2)?STEP[u]:-STEP[u],V=k>=2?STEP[v]:-STEP[v];
                boolean side1=solid(q+U),side2=solid(q+V);
                int dark=side1 && side2?3:(side1?1:0)+(side2?1:0)+(solid(q+U+V)?1:0);
                if (ExactPage.light(ao,k)!=255-39*dark || (w*h>1 && ExactPage.light(ao,k)!=ExactPage.light(ao,0)))
                    throw new AssertionError("Lost AO");
            }
        }
        area+=w*h; n++;
        for (int k=0;k<4;k++) {
            int s=(k==1 || k==2)?w:0,t=k>=2?h:0,r=sign==1?1:0;
            int X=x+(axis==0?r:u==0?s:t),Y=y+(axis==1?r:u==1?s:t),Z=z+(axis==2?r:u==2?s:t);
            int i=at(X,Y,Z),common=group;
            if (X<bounds.x0() || X>bounds.x1() || Y<bounds.y0() || Y>bounds.y1()
                    || Z<bounds.z0() || Z>bounds.z1()) throw new AssertionError("Escaped page");
            if (group>=2) for (int l=0;l<8;l++) {
                int value=grid[i-(l&1)-((l&2)!=0?N:0)-((l&4)!=0?PLANE:0)];
                if (value!=0) common=StormRig.common(common,value>>8);
            }
            if (common!=group) joins++;
            if (common!=group || n==1 || n%257==0) {
                tested++;
                var skin=k==0?a:k==1?b:k==2?c:d;
                if (!skin.equals(rig.surface(group,common,X,Y,Z))) throw new AssertionError("Split seam");
            }
        }
    }

    private void run(ExactPages index) {
        long time=System.nanoTime(),emit=0;
        int id=0;
        var seen=new java.util.HashSet<Long>();
        for (var page:index.pages()) {
            begin(page);
            long key=((long)(x0>>6&65535)<<40)|((long)(y0>>6&65535)<<24)|((z0>>6&65535)<<8)|group;
            if (page.id()!=id++ || !seen.add(key)) throw new AssertionError("Repeated page");
            long t=System.nanoTime();
            page.emitFast(this::quad);
            emit+=System.nanoTime()-t;
            if (area!=page.units() || n!=page.faces()) throw new AssertionError("Wrong page totals");
            units[group]+=area;
            quads[group]+=n;
            peak[group]=Math.max(peak[group],n);
            perGroup[group]++;
        }
        for (int i=0;i<21;i++)
            System.out.printf("EXACT_PAGE g=%d pages=%d units=%d faces=%d peak=%d%n",i,perGroup[i],units[i],quads[i],peak[i]);
        System.out.printf("EXACT_CHECK air=%d glass=%d glassSeams=%d skinChecks=%d seamCorners=%d checkMs=%.1f emitAndCheckMs=%.1f%n",
                surface,glass,seam,tested,joins,(System.nanoTime()-time)*1e-6,emit*1e-6);
        if (surface!=44685070 || glass!=22662 || seam!=4316 || surface+glass+seam!=index.units())
            throw new AssertionError("Does not match the independent face census");
    }

    private static ExactPages measure(StormRig rig,boolean reference) {
        var timer=java.lang.management.ManagementFactory.getThreadMXBean();
        boolean supported=timer.isCurrentThreadCpuTimeSupported() && timer.isThreadCpuTimeEnabled();
        long cpu=supported?timer.getCurrentThreadCpuTime():0;
        long start=System.nanoTime();
        var index=reference?ExactPages.build(rig,0):ExactPages.build(rig);
        double elapsed=(System.nanoTime()-start)*1e-6;
        double core=supported?(timer.getCurrentThreadCpuTime()-cpu)*1e-6:Double.NaN;
        System.out.printf("EXACT pages=%d units=%d faces=%d bytes=%d elapsedMs=%.1f coreMs=%.1f reference=%b%n",
                index.pages().size(),index.units(),index.faces(),index.bytes(),elapsed,core,reference);
        return index;
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        boolean reverse=args.length>1 && args[1].equals("--reference-first");
        var first=measure(rig,reverse);
        var second=measure(rig,!reverse);
        var index=reverse?second:first;
        var full=reverse?first:second;
        // Compare the encoded owner, material, AO, seam codes, dimensions and order.
        if (index.sealed==0 || full.sealed!=0 || index.pages().size()!=full.pages().size())
            throw new AssertionError("Interior elimination changed the page count or was not exercised");
        for (int i=0;i<full.pages().size();i++)
            if (!index.pages().get(i).sameEncoding(full.pages().get(i)))
                throw new AssertionError("Changed encoding of page "+i);
        System.out.printf("EXACT_SEALED skipped=%d identical=%d%n",index.sealed,full.pages().size());
        new ExactAudit(rig).run(index);
    }
}
