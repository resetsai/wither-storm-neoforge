package io.github.resetsai.witherstorm.flex;

/** Flat 8×8 faces. Local +Z leads the box and contains the optional native strip. */
final class StormShotShape {
    interface Sink { void vertex(double x,double y,double z,int argb); }
    private static final int[] TONES={
            0x06070c,0x151923,0x232733,0x303541,0x3e4450,0x525866,0x77777e,0x969da4,0x888d90,0xacb8bb};
    private static final double[] LIGHT={.75,.87,.54,1.14,.66,1.};
    // Two low eye slits, a dark gap, then the lighter, stepped edge of a single tooth row.
    private static final String[] FRONT={
            "12233222",
            "22332212",
            "32322233",
            "10022001",
            "16622661",
            "21100112",
            "05788750",
            "12599521"};
    private static final String[] SIDE={
            "33444333",
            "33333344",
            "22343334",
            "23333223",
            "33322112",
            "33222333",
            "22233112",
            "12222333"};
    private static final String[] CROWN={
            "33334443",
            "33444433",
            "34443333",
            "33443344",
            "22333444",
            "32333343",
            "33344333",
            "33444433"};
    private static final int[] PIXELS=paint();

    private StormShotShape() {}

    private static int[] paint() {
        int[] pixels=new int[6*64];
        for (int face=0;face<6;face++) for (int i=0;i<64;i++) {
            int a=i&7,b=i>>3;
            char tone=switch (face) {
                case 0 -> SIDE[7-b].charAt(a);
                case 1 -> SIDE[7-a].charAt(b);
                case 5 -> FRONT[7-b].charAt(a);
                default -> CROWN[b].charAt(a);
            };
            int rgb=TONES[tone-'0'];
            double f=LIGHT[face];
            pixels[face*64+i]=0xff000000|(int)((rgb>>16)*f)<<16|(int)((rgb>>8&255)*f)<<8|(int)((rgb&255)*f);
        }
        return pixels;
    }

    static int faces() { return PIXELS.length; }

    static final int NATIVE_ROWS=2;
    // ModelLayers.WITHER_SKULL in 1.21.1 uses an 8-cube at texOffs(0,35) in 64x64.
    // The leading (north) surface maps to [8,16] x [43,51]. Local +Y is up.
    static float u(double x) { return (float)((12+x*.5)/64); }
    static float v(double y) { return (float)((47-y*.5)/64); }

    static final int ALL=63,FRONT_BIT=32;

    // Coordinates are in the local flight basis, relative to the cube centre.
    // Choose the outward faces of the convex shell. Keep grazing faces within
    // a conservative projection margin and leave inside views to hardware.
    static int visible(double x,double y,double z,double radius) {
        double eps=1.e-4*(1+radius+Math.abs(x)+Math.abs(y)+Math.abs(z));
        double edge=radius-eps;
        if (!(edge>0) || Math.max(Math.max(Math.abs(x),Math.abs(y)),Math.abs(z))<=radius+eps) return ALL;
        int mask=axis(x,edge)|(axis(y,edge)<<2)|(axis(z,edge)<<4);
        return mask==0?ALL:mask;
    }

    private static int axis(double d,double edge) {
        return d<=-edge?1:d>=edge?2:0;
    }

    static void solid(Sink out,int mask,boolean split) {
        for (int bits=mask&ALL;bits!=0;bits&=bits-1) {
            int face=Integer.numberOfTrailingZeros(bits);
            int start=face*64;
            emit(out,start+(face==5 && split?NATIVE_ROWS*8:0),start+64);
        }
    }

    static void emit(Sink out) { solid(out,ALL,false); }

    // Emit disjoint ranges. Keep the 2x2 subdivision for identical far-depth projection
    // on either side of the material boundary, including the eight adjacent side pixels.
    static void emit(Sink out,boolean textured) {
        int start=5*64,end=start+NATIVE_ROWS*8;
        if (textured) emit(out,start,end);
        else solid(out,ALL,true);
    }

    private static void emit(Sink out,int start,int end) {
        for (int i=start;i<end;i++) {
            int axis=i>>7,side=i>>6&1,u=(axis+2-side)%3,base=side==1?8:-8;
            for (int k=0;k<4;k++) {
                int a=(i&7)*2-8+((k==1 || k==2)?2:0),b=(i>>3&7)*2-8+(k>=2?2:0);
                out.vertex(axis==0?base:u==0?a:b,axis==1?base:u==1?a:b,axis==2?base:u==2?a:b,PIXELS[i]);
            }
        }
    }
}
