package io.github.resetsai.witherstorm.flex;

import java.util.BitSet;

/** Orthographic addresses for the stepped middle aperture of the signed V1 volume.
 * The front row of an aperture column is not necessarily at the same Z as its neighbour. */
final class StormEyeMask {
    static final int HEAD=1, X=4, Y=-435, Z=1003, SIDE=44, DEPTH=9;
    static final int AREA=SIDE*SIDE, SLOTS=AREA*DEPTH;
    static final int MAX_WORDS=(AREA+63)/64;
    static final StormEyeMask CLEAR=new StormEyeMask(0,new BitSet());
    private final BitSet damaged;
    private final int latches;

    StormEyeMask(int latches,BitSet damaged) {
        if ((latches&~31)!=0 || damaged.length()>AREA)
            throw new IllegalArgumentException("Invalid V1 aperture mask");
        this.damaged=(BitSet)damaged.clone();
        this.latches=latches;
    }

    static int pixel(int x,int y) { return (y-Y)*SIDE+x-X; }
    static int slot(int x,int y,int z) {
        return x<X || x>=X+SIDE || y<Y || y>=Y+SIDE || z<Z || z>=Z+DEPTH ? -1
                : pixel(x,y)*DEPTH+(z-Z);
    }

    /** A shaft must be lost through the authored luminous stack, not merely its
     * cover. Each failed shaft has to regain every layer. Use separate hysteresis
     * for an area failure to prevent rapid restarts along the threshold. */
    static StormEyeMask resolve(BitSet lost,int previous) {
        if (lost.length()>SLOTS) throw new IllegalArgumentException("Unknown eye index");
        if (lost.isEmpty()) return CLEAR;
        var affected=new BitSet(AREA);
        for (int i=lost.nextSetBit(0);i>=0;i=lost.nextSetBit((i/DEPTH+1)*DEPTH)) affected.set(i/DEPTH);
        int flags=0;
        for (int i=0;i<4;i++) {
            int p=pixel(25+(i&1),-414+(i>>1));
            if (affected.get(p) && ((previous&(1<<i))!=0 || lost.nextClearBit(p*DEPTH)>=(p+1)*DEPTH))
                flags|=1<<i;
        }
        int n=affected.cardinality();
        if (2*n>=AREA || (previous&16)!=0 && 5*n>AREA) flags|=16;
        return new StormEyeMask(flags,affected);
    }

    int latches() { return latches; }
    boolean dark() { return latches!=0; }
    int count() { return damaged.cardinality(); }
    long[] words() { return damaged.toLongArray(); }
    boolean same(StormEyeMask other) { return latches==other.latches && damaged.equals(other.damaged); }

    boolean cut(int x,int y) {
        return x>=-22 && x<22 && y>=-22 && y<22 && damaged.get((y+22)*SIDE+x+22);
    }

    // Attenuate the actual damaged sector and feather nearby cells. A single
    // chip has no full-eye multiplier. Outside the chart the effect is zero.
    double gain(double x,double y) {
        if (dark()) return 0;
        if (damaged.isEmpty()) return 1;
        double best=4;
        int u=(int)Math.floor(x),v=(int)Math.floor(y);
        for (int j=v-2;j<=v+2;j++) for (int i=u-2;i<=u+2;i++) if (cut(i,j)) {
            double a=i+.5-x,b=j+.5-y;
            best=Math.min(best,a*a+b*b);
        }
        double t=Math.clamp((best-.5)/3.5,0.,1.);
        return .32+.68*t*t*(3-2*t);
    }
}
