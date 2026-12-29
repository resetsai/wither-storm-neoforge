package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * An adaptive, face-connected preview lattice. Rasterise the boxes once. Different sample pitches
 * meet at one edge coordinate. Block and hit queries use the authoritative volume, never this cache.
 */
public final class VolumeSurface {
    public enum Detail { OVERVIEW, STANDARD, FINE }
    @FunctionalInterface public interface Sink {
        void vertex(int batch,int x,int y,int z,int axis,int sign,int state,int occlusion,int group,StormRig.Skin skin);
    }
    public record Summary(int samples,int filled,int faces,int luminous,int[] batches) {}
    private record Axis(int[] edge,int[] centers) {
        static Axis make(int min,int max,int nearMin,int nearMax,int coarse,int fine) {
            var marks=new ArrayList<Integer>();
            for (int p=min-coarse;p<max+coarse*2;p+=p>=nearMin && p<nearMax?fine:coarse) marks.add(p);
            int[] edge=marks.stream().mapToInt(Integer::intValue).toArray();
            int[] centers=new int[edge.length-1];
            for (int j=0;j<centers.length;j++) centers[j]=Math.floorDiv(edge[j]+edge[j+1],2);
            return new Axis(edge,centers);
        }
        int first(int p) {
            int k=Arrays.binarySearch(centers,p);
            return k<0?-k-1:k;
        }
        int at(int p) {
            int i=Arrays.binarySearch(edge,p);
            return i<0?-i-2:i;
        }
    }

    private final StormRig rig;
    private final Axis[] axes;
    private final int[] stride;
    private final int nx,ny,nz;
    private final short[] grid;

    public VolumeSurface(StormRig rig,Detail detail) {
        this.rig=rig;
        nativePitch=false;
        var model=rig.design().volume();
        var box=model.bounds();
        int q=switch (detail) { case OVERVIEW -> 24; case STANDARD -> 16; case FINE -> 12; };
        int fine=switch (detail) { case OVERVIEW -> 8; case STANDARD -> 5; case FINE -> 4; };
        axes=new Axis[]{
                Axis.make(box.x0(),box.x1(),-454,454,q,fine),
                Axis.make(box.y0(),box.y1(),-656,-110,q,fine),
                Axis.make(box.z0(),box.z1(),666,1056,q,fine)};
        nx=axes[0].centers.length;
        ny=axes[1].centers.length;
        nz=axes[2].centers.length;
        stride=new int[]{1,nx,nx*ny};
        grid=new short[Math.multiplyExact(stride[2],nz)];
        model.forEach(this::fill);
        features(detail);
    }

    private void fill(int x,int y,int z,int X,int Y,int Z,int state,int group) {
        int a=axes[0].first(x),b=axes[0].first(X);
        if (b<=a) return;
        int c=axes[1].first(y),d=axes[1].first(Y);
        if (d<=c) return;
        int e=axes[2].first(z),f=axes[2].first(Z);
        short material=(short)(state<<5|group);
        for (int k=e;k<f;k++) for (int j=c;j<d;j++) {
            int i=k*stride[2]+j*nx;
            Arrays.fill(grid,i+a,i+b,material);
        }
    }

    // A negative entry is owned by a finer window. Omit both sides of the coarse interface.
    // The finer window has a halo copied from the outside so it can emit either orientation.
    private final ArrayList<Bounds> windows=new ArrayList<>(4);
    private final boolean nativePitch;
    private final BitSet nativeCells=new BitSet();

    /** Exact coverage of the native grid without retaining the parent raster or its model. */
    public static final class NativeArea {
        private final Axis[] axes;
        private final int nx,ny,nz;
        private final BitSet mask;

        private NativeArea(VolumeSurface surface) {
            axes=surface.axes;
            nx=surface.nx;
            ny=surface.ny;
            nz=surface.nz;
            mask=surface.nativeCells;
        }

        public boolean contains(int x,int y,int z,int radius) {
            int a=axes[0].at(x-radius),b=axes[0].at(x+radius);
            int c=axes[1].at(y-radius),d=axes[1].at(y+radius);
            int e=axes[2].at(z-radius),f=axes[2].at(z+radius);
            if (radius<0 || a<0 || c<0 || e<0 || b>=nx || d>=ny || f>=nz) return false;
            for (int k=e;k<=f;k++) for (int j=c;j<=d;j++) {
                int row=nx*(j+k*ny);
                if (mask.nextClearBit(row+a)<=row+b) return false;
            }
            return true;
        }
    }

    public NativeArea nativeArea() { return new NativeArea(this); }

    private static Axis regular(int start,int end) {
        var edge=new int[end-start+3];
        for (int i=0;i<edge.length;i++) edge[i]=i+start-1;
        return new Axis(edge,Arrays.copyOf(edge,edge.length-1));
    }

    private VolumeSurface(VolumeSurface parent,Bounds window) {
        rig=parent.rig;
        nativePitch=true;
        axes=new Axis[]{regular(window.x0(),window.x1()),regular(window.y0(),window.y1()),regular(window.z0(),window.z1())};
        nx=axes[0].centers.length;
        ny=axes[1].centers.length;
        nz=axes[2].centers.length;
        stride=new int[]{1,nx,nx*ny};
        grid=new short[Math.multiplyExact(stride[2],nz)];
        rig.design().volume().forEach(window,this::fill);
        int[] mx=mapAxis(parent,0),my=mapAxis(parent,1),mz=mapAxis(parent,2);
        for (int z=0;z<nz;z++) for (int y=0;y<ny;y++) {
            int base=mz[z]+my[y], row=z*stride[2]+y*nx;
            for (int x=0;x<nx;x++) {
                short m=parent.grid[base+mx[x]];
                if (m>=0) grid[row+x]=(short)~m;
                else if (x==0 || x==nx-1 || y==0 || y==ny-1 || z==0 || z==nz-1)
                    throw new IllegalStateException("Overlapping full-resolution regions");
            }
        }
    }

    private int[] mapAxis(VolumeSurface parent,int d) {
        int[] edge=axes[d].centers,map=new int[edge.length];
        for (int j=0;j<map.length;j++) map[j]=parent.axes[d].at(edge[j])*parent.stride[d];
        return map;
    }

    private void features(Detail detail) {
        var model=rig.design().volume();
        // Locate glass, enamel and its calcite roots from the signed source, not a second model.
        for (int g=10;g<16;g+=2) {
            int[] range={9999,9999,9999,-9999,-9999,-9999};
            for (int j=g;j<g+2;j++) model.forGroup(j,(x,y,z,X,Y,Z,state,group)->{
                if (state!=6 && (state<14 || state>17)) return;
                range[0]=Math.min(range[0],x);
                range[1]=Math.min(range[1],y);
                range[2]=Math.min(range[2],z);
                range[3]=Math.max(range[3],X);
                range[4]=Math.max(range[4],Y);
                range[5]=Math.max(range[5],Z);
            });
            refine(range,10,detail==Detail.FINE);
            if (detail!=Detail.FINE) {
                mouth(g,range);
                for (int j=g;j<g+2;j++) model.forGroup(j,(x,y,z,X,Y,Z,state,group)->{
                    if (state!=6 && (state<14 || state>17)) return;
                    // Preserve the last molar, the oblique eye rim and two native neighbours
                    // needed by scars. An 8-cell OVERVIEW parent just misses the east rim at six.
                    boolean eye=state>=14 && state<=16;
                    int margin=eye && detail==Detail.OVERVIEW ? 7 : 6;
                    mask(x-margin,y-margin,z-margin,X+margin,Y+margin,Z+margin);
                });
            }
        }
        // 18 x 18 x 18 in the authored internal chamber.
        refine(new int[]{-9,378,-9,9,396,9},4,true);

        // The 1:1 arm walk crosses original contact centres x=-952..-940,
        // z=243..248 at y=-334. Cover the entire 15³ read halo and a
        // two-cell replacement margin so the parent raster cannot roof
        // over either a local attachment or an open wound.
        refine(new int[]{-959,-341,236,-932,-326,256},2,true);

        // A tip can meet one world block even at 1:1. Keep the original cells and bindings
        // around all thirteen material endpoints, independently of camera distance and tier.
        int first=windows.size();
        for (var arm:rig.arms()) {
            var p=model.groups().get(arm.group()).path().getLast();
            int r=(int)Math.ceil(arm.radius(arm.last())*2)+2;
            int[] region={p.x()-r,p.y()-r,p.z()-r,p.x()+r+1,p.y()+r+1,p.z()+r+1};
            // The final span of each hanging arm is thinner than a distant voxel.
            // Carry the transition back along its actual tangent, out of the contact view.
            if (arm.group()<10) {
                var a=arm.point(arm.last()-1);
                var b=arm.point(arm.last());
                double u=Math.min(1,((arm.group()<4?8:3)*arm.radius(arm.last())+8)/arm.segment(arm.last()));
                for (int d=0;d<3;d++) {
                    int q=(int)Math.floor(b.get(d)+u*(a.get(d)-b.get(d)));
                    region[d]=Math.min(region[d],q-r);
                    region[d+3]=Math.max(region[d+3],q+r+1);
                }
            }
            for (int d=0;d<3;d++) {
                // Leave room for the original one-cell air halo at the model boundary.
                region[d]=Math.max(region[d],axes[d].edge[1]);
                region[d+3]=Math.min(region[d+3],axes[d].edge[axes[d].centers.length-1]);
            }
            refine(region,0,true);
            mergeTips(first);
        }
    }

    // Neighbouring wrists can share coarse cells. Share a raster and halo too, but keep
    // the masks separate so a gap between the tips retains its original coarse samples.
    private void mergeTips(int first) {
        var b=windows.removeLast();
        for (int i=first;i<windows.size();) {
            var a=windows.get(i);
            if (a.x1()<b.x0() || b.x1()<a.x0() || a.y1()<b.y0() || b.y1()<a.y0()
                    || a.z1()<b.z0() || b.z1()<a.z0()) {
                i++;
                continue;
            }
            b=new Bounds(Math.min(a.x0(),b.x0()),Math.min(a.y0(),b.y0()),Math.min(a.z0(),b.z0()),
                    Math.max(a.x1(),b.x1()),Math.max(a.y1(),b.y1()),Math.max(a.z1(),b.z1()));
            if (b.volume()>24000000) throw new IllegalStateException("Model needs new tip windows");
            windows.remove(i);
            i=first;
        }
        windows.add(b);
    }

    /** A coarse upper sample and a mandible sample may share a corner across
     * an authored air gap. Keep both incident cells in the original lattice
     * even if a cell centre happens to miss one material. Each pass only
     * adds detail inside the existing mouth box. A repeat is necessary
     * only when a newly visible group can now meet a coarse neighbour. */
    private void mouth(int group,int[] p) {
        var b=new Bounds(p[0],p[1],p[2],p[3],p[4],p[5]);
        int i0=axes[0].at(p[0]),j0=axes[1].at(p[1]),k0=axes[2].at(p[2]);
        int w=axes[0].at(p[3])-i0+2,h=axes[1].at(p[4])-j0+2,d=axes[2].at(p[5])-k0+2;
        byte[] part=new byte[w*h*d];
        for (int g=group;g<=group+1;g++) {
            rig.design().volume().forGroup(g,b,(x,y,z,X,Y,Z,state,owner)->{
                int a=axes[0].at(x)-i0+1,A=axes[0].at(X-1)-i0+1;
                int c=axes[1].at(y)-j0+1,C=axes[1].at(Y-1)-j0+1;
                int e=axes[2].at(z)-k0+1,E=axes[2].at(Z-1)-k0+1;
                for (int v=e;v<=E;v++) for (int u=c;u<=C;u++) {
                    int r=w*(u+h*v);
                    for (int t=a;t<=A;t++) part[r+t]|=(byte)(1<<(owner-group));
                }
            });
        }
        // On the two narrow jaws the rotated floor falls by a cell every
        // four columns. Preserve its top skin instead of a five-cell cliff.
        if (!rig.head((group-10)/2).open()) {
            for (int k=1;k<d-1;k++) for (int i=1;i<w-1;i++) {
                boolean upper=false;
                for (int j=h-2;j>=1;j--) {
                    int m=i+w*(j+h*k);
                    upper|=(part[m]&1)!=0;
                    if ((part[m]&2)==0) continue;
                    if (upper) for (int y=Math.max(1,j-1);y<=Math.min(h-2,j+1);y++) {
                        int slot=i0+i-1+nx*(j0+y-1+ny*(k0+k-1));
                        grid[slot]=-1;
                        nativeCells.set(slot);
                    }
                    break;
                }
            }
        }
        boolean repeat;
        byte[] shown=new byte[part.length];
        do {
            repeat=false;
            for (int k=1;k<d-1;k++) for (int j=1;j<h-1;j++) for (int i=1;i<w-1;i++) {
                int m=i+w*(j+h*k),slot=i0+i-1+nx*(j0+j-1+ny*(k0+k-1));
                int g=grid[slot]&31;
                shown[m]=grid[slot]<0?part[m]:g==group?(byte)1:g==group+1?(byte)2:0;
            }
            for (int k=1;k<d-1;k++) for (int j=1;j<h-1;j++) for (int i=1;i<w-1;i++) {
                int m=i+w*(j+h*k),value=shown[m],slot=i0+i-1+nx*(j0+j-1+ny*(k0+k-1));
                if (grid[slot]<0 || (value==0 && part[m]!=3)) continue;
                value|=part[m];
                for (int z=-1;z<=1 && value!=3;z++) for (int y=-1;y<=1;y++) {
                    int n=m+w*(y+h*z);
                    value|=shown[n-1]|shown[n]|shown[n+1];
                }
                if (value!=3) continue;
                grid[slot]=-1;
                nativeCells.set(slot);
                repeat|=shown[m]!=part[m];
            }
        } while (repeat);
    }

    private void refine(int[] p,int padding,boolean full) {
        for (int i=0;i<3;i++) {
            int a=axes[i].at(p[i]-padding),b=axes[i].at(p[i+3]+padding-1)+1;
            if (a<1 || b>axes[i].centers.length-1 || b<=a) throw new IllegalStateException("Invalid window");
            p[i]=axes[i].edge[a];
            p[i+3]=axes[i].edge[b];
        }
        var bounds=new Bounds(p[0],p[1],p[2],p[3],p[4],p[5]);
        if (bounds.volume()>24000000) throw new IllegalStateException("Model needs new feature windows");
        windows.add(bounds);
        if (full) mask(p[0],p[1],p[2],p[3],p[4],p[5]);
    }

    private void mask(int x,int y,int z,int X,int Y,int Z) {
        int a=axes[0].at(x),b=axes[0].at(X-1)+1;
        int c=axes[1].at(y),d=axes[1].at(Y-1)+1;
        int e=axes[2].at(z),f=axes[2].at(Z-1)+1;
        for (int k=e;k<f;k++) for (int j=c;j<d;j++) {
            int base=k*stride[2]+j*nx;
            Arrays.fill(grid,base+a,base+b,(short)-1);
            nativeCells.set(base+a,base+b);
        }
    }

    public Summary bake(Sink sink) {
        var output=new Output(sink);
        raster(output);
        for (Bounds window:windows) new VolumeSurface(this,window).raster(output);
        return new Summary(output.samples,output.filled,output.faces,output.lit,output.batches);
    }

    private void raster(Output out) {
        out.samples+=grid.length;
        var face=new Face(out);
        for (int z=1;z<nz-1;z++) for (int y=1;y<ny-1;y++) {
            int base=z*stride[2]+y*nx;
            for (int x=1;x<nx-1;x++) {
                int i=base+x;
                int value=grid[i];
                if (value<0) continue;
                if (value==0) {
                    if (nativePitch) for (int ax=0;ax<3;ax++) {
                        for (int sign=-1;sign<=1;sign+=2) {
                            int halo=~grid[i+sign*stride[ax]];
                            if (halo>0) face.write(x+(ax==0?sign:0),y+(ax==1?sign:0),z+(ax==2?sign:0),
                                    i,ax,-sign,halo);
                        }
                    }
                    continue;
                }
                out.filled++;
                for (int ax=0;ax<3;ax++) for (int sign=-1;sign<=1;sign+=2) {
                    int outside=i+stride[ax]*sign;
                    if (empty(outside)) face.write(x,y,z,outside,ax,sign,value);
                }
            }
        }
    }

    private boolean empty(int slot) {
        int m=grid[slot];
        return m==0 || nativePitch && m==-1;
    }

    private static final class Output {
        final Sink sink;
        final int[] batches=new int[21];
        int samples,filled,faces,lit;

        Output(Sink sink) { this.sink=sink; }

        void count(int family,int state,int count) {
            faces+=count; batches[family]+=count;
            if (state>=14 && state<=17) lit+=count;
        }
    }

    // At a coarse/fine corner use the material of the exact last voxel inside a fine window.
    private int incident(int p,int group,int x,int y,int z) {
        int g=group;
        for (int i=0;i<8;i++) {
            int dx=i&1,dy=i>>1&1,dz=i>>2;
            int value=grid[p-dx-dy*nx-dz*stride[2]];
            if (nativePitch && value<0) value=~value;
            if (value!=0) g=StormRig.common(g,value>0 ? value&31:rig.design().volume().groupAt(x-dx,y-dy,z-dz));
            if (g==0) break;
        }
        return g;
    }

    private int materialGroup(int x,int y,int z) {
        int m=grid[axes[0].at(x)+nx*axes[1].at(y)+stride[2]*axes[2].at(z)];
        return m<0 ? rig.design().volume().groupAt(x,y,z):m==0?-1:m&31;
    }

    private final class Face {
        final Output out;
        final int[] coord=new int[3],vtx=new int[3],corner=new int[4],light=new int[4],parts=new int[4];
        final int[][] pos=new int[4][3];
        int family,state,axis,sign,owner;

        Face(Output out) { this.out=out; }

        void vertex(int x,int y,int z,int ao,int common) {
            var skin=rig.surface(owner,common,x,y,z);
            if (skin.group()!=0 && skin.group()!=family) throw new IllegalStateException("Split interface");
            out.sink.vertex(family,x,y,z,axis,sign,state,ao,owner,skin);
        }

        void coarseCorner(int k) {
            int[] p=pos[k];
            vertex(p[0],p[1],p[2],light[k],family==0?0:incident(corner[k],owner,p[0],p[1],p[2]));
        }

        void step(int k,int j) {
            int n=(k+1)&3;
            if (j==0 || j==parts[k]) { coarseCorner(j==0?k:n); return; }
            int[] a=pos[k],b=pos[n];
            int x=a[0]+(b[0]-a[0])*j/parts[k],y=a[1]+(b[1]-a[1])*j/parts[k],z=a[2]+(b[2]-a[2])*j/parts[k];
            int common=owner;
            for (int i=0;i<8 && common!=0;i++)
                common=StormRig.common(common,materialGroup(x-(i&1),y-(i>>1&1),z-(i>>2)));
            vertex(x,y,z,light[k]+(light[n]-light[k])*j/parts[k],common);
        }

        void write(int x,int y,int z,int outside,int ax,int direction,int value) {
            state=value>>>5; owner=value&31; family=StormRig.family(owner);
            axis=ax; sign=direction;
            coord[0]=x;coord[1]=y;coord[2]=z;
            int u=(ax+(sign>0 ? 1:2))%3;
            int v=3-u-ax;
            vtx[ax]=coord[ax]+(sign>0 ? 1:0);
            for (int c=0;c<4;c++) {
                int a=c==1 || c==2?1:0,b=c>=2?1:0;
                vtx[u]=coord[u]+a;vtx[v]=coord[v]+b;
                int du=(a*2-1)*stride[u],dv=(b*2-1)*stride[v];
                int sides=(empty(outside+du)?0:1)+(empty(outside+dv)?0:1);
                int ao=sides==2?3:sides+(empty(outside+du+dv)?0:1);
                light[c]=255-ao*39;
                for (int d=0;d<3;d++) pos[c][d]=axes[d].edge[vtx[d]];
                corner[c]=vtx[0]+vtx[1]*nx+vtx[2]*stride[2];
            }
            int segments=4;
            if (!nativePitch) for (int c=0;c<4;c++) {
                int j=(c+1)&3, moving=(c&1)==0?u:v,other=(c&1)==0?v:u;
                int p=Math.min(corner[c],corner[j]);
                // A long edge shared with a fine window needs exactly the same moving vertices.
                boolean split=grid[p]<0 || grid[p-stride[ax]]<0 || grid[p-stride[other]]<0
                        || grid[p-stride[ax]-stride[other]]<0;
                parts[c]=split?Math.abs(pos[c][moving]-pos[j][moving]):1;
                segments+=parts[c]-1;
            }
            if (segments==4) {
                out.count(family,state,1);
                if (out.sink!=null) for (int c=0;c<4;c++) coarseCorner(c);
            } else {
                // QUADS with a degenerate second triangle let the coarse side meet a unit edge
                // without geometric T-junctions even on a flexing cheek or jaw.
                out.count(family,state,segments);
                if (out.sink==null) return;
                int cx=(pos[0][0]+pos[2][0])>>1,cy=(pos[0][1]+pos[2][1])>>1,cz=(pos[0][2]+pos[2][2])>>1;
                int middle=(light[0]+light[1]+light[2]+light[3])>>2;
                for (int c=0;c<4;c++) for (int j=0;j<parts[c];j++) {
                    vertex(cx,cy,cz,middle,owner);
                    step(c,j);
                    step(c,j+1);
                    vertex(cx,cy,cz,middle,owner);
                }
            }
        }
    }
}
