package io.github.resetsai.witherstorm.flex.volume;

import java.nio.file.Path;
import java.util.Locale;

/** Streaming census of unit faces. No expanded voxels, vertex data or client dependencies. */
public final class StormFaceCount implements StormVolume.BoxConsumer {
    private final StormVolume volume;
    private final long[][] counts;
    private final boolean[] glass;
    private int x,y,z,X,Y,Z,state,group;
    private final long[] adjacent=new long[6];
    private final long[] bands=new long[12];
    private StormFaceCount(StormVolume v) {
        volume=v;
        counts=new long[v.groups().size()][10];
        glass=new boolean[v.palette().size()];
        for (int i=1;i<glass.length;i++) glass[i]=v.palette().get(i).endsWith("_stained_glass");
    }
    private void box(int a,int b,int c,int A,int B,int C,int s,int g) {
        x=a; y=b; z=c; X=A; Y=B; Z=C; state=s; group=g;
        long[] row=counts[g];
        long u=A-a,v=B-b,w=C-c;
        row[0]+=u*v*w;
        row[1]+=2*v*w;
        row[2]+=2*u*w;
        row[3]+=2*u*v;
        row[4]+=2*(u*v+u*w+v*w);
        row[7]++;
        java.util.Arrays.fill(adjacent,0);
        volume.forEach(new StormVolume.Bounds(a-1,b-1,c-1,A+1,B+1,C+1),this);
        // Rest-pose geometry only. Replace completely exposed box sides
        // by a single quad and leave every partially covered one alone.
        for (int i=0;i<6;i++) {
            long width=i<2?v:u,height=i<4?w:v;
            if (adjacent[i]==0) {
                row[8]+=width*height-1;
                // All 3x3 samples outside each inset face lie on this fully
                // exposed side. Their AO is uniformly 255. Only use the two
                // stationary groups, which have a single binding everywhere.
                if (g<2 && width>=3 && height>=3) row[9]+=(width-2)*(height-2)-1;
            }
            if (g<2) {
                int plane=switch (i) {
                    case 0->a; case 1->A; case 2->b; case 3->B; case 4->c; default->C;
                };
                bands[2*i+(plane<0?0:1)]+=width*height-adjacent[i];
            }
        }
    }
    private static long overlap(int a,int A,int b,int B) {
        return Math.max(0,Math.min(A,B)-Math.max(a,b));
    }
    @Override public void accept(int a,int b,int c,int A,int B,int C,int s,int g) {
        long area;
        int axis;
        if (a==X || A==x) {
            area=overlap(b,B,y,Y)*overlap(c,C,z,Z); axis=1;
        } else if (b==Y || B==y) {
            area=overlap(a,A,x,X)*overlap(c,C,z,Z); axis=2;
        } else if (c==Z || C==z) {
            area=overlap(a,A,x,X)*overlap(b,B,y,Y); axis=3;
        } else return;
        var row=counts[group];
        row[axis]-=area;
        boolean positive=axis==1?a==X:axis==2?b==Y:c==Z;
        adjacent[(axis-1)*2+(positive?1:0)]+=area;
        if (glass[s] && !glass[state]) row[5]+=area;
        if (glass[s] && glass[state] && s!=state) row[6]+=area;
    }
    private static void print(String key,long[] c) {
        long exposed=c[1]+c[2]+c[3];
        System.out.printf("FACE_COUNT id=%s boxes=%d cells=%d X=%d Y=%d Z=%d raw=%d exposed=%d throughGlass=%d glassSeams=%d glassAware=%d restOnly=%d fixedInset=%d%n",
                key,c[7],c[0],c[1],c[2],c[3],c[4],exposed,c[5],c[6],exposed+c[5]+c[6],exposed-c[8],exposed-c[9]);
    }
    // Completely separate occupancy proof. Stream x bits over each xz plane
    // and count 0/1 transitions, including the empty rows beyond the bounds.
    private static void slices(StormVolume v,long[] expected) {
        var b=v.bounds();
        int words=(b.x1()-b.x0()+63)/64,depth=b.z1()-b.z0();
        long[] prev=new long[words*(depth+1)],next=prev.clone();
        long bits=0,fx=0,fy=0,fz=0;
        for (int y=b.y0();y<=b.y1();y++) {
            java.util.Arrays.fill(next,0);
            final long[] plane=next;
            v.forEach(new StormVolume.Bounds(b.x0(),y,b.z0(),b.x1(),y+1,b.z1()),
                    (x0,y0,z0,x1,y1,z1,s,g)->{
                int a=x0-b.x0(),e=x1-1-b.x0(),start=a/64,end=e/64;
                long left=-1L<<a,right=-1L>>>(63-(e&63));
                for (int z=z0;z<z1;z++) {
                    int off=words*(z-b.z0());
                    if (start==end) plane[off+start]|=left&right;
                    else {
                        plane[off+start]|=left;
                        java.util.Arrays.fill(plane,off+start+1,off+end,-1L);
                        plane[off+end]|=right;
                    }
                }
            });
            for (int z=0;z<=depth;z++) {
                long carry=0;
                for (int i=words*z,end=i+words;i<end;i++) {
                    long q=next[i];
                    bits+=Long.bitCount(q);
                    fx+=Long.bitCount(q^((q<<1)|carry));
                    fy+=Long.bitCount(q^prev[i]);
                    fz+=Long.bitCount(q^(z==0?0:next[i-words]));
                    carry=q>>>63;
                }
                fx+=carry;
            }
            next=prev;
            prev=plane;
        }
        if (bits!=expected[0] || fx!=expected[1] || fy!=expected[2] || fz!=expected[3])
            throw new AssertionError("Mismatched slice totals "+bits+" "+fx+" "+fy+" "+fz);
        System.out.printf("FACE_CHECK cells=%d X=%d Y=%d Z=%d planeBytes=%d%n",bits,fx,fy,fz,16L*prev.length);
    }
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        long start=System.nanoTime();
        var v=StormVolume.load(Path.of(args[0]));
        var audit=new StormFaceCount(v);
        long loaded=System.nanoTime();
        v.forEach(audit::box);
        long end=System.nanoTime();
        long[] all=new long[10];
        for (int i=0;i<audit.counts.length;i++) {
            var c=audit.counts[i];
            print(v.groups().get(i).id(),c);
            for (int k=0;k<c.length;k++) all[k]+=c[k];
        }
        print("ALL",all);
        System.out.printf("FACE_TIME loadMs=%.1f countMs=%.1f%n",(loaded-start)*1.e-6,(end-loaded)*1.e-6);
        if (all[0]!=v.blockCount() || all[7]!=v.boxCount() || (all[1]&1)+(all[2]&1)+(all[3]&1)!=0)
            throw new AssertionError("Inconsistent totals");
        System.out.println("FACE_STATIC_BANDS "+java.util.Arrays.toString(audit.bands));
        slices(v,all);
    }
}
