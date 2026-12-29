package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormRig.Skin;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;

/** Immutable page. The high corner of bounds() is exclusive for material cells. */
public final class ExactPage {
    private static final Skin FIXED=new Skin(0,0,0);
    private final StormRig rig;
    private final Bounds bounds;
    private final int id,group,units;
    private final int[] data;
    private final short[] extra;
    private final byte[] common;
    ExactPage(StormRig rig,int id,int group,Bounds bounds,int units,int[] data,short[] extra,byte[] common) {
        this.rig=rig; this.id=id; this.group=group; this.units=units; this.bounds=bounds;
        this.data=data; this.extra=extra; this.common=common;
    }
    public int id() { return id; }
    public int group() { return group; }
    public Bounds bounds() { return bounds; }
    public int faces() { return data.length; }
    public int units() { return units; }
    public long bytes() { return data.length*(common==null?6L:7L); }
    boolean sameEncoding(ExactPage other) {
        return id==other.id && group==other.group && units==other.units && bounds.equals(other.bounds)
                && java.util.Arrays.equals(data,other.data) && java.util.Arrays.equals(extra,other.extra)
                && java.util.Arrays.equals(common,other.common);
    }

    public static int light(int ao,int corner) { return 255-((ao>>(2*corner))&3)*39; }

    // Several adjacent cells often share a corner. Bind it once per page,
    // with an independent entry whenever the incident groups differ. The
    // worker holds no page or volume reference after the callback returns.
    private static final class Cache {
        final Skin[] values=new Skin[65*65*65];
        final long[] keys=new long[values.length];
        long next;
    }
    private static final int[] STRIDE={1,65,65*65};
    private static final ThreadLocal<Cache> CACHE=ThreadLocal.withInitial(Cache::new);

    public void emitFast(ExactQuadSink sink) {
        Cache cache=group<2?null:CACHE.get();
        long generation=cache==null?0:++cache.next<<2;
        int x0=bounds.x0()&~63,y0=bounds.y0()&~63,z0=bounds.z0()&~63;
        var vertex=group<2?null:rig.surface(group,bounds);
        var k=new Skin[4];
        for (int i=0;i<data.length;i++) {
            int m=data[i],e=extra[i];
            int x=x0+(m&63),y=y0+((m>>6)&63),z=z0+((m>>12)&63);
            int axis=(m>>19)&3,sign=((m>>18)&1)*2-1;
            int width=((e>>2)&63)+1,height=(e>>8)+1;
            int ao=(m>>>26)|((e&3)<<6),state=(m>>21)&31;
            if (group<2) {
                sink.quad(x,y,z,axis,sign,width,height,state,ao,FIXED,FIXED,FIXED,FIXED);
                continue;
            }
            int u=(axis+(sign>0?1:2))%3;
            // Step in the 65³ corner index. Recover xyz only on cache misses.
            int base=(m&63)+65*(((m>>6)&63)+65*((m>>12)&63))+(sign>0?STRIDE[axis]:0);
            int du=STRIDE[u]*width,dv=STRIDE[3-axis-u]*height;
            for (int j=0;j<4;j++) {
                int code=common==null?0:(common[i]>>(2*j))&3;
                int slot=base+((j==1 || j==2)?du:0)+(j>=2?dv:0);
                if (cache.keys[slot]!=(generation|code)) {
                    cache.keys[slot]=generation|code;
                    int X=x0+slot%65,Y=y0+slot/65%65,Z=z0+slot/(65*65);
                    cache.values[slot]=vertex.at(code==0?group:code==1?0:StormRig.family(group),X,Y,Z);
                    sink.bound(X,Y,Z,cache.values[slot]);
                }
                k[j]=cache.values[slot];
            }
            sink.quad(x,y,z,axis,sign,width,height,state,ao,k[0],k[1],k[2],k[3]);
        }
    }

    public void emit(VolumeSurface.Sink sink) {
        int family=StormRig.family(group);
        emitFast((x,y,z,axis,sign,w,h,state,ao,k0,k1,k2,k3)->{
            int u=(axis+(sign>0?1:2))%3;
            for (int j=0;j<4;j++) {
                int a=(j==1 || j==2)?w:0,b=j>=2?h:0,c=sign>0?1:0;
                int X=x+(axis==0?c:u==0?a:b);
                int Y=y+(axis==1?c:u==1?a:b);
                int Z=z+(axis==2?c:u==2?a:b);
                sink.vertex(family,X,Y,Z,axis,sign,state,light(ao,j),group,j==0?k0:j==1?k1:j==2?k2:k3);
            }
        });
    }
}
