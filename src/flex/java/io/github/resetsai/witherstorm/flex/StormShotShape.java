package io.github.resetsai.witherstorm.flex;

/** A single flat 8×8 ash motif on each face. Local +Z leads the box. */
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

    static void emit(Sink out) {
        for (int i=0;i<PIXELS.length;i++) {
            int axis=i>>7,side=i>>6&1,u=(axis+2-side)%3,base=side==1?8:-8;
            for (int k=0;k<4;k++) {
                int a=(i&7)*2-8+((k==1 || k==2)?2:0),b=(i>>3&7)*2-8+(k>=2?2:0);
                out.vertex(axis==0?base:u==0?a:b,axis==1?base:u==1?a:b,axis==2?base:u==2?a:b,PIXELS[i]);
            }
        }
    }
}
