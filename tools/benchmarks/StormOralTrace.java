package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;
import static java.lang.Math.*;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.*;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Independent material-cell cross sections, without any renderer or distance sampling. */
public final class StormOralTrace {
    private final StormRig rig;
    private final StormRig.Mount head;
    private final int g,h,ox,oy,oz,n,nn;
    private final int[] delta;
    private final byte[] state;
    private final List<Face> faces=new ArrayList<>();
    private final Map<Integer,Corner> corners=new HashMap<>();
    private record Face(int owner,int pos,int side,int material,Corner[] vertex) {}
    private record Corner(Vector3d point,StormRig.Skin skin,Vector3d out) {}
    private Vector3d rest(int i) { return new Vector3d(ox+i%n,oy+i/n%(nn/n),oz+i/nn); }
    private Vector3d local(Vector3d p) { return head.basis().transformInverse(p.sub(head.eye())); }
    private Corner corner(int i,int owner) {
        return corners.computeIfAbsent(2*i+owner-g,key->{
            var p=rest(i);
            int common=owner;
            for (var d:delta) if (state[i-d]!=0) common=StormRig.common(common,state[i-d]<0?g+1:g);
            return new Corner(p,rig.surface(owner,common,(int)p.x,(int)p.y,(int)p.z),new Vector3d());
        });
    }
    private StormOralTrace(StormRig rig,int h) {
        this.rig=rig; this.h=h; head=rig.head(h); g=head.group();
        var v=rig.design().volume();
        var up=v.groups().get(g).bounds(); var low=v.groups().get(g+1).bounds();
        ox=min(up.x0(),low.x0())-2; oy=min(up.y0(),low.y0())-2; oz=min(up.z0(),low.z0())-2;
        n=max(up.x1(),low.x1())+2-ox;
        nn=n*(max(up.y1(),low.y1())+2-oy);
        delta=new int[]{0,1,n,n+1,nn,nn+1,nn+n,nn+n+1};
        state=new byte[nn*(max(up.z1(),low.z1())+2-oz)];
        for (int group=g;group<=g+1;group++) v.forGroup(group,(x,y,z,X,Y,Z,s,q)->{
            for (int j=y;j<Y;j++) for (int k=z;k<Z;k++) {
                int start=(k-oz)*nn+(j-oy)*n-ox;
                Arrays.fill(state,start+x,start+X,(byte)(q==g?s:-s));
            }
        });
        int contact=0;
        double front=-999;
        for (int p=0;p<state.length;p++) {
            if (state[p]==0) continue;
            for (int axis=0;axis<3;axis++) for (int dir=0;dir<=1;dir++) {
                int s=delta[1<<axis];
                int q=p+(2*dir-1)*s;
                int a=delta[1<<((axis+1)%3)],b=delta[1<<((axis+2)%3)];
                int i=p+dir*s;
                if (state[p]<0 && state[q]>0) {
                    contact++;
                    for (int k:new int[]{i,i+a,i+a+b,i+b}) front=max(front,local(rest(k)).z);
                }
                if (state[q]!=0) continue;
                int owner=state[p]<0?g+1:g;
                var r=local(rest(p));
                if (r.y>12 || r.z< -225) continue;
                var vs=new Corner[]{corner(i,owner),corner(i+a,owner),corner(i+a+b,owner),corner(i+b,owner)};
                faces.add(new Face(owner,p,2*axis+dir,abs(state[p]),vs));
            }
        }
        if (contact!=v.groups().get(g+1).attachment().faces() || front> -167.3)
            throw new AssertionError("Unexpected jaw connector");
        System.out.printf("MOUTH_CONTACT h=%d faces=%d front=%.6f exposed=%d%n",h,contact,front,faces.size());
    }
    // Vertical rays in the turned skull's own frame. Keep the highest lower-jaw
    // and lowest upper-jaw surfaces, material and raw cell address included.
    private static final int SIDE=400,COUNT=SIDE*SIDE;
    private static final class Surface {
        final double[] range=new double[COUNT];
        final Face[] hit=new Face[COUNT];
        final int sign;
        Surface(int sign) {
            this.sign=sign;
            Arrays.fill(range,-sign*Double.MAX_VALUE);
        }
        void triangle(Face f,Vector3d a,Vector3d b,Vector3d c) {
            double ux=b.x-a.x,uz=b.z-a.z,vx=c.x-a.x,vz=c.z-a.z,d=ux*vz-vx*uz;
            if (abs(d)<1e-10) return;
            int x0=max(0,(int)floor((min(a.x,min(b.x,c.x))+100)*2));
            int x1=min(SIDE-1,(int)floor((max(a.x,max(b.x,c.x))+100)*2));
            int z0=max(0,(int)floor((min(a.z,min(b.z,c.z))+190)*2));
            int z1=min(SIDE-1,(int)floor((max(a.z,max(b.z,c.z))+190)*2));
            for (int z=z0;z<=z1;z++) for (int x=x0;x<=x1;x++) {
                double rx=(x+.5)*.5-100-a.x,rz=(z+.5)*.5-190-a.z;
                double u=(rx*vz-rz*vx)/d,v=(rz*ux-rx*uz)/d;
                if (u< -1e-9 || v< -1e-9 || u+v>1+1e-9) continue;
                double y=a.y+(b.y-a.y)*u+(c.y-a.y)*v;
                int index=z*SIDE+x;
                if (sign*(y-range[index])>0) {
                    hit[index]=f; range[index]=y;
                }
            }
        }
        void raster(Face f) {
            var v=f.vertex;
            triangle(f,v[0].out,v[1].out,v[2].out);
            triangle(f,v[0].out,v[2].out,v[3].out);
        }
    }

    private Vector3d world(StormFrame frame,double x,double y,double z) {
        var p=head.local(x,y,z).sub(head.pivot());
        return frame.transform(frame.orientation(g,1).transform(p).add(frame.station(g,1)));
    }
    private void checkRays(StormFrame frame,int tick,Surface low,Surface high) {
        int ok=0,clear=0,unknown=0,bad=0;
        for (int x=103;x<=295;x+=32) {
            double px=(x+.5)*.5-100;
            for (int z=60;z<310;z+=32) {
                double pz=(z+.5)*.5-190;
                int i=z*SIDE+x;
                for (var surface:List.of(low,high)) {
                    var ref=surface.hit[i];
                    if (ref==null) continue;
                    double near=surface.range[i]+surface.sign*1.5;
                    var result=StormSpatial.ray(frame,world(frame,px,near,pz),
                            world(frame,px,near-2*surface.sign,pz));
                    var hit=result.hit();
                    if (result.status()==StormSpatial.Status.UNKNOWN) unknown++;
                    else if (hit!=null && hit.group()==ref.owner && hit.state()==ref.material
                            && abs(hit.distance()-1.5)<1e-6 && rest(ref.pos).equals(hit.x(),hit.y(),hit.z())) ok++;
                    else bad++;
                }
            }
            // Long empty channels split into short hand-length segments to respect query budgets.
            for (int z=-160;z< -32;z+=4) {
                var result=StormSpatial.ray(frame,world(frame,px,-57.5,z),world(frame,px,-57.5,z+4));
                if (result.status()==StormSpatial.Status.UNKNOWN) unknown++;
                else if (result.clear()) clear++;
                else bad++;
            }
        }
        System.out.printf("MOUTH_RAYS h=%d t=%d exact=%d clear=%d unknown=%d different=%d%n",h,tick,ok,clear,unknown,bad);
        if (bad!=0 || unknown!=0 || ok!=112 || clear!=224) throw new AssertionError("Raw mouth and selection disagree");
    }

    private void run(int tick,StormFrame frame) {
        var inv=new Quaterniond(frame.orientation(g,1)).mul(head.basis()).conjugate();
        for (var c:corners.values()) {
            var p=frame.deform(c.skin,c.out.set(c.point));
            inv.transform(p.sub(frame.station(g,1))).add(0,0,-182);
        }
        var high=new Surface(-1); var low=new Surface(1);
        for (var f:faces) (f.owner==g?high:low).raster(f);
        checkRays(frame,tick,low,high);
        for (int z0:new int[]{-165,-155,-145,-130,-105,-80,-55,-30}) {
            int z1=z0< -145?z0+10:z0== -145?-130:z0+25;
            int[] materials=new int[32],sides=new int[6],roof=new int[32];
            double margin=1e7,inside=1e7;
            int sample=0,cross=0,interior=0,blind=0,idx=-1;
            for (int z=2*(z0+190);z<2*(z1+190);z++) for (int x=36;x<364;x++) {
                int i=z*SIDE+x;
                boolean center=x>=90 && x<310;
                if (center && (low.range[i]>=-57.5 || high.range[i]<=-57.5)) blind++;
                if (low.hit[i]==null || high.hit[i]==null) continue;
                var cell=low.hit[i];
                double d=high.range[i]-low.range[i];
                if (d<margin) { margin=d; idx=i; }
                sample++;
                if (d<=0) cross++;
                if (center) {
                    materials[cell.material]++;
                    roof[high.hit[i].material]++;
                    sides[cell.side]++;
                    inside=min(inside,d); interior++;
                }
            }
            // The lip swings backward in the fully open pose. A ray ahead
            // of it can see only the roof, with no floor distance to report.
            if (sample==0) margin=Double.NaN;
            if (interior==0) inside=Double.NaN;
            System.out.printf("MOUTH_GAP h=%d t=%d z=%d:%d sampled=%d nonpositive=%d min=%.4f at=(%.2f,%.2f) inside=%d gap=%.4f blocked=%d material=%s top=%s side=%s%n",
                    h,tick,z0,z1,sample,cross,margin,idx<0?Double.NaN:(idx%SIDE+.5)*.5-100,idx<0?Double.NaN:(idx/SIDE+.5)*.5-190,
                    interior,inside,blind,describe(materials),describe(roof),describe(sides));
            if (cross>0 || blind>0 || (z1<=-55 && interior!=440*(z1-z0)))
                throw new AssertionError("Mouth channel interrupted");
        }
    }
    private static String describe(int[] count) {
        var text=new StringJoiner(",");
        for (int i=0;i<count.length;i++) if (count[i]!=0) text.add(i+"="+count[i]);
        return text.toString();
    }
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        for (int h:new int[]{0,2}) {
            var audit=new StormOralTrace(rig,h);
            var active=new Cue(Beat.BITE,834,h,6,9,2,824);
            audit.run(-1,rig.rest());
            for (int tick:new int[]{947,889,884,899}) audit.run(tick,rig.frame(sample(tick,active)));
        }
    }
}
