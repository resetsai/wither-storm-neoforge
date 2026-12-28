package io.github.resetsai.witherstorm.flex;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import static java.lang.Math.*;
import org.joml.Vector3d;
import org.joml.Vector3f;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;

/** Compare the independent lower-jaw silhouette to the source faces. The camera
 * matches frame 65 of the west BITE closeup, excluding light and other groups.
 * The CPU emulation of GPU skinning is a numerical check, not a graphics run.
 */
final class StormHinge {
    static final int W=1280,H=720;
    static final Vector3d cam=new Vector3d(-1110,-360,1720);
    static final Vector3d axis=new Vector3d(-342,-300,667).sub(cam).normalize();
    static final Vector3d right=new Vector3d(axis).cross(0,1,0).normalize(),up=new Vector3d(right).cross(axis);
    static final double focus=360/tan(toRadians(19.5));
    static final int G=11;
    final StormRig rig;
    final StormFrame frame;
    final StormRig.Mount head;
    final float[] controls=new float[48*16];
    final double[] sx=new double[4],sy=new double[4];
    int k,verts;
    double skinError,projError,gpuError,paths;
    BitSet cover=new BitSet(W*H);
    final List<Double> gap=new ArrayList<>(),arc=new ArrayList<>();
    final StormRig.Skin edge=new StormRig.Skin(G-1,2,1);
    StormHinge() throws Exception {
        rig=new StormRig(StormDesign.from(Path.of("models/storm-v1/data")));
        frame=rig.frame(StormScore.sample(889,new StormScore.Cue(StormScore.Beat.BITE,834,0,6,9,2,824)));
        frame.palette(G-1,controls);
        head=rig.head(0);
        System.out.printf("CLOCK 889 g=%d gape=%.5f%n",G,frame.action().head(0).gape());
    }
    // Direct float transcription of the shader. Ignore color and AO, which
    // do not move vertices. Apply the same root + camera to every path.
    static Vector3f shader(float[] f,int t,float w,Vector3f p) {
        float a=1-w, sign=f[t]*f[t+16]+f[t+1]*f[t+17]+f[t+2]*f[t+18]+f[t+3]*f[t+19]<0?-w:w;
        float x=f[t]*a+f[t+16]*sign,y=f[t+1]*a+f[t+17]*sign;
        float z=f[t+2]*a+f[t+18]*sign,v=f[t+3]*a+f[t+19]*sign;
        float inv=1/(float)sqrt(x*x+y*y+z*z+v*v);
        var q=new Vector3f(x,y,z).mul(inv);
        p.sub(f[t+4]*a+f[t+20]*w,f[t+5]*a+f[t+21]*w,f[t+6]*a+f[t+22]*w);
        var b=new Vector3f(q).cross(p).fma(v*inv,p);
        p.add(new Vector3f(q).cross(b).mul(2));
        return p.add(f[t+8]*a+f[t+24]*w,f[t+9]*a+f[t+25]*w,f[t+10]*a+f[t+26]*w);
    }
    void tri(int a,int b,int c) {
        double x=sx[a],y=sy[a],dx=sx[b]-x,dy=sy[b]-y,ex=sx[c]-x,ey=sy[c]-y;
        double det=dx*ey-dy*ex;
        if(abs(det)<1e-8)return;
        int x0=max(0,(int)ceil(min(x,min(sx[b],sx[c])))),x1=min(W-1,(int)floor(max(x,max(sx[b],sx[c]))));
        int y0=max(0,(int)ceil(min(y,min(sy[b],sy[c])))),y1=min(H-1,(int)floor(max(y,max(sy[b],sy[c]))));
        for(int j=y0;j<=y1;j++)for(int i=x0;i<=x1;i++){
            double u=((i-x)*ey-(j-y)*ex)/det,v=(dx*(j-y)-dy*(i-x))/det;
            if(u>=0&&v>=0&&u+v<=1)cover.set(i+W*j);
        }
    }
    void vertex(int x,int y,int z,StormRig.Skin skin) {
        var p=new Vector3d(x,y,z);
        var D=frame.deform(skin,new Vector3d(p));
        var s=new Vector3f(x,y,z);
        if(skin.group()!=0)StormStockSkin.deform(controls,skin.first()*16,(float)skin.mix(),s);
        var gpu=new Vector3f(x,y,z);
        if(skin.group()!=0)shader(controls,skin.first()*16,(float)skin.mix(),gpu);
        gpuError=max(gpuError,D.distance(new Vector3d(gpu)));
        paths=max(paths,gpu.distance(s));
        var C=new Vector3d(s.x,s.y,s.z);
        skinError=max(skinError,C.distance(D));
        var V=frame.transform(D).sub(cam);
        var U=frame.transform(C).sub(cam);
        double px=right.dot(V)*focus/axis.dot(V),py=up.dot(V)*focus/axis.dot(V);
        projError=max(projError,hypot(px-right.dot(U)*focus/axis.dot(U),py-up.dot(U)*focus/axis.dot(U)));
        sx[k]=W*.5-.5+px;sy[k]=H*.5-.5-py;
        if(++k==4){tri(0,1,2);tri(2,3,0);k=0;}
        verts++;
        double depth=p.sub(head.eye(),new Vector3d()).dot(head.forward());
        if(depth>=-110 && depth<=-48){
            var R=frame.project(edge,p).sub(cam);
            gap.add(V.distance(R));
            arc.add(hypot(px-right.dot(R)*focus/axis.dot(R),py-up.dot(R)*focus/axis.dot(R)));
        }
    }
    // A one-cell halo supplies the actual eight-way common ownership. The
    // adjacent upper jaw can hide a face even when both groups are moving.
    void nativeFaces() {
        var vol=rig.design().volume();
        var box=vol.groups().get(G).bounds();
        int ox=box.x0()-1,oy=box.y0()-1,oz=box.z0()-1;
        int nx=box.x1()+1-ox,ny=box.y1()+1-oy,nz=box.z1()+1-oz;
        int[] step={1,nx,nx*ny};
        byte[] field=new byte[nx*ny*nz];
        vol.forEach(new Bounds(ox,oy,oz,ox+nx,oy+ny,oz+nz),(x,y,z,X,Y,Z,state,g)->{
            for(int j=y;j<Y;j++)for(int k=z;k<Z;k++){
                int offset=((k-oz)*ny+j-oy)*nx-ox;
                Arrays.fill(field,x+offset,X+offset,(byte)(g+1));
            }
        });
        int[] vtx=new int[3];
        for(int p=0;p<field.length;p++)if(field[p]==G+1){
            int x=p%nx+ox,y=p/nx%ny+oy,z=p/nx/ny+oz;
            for(int a=0;a<3;a++)for(int sign=-1;sign<=1;sign+=2){
                if(field[p+sign*step[a]]!=0)continue;
                int u=(a+1)%3,v=(a+2)%3;
                for(int c=0;c<4;c++){
                    vtx[a]=(sign+1)/2;
                    vtx[u]=c==1||c==2?1:0;vtx[v]=c<2?0:1;
                    int corner=p+vtx[0]+nx*vtx[1]+nx*ny*vtx[2];
                    int common=G;
                    for(int i=0;i<8;i++){
                        int offset=(i&1)+(i>>1&1)*nx+(i>>2)*nx*ny;
                        common=StormRig.common(common,field[corner-offset]-1);
                    }
                    int i=x+vtx[0],j=y+vtx[1],h=z+vtx[2];
                    vertex(i,j,h,rig.surface(G,common,i,j,h));
                }
            }
        }
    }
    static int outside(BitSet image,BitSet mask,int radius){
        int n=0;
        outer: for(int i=image.nextSetBit(0);i>=0;i=image.nextSetBit(i+1)){
            for(int dy=-radius;dy<=radius;dy++)for(int dx=-radius;dx<=radius;dx++)
                if(i/W+dy>=0 && i/W+dy<H && i%W+dx>=0 && i%W+dx<W
                    && mask.get(i+dy*W+dx)) continue outer;
            n++;
        }
        return n;
    }
    void report(String name,BitSet ref) {
        if (skinError>.001 || gpuError>.001 || paths>.001 || projError>.001)
            throw new AssertionError("Review skinning arithmetic");
        Collections.sort(gap);Collections.sort(arc);
        int n=gap.size();
        var diff=(BitSet)cover.clone();diff.xor(ref);
        System.out.printf(Locale.ROOT,"HINGE %s faces=%d pixels=%d mismatch=%d outside1px=%d outside3px=%d gap50=%.3f gap95=%.3f gapPx50=%.3f gapPx95=%.3f stockMax=%.8f pxErr=%.8f shader=%.8f between=%.8f%n",
            name,verts/4,cover.cardinality(),diff.cardinality(),
            outside(cover,ref,1)+outside(ref,cover,1),outside(cover,ref,3)+outside(ref,cover,3),
            gap.get(n/2),gap.get(n*95/100),arc.get(n/2),arc.get(n*95/100),skinError,projError,gpuError,paths);
    }
    public static void main(String[] args) throws Exception {
        var b=new StormHinge();
        b.nativeFaces();
        b.report("NATIVE",b.cover);
        BitSet ref=b.cover;
        for(var detail:List.of(VolumeSurface.Detail.STANDARD, VolumeSurface.Detail.FINE)){
            b.cover=new BitSet(W*H);
            b.gap.clear();b.arc.clear();b.verts=0;b.skinError=b.projError=b.gpuError=b.paths=0;
            new VolumeSurface(b.rig,detail).bake((batch,x,y,z,axis,sign,state,ao,g,skin)->{
                if(g==G) b.vertex(x,y,z,skin);
            });
            b.report(detail.name(),ref);
        }
    }
}
