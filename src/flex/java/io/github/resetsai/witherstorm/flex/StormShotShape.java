package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;

/** Procedural stepped basalt armour, with a split brow and two inward-sloping
 * furnace vents. Local +Z points through the most forward face of the AABB. */
final class StormShotShape {
    interface Sink { void vertex(double x,double y,double z,int argb); }
    private static final int[] TONES={
            0,0x15121e,0x2a2334,0x3c3349,0x08070d,0x561e2d,
            0xc13e1c,0xff8826,0xffdf74,0xfff7ce,0x684153};
    private static final double[] LIGHT={.85,1.03,.60,1.24,.82,1.};
    private static final int[] STEPS={1,16,256};
    private static final int[] FACES=bake();

    private StormShotShape() {}

    // Each coordinate is measured from the nearest outer edge, in sixteenths.
    private static int metal(int x,int y,int z) {
        int i=Math.min(x,15-x),j=Math.min(y,15-y);
        if (z==0) return i>=4 && j>=4 ? 8:0;
        if (z==1) return i>=2 && j>=2 ? i>2 && j>2 ? 7:5:0;
        if (z==2) return i>=1 && j>=1 ? 2:0;
        if (z>=14) {
            if (i<1 || j<1) return 0;
            if (y==1 && i>=4 && i<=5) return 10;
            if (y>=2 && y<=4 && i>=3) {
                if (y==3 && (i==4 || i==7)) return z==14?6:0;
                return y==4?3:1;
            }
            if (y>=11) return y==11 && i>=6?3:y>=13 && i<3?0:z==15 && y==12?3:2;
            if (i<=2) return i==1 && z==15?0:y<8?1:3;
            if (i==7 && y>=6) return y<9 ? 2:3;
            if (y>=6 && y<=10) {
                int row=10-(i-2)/2;
                if (y==row+1) return 3;
                if (y==row || y==row-1) return z==15?0:y==row && i<=5?9:7;
                if (y==row-2) return z==15?0:5;
            }
            return z==15?0:4;
        }
        if (z==13 && i<1 && (y<5 || y>12)) return 0;
        if (i==0 && j==0) return 0;
        if (i==0) {
            if (z<5 || z>11) return 0;
            if (y==8 || y==9 || y==10 && z<9) return 0;
            return y>=11?3:y<5?2:1;
        }
        if (i==1 && y>=8 && y<=10 && z<=12) return y==9?7:y==8?5:6;
        if (j==0) {
            if (i<2 || z<4 || z>11) return 0;
            if (i==5 && z<=9) return 0;
            return i==2 || i==6?3:1;
        }
        if (j==1 && i==5 && z<10) return 6;
        if (z==4 || z==11) return 4;
        return z<7?1:2;
    }

    private static int[] bake() {
        int[] shell=new int[4096],tile=new int[256];
        for (int n=0;n<shell.length;n++) shell[n]=metal(n&15,n>>4&15,n>>8);
        var result=new ArrayList<Integer>();
        for (int face=0;face<6;face++) {
            int axis=face/2,side=face&1,u=(axis+2-side)%3,v=3-u-axis;
            for (int d=0;d<16;d++) {
                for (int p=0;p<256;p++) {
                    int n=d*STEPS[axis]+(p&15)*STEPS[u]+(p>>4)*STEPS[v];
                    tile[p]=(d==15*side || shell[n+(2*side-1)*STEPS[axis]]==0)?shell[n]:0;
                }
                for (int p=0;p<256;p++) {
                    int color=tile[p],w=1,h=1;
                    if (color==0) continue;
                    while ((p&15)+w<16 && tile[p+w]==color) w++;
                    next:while ((p>>4)+h<16) {
                        for (int r=0;r<w;r++) if (tile[p+r+16*h]!=color) break next;
                        h++;
                    }
                    for (int b=0;b<h;b++) for (int a=0;a<w;a++) tile[p+a+16*b]=0;
                    result.add(p|d<<8|face<<12|(w-1)<<15|(h-1)<<19|color<<23);
                }
            }
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    static int faces() { return FACES.length; }
    private static int clamp(double x) { return Math.min(255,(int)x); }
    static void emit(Sink out,double heat) {
        for (int m:FACES) {
            int face=(m>>12)&7,axis=face>>1,side=face&1,u=(axis+2-side)%3;
            int color=m>>>23,rgb=TONES[color],base=(m>>8&15)+side-8;
            double f=color>=6 && color<=9?.9+heat*.14:LIGHT[face];
            int tint=0xff000000|clamp((rgb>>16)*f)<<16|clamp((rgb>>8&255)*f)<<8|clamp((rgb&255)*f);
            for (int k=0;k<4;k++) {
                int a=(m&15)-8+((k==1 || k==2)?1+(m>>15&15):0);
                int b=(m>>4&15)-8+(k>=2?1+(m>>19&15):0);
                out.vertex(axis==0?base:u==0?a:b,axis==1?base:u==1?a:b,axis==2?base:u==2?a:b,tint);
            }
        }
    }
}
