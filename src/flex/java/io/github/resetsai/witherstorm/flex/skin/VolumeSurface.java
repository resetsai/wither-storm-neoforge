package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.ArrayList;
import java.util.Arrays;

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
        // Keep the real glass layers covering an eye. Include a block only where its actual box
        // intersects the output cell. Sample teeth at their centres to retain the gaps.
        for (int g=10;g<16;g++) model.forGroup(g,this::light);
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

    private void light(int x,int y,int z,int X,int Y,int Z,int state,int group) {
        if (state!=14 && state!=15) return;
        int a=axes[0].at(x),b=axes[0].at(X-1);
        int c=axes[1].at(y),d=axes[1].at(Y-1);
        int e=axes[2].at(z),f=axes[2].at(Z-1);
        for (int k=e;k<=f;k++) for (int j=c;j<=d;j++) {
            int base=k*stride[2]+j*nx;
            for (int i=a;i<=b;i++) {
                int p=base+i,value=grid[p];
                if (value!=0 && (value&31)!=group || (value>>>5)==15 && state==14) continue;
                grid[p]=(short)(state<<5|group);
            }
        }
    }

    private int incident(int p,int group) {
        int g=group;
        for (int i=0;i<8;i++) {
            int value=grid[p-(i&1)-(i>>1&1)*nx-(i>>2)*stride[2]];
            if (value!=0) g=StormRig.common(g,value&31);
            if (g==0) break;
        }
        return g;
    }

    public Summary bake(Sink sink) {
        int filled=0,faces=0,lum=0;
        var batches=new int[21];
        var coord=new int[3];
        var vtx=new int[3];
        for (int z=1;z<nz-1;z++) for (int y=1;y<ny-1;y++) {
            int base=z*stride[2]+y*nx;
            for (int x=1;x<nx-1;x++) {
                int i=base+x;
                int value=grid[i];
                if (value==0) continue;
                filled++;
                int state=value>>>5,group=value&31;
                int family=StormRig.family(group);
                coord[0]=x;coord[1]=y;coord[2]=z;
                for (int ax=0;ax<3;ax++) for (int sign=-1;sign<=1;sign+=2) {
                    int outside=i+stride[ax]*sign;
                    if (grid[outside]!=0) continue;
                    faces++;batches[family]++;
                    if (state>=14 && state<=17) lum++;
                    if (sink==null) continue;
                    int u=(ax+(sign>0 ? 1:2))%3;
                    int v=3-u-ax;
                    vtx[ax]=coord[ax]+(sign>0 ? 1:0);
                    for (int c=0;c<4;c++) {
                        int a=c==1 || c==2?1:0,b=c>=2?1:0;
                        vtx[u]=coord[u]+a;vtx[v]=coord[v]+b;
                        int du=(a*2-1)*stride[u],dv=(b*2-1)*stride[v];
                        int sides=(grid[outside+du]==0?0:1)+(grid[outside+dv]==0?0:1);
                        int ao=sides==2?3:sides+(grid[outside+du+dv]==0?0:1);
                        int vx=axes[0].edge[vtx[0]],vy=axes[1].edge[vtx[1]],vz=axes[2].edge[vtx[2]];
                        int common=family==0 ? 0 : incident(vtx[0]+vtx[1]*nx+vtx[2]*stride[2],group);
                        var skin=rig.bind(common,vx,vy,vz);
                        if (skin.group()!=0 && skin.group()!=family) throw new IllegalStateException("Split interface");
                        sink.vertex(family,vx,vy,vz,ax,sign,state,255-ao*39,group,skin);
                    }
                }
            }
        }
        return new Summary(grid.length,filled,faces,lum,batches);
    }
}
