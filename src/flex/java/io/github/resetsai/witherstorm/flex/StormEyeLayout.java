package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeMask.*;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.BitSet;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** One grid address per real block. The side eyes are rotated staircases: an
 * optical pixel can contain 5..14 different owners and a true bore crosses
 * pixel boundaries. Never infer a hole from the count of missing layers alone. */
final class StormEyeLayout {
    record Region(int head,int x,int y,int z,int width,int depth,String file) {
        int size() { return width*width*depth; }
        int stride() { return head==HEAD?DEPTH:16; }
        int area() { return head==HEAD?AREA:1600; }
        int slot(int a,int b,int c) {
            if (a<x || a>=x+width || b<y || b>=y+width || c<z || c>=z+depth) return -1;
            return ((b-y)*width+a-x)*depth+c-z;
        }
        int cx(int i) { return x+i/depth%width; }
        int cy(int i) { return y+i/depth/width; }
        int cz(int i) { return z+i%depth; }
        int nx() { return ((x+width-1)>>4)-(x>>4)+1; }
        int nz() { return ((z+depth-1)>>4)-(z>>4)+1; }
        boolean relevant(int a,int c) {
            return a>=x>>4 && a<=(x+width-1)>>4 && c>=z>>4 && c<=(z+depth-1)>>4;
        }
        void mark(BitSet dirty,int chunkX,int chunkZ) {
            int startZ=Math.max(z,chunkZ<<4),endZ=Math.min(z+depth,(chunkZ+1)<<4);
            for (int b=y;b<y+width;b++)
                for (int a=Math.max(x,chunkX<<4);a<Math.min(x+width,(chunkX+1)<<4);a++) {
                    int start=slot(a,b,startZ);
                    dirty.set(start,start+endZ-startZ);
                }
        }
    }

    // Fixed V1 bounds allow chunk event filtering before the source loads.
    static final Region[] REGIONS={
            new Region(0,-356,-264,919,50,22,"witherstorm_west_eye_v1"),
            new Region(1,X,Y,Z,SIDE,DEPTH,"witherstorm_middle_eye_v1"),
            new Region(2,306,-318,934,50,22,"witherstorm_east_eye_v1")
    };
    final Region region;
    final byte[] material;
    final int[] address;
    final BitSet[] core={new BitSet(),new BitSet(),new BitSet(),new BitSet()};

    StormEyeLayout(StormRig rig,Region r) {
        region=r;
        var h=rig.head(r.head);
        var v=rig.design().volume();
        int n=r.size();
        material=new byte[n];
        address=new int[n];
        var box=new StormVolume.Bounds(r.x,r.y,r.z,r.x+r.width,r.y+r.width,r.z+r.depth);
        v.forEach(box,(x,y,z,xx,yy,zz,id,g)->{
            if (g!=h.group() || !(id==5 || id==11 || (id>=14 && id<=16))) return;
            for (int b=y;b<yy;b++) for (int a=x;a<xx;a++) {
                int i=r.slot(a,b,z);
                java.util.Arrays.fill(material,i,i+zz-z,(byte)id);
            }
        });

        var starts=new Vector3d[4];
        for (int i=0;i<4;i++)
            starts[i]=h.basis().transform(new Vector3d((i&1)-.5,(i>>1)-.5,0)).add(h.eye());
        var depths=new int[AREA];
        var local=new Vector3d();
        for (int i=0;i<n;i++) {
            if (material[i]==0) continue;
            int x=r.cx(i),y=r.cy(i),z=r.cz(i);
            h.basis().transformInverse(local.set(x+.5,y+.5,z+.5).sub(h.eye()));
            int p=grid(local.x,local.y);
            int ordinal=depths[p]++;
            if (ordinal>=r.stride()) throw new IllegalStateException("Too many layers in an eye pixel");
            // Preserve the middle eye's old address, including its empty slots.
            int bit=address[i]=r.head==HEAD?i:p*r.stride()+ordinal;
            if (Math.abs(local.x)>2 || Math.abs(local.y)>2) continue;
            for (int j=0;j<4;j++)
                if (crosses(starts[j],h.forward(),x,y,z)) core[j].set(bit);
        }
        if (java.util.Arrays.stream(depths).filter(k->k>0).count()!=r.area())
            throw new IllegalStateException("Unexpected V1 eye extent");
        for (var path:core) if (path.isEmpty()) throw new IllegalStateException("Missing optical channel");
    }

    // Open, positive-length ray/box intersection in the authored coordinates.
    // A grazing corner cannot keep a shaft lit.
    private static boolean crosses(Vector3dc start,Vector3dc d,int x,int y,int z) {
        double lo=-12,hi=4;
        for (int j=0;j<3;j++) {
            double a=(j==0?x:j==1?y:z)-start.get(j),v=d.get(j);
            if (Math.abs(v)<1.e-12) {
                if (a>=0 || a<=-1) return false;
            } else {
                double u=a/v,w=(a+1)/v;
                lo=Math.max(lo,Math.min(u,w));
                hi=Math.min(hi,Math.max(u,w));
            }
        }
        return hi>lo+1.e-8;
    }

    StormEyeMask resolve(BitSet lost,int previous) {
        if (lost.isEmpty()) return CLEAR;
        int flags=previous&16;
        for (int j=0;j<4;j++) {
            var path=core[j];
            if (!path.intersects(lost)) continue;
            int i=path.nextSetBit(0);
            while (i>=0 && lost.get(i)) i=path.nextSetBit(i+1);
            if (i<0 || (previous&(1<<j))!=0) flags|=1<<j;
        }
        return restored(region,lost,flags);
    }

    static StormEyeMask restored(Region region,BitSet lost,int flags) {
        int stride=region.stride();
        if (lost.length()>stride*AREA) throw new IllegalArgumentException("Unknown eye address");
        if (lost.isEmpty()) return CLEAR;
        var affected=new BitSet(AREA);
        for (int i=lost.nextSetBit(0);i>=0;i=lost.nextSetBit((i/stride+1)*stride)) affected.set(i/stride);
        int n=affected.cardinality();
        if (n*2>=region.area() || (flags&16)!=0 && 5*n>region.area()) flags|=16;
        else flags&=~16;
        return new StormEyeMask(region.head,flags,affected);
    }
}
