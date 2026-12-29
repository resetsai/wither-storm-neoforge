package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;

import java.util.Arrays;
import java.util.BitSet;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Independent YZ cross-section checks for the original central head. */
final class StormJawSection {
    private static final int LOW=-221,HIGH=-56,REAR=-176,FRONT=-8,STEP=FRONT-REAR+1;
    private static final int COUNT=(HIGH-LOW+1)*STEP;
    private final StormRig.Mount head;
    private final int[][] roof=new int[COUNT][];
    private final StormRig.Skin[] skins=new StormRig.Skin[COUNT];
    private final double[] y=new double[COUNT], z=new double[COUNT];
    private int occupied,empty,poses;
    private double smallest=1,largest=1,edge=1,stretch=1,air=1,worst=999;
    private double otherMin=1,otherMax=1;

    static void audit(StormRig rig) {
        var grid=new StormJawSection(rig);
        var cue=new Cue(Beat.BITE,0,1,-11,8,-1,4123);
        for (int i=0;i<=56;i++) grid.measure(rig.frame(sample(51+i*.25,cue)));
        System.out.printf("MIDDLE_SECTION poses=%d solid=%d empty=%d det=%.5f..%.5f opposite=%.5f..%.5f airMin=%.5f edge=%.5f..%.5f socketGap=%.6g%n",
                grid.poses,grid.occupied,grid.empty,grid.smallest,grid.largest,grid.otherMin,grid.otherMax,
                grid.air,grid.edge,grid.stretch,grid.worst);
        check(grid.occupied==9177 && grid.empty==3076,"Jaw section coverage changed");
        check(grid.smallest>.78 && grid.largest<1.8 && grid.edge>.60 && grid.stretch<2,"Unstable mandible");
        check(grid.otherMin>.55 && grid.otherMax<1.85,"Unstable opposite diagonal");
        check(grid.air>.15 && grid.worst>=-1.e-7,"Fold in adjacent space or intrusion into skull");
    }

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    private static int at(int y,int z) { return (y-LOW)*STEP+z-REAR; }

    private StormJawSection(StormRig rig) {
        head=rig.head(1);
        int dy=(int)head.eye().y(),dz=(int)head.eye().z();
        check(head.basis().equals(new Quaterniond(),1.e-10) && CentralJaw.ROOT==REAR,"Not an axial jaw");
        var volume=rig.design().volume();
        var box=volume.groups().get(13).bounds();
        int width=box.x1()-box.x0();
        int[][] ceiling=new int[width][320];
        for (int[] strip:ceiling) Arrays.fill(strip,999);
        volume.forGroup(12,(x,y,z,X,Y,Z,state,g)->{
            for (int i=max(box.x0(),x);i<min(X,box.x1());i++) {
                int[] strip=ceiling[i-box.x0()];
                for (int k=max(REAR,z-dz);k<Z-dz;k++) strip[k-REAR]=min(strip[k-REAR],y-dy);
            }
        });
        // The middle hinge leaves X unchanged in head space. Retain the
        // actual X occupancy so an unrelated upper tooth cannot close a gap.
        BitSet[] slices=new BitSet[COUNT];
        volume.forGroup(13,(x,y,z,X,Y,Z,state,g)->{
            check(y-dy>=LOW && Y-dy<=HIGH && Z-dz<=FRONT,"Jaw extent changed");
            for (int j=y-dy;j<Y-dy;j++) for (int k=max(REAR,z-dz);k<Z-dz;k++) {
                int r=at(j,k);
                if (slices[r]==null) slices[r]=new BitSet(width);
                slices[r].set(x-box.x0(),X-box.x0());
            }
        });
        for (int j=LOW;j<=HIGH;j++) for (int k=REAR;k<=FRONT;k++) {
            int r=at(j,k);
            skins[r]=rig.bind(13,head.eye().x(),dy+j,dz+k);
            if (slices[r]==null) {
                if (withinCage(j,k)) empty++;
                continue;
            }
            occupied++;
            int[] heights=new int[ceiling[0].length];
            Arrays.fill(heights,999);
            for (int i=slices[r].nextSetBit(0);i>=0;i=slices[r].nextSetBit(i+1))
                for (int u=0;u<heights.length;u++) heights[u]=min(heights[u],ceiling[i][u]);
            roof[r]=heights;
        }
    }

    private static boolean withinCage(int j,int k) { return j>=-152 && j<HIGH && k< -107; }

    private void measure(StormFrame frame) {
        var inv=frame.orientation(12,1).conjugate(new Quaterniond());
        var v=new Vector3d();
        for (int j=LOW;j<=HIGH;j++) for (int k=REAR;k<=FRONT;k++) {
            int r=at(j,k);
            v.set(head.eye()).add(0,j,k);
            frame.deform(skins[r],v);
            inv.transform(v.sub(head.pivot())).add(head.pivot()).sub(head.eye());
            check(abs(v.x)<1.e-7,"Nonaxial motion");
            y[r]=v.y; z[r]=v.z;
        }
        for (int j=LOW;j<HIGH;j++) for (int k=REAR;k<FRONT;k++) {
            int r=at(j,k);
            if (roof[r]==null && !withinCage(j,k)) continue;
            triangle(r,r,r+STEP,r+STEP+1,true);
            triangle(r,r+STEP,r+STEP+1,r+1,false);
            triangle(r,r+STEP+1,r+1,r,true);
            triangle(r,r+1,r,r+STEP,false);
        }
        poses++;
    }

    private void triangle(int cell,int a,int b,int c,boolean primary) {
        double dy=y[b]-y[a], dz=z[b]-z[a];
        double area=dy*(z[c]-z[b])-dz*(y[c]-y[b]);
        if (roof[cell]==null) {
            air=min(air,area);
            return;
        }
        check(area>0,"Reversed triangle");
        if (primary) {
            smallest=min(smallest,area);
            largest=max(largest,area);
        } else {
            otherMin=min(otherMin,area);
            otherMax=max(otherMax,area);
        }
        double length=hypot(dy,dz);
        edge=min(edge,length);
        stretch=max(stretch,length);
        // Intersect each edge with the true unit depth strips. A face
        // contact in the welded socket has exactly zero clearance.
        double low=min(z[a],z[b]),high=max(z[a],z[b]);
        if (high-low<1.e-9) return;
        int from=(int)floor(low+1.e-9),to=(int)ceil(high-1.e-9);
        check(from>=REAR && to<=REAR+roof[cell].length,"Escaped roof scan");
        for (int k=from;k<to;k++) {
            double top=dy/dz>0 ? min(k+1,high) : max(k,low);
            double clearance=roof[cell][k-REAR]-(y[a]+(top-z[a])*dy/dz);
            worst=min(worst,clearance);
        }
    }
}
