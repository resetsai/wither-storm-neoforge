package io.github.resetsai.witherstorm.flex;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.IntSupplier;

/** Standalone JDK 21 differential and cost probe. This does not start Minecraft or read any save. */
public final class TissueSectionsBench {
    private static final ThreadMXBean THREAD=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final Runtime JVM=Runtime.getRuntime();
    private static volatile Object held;
    private static volatile int checksum;
    private static final TissueSections.Point EYE=new TissueSections.Point(1.25,-3.75,2.25);

    private record Pos(int x,int y,int z) {
        // Match the vanilla Vec3i hash and deterministic BlockPos comparison.
        @Override public int hashCode() { return (y+z*31)*31+x; }
        int compareTo(Pos other) {
            return y!=other.y ? Integer.compare(y,other.y)
                    : z!=other.z ? Integer.compare(z,other.z) : Integer.compare(x,other.x);
        }
    }

    private record Shape(String name,int w,int h,int d,int x,int y,int z) {
        int cells() { return w*h*d; }
        Pos point(int n) { return new Pos(x+n%w,y+n/w%h,z+n/(w*h)); }
        Pos wound(int i) { return point((int)((1009L*i+17)%cells())); }
    }

    /** Logical old-path model, not the live Minecraft code. The simulated world has one state. */
    private static final class Baseline implements TissueSections.Probe {
        final HashMap<Pos,Integer> intact=new HashMap<>();
        final Set<Pos> wounds=new HashSet<>(), occupied=new HashSet<>(), reserved=new HashSet<>();

        Baseline(Shape s) {
            for (int i=0;i<s.cells();i++) intact.put(s.point(i),1);
            for (int i=0;i<s.cells()/100;i++) {
                Pos p=s.wound(i);
                require(intact.remove(p)!=null);
                wounds.add(p);
                if (i%10<8) occupied.add(p);
                if (i%10==8) reserved.add(p);
            }
        }

        @Override public int material(int x,int y,int z) {
            var p=new Pos(x,y,z);
            return intact.containsKey(p) ? 1 : occupied.contains(p) ? 3 : 0;
        }

        int reconcile() {
            int matches=0;
            for (var p : intact.keySet()) if (intact.get(p)==1) matches++;
            return matches;
        }

        boolean ready(Pos p) {
            if (reserved.contains(p) || occupied.contains(p)) return false;
            for (int axis=0;axis<3;axis++) for (int sign=-1;sign<=1;sign+=2) {
                Pos q=new Pos(p.x+(axis==0 ? sign : 0),p.y+(axis==1 ? sign : 0),p.z+(axis==2 ? sign : 0));
                if (intact.containsKey(q) && !reserved.contains(q)) return true;
            }
            return false;
        }

        Pos choose(TissueSections.Distance eye) {
            Pos best=null;
            double distance=Double.POSITIVE_INFINITY;
            for (var p : Set.copyOf(wounds)) if (ready(p)) {
                double d=eye.squared(p.x,p.y,p.z);
                if (d<distance || d==distance && p.compareTo(best)<0) {
                    best=p;
                    distance=d;
                }
            }
            return best;
        }
    }

    private static TissueSections indexed(Shape s) {
        var index=new TissueSections();
        index.fill(s.x,s.y,s.z,s.x+s.w-1,s.y+s.h-1,s.z+s.d-1,1);
        for (int i=0;i<s.cells()/100;i++) {
            var p=s.wound(i);
            index.observe(p.x,p.y,p.z,i%10<8 ? 3 : 0,false,false);
            if (i%10==8) index.reserve(p.x,p.y,p.z,true);
        }
        return index;
    }

    private static void require(boolean valid) { if (!valid) throw new AssertionError(); }
    private static void reject(Runnable op) {
        try { op.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected refusal");
    }

    private static void equal(Pos p,TissueSections.Cell c) {
        require(p==null ? c==null : c!=null && p.x==c.x() && p.y==c.y() && p.z==c.z());
    }

    private static void extremes() {
        var a=new TissueSections();
        a.fill(-30000000,-2048,-30000000,-30000000,-2048,-30000000,7);
        a.fill(29999999,2047,29999999,29999999,2047,29999999,1);
        reject(() -> a.fill(-30000001,0,0,-30000001,0,0,1));
        reject(() -> a.fill(0,2048,0,0,2048,0,1));
        reject(() -> a.fill(0,-2049,0,0,-2049,0,1));
        reject(() -> a.fill(0,0,30000000,0,0,30000000,1));
        reject(() -> a.fill(29999982,2047,29999999,29999999,2047,29999999,1));
        require(a.size()==2 && a.expected(29999982,2047,29999999)==0);
        // All palette widths and the historic-ID compaction path in a single section.
        var b=new TissueSections();
        for (int i=0;i<4096;i++) {
            int x=i>>8,y=i&15,z=i>>4&15;
            b.fill(x,y,z,x,y,z,i+1);
        }
        for (int i=0;i<4096;i++) require(b.expected(i>>8,i&15,i>>4&15)==i+1);
        b.observe(0,0,0,0,false,false);
        b.commit(0,0,0,9999,true);
        byte[] image=b.save();
        var copy=TissueSections.load(image,(x,y,z) -> b.expected(x,y,z));
        require(Arrays.equals(image,copy.save()) && copy.expected(0,0,0)==9999 && copy.covered(0,0,0));
        reject(() -> TissueSections.load(Arrays.copyOf(image,image.length-1),(x,y,z) -> 0));
        reject(() -> TissueSections.load(Arrays.copyOf(image,image.length+1),(x,y,z) -> 0));
        var c=new TissueSections();
        c.fill(-16,-16,-16,-1,-1,-1,1);
        c.observe(-1,-1,-1,0,false,true);
        require(c.readyCount()==1);
        require(c.reconcile(-1,-1,-1,(x,y,z) -> TissueSections.UNAVAILABLE)==4096 && c.readyCount()==0);
        var frozen=TissueSections.load(c.save(),(x,y,z) -> TissueSections.UNAVAILABLE);
        require(frozen.readyCount()==0 && frozen.damaged(-1,-1,-1) && !frozen.damaged(-2,-2,-2));
        frozen.reconcile(-1,-1,-1,(x,y,z) -> x==-1 && y==-1 && z==-1 ? 0 : 1);
        require(frozen.readyCount()==1);
        frozen.reserve(-1,-1,-1,true);
        reject(() -> frozen.commit(-1,-1,-1,2,true));
        var growing=new TissueSections();
        growing.fill(-1,15,-16,-1,15,-16,1);
        growing.observe(-1,15,-16,0,false,true);
        require(growing.readyCount()==0);
        growing.fill(0,15,-16,15,15,-16,2);
        require(growing.readyCount()==1);
        System.out.println("SECTION_EDGES palette=4096 replacement=9999 aliases=refused malformed=refused unknown=closed append=ok");
    }

    private static long heap() {
        System.gc(); System.gc();
        return JVM.totalMemory()-JVM.freeMemory();
    }

    private record Cost(long cpuNs,long allocatedBytes) {}

    private static Cost measure(int n,IntSupplier op) {
        long[] times=new long[7], alloc=new long[7];
        int result=0;
        for (int i=0;i<2*n;i++) result+=op.getAsInt();
        for (int j=0;j<times.length;j++) {
            long bytes=THREAD.getCurrentThreadAllocatedBytes();
            long start=THREAD.getCurrentThreadCpuTime();
            for (int i=0;i<n;i++) result+=op.getAsInt();
            times[j]=(THREAD.getCurrentThreadCpuTime()-start)/n;
            alloc[j]=(THREAD.getCurrentThreadAllocatedBytes()-bytes)/n;
        }
        checksum^=result;
        Arrays.sort(times);
        Arrays.sort(alloc);
        return new Cost(times[3],alloc[3]);
    }

    private static void run(Shape s,boolean print) {
        boolean large=s.cells()>100000;
        // Amortize unrelated class unloading over many small instances. Keep both live across GC.
        int copies=large ? 1 : 96;
        var models=new Baseline[copies];
        var indices=new TissueSections[copies];
        held=new Object[]{models,indices};
        long baseline=heap();
        for (int i=0;i<copies;i++) models[i]=new Baseline(s);
        long before=heap();
        for (int i=0;i<copies;i++) indices[i]=indexed(s);
        long after=heap();
        var old=models[0];
        var index=indices[0];
        require(before>baseline && after>before);
        require(old.reconcile()+old.wounds.size()==s.cells() && index.size()==s.cells());
        require(index.readyCount()==old.wounds.stream().filter(old::ready).count());
        for (var q : old.wounds) require(old.ready(q)==index.ready(q.x,q.y,q.z));
        var random=new Random(54321);
        for (int i=0;i<16;i++) {
            var eye=new TissueSections.Point(random.nextDouble(-100,100),random.nextDouble(-100,100),random.nextDouble(-100,100));
            equal(old.choose(eye),index.nearest(eye));
            TissueSections.Distance curved=(x,y,z) -> eye.squared(x,y+(x*x>>4),z);
            equal(old.choose(curved),index.nearest(curved));
        }
        long initRead=THREAD.getCurrentThreadCpuTime();
        byte[] image=index.save();
        var loaded=TissueSections.load(image,old);
        long reloadNs=THREAD.getCurrentThreadCpuTime()-initRead;
        require(Arrays.equals(image,loaded.save()) && index.readyCount()==loaded.readyCount());
        equal(old.choose(EYE),loaded.nearest(EYE));
        var pos=s.wound(0);
        var toggle=new IntSupplier() {
            boolean blocked=true;
            @Override public int getAsInt() {
                blocked=!blocked;
                index.observe(pos.x,pos.y,pos.z,blocked ? 3 : 0,false,false);
                return index.readyCount();
            }
        };
        // An unchanged central section after an unrelated edit. Supply already-captured raw states.
        var centre=s.point(s.w/2+s.w*(s.h/2+s.d/2*s.h));
        int[] states=new int[4096];
        for (int i=0;i<4096;i++)
            states[i]=old.material((centre.x&~15)+(i>>8),(centre.y&~15)+(i&15),(centre.z&~15)+(i>>4&15));
        TissueSections.Probe current=(x,y,z) -> states[TissueSections.slot(x,y,z)];
        int reads=index.reconcile(centre.x,centre.y,centre.z,current);
        var full=measure(large?1:80,old::reconcile);
        var dirty=measure(large?24:60,() -> index.reconcile(centre.x,centre.y,centre.z,current));
        var edit=measure(2000,toggle);
        var oldPick=measure(large?6:200,() -> old.choose(EYE).x);
        var pick=measure(large?128:2000,() -> index.nearest(EYE).x());
        var fallback=measure(large?64:1000,() -> index.nearest(EYE::squared).x());
        require(Arrays.equals(image,index.save()) && index.readyCount()==loaded.readyCount());
        if (print) {
            System.out.printf(Locale.ROOT,"SECTION_SIZE name=%s registered=%d pages=%d wounds=%d ready=%d oldHeap=%d indexedHeap=%d imageBytes=%d roundTripNs=%d%n",
                    s.name,s.cells(),index.pages(),old.wounds.size(),index.readyCount(),(before-baseline)/copies,(after-before)/copies,image.length,reloadNs);
            System.out.printf(Locale.ROOT,"SECTION_EDIT name=%s fullReads=%d dirtyReads=%d oldNs=%d dirtyNs=%d directNs=%d oldAlloc=%d dirtyAlloc=%d directAlloc=%d%n",
                    s.name,old.intact.size(),reads,full.cpuNs,dirty.cpuNs,edit.cpuNs,full.allocatedBytes,dirty.allocatedBytes,edit.allocatedBytes);
            System.out.printf(Locale.ROOT,"SECTION_PICK name=%s oldNs=%d indexedNs=%d safeScanNs=%d oldAlloc=%d indexedAlloc=%d safeScanAlloc=%d%n",
                    s.name,oldPick.cpuNs,pick.cpuNs,fallback.cpuNs,oldPick.allocatedBytes,pick.allocatedBytes,fallback.allocatedBytes);
        }
        held=null;
    }

    public static void main(String[] args) {
        require(THREAD.isThreadAllocatedMemorySupported() && THREAD.isCurrentThreadCpuTimeSupported());
        THREAD.setThreadAllocatedMemoryEnabled(true);
        THREAD.setThreadCpuTimeEnabled(true);
        extremes();
        var dense=new Shape("compact",10,30,10,-5,-15,-5);
        var column=new Shape("column",1,3000,1,-1,-1500,-1);
        run(dense,false);
        run(column,false);
        run(dense,true);
        run(column,true);
        run(new Shape("million",100,100,100,-50,-50,-50),true);
        run(new Shape("aligned",128,64,128,-64,-32,-64),true);
        System.out.println("SECTION_OK checksum="+checksum);
    }
}
