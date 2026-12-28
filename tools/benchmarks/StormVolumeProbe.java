package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Point;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.SplittableRandom;

/** Plain JDK 21 + Gson integration and single-thread timing probe for storm-v1/data. */
public final class StormVolumeProbe {
    private static final String MANIFEST="db8a4fdcaac5a79eaa72ffd497c8e7c229ea21724130cc35911f8cce43146555";
    private static final String GZIP="dee93b28b3570fb213c54adce78b70d7b8a3d7e09ddec8b904d20e5202c54d5d";
    private static final ThreadMXBean CPU=ManagementFactory.getThreadMXBean();
    private static volatile StormVolume held;

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static long heap() {
        System.gc();
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    private static void load(Path path,int run) throws Exception {
        held=null;
        long before=heap(), cpu=CPU.getCurrentThreadCpuTime(), start=System.nanoTime();
        held=StormVolume.load(path);
        long end=System.nanoTime(), cost=CPU.getCurrentThreadCpuTime()-cpu;
        long retained=heap()-before;
        System.out.printf(Locale.ROOT,"SVOL_LOAD run=%d elapsedMs=%.3f threadMs=%.3f heapDelta=%d%n",
                run,(end-start)*1e-6,cost*1e-6,retained);
    }

    private static void audit(StormVolume v) {
        check(v.sha256().equals(GZIP) && v.blockCount()==4_293_537_655L && v.boxCount()==976_066,"identity or size");
        check(v.bounds().equals(new Bounds(-2176,-1500,-965,2160,1500,1977)),"bounds");
        check(v.coreBounds().equals(new Bounds(-9,378,-9,9,396,9)),"core bounds");
        check(v.roomOffset().equals(new Point(0,320,0)) && v.origin().equals(new Point(0,0,0))
                && v.front().equals(new Point(0,0,1)),"frame");
        check(v.groups().size()==21 && v.groupIndex("absent")==-1 && v.palette().size()==26,"identifiers");
        check(v.palette().get(2).equals("minecraft:obsidian") && v.stateCounts().get(2)==2_149_276_487L,"long total");
        check(v.palette().get(v.stateAt(26,-413,1010)).equals("minecraft:pink_stained_glass"),"eye");
        check(v.palette().get(v.stateAt(26,-413,1008)).equals("minecraft:pearlescent_froglight[axis=z]"),"axis");
        check(v.stateAt(-43,-819,-35)==3 && v.groupAt(-43,-819,-35)==v.groupIndex("shell"),"tip");
        check(v.stateAt(2160,100,77)==0 && v.groupAt(Integer.MIN_VALUE,0,0)==-1,"out of range");
        v.forEach(new Bounds(0,0,0,0,20,20),(x,y,z,X,Y,Z,s,g)->{throw new AssertionError("empty clip");});

        long[] states=new long[v.palette().size()];
        int[] count={0};
        v.forEach((x,y,z,X,Y,Z,s,g)->{
            count[0]++;
            states[s]+=(long)(X-x)*(Y-y)*(Z-z);
            check(v.stateAt(x,y,z)==s && v.groupAt(X-1,Y-1,Z-1)==g,"source box lookup");
        });
        check(count[0]==v.boxCount() && Arrays.stream(states).sum()==v.blockCount(),"file iteration");
        for (int i=0;i<states.length;i++) check(states[i]==v.stateCounts().get(i),"state iteration");
        long paths=0;
        for (var group : v.groups()) {
            int id=v.groupIndex(group.id());
            paths+=group.path().size();
            long[] totals=new long[2];
            v.forGroup(id,(x,y,z,X,Y,Z,s,g)->{
                check(g==id,"foreign group");
                totals[0]++;
                totals[1]+=(long)(X-x)*(Y-y)*(Z-z);
            });
            check(totals[0]==group.boxCount() && totals[1]==group.blockCount(),"group iteration");
        }
        check(paths==148,"paths");
        System.out.printf("SVOL_SOURCE boxes=%d blocks=%d groups=%d paths=%d palette=%d obsidian=%d%n",
                count[0],v.blockCount(),v.groups().size(),paths,states.length,states[2]);
    }

    // Hashes are independent YZX traversals of the source records in each samples/offsets.json
    // window. For each voxel write (state, group+1) as two bytes, or (0,0) for empty space.
    private static void window(StormVolume v,String id,Bounds q,long count,String expected) throws Exception {
        int width=q.x1()-q.x0(), depth=q.z1()-q.z0();
        int n=Math.toIntExact(q.volume());
        byte[] pixels=new byte[2*n];
        long[] byGroup=new long[v.groups().size()];
        v.forEach(q,(x,y,z,X,Y,Z,s,g)->{
            check(x<X && y<Y && z<Z && q.contains(x,y,z) && q.contains(X-1,Y-1,Z-1),"unclipped window");
            byGroup[g]+=(long)(X-x)*(Y-y)*(Z-z);
            for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) for (int i=x;i<X;i++) {
                int p=2*(((j-q.y0())*depth+k-q.z0())*width+i-q.x0());
                check(pixels[p]==0,"duplicate voxel");
                pixels[p]=(byte)s;
                pixels[p+1]=(byte)(g+1);
            }
        });
        check(hash(pixels).equals(expected) && Arrays.stream(byGroup).sum()==count,"window "+id);
        for (int i=0;i<byGroup.length;i++) {
            int group=i;
            v.forGroup(group,q,(x,y,z,X,Y,Z,s,g)->{
                check(g==group,"foreign group in clip");
                byGroup[g]-=(long)(X-x)*(Y-y)*(Z-z);
            });
            check(byGroup[group]==0,"group window");
        }
        for (int p=0;p<n;p++) {
            int x=q.x0()+p%width, y=q.y0()+p/width/depth, z=q.z0()+p/width%depth;
            check((pixels[2*p]&255)==v.stateAt(x,y,z) && (pixels[2*p+1]&255)==v.groupAt(x,y,z)+1,"point mismatch");
        }
        System.out.printf("SVOL_SAMPLE %s points=%d nonAir=%d digest=ok%n",id,n,count);
    }

    private static void timing(StormVolume v,int run) {
        var random=new SplittableRandom(2026);
        long start=System.nanoTime(), checksum=0;
        int n=500_000;
        for (int i=0;i<n;i++) {
            int x=random.nextInt(-2176,2160),y=random.nextInt(-1500,1500),z=random.nextInt(-965,1977);
            checksum+=v.stateAt(x,y,z);
        }
        long middle=System.nanoTime();
        long[] totals=new long[2];
        int regions=10_000;
        for (int i=0;i<regions;i++) {
            int x=random.nextInt(-2176,2160),y=random.nextInt(-1500,1500),z=random.nextInt(-965,1977);
            v.forEach(new Bounds(x,y,z,x+16,y+16,z+16),(a,b,c,d,e,f,s,g)->{
                totals[0]++;
                totals[1]+=(long)(d-a)*(e-b)*(f-c);
            });
        }
        long end=System.nanoTime();
        check(checksum==197815 && totals[0]==8267 && totals[1]==4545185,"random query drift");
        System.out.printf(Locale.ROOT,"SVOL_QUERY run=%d points=%d nsPerPoint=%.1f stateSum=%d clips=%d nsPerClip=%.1f visits=%d nonAir=%d%n",
                run,n,(double)(middle-start)/n,checksum,regions,(double)(end-middle)/regions,totals[0],totals[1]);
    }

    public static void main(String[] args) throws Exception {
        var path=Path.of(args[0]);
        try (var stream=Files.newInputStream(path.resolve("volume.json"))) {
            check(hash(stream.readNBytes(256*1024+1)).equals(MANIFEST),"wrong fixture");
        }
        for (int run=0;run<=5;run++) load(path,run);
        audit(held);
        window(held,"eye",new Bounds(2,-437,1000,50,-389,1016),25936,
                "4d0b01b13f1d783c89036c2bb1854417f8d97ce6db17a49d541b8d5bd55357ea");
        window(held,"teeth",new Bounds(-70,-494,980,-22,-451,1016),28034,
                "a9dc92fa4b683bb1c801dc2a82f79a08985d7b304f8dd6668a8f15044bff726e");
        window(held,"core",new Bounds(-13,374,-13,13,400,13),8536,
                "382699a2899044db572d060e94452e77ed50b346ce958a79135df6f4aa0e7c5e");
        window(held,"underside",new Bounds(-67,-825,-59,-19,-777,-11),83667,
                "ed049e0b94c41d004f68013402bd6e4a559df043f112e90d8e72f161dd488fa3");
        window(held,"attachment",new Bounds(-462,-205,98,-414,-157,146),110592,
                "02a7cc539c2a754c859d398990f03fe52fbad35c84025c828339efa145f09c24");
        for (int run=0;run<=5;run++) timing(held,run);
    }
}
