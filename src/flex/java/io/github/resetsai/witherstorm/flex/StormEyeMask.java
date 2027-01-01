package io.github.resetsai.witherstorm.flex;

import java.util.BitSet;
import net.minecraft.world.phys.Vec3;

/** An eye's affected local pixels. Keep the 44x44 chart for the middle
 * eye; each side uses its inner 40x40 area. No gameplay authority on the client. */
final class StormEyeMask {
    static final int HEAD=1, X=4, Y=-435, Z=1003, SIDE=44, DEPTH=9;
    static final int AREA=SIDE*SIDE, SLOTS=AREA*DEPTH;
    static final int MAX_WORDS=(AREA+63)/64;
    static final StormEyeMask CLEAR=new StormEyeMask(-1,0,new BitSet());
    // Local gate, never a packet or an injury. No damaged pixels are invented.
    static final StormEyeMask UNVERIFIED=new StormEyeMask(-2,0,new BitSet());
    final int head;
    private final BitSet damaged;
    private final int latches;

    StormEyeMask(int head,int latches,BitSet damaged) {
        if ((latches&~31)!=0 || !valid(head,damaged))
            throw new IllegalArgumentException("Invalid V1 aperture mask");
        this.head=head;
        this.damaged=(BitSet)damaged.clone();
        this.latches=latches;
    }

    static boolean valid(int head,BitSet bits) {
        if (bits.length()>AREA) return false;
        if (head==HEAD || bits.isEmpty()) return true;
        if (head!=0 && head!=2) return false;
        int padding=SIDE/2-20;
        for (int i=bits.nextSetBit(0);i>=0;i=bits.nextSetBit(i+1))
            if (i%SIDE<padding || i%SIDE>=SIDE-padding || i/SIDE<padding || i/SIDE>=SIDE-padding) return false;
        return true;
    }

    static int pixel(int x,int y) { return (y-Y)*SIDE+x-X; }
    static int slot(int x,int y,int z) {
        return x<X || x>=X+SIDE || y<Y || y>=Y+SIDE || z<Z || z>=Z+DEPTH ? -1
                : pixel(x,y)*DEPTH+(z-Z);
    }

    static int grid(double x,double y) {
        int a=(int)Math.floor(x)+SIDE/2,b=(int)Math.floor(y)+SIDE/2;
        if (a<0 || a>=SIDE || b<0 || b>=SIDE) throw new IllegalArgumentException("Outside the eye chart");
        return b*SIDE+a;
    }

    int latches() { return latches; }
    boolean dark() { return this==UNVERIFIED || latches!=0; }
    int count() { return damaged.cardinality(); }
    long[] words() { return damaged.toLongArray(); }
    boolean same(StormEyeMask other) { return head==other.head && latches==other.latches && damaged.equals(other.damaged); }

    boolean cut(int p) { return damaged.get(p); }

    // Attenuate the actual damaged sector and feather nearby cells. A single
    // chip has no full-eye multiplier. Beyond the two-pixel feathering radius it has no effect.
    double gain(double x,double y) {
        if (dark()) return 0;
        if (damaged.isEmpty()) return 1;
        double best=4;
        int u=(int)Math.floor(x),v=(int)Math.floor(y);
        for (int j=v-2;j<=v+2;j++) for (int i=u-2;i<=u+2;i++) {
            if (i< -22 || i>=22 || j< -22 || j>=22 || !cut((j+22)*SIDE+i+22)) continue;
            double a=i+.5-x,b=j+.5-y;
            best=Math.min(best,a*a+b*b);
        }
        double t=Math.clamp((best-.5)/3.5,0.,1.);
        return .32+.68*t*t*(3-2*t);
    }

    /** Spatial eye-face attenuation for a target ray projected onto the eye aperture,
     * matching StormDraft's eye-plane projection: 1.0 when intact or far from the wound,
     * smoothly reduced toward 0.32 near damaged pixels, and 0.0 once dark. */
    double sectorGain(StormLightShape volume,Vec3 radial,double along) {
        if (dark()) return 0;
        if (damaged.isEmpty()) return 1;
        if (volume==null || !(along>0)) return gain(0,0);
        double width=.78*(volume.aperture()+volume.spread()*(along/volume.length()));
        if (!(width>0)) return gain(0,0);
        var m=volume.modelView();
        double k=volume.aperture()/(.8*width);
        return gain(k*(m.m00()*radial.x+m.m01()*radial.y+m.m02()*radial.z),
                k*(m.m10()*radial.x+m.m11()*radial.y+m.m12()*radial.z));
    }
}
