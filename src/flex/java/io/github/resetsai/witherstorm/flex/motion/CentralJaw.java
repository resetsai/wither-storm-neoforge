package io.github.resetsai.witherstorm.flex.motion;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Skin of the middle, open-in-bind mandible. The moving teeth use one
 * rotation. Only their dark attachment blends into the skull, including
 * newly exposed inside cells and the space between neighbouring teeth.
 */
final class CentralJaw {
    static final int ROOT=-176;
    static final double Y=-88, Z=-142, DEGREES=34.88;
    private static final int LOW=-152, HIGH=-56, FRONT=-107, WIDTH=FRONT-ROOT+1;
    private static final int BLEND=4;
    private static final int MAX=65535;
    private final char[] weight=new char[(HIGH-LOW+1)*WIDTH];

    // Uniform cubic B-spline control cage in eye coordinates. Controls are
    // signed, in ten-thousandths. Saturate the evaluated weight, not the
    // controls: the two flat regions are exactly rigid, including tooth roots.
    private record Cage(String manifest,int heightStep,int depthStep,int[][] controls) {}

    static CentralJaw read(InputStream input,String manifest) throws IOException {
        var cage=new Gson().fromJson(new InputStreamReader(input,StandardCharsets.UTF_8),Cage.class);
        if (cage==null || !manifest.equals(cage.manifest) || cage.heightStep<=0 || cage.depthStep<=0
                || cage.controls==null || cage.controls.length!=(HIGH-LOW)/cage.heightStep+4)
            throw new IOException("Wrong middle jaw binding");
        for (int[] row:cage.controls) {
            if (row==null || row.length!=(FRONT-ROOT-1)/cage.depthStep+4)
                throw new IOException("Truncated middle jaw controls");
            for (int value:row) if (value < -40000 || value>40000)
                throw new IOException("Middle jaw control outside range");
        }
        return new CentralJaw(cage);
    }

    private CentralJaw(Cage cage) {
        double[] a=new double[4],b=new double[4];
        for (int y=LOW;y<=HIGH;y++) {
            int i=basis(a,(y-LOW)/(double)cage.heightStep);
            double mix=1;
            if (y<LOW+BLEND) {
                double t=(y-LOW)/(double)BLEND;
                mix=t*t*(3-2*t);
            }
            for (int z=ROOT+1;z<FRONT;z++) {
                int j=basis(b,(z-ROOT)/(double)cage.depthStep);
                double w=0;
                for (int r=0;r<4;r++) for (int k=0;k<4;k++)
                    w+=cage.controls[i+r][j+k]*a[r]*b[k];
                double spline=Math.clamp(w*.0001,0,1);
                double value=mix<1 ? fan(y,z)*(1-mix)+spline*mix : spline;
                weight[index(y,z)]=(char)Math.round(MAX*value);
            }
            weight[index(y,FRONT)]=MAX;
        }
    }

    private static int basis(double[] dst,double s) {
        int i=(int)s;
        double t=s-i,u=1-t;
        dst[0]=u*u*u/6;
        dst[1]=(4-6*t*t+3*t*t*t)/6;
        dst[2]=(4-6*u*u+3*u*u*u)/6;
        dst[3]=t*t*t/6;
        return i;
    }

    private static int index(int y,int z) { return (y-LOW)*WIDTH+z-ROOT; }

    private static double fan(double height,double depth) {
        return Math.clamp(StrictMath.atan2(depth-ROOT,Y-height)/.816,0,1);
    }

    private int sample(int y,int z) {
        if (z<=ROOT) return 0;
        if (y<LOW) return (int)Math.round(MAX*fan(y,z));
        if (z>=FRONT) return MAX;
        return weight[index(Math.min(y,HIGH),z)];
    }

    // Integer cage samples are baked once at bind time. The fan below the
    // cage is analytic. Interpolate the same samples on edited surfaces.
    double mix(double depth,double height) {
        if (depth<=ROOT) return 0;
        if (depth>=FRONT && height>=LOW) return 1;
        int y=(int)Math.floor(height), z=(int)Math.floor(depth);
        int a=sample(y,z);
        if (y==height && z==depth) return a/(double)MAX;
        int b=sample(y+1,z);
        double lo=a+(sample(y,z+1)-a)*(depth-z);
        double hi=b+(sample(y+1,z+1)-b)*(depth-z);
        return (lo+(hi-lo)*(height-y))/MAX;
    }

    // Ordinary corner-only bounds are unsafe around the rear molars.
    // Bilinear interpolation is contained by all covering lattice values.
    // The part below the cage is monotone in both coordinates.
    void range(double d0,double d1,double h0,double h1,double[] out) {
        int y0=(int)Math.floor(h0), y1=(int)Math.ceil(h1);
        int z0=(int)Math.floor(d0), z1=(int)Math.ceil(d1);
        int lo=sample(y0,z0), hi=sample(y1,z1);
        if (y1>LOW && z1>ROOT && z0<FRONT) {
            int from=Math.clamp(y0,LOW,HIGH),to=Math.min(y1,HIGH);
            int start=Math.max(ROOT,z0),end=Math.min(FRONT,z1);
            for (int y=from;y<=to && (lo>0 || hi<MAX);y++) {
                int last=index(y,end);
                for (int index=index(y,start);index<=last;index++) {
                    int w=weight[index];
                    lo=Math.min(lo,w);
                    hi=Math.max(hi,w);
                }
            }
        }
        out[0]=lo/(double)MAX;
        out[1]=hi/(double)MAX;
    }
}
