package io.github.resetsai.witherstorm.flex.volume;

import static io.github.resetsai.witherstorm.flex.volume.StormVolume.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Packed source records plus one primitive-array bounding-volume tree per group. No per-cell allocation. */
final class SvolIndex {
    private static final int BASE=8, STRIDE=14, LEAF=12;
    private static final byte[] MAGIC="SVOL1LE\n".getBytes(StandardCharsets.US_ASCII);
    private final byte[] data;
    private final int[] order, starts;
    private final Bounds bounds;
    private final short[] limits;
    private final int[] child;
    private final byte[] length;
    private int nodes;

    SvolIndex(SvolMetadata meta,byte[] input) throws IOException {
        data=input;
        bounds=meta.bounds();
        order=new int[meta.boxCount()];
        starts=new int[meta.groups().size()+1];
        verify(meta);
        int[] next=starts.clone();
        for (int p=BASE;p<BASE+STRIDE*order.length;p+=STRIDE) order[next[id(p)]++]=p;
        // A non-root leaf has at least four records. Siblings are adjacent; every record
        // belongs to exactly one leaf, even when it spans many chunks or section layers.
        int capacity=order.length/2+2*starts.length;
        limits=new short[capacity*6];
        child=new int[capacity];
        length=new byte[capacity];
        nodes=starts.length-1;
        for (int g=0;g<starts.length-1;g++) build(g,starts[g],starts[g+1]);
    }

    private int s(int offset) { return (data[offset]&255) | (data[offset+1]<<8); }
    private int state(int p) { return data[p+12]&255; }
    private int id(int p) { return data[p+13]&255; }
    private static void require(boolean ok,String message) throws IOException {
        if (!ok) throw new IOException("Invalid SVOL: "+message);
    }

    private void verify(SvolMetadata meta) throws IOException {
        require(Arrays.equals(data,0,BASE,MAGIC,0,BASE),"binary header");
        int rows=bounds.z1()-bounds.z0();
        int pitch=(bounds.x1()-bounds.x0()+63)>>>6;
        require((long)rows*pitch<=2_097_152,"XZ occupancy budget");
        var plane=new long[rows*pitch];
        var ending=new int[bounds.y1()-bounds.y0()+1];
        int activeY=bounds.y0();
        int groups=starts.length-1;
        long[] totals=new long[groups], states=new long[meta.palette().size()];
        var actual=new int[groups][6];
        for (int[] a : actual) {
            Arrays.fill(a,0,3,Integer.MAX_VALUE);
            Arrays.fill(a,3,6,Integer.MIN_VALUE);
        }
        int previousZ=Integer.MIN_VALUE,previousX=Integer.MIN_VALUE;
        long work=0,all=0;
        for (int i=0,p=BASE;i<order.length;i++,p+=STRIDE) {
            int x=s(p), y=s(p+2), z=s(p+4), a=s(p+6), b=s(p+8), c=s(p+10), material=state(p), group=id(p);
            if (!(bounds.contains(x,y,z) && x<a && y<b && z<c && a<=bounds.x1() && b<=bounds.y1() && c<=bounds.z1()
                    && material!=0 && material<states.length && group<groups))
                throw new IOException("Invalid SVOL box or palette index at "+i);
            if (y<activeY || y==activeY && (z<previousZ || z==previousZ && x<previousX))
                throw new IOException("SVOL records out of YZX order at "+i);
            previousZ=z;
            previousX=x;
            // Each active box enters and leaves the XZ plane exactly once. The eventual
            // spatial index workspace serves as next pointers until the sweep completes.
            while (activeY<y) {
                for (int head=ending[++activeY-bounds.y0()];head!=0;head=order[head-1])
                    toggle(plane,pitch,BASE+STRIDE*(head-1),false);
            }
            work+=(long)(((a-1-bounds.x0())>>6)-((x-bounds.x0())>>6)+1)*(c-z);
            require(work<=64_000_000L,"overlap check work budget");
            toggle(plane,pitch,p,true);
            order[i]=ending[b-bounds.y0()];
            ending[b-bounds.y0()]=i+1;
            var ext=actual[group];
            ext[0]=Math.min(ext[0],x);
            ext[1]=Math.min(ext[1],y);
            ext[2]=Math.min(ext[2],z);
            ext[3]=Math.max(ext[3],a);
            ext[4]=Math.max(ext[4],b);
            ext[5]=Math.max(ext[5],c);
            long count=(long)(a-x)*(b-y)*(c-z);
            starts[group+1]++;
            totals[group]+=count;
            states[material]+=count;
            all+=count;
        }
        require(all==meta.blockCount(),"total block count");
        for (int i=0;i<states.length;i++) require(states[i]==meta.stateCounts().get(i),"per-state count");
        int faces=0;
        for (int i=0;i<groups;i++) {
            var group=meta.groups().get(i);
            var ext=actual[i];
            require(totals[i]==group.blockCount() && starts[i+1]==group.boxCount(),"per-group counts");
            require(group.bounds().equals(new Bounds(ext[0],ext[1],ext[2],ext[3],ext[4],ext[5])),"group bounds");
            if (ext[0]==bounds.x0()) faces|=1;
            if (ext[1]==bounds.y0()) faces|=2;
            if (ext[2]==bounds.z0()) faces|=4;
            if (ext[3]==bounds.x1()) faces|=8;
            if (ext[4]==bounds.y1()) faces|=16;
            if (ext[5]==bounds.z1()) faces|=32;
            starts[i+1]+=starts[i];
        }
        require(faces==63,"loose volume bounds");
    }

    private void toggle(long[] plane,int pitch,int p,boolean adding) throws IOException {
        int x=s(p)-bounds.x0(), end=s(p+6)-bounds.x0();
        int first=x>>6,last=(end-1)>>6;
        long left=-1L<<(x&63),right=-1L>>>((64-end)&63);
        int stop=(s(p+10)-bounds.z0())*pitch;
        for (int row=(s(p+4)-bounds.z0())*pitch;row<stop;row+=pitch) {
            for (int w=first;w<=last;w++) {
                long mask=(w==first?left:-1L) & (w==last?right:-1L);
                if (adding && (plane[row+w]&mask)!=0) throw new IOException("Overlapping SVOL box "+((p-BASE)/STRIDE));
                plane[row+w]^=mask;
            }
        }
    }

    private void build(int node,int from,int end) {
        int x=32767,y=32767,z=32767,a=-32768,b=-32768,c=-32768;
        for (int i=from;i<end;i++) {
            int p=order[i];
            x=Math.min(x,s(p)); y=Math.min(y,s(p+2)); z=Math.min(z,s(p+4));
            a=Math.max(a,s(p+6)); b=Math.max(b,s(p+8)); c=Math.max(c,s(p+10));
        }
        int k=node*6;
        limits[k]=(short)x; limits[k+1]=(short)y; limits[k+2]=(short)z;
        limits[k+3]=(short)a; limits[k+4]=(short)b; limits[k+5]=(short)c;
        int n=end-from;
        if (n<=LEAF) {
            child[node]=from;
            length[node]=(byte)n;
            return;
        }
        // X runs are often much longer than their Y/Z thickness. Avoid cutting primarily
        // along X when that would span many overlapping children.
        int axis=(a-x)>6*Math.max(b-y,c-z) ? 0 : b-y>=c-z ? 1 : 2;
        int middle=limits[k+axis]+limits[k+axis+3];
        int split=from;
        for (int i=from;i<end;i++) {
            int p=order[i]+2*axis;
            if (s(p)+s(p+6)<middle) {
                int old=order[split];
                order[split++]=order[i];
                order[i]=old;
            }
        }
        // Enforce bounded recursion and construction cost for highly skewed distributions.
        if (Math.min(split-from,end-split)<n/3) split=from+n/2;
        int left=nodes;
        nodes+=2;
        child[node]=left;
        build(left,from,split);
        build(left+1,split,end);
    }

    int find(int x,int y,int z) {
        if (!bounds.contains(x,y,z)) return 0;
        for (int g=0;g<starts.length-1;g++) {
            int value=find(g,x,y,z);
            if (value!=0) return value;
        }
        return 0;
    }

    private int find(int node,int x,int y,int z) {
        int k=node*6;
        if (x<limits[k] || y<limits[k+1] || z<limits[k+2]
                || x>=limits[k+3] || y>=limits[k+4] || z>=limits[k+5]) return 0;
        int start=child[node],n=length[node];
        if (n==0) {
            int v=find(start,x,y,z);
            return v!=0 ? v : find(start+1,x,y,z);
        }
        for (int i=start;i<start+n;i++) {
            int p=order[i];
            if (x>=s(p) && y>=s(p+2) && z>=s(p+4) && x<s(p+6) && y<s(p+8) && z<s(p+10))
                return ((id(p)+1)<<8) | state(p);
        }
        return 0;
    }

    private void emit(int p,BoxConsumer sink) {
        sink.accept(s(p),s(p+2),s(p+4),s(p+6),s(p+8),s(p+10),state(p),id(p));
    }

    void all(BoxConsumer sink) {
        for (int p=BASE;p<BASE+STRIDE*order.length;p+=STRIDE) emit(p,sink);
    }

    void group(int id,BoxConsumer sink) {
        for (int i=starts[id];i<starts[id+1];i++) emit(order[i],sink);
    }

    void visit(int group,Bounds clip,BoxConsumer sink) {
        if (clip.x0()==clip.x1() || clip.y0()==clip.y1() || clip.z0()==clip.z1()) return;
        if (group>=0) clipped(group,clip,sink);
        else for (int g=0;g<starts.length-1;g++) clipped(g,clip,sink);
    }

    private void clipped(int node,Bounds q,BoxConsumer sink) {
        int k=node*6;
        if (q.x0()>=limits[k+3] || q.y0()>=limits[k+4] || q.z0()>=limits[k+5]
                || q.x1()<=limits[k] || q.y1()<=limits[k+1] || q.z1()<=limits[k+2]) return;
        int start=child[node],n=length[node];
        if (n==0) {
            clipped(start,q,sink);
            clipped(start+1,q,sink);
            return;
        }
        for (int i=start;i<start+n;i++) {
            int p=order[i];
            int x=Math.max(s(p),q.x0()),y=Math.max(s(p+2),q.y0()),z=Math.max(s(p+4),q.z0());
            int a=Math.min(s(p+6),q.x1()),b=Math.min(s(p+8),q.y1()),c=Math.min(s(p+10),q.z1());
            if (x<a && y<b && z<c) sink.accept(x,y,z,a,b,c,state(p),id(p));
        }
    }

    int select(int node,int left,Selection query) {
        if (left<=0) return -1;
        int k=node*6;
        left--;
        if (!query.intersects(limits[k],limits[k+1],limits[k+2],limits[k+3],limits[k+4],limits[k+5])) return left;
        int start=child[node],n=length[node];
        if (n==0) {
            left=select(start,left,query);
            return left<0 ? -1 : select(start+1,left,query);
        }
        for (int i=start;i<start+n;i++) {
            if (--left<0) return -1;
            int p=order[i];
            int x=s(p),y=s(p+2),z=s(p+4),a=s(p+6),b=s(p+8),c=s(p+10);
            if (query.intersects(x,y,z,a,b,c) && !query.add(x,y,z,a,b,c,state(p))) return -1;
        }
        return left;
    }
}
