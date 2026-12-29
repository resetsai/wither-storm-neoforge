package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.CancellationException;

/** Page index for original-size unit faces. The builder is CPU-only, worker-thread safe. */
public final class ExactPages {
    public static final int SIZE=64;
    static final int BITS=18;
    private static final int ROW=66, SLICE=ROW*ROW;
    private final List<ExactPage> pages;
    private final int faces,units;
    private final long bytes;
    final int sealed;

    public List<ExactPage> pages() { return pages; }
    public int faces() { return faces; }
    public int units() { return units; }
    public long bytes() { return bytes; }
    private ExactPages(Builder builder) {
        sealed=builder.sealed;
        pages=List.copyOf(builder.finished);
        faces=pages.stream().mapToInt(ExactPage::faces).reduce(0,Math::addExact);
        units=pages.stream().mapToInt(ExactPage::units).reduce(0,Math::addExact);
        bytes=pages.stream().mapToLong(ExactPage::bytes).sum();
    }

    public static ExactPages build(StormRig rig) {
        return build(rig,1_048_576); // At most 4 MiB of transient counters.
    }

    static ExactPages build(StormRig rig,int counterBudget) {
        var builder=new Builder(rig);
        var b=builder.volume.bounds();
        int X=(b.x0()>>6),Y=b.y0()>>6,Z=b.z0()>>6;
        int nx=((b.x1()-1)>>6)-X+1,ny=((b.y1()-1)>>6)-Y+1;
        var touched=new BitSet();
        int nz=((b.z1()-1)>>6)-Z+1;
        // Count the intersections of opaque source boxes with each 64³ page
        // plus its one-cell halo. SvolIndex rejects overlapping sources, so a
        // full 66³ count proves there cannot be a visible face. Stay sparse on
        // very large bounding volumes; skipping this optimization is harmless.
        int[] full=(long)nx*ny*nz<=counterBudget?new int[nx*ny*nz]:null;
        builder.volume.forEach((x,y,z,u,v,w,s,g)->{
            for (int k=z>>6;k<=(w-1)>>6;k++) for (int j=y>>6;j<=(v-1)>>6;j++) {
                int base=((k-Z)*ny+(j-Y))*nx-X;
                touched.set(base+(x>>6),base+((u-1)>>6)+1);
            }
            if (full==null || builder.glass[s]) return;
            for (int k=Math.max(Z,(z-1)>>6);k<=Math.min(w>>6,Z+nz-1);k++) {
                int dz=overlap(z,w,k);
                for (int j=Math.max(Y,(y-1)>>6);j<=Math.min(v>>6,Y+ny-1);j++) {
                    int base=((k-Z)*ny+(j-Y))*nx-X,area=dz*overlap(y,v,j);
                    for (int i=Math.max(X,(x-1)>>6);i<=Math.min(u>>6,X+nx-1);i++)
                        full[base+i]+=area*overlap(x,u,i);
                }
            }
        });
        for (int p=touched.nextSetBit(0);p>=0;p=touched.nextSetBit(p+1)) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            if (full!=null && full[p]==ROW*SLICE) {
                builder.sealed++;
                continue;
            }
            builder.page((X+p%nx)*64,(Y+p/nx%ny)*64,(Z+p/(nx*ny))*64);
        }
        return new ExactPages(builder);
    }

    private static int overlap(int start,int end,int page) {
        return Math.min(end,page*SIZE+SIZE+1)-Math.max(start,page*SIZE-1);
    }

    private static final class Builder implements StormVolume.BoxConsumer {
        final StormRig rig;
        final StormVolume volume;
        final List<ExactPage> finished=new ArrayList<>();
        final boolean[] glass=new boolean[32];
        final long[] solid=new long[SLICE],occupied=new long[SLICE];
        final short[] grid=new short[SLICE*ROW];
        final int[] quads=new int[6<<BITS],order=new int[6<<BITS];
        final Array[] groups;
        int x0,y0,z0,count,owners,sealed;
        Builder(StormRig rig) {
            this.rig=rig;
            volume=rig.design().volume();
            if (volume.palette().size()>32 || volume.groups().size()>31)
                throw new IllegalArgumentException("Unrepresentable exact surface");
            for (int i=0;i<volume.palette().size();i++) glass[i]=volume.palette().get(i).endsWith("_stained_glass");
            groups=new Array[volume.groups().size()];
            Arrays.setAll(groups,i->new Array());
        }
        @Override public void accept(int x,int y,int z,int X,int Y,int Z,int state,int group) {
            short m=(short)(state|(group<<5)|(glass[state]?1024:0));
            owners|=1<<group;
            int a=x-x0,b=X-x0;
            long fill=a>=64 || b<=0 ? 0 : (-1L<<Math.max(0,a))&(-1L>>>(64-Math.min(64,b)));
            for (int k=z-z0;k<Z-z0;k++) for (int j=y-y0;j<Y-y0;j++) {
                int row=(k+1)*ROW+j+1,base=row*ROW+1;
                Arrays.fill(grid,base+a,base+b,m);
                occupied[row]|=fill;
                if ((m&1024)==0) solid[row]|=fill;
            }
        }

        boolean opaque(int p) { return grid[p]!=0 && grid[p]<1024; }
        static final int[] STRIDE={1,ROW,SLICE};
        void page(int x,int y,int z) {
            x0=x; y0=y; z0=z;
            count=owners=0;
            Arrays.fill(solid,0);
            Arrays.fill(occupied,0);
            Arrays.fill(grid,(short)0);
            volume.forEach(new Bounds(x-1,y-1,z-1,x+65,y+65,z+65),this);
            for (int k=0;k<64;k++) for (int j=0;j<64;j++) {
                int row=(k+1)*ROW+j+1;
                long occ=occupied[row];
                if (occ==0) continue;
                long opaque=solid[row];
                int offset=(k<<12)|(j<<6);
                int p=row*ROW+1;
                mask(occ&~((opaque<<1)|(opaque(p-1)?1:0)),offset,0,p);
                mask(occ&~((opaque>>>1)|(opaque(p+64)?Long.MIN_VALUE:0)),offset,1,p);
                mask(occ&~solid[row-1],offset,2,p);
                mask(occ&~solid[row+1],offset,3,p);
                mask(occ&~solid[row-ROW],offset,4,p);
                mask(occ&~solid[row+ROW],offset,5,p);
            }
            if (count==0) return;
            for (int i=0;i<count;i++) {
                int key=order[i],m=quads[key];
                if (m!=0) pack(key,m);
            }
            for (int g=0;g<groups.length;g++) groups[g].finish(this,g);
        }

        void mask(long bits,int offset,int d,int row) {
            if (bits==0) return;
            int axis=d>>1,step=STRIDE[axis]*((d&1)*2-1);
            int u=(axis+2-(d&1))%3,v=3-axis-u,a=STRIDE[u],b=STRIDE[v];
            while (bits!=0) {
                int x=Long.numberOfTrailingZeros(bits);
                bits&=bits-1;
                int p=row+x,o=p+step,material=grid[p]&1023;
                if ((grid[o]&31)==(material&31)) continue; // Same glass colour.
                int ao=0;
                for (int i=0;i<4;i++) {
                    int dx=(i==1 || i==2)?a:-a,dy=i>=2?b:-b;
                    int sides=(opaque(o+dx)?1:0)+(opaque(o+dy)?1:0);
                    int level=sides==2?3:sides+(opaque(o+dx+dy)?1:0);
                    ao|=level<<(i*2);
                }
                int key=offset+x|(d<<BITS);
                int seam=0;
                if (material>=64 && (owners&(owners-1))!=0) {
                    int g=material>>5;
                    for (int i=0;i<4;i++) {
                        int c=p+(step>0?step:0)+((i==1 || i==2)?a:0)+(i>=2?b:0);
                        int common=g;
                        for (int j=0;j<8;j++) {
                            int m=grid[c-(j&1)-((j>>1)&1)*ROW-((j>>2)&1)*SLICE];
                            if (m!=0) common=StormRig.common(common,(m>>5)&31);
                        }
                        if (common!=g) seam|=(common==0?1:2)<<(i*2);
                    }
                }
                quads[key]=material|(ao<<10)|(seam<<18);
                order[count++]=key;
            }
        }

        // Every interior AO sample is retained. Never merge across a vertex
        // skin, mutable interface, group, state, normal or page boundary.
        void pack(int key,int m) {
            int g=(m>>5)&31,ao=(m>>10)&255,d=key>>BITS;
            int width=1,height=1;
            if (g<2 && ao%85==0) { // 00, 55, AA, FF in hex have four equal 2-bit AO values.
                int axis=d>>1,u=(axis+2-(d&1))%3,v=3-axis-u;
                int a=1<<(6*u),b=1<<(6*v);
                int w=64-((key>>(6*u))&63),h=64-((key>>(6*v))&63);
                while (width<w && quads[key+a*width]==m) width++;
                scan: while (height<h) {
                    for (int i=0;i<width;i++) if (quads[key+a*i+b*height]!=m) break scan;
                    height++;
                }
                for (int j=0;j<height;j++) for (int i=0;i<width;i++) quads[key+a*i+b*j]=0;
            } else quads[key]=0;
            var array=groups[g];
            array.add(key,(m&31),width,height,ao,m>>18);
        }
    }

    private static final class Array {
        int n,units,x0=64,y0=64,z0=64,x1,y1,z1;
        int[] data=new int[512];
        short[] extra=new short[512];
        byte[] common=new byte[512];
        boolean hasSeam;
        void add(int key,int state,int w,int h,int ao,int seam) {
            if (n==data.length) {
                data=Arrays.copyOf(data,n*2);
                extra=Arrays.copyOf(extra,n*2);
                common=Arrays.copyOf(common,n*2);
            }
            data[n]=key|(state<<21)|(ao<<26);
            extra[n]=(short)((ao>>6)|((w-1)<<2)|((h-1)<<8));
            common[n]=(byte)seam;
            hasSeam|=seam!=0;
            n++;
            units+=w*h;
            int x=key&63,y=(key>>6)&63,z=(key>>12)&63,d=key>>BITS;
            int axis=d>>1,u=(axis+2-(d&1))%3;
            x0=Math.min(x,x0); y0=Math.min(y,y0); z0=Math.min(z,z0);
            x1=Math.max(x+(axis==0?1:u==0?w:h),x1);
            y1=Math.max(y+(axis==1?1:u==1?w:h),y1);
            z1=Math.max(z+(axis==2?1:u==2?w:h),z1);
        }
        void finish(Builder b,int group) {
            if (n==0) return;
            var bounds=new Bounds(b.x0+x0,b.y0+y0,b.z0+z0,b.x0+x1,b.y0+y1,b.z0+z1);
            b.finished.add(new ExactPage(b.rig,b.finished.size(),group,bounds,units,
                    Arrays.copyOf(data,n),Arrays.copyOf(extra,n),hasSeam?Arrays.copyOf(common,n):null));
            n=units=x1=y1=z1=0;
            x0=y0=z0=64;
            hasSeam=false;
        }
    }
}
