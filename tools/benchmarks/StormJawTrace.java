package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;
import io.github.resetsai.witherstorm.flex.skin.VolumeSurface;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.*;
import org.joml.Vector3d;

/** Independent owner/depth diagnostic for the 20 Hz comparison cameras. No beam compositing. */
public final class StormJawTrace {
    private static final int W=1280,H=720,N=W*H;
    private static final int SHELL=0,ARM=1;
    private static final class Layer {
        final float[] depth=new float[N];
        final byte[] material=new byte[N];
    }
    private final Layer[] layer=new Layer[8];
    private final StormRig rig;
    private final StormVolume volume;
    private final double[] sx=new double[4],sy=new double[4],sw=new double[4];
    private final Vector3d temp=new Vector3d(),from=new Vector3d(),forward=new Vector3d(),right=new Vector3d(),up=new Vector3d();
    private double focal;
    private final int[][] words=new int[5][];
    private int count;
    private static int layer(int group) { return group<2 ? SHELL : group>=10 && group<16 ? group-8 : ARM; }

    private StormJawTrace(Path data) throws Exception {
        rig=new StormRig(StormDesign.from(data));
        volume=rig.design().volume();
        for (int i=0;i<layer.length;i++) layer[i]=new Layer();
        for (int i=0;i<words.length;i++) words[i]=new int[3_500_000];
        new VolumeSurface(rig,VolumeSurface.Detail.STANDARD).bake((batch,x,y,z,axis,sign,state,ao,owner,q)->{
            words[0][count]=x; words[1][count]=y; words[2][count]=z;
            words[3][count]=(q.group()<<24)|(q.first()<<16)|(owner<<8)|state;
            words[4][count++]=Float.floatToIntBits((float)q.mix());
        });
    }

    private void look(double x,double y,double z,double tx,double ty,double tz,int fov) {
        from.set(x,y,z);
        forward.set(tx,ty,tz).sub(from).normalize();
        right.set(forward).cross(0,1,0).normalize();
        // Minecraft looks towards -Z when yaw is 180, with +X to the right.
        up.set(right).cross(forward);
        focal=H*.5/tan(toRadians(.5*fov));
    }
    private void project(Vector3d p,int j) {
        p.sub(from);
        double z=p.dot(forward);
        sw[j]=1/z;
        sx[j]=W*.5-.5+focal*p.dot(right)/z;
        sy[j]=H*.5-.5-focal*p.dot(up)/z;
    }
    private void triangle(Layer dst,int state,int a,int b,int c) {
        if (min(sw[a],min(sw[b],sw[c]))<=0) return;
        double x0=sx[a],y0=sy[a],w0=sw[a];
        int x1=max(0,(int)ceil(min(x0,min(sx[b],sx[c])))),x2=min(W-1,(int)floor(max(x0,max(sx[b],sx[c]))));
        if (x2<x1) return;
        int y1=max(0,(int)ceil(min(y0,min(sy[b],sy[c])))),y2=min(H-1,(int)floor(max(y0,max(sy[b],sy[c]))));
        if (y2<y1) return;
        double dx=sx[b]-x0,dy=sy[b]-y0,ex=sx[c]-x0,ey=sy[c]-y0,det=dx*ey-dy*ex;
        if (det>=-1.e-10) return;
        dy/=det; dx/=det; ex/=det; ey/=det;
        for (int j=y1;j<=y2;j++) for (int i=x1;i<=x2;i++) {
            double u=(i-x0)*ey-(j-y0)*ex,v=(j-y0)*dx-(i-x0)*dy;
            if (u<0 || v<0 || u+v>1) continue;
            float w=(float)(w0+u*(sw[b]-w0)+v*(sw[c]-w0));
            int p=i+j*W;
            if (w>dst.depth[p]) {
                dst.depth[p]=w;
                dst.material[p]=(byte)state;
            }
        }
    }
    private static boolean tooth(int state) { return state==6 || state==17; }
    private static boolean eye(int state) { return state>=14 && state<=16; }
    /** Capture the boundary of each raw head component, including covered socket walls.
     * The static shell is queried in its own chart, before the common root transform. */
    private void penetrate(int g) {
        var b=volume.groups().get(g).bounds();
        int ox=b.x0()-1,oy=b.y0()-1,oz=b.z0()-1;
        int nx=b.x1()-ox+1,ny=b.y1()-oy+1,nz=b.z1()-oz+1,xy=nx*ny;
        BitSet cells=new BitSet(xy*nz),wall=new BitSet(xy*nz),corners=new BitSet(xy*nz);
        var region=new StormVolume.Bounds(ox,oy,oz,ox+nx,oy+ny,oz+nz);
        int[] inc={0,1,nx,nx+1,xy,xy+1,xy+nx,xy+nx+1};
        volume.forEach(region,(x,y,z,X,Y,Z,s,q)->{
            if (q!=g && q>1) return;
            var target=q==g?cells:wall;
            for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) {
                int base=(k-oz)*xy+(j-oy)*nx-ox;
                target.set(base+x,base+X);
            }
        });
        int faces=0;
        for (int i=cells.nextSetBit(0);i>=0;i=cells.nextSetBit(i+1)) {
            if (cells.get(i-1) && cells.get(i+1) && cells.get(i-nx)
                    && cells.get(i+nx) && cells.get(i-xy) && cells.get(i+xy)) continue;
            for (int step:inc) corners.set(i+step);
            faces+=(wall.get(i-1)?1:0)+(wall.get(i+1)?1:0)+(wall.get(i-nx)?1:0)
                    +(wall.get(i+nx)?1:0)+(wall.get(i-xy)?1:0)+(wall.get(i+xy)?1:0);
        }
        if (faces!=(g%2==0?volume.groups().get(g).attachment().faces():0))
            throw new AssertionError("Unexpected shell contact area for group "+g);
        // Every stationary shell contact has one common attachment, regardless
        // of which face is visible. No rounded or sampled LOD point is used here.
        var probes=new ArrayList<Vertex>();
        for (int i=corners.nextSetBit(0);i>=0;i=corners.nextSetBit(i+1)) {
            int x=ox+i%nx,y=oy+i/nx%ny,z=oz+i/xy;
            var skin=rig.surface(g,g,x,y,z);
            if (skin.first()==0 && skin.mix()==0) continue;
            int k=g;
            for (int step=0;step<8;step++)
                if (!cells.get(i-inc[step]))
                    k=StormRig.common(k,volume.groupAt(x-(step&1),y-(step>>1&1),z-(step>>2)));
            if (k==0) continue;
            skin=rig.surface(g,k,x,y,z);
            if (skin.first()!=0 || skin.mix()!=0) probes.add(new Vertex(new Vector3d(x,y,z),skin));
        }
        System.out.printf("JAW_SHELL g=%d seamFaces=%d cells=%d boundary=%d movable=%d%n",
                g,faces,cells.cardinality(),corners.cardinality(),probes.size());
        for (int n:new int[]{40,320,480,620}) {
            var f=pose(n);
            int inside=0;
            double maxShift=0;
            var deepest=new Vector3d();
            for (var v:probes) {
                f.deform(v.skin,temp.set(v.rest));
                int x=(int)floor(temp.x),y=(int)floor(temp.y),z=(int)floor(temp.z);
                boolean hit=region.contains(x,y,z)?wall.get((z-oz)*xy+(y-oy)*nx+x-ox):(volume.groupAt(x,y,z)&~1)==0;
                if (!hit || min(min(abs(temp.x-rint(temp.x)),abs(temp.y-rint(temp.y))),abs(temp.z-rint(temp.z)))<1.e-7) continue;
                inside++;
                if (temp.distance(v.rest)>maxShift) { maxShift=temp.distance(v.rest);deepest.set(v.rest); }
            }
            System.out.printf(Locale.ROOT,"JAW_INSIDE g=%d n=%d strictVertices=%d maxShift=%.3f witness=%.0f,%.0f,%.0f%n",
                    g,n,inside,maxShift,deepest.x,deepest.y,deepest.z);
            if (inside>0) throw new AssertionError("Shell penetration "+g+"/"+n);
        }
    }
    private static final class Bound {
        final List<Vertex> points=new ArrayList<>();
        double x,y,z,X,Y,Z;
        void evaluate(StormFrame pose,org.joml.Quaterniond basis,Vector3d out) {
            x=y=z=1.e7;X=Y=Z=-1.e7;
            for (var v:points) {
                basis.transform(pose.deform(v.skin,out.set(v.rest)));
                x=min(x,out.x);y=min(y,out.y);z=min(z,out.z);
                X=max(X,out.x);Y=max(Y,out.y);Z=max(Z,out.z);
            }
        }
        double separation2(Bound b) {
            double u=max(0,max(x,b.x)-min(X,b.X));
            double v=max(0,max(y,b.y)-min(Y,b.Y));
            double w=max(0,max(z,b.z)-min(Z,b.Z));
            return u*u+v*v+w*w;
        }
    }
    private record Vertex(Vector3d rest,StormRig.Skin skin) {}
    private record Bin(int x,int y,int z) {}
    /** Partition original material voxels, never interpolated centres. All eight corners,
     * including integer boundaries, occur in every relevant interval. */
    private List<Bound> teeth(int g) {
        var whole=new HashMap<Bin,Bound>();
        var edges=new HashSet<Bin>();
        int[] count={0};
        volume.forGroup(g,(x,y,z,X,Y,Z,s,q)->{
            if (!tooth(s)) return;
            count[0]+=(X-x)*(Y-y)*(Z-z);
            for (int i=x;i<=X;i++) for (int j=y;j<=Y;j++) for (int k=z;k<=Z;k++) edges.add(new Bin(i,j,k));
        });
        if (edges.isEmpty()) throw new AssertionError("Missing teeth "+g);
        for (var p:edges) {
            int k=g;
            for (int j=0;j<8;j++) k=StormRig.common(k,volume.groupAt(p.x-(j&1),p.y-(j>>1&1),p.z-(j>>2)));
            var skin=rig.surface(g,k,p.x,p.y,p.z);
            var v=new Vertex(new Vector3d(p.x,p.y,p.z),skin);
            for (int i=(p.x-1)>>3;i<=p.x>>3;i++) for (int j=(p.y-1)>>2;j<=p.y>>2;j++)
                for (int l=(p.z-1)>>2;l<=p.z>>2;l++)
                    whole.computeIfAbsent(new Bin(i,j,l),key->new Bound()).points.add(v);
        }
        System.out.printf("JAW_DENTAL g=%d voxels=%d points=%d cells=%d%n",g,count[0],edges.size(),whole.size());
        return new ArrayList<>(whole.values());
    }
    private void clearance() {
        for (int h=0;h<3;h++) {
            var a=teeth(10+h*2);
            var b=teeth(11+h*2);
            double best=1.e8;
            int at=0;
            for (int n=-1;n<=414;n=n<0?40:n==40?281:n+1) {
                var state=pose(n);
                var axes=new org.joml.Quaterniond(state.orientation(10+h*2,1)).mul(rig.head(h).basis()).conjugate();
                for (var v:a) v.evaluate(state,axes,temp);
                for (var v:b) v.evaluate(state,axes,temp);
                b.sort(Comparator.comparingDouble(v->v.x));
                double bound=1.e10;
                for (var m:a) {
                    for (var l:b) {
                        if (l.x>m.X && (l.x-m.X)*(l.x-m.X)>bound) break;
                        if (l.X<m.x && (m.x-l.X)*(m.x-l.X)>bound) continue;
                        bound=min(bound,m.separation2(l));
                    }
                }
                double gap=sqrt(bound);
                if (!(gap>0)) throw new AssertionError("Unresolved tooth gap "+h+"/"+n);
                if (n==320 || n<281 || gap<best) System.out.printf(Locale.ROOT,"JAW_GAP h=%d n=%d gape=%.5f lowerBound=%.6f%n",
                        h,n,n<0?(h==1?1.:0.):state.action().head(h).gape(),gap);
                if (n>=281 && gap<best) { best=gap;at=n; }
            }
            System.out.printf(Locale.ROOT,"JAW_MIN h=%d n=%d gap=%.6f%n",h,at,best);
        }
    }
    private void measure(int n,StormFrame frame) {
        for (var k:layer) Arrays.fill(k.depth,0);
        var arm=new HashMap<Integer,Bound>();
        var jaw=new HashMap<Integer,Bound>();
        for (int i=0;i<count;) {
            int word=words[3][i],owner=word>>8&255,state=word&255;
            Bound box=null;
            if (owner==3 || owner==15) {
                int key=((words[0][i]>>6)+64)<<16 | ((words[1][i]>>6)+64)<<8 | ((words[2][i]>>6)+64);
                box=(owner==3?arm:jaw).computeIfAbsent(key,key0->{
                    var k=new Bound();k.x=k.y=k.z=1.e7;k.X=k.Y=k.Z=-1.e7;return k;
                });
            }
            for (int j=0;j<4;j++,i++) {
                int w=words[3][i];
                temp.set(words[0][i],words[1][i],words[2][i]);
                frame.deform(new StormRig.Skin(w>>>24,w>>16&255,Float.intBitsToFloat(words[4][i])),temp);
                if (box!=null) {
                    box.x=min(box.x,temp.x);box.y=min(box.y,temp.y);box.z=min(box.z,temp.z);
                    box.X=max(box.X,temp.x);box.Y=max(box.Y,temp.y);box.Z=max(box.Z,temp.z);
                }
                project(frame.transform(temp),j);
            }
            var dst=layer[layer(owner)];
            triangle(dst,state,0,1,2);
            triangle(dst,state,2,3,0);
        }
        if (arm.isEmpty() || jaw.isEmpty()) throw new AssertionError("Missing cheek/arm surfaces");
        double bodyGap=1.e12;
        for (var c:arm.values()) for (var d:jaw.values()) bodyGap=min(bodyGap,c.separation2(d));
        System.out.printf(Locale.ROOT,"JAW_ARM n=%d conservativeViewGap=%.2f%n",n,sqrt(bodyGap));
        for (int h=0;h<3;h++) {
            int k=2+2*h;
            var a=layer[k];
            var b=layer[k+1];
            int eye=0,iris=0,teeth=0,seen=0,doubleCount=0,crossing=0,adjacent=0,hidden=0,byArm=0;
            double toothDepth=Double.POSITIVE_INFINITY,jawArm=Double.POSITIVE_INFINITY;
            int[] rear={0,0},both={0,0};
            var high=new BitSet();
            var low=new BitSet();
            for (int p=0;p<N;p++) {
                float ua=a.depth[p],lb=b.depth[p];
                if (ua==0 && lb==0) continue;
                float upper=0;
                for (int i=0;i<layer.length;i++) if (i!=k) upper=max(upper,layer[i].depth[p]);
                if (ua>0 && eye(a.material[p])) {
                    eye++;
                    if (ua>=upper) iris++;
                }
                boolean tu=ua>0 && tooth(a.material[p]),tl=lb>0 && tooth(b.material[p]);
                if (tu && ua>=upper) high.set(p);
                if (tl && lb>=max(ua,upper)) low.set(p);
                if (tu || tl) {
                    teeth++;
                    if (tu && ua>=upper || tl && lb>=max(ua,upper)) seen++;
                }
                if (tu && tl) {
                    doubleCount++;
                    toothDepth=min(toothDepth,abs(1./ua-1./lb));
                    if (max(ua,lb)>=upper) crossing++;
                }
                if (tu && ua>=upper && p+W<N && b.depth[p+W]>0 && tooth(b.material[p+W])) adjacent++;
                if (lb>0 && layer[ARM].depth[p]>0) {
                    hidden++;
                    if (layer[ARM].depth[p]>lb) byArm++;
                    jawArm=min(jawArm,abs(1./lb-1./layer[ARM].depth[p]));
                }
                for (int j=0;j<2;j++) {
                    var value=j==0?ua:lb;
                    var shell=layer[SHELL].depth[p];
                    if (value>0 && shell>0) {
                        both[j]++;
                        if (shell>value) rear[j]++;
                    }
                }
            }
            double gap=Double.POSITIVE_INFINITY;
            for (int p=high.nextSetBit(0);p>=0;p=high.nextSetBit(p+1))
                for (int q=low.nextSetBit(0);q>=0;q=low.nextSetBit(q+1)) {
                    double dx=p%W-q%W,dy=p/W-q/W;
                    gap=min(gap,dx*dx+dy*dy);
                }
            var pose=frame.action();
            var head=pose==null?null:pose.head(h);
            var view=new Vector3d(from).sub(frame.eye(h)).normalize();
            var axis=frame.forward(h);
            project(frame.eye(h),0);
            System.out.printf(Locale.ROOT,"JAW_VIEW n=%d clock=%.0f h=%d yaw=%.2f pitch=%.2f gape=%.4f eye=%d/%d at=%.1f,%.1f cosine=%.4f tooth=%d/%d pxGap=%.2f cross=%d/%d adjacent=%d depth=%.2f shellFront=%d/%d,%d/%d armFront=%d/%d armDepth=%.2f%n",
                n,pose==null?-1:pose.clock(),h,head==null?0:head.yaw(),head==null?0:head.pitch(),head==null?(h==1?1.:0.):head.gape(),
                iris,eye,sx[0],sy[0],axis.dot(view),seen,teeth,sqrt(gap),crossing,doubleCount,adjacent,toothDepth,
                rear[0],both[0],rear[1],both[1],byArm,hidden,jawArm);
        }
    }

    private StormFrame pose(int n) {
        if (n<0) return rig.rest();
        int t=n<281?32+n:n<415?824+n-281:430+n-415;
        var cue=n<281?idle():n<415?new Cue(Beat.BITE,834,0,6,9,2,824):new Cue(Beat.SWEEP,443,2,6,9,2,430);
        return rig.frame(sample(t,cue));
    }
    private void run() {
        for (int n:new int[]{-1,40,320,460,480,520,580,620}) {
            if (n<281) look(55,-425,1940,0,-375,720,43);
            else if (n<415) look(-1110,-360,1720,-342,-300,667,39);
            else look(275,-540,2700,0,-365,550,47);
            measure(n,pose(n));
        }
        for (int g=10;g<16;g++) penetrate(g);
        clearance();
    }
    public static void main(String[] args) throws Exception { new StormJawTrace(Path.of(args[0])).run(); }
}
