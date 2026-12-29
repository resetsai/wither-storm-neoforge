package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Real-volume optical, seam and deformation audit. No world, client or display. */
public final class StormHeadTests {
    private static boolean baseline;
    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private record Vertex(int group,StormRig.Skin skin,Vector3d point) {
        Vertex(StormRig rig,int g,int x,int y,int z) { this(g,rig.bind(g,x,y,z),new Vector3d(x,y,z)); }
        Vector3d at(StormFrame pose,Vector3d result) { return pose.deform(skin,result.set(point)); }
    }

    private static final class Face {
        final StormRig rig;
        final StormRig.Mount h;
        final int index,group;
        final ArrayList<Vertex> west=new ArrayList<>(),east=new ArrayList<>();
        final ArrayList<Vertex> roof=new ArrayList<>(), floor=new ArrayList<>();
        final ArrayList<Vertex> cubes=new ArrayList<>();
        final int xs,ys,zs,nx,ny,nz;
        int dock,seam,mismatch,split;
        double radius,rootFront=-999,jawFront=-999;
        double top=999,bottom=-999;
        final double[][] ceilings=new double[300][205];
        boolean optical;

        Face(StormRig rig,int index) {
            this.rig=rig; this.index=index;
            h=rig.head(index); group=h.group();
            var volume=rig.design().volume();
            var a=volume.groups().get(group).bounds();
            var b=volume.groups().get(group+1).bounds();
            xs=Math.min(a.x0(),b.x0())-1; ys=Math.min(a.y0(),b.y0())-1; zs=Math.min(a.z0(),b.z0())-1;
            nx=Math.max(a.x1(),b.x1())-xs+1; ny=Math.max(a.y1(),b.y1())-ys+1; nz=Math.max(a.z1(),b.z1())-zs+1;
            var bounds=new StormVolume.Bounds(xs,ys,zs,xs+nx,ys+ny,zs+nz);
            byte[] data=new byte[nx*ny*nz];
            volume.forEach(bounds,(x0,y0,z0,x1,y1,z1,state,g)->{
                byte part=(byte)(g==group?2:g==group+1?4:1);
                for (int z=z0;z<z1;z++) for (int y=y0;y<y1;y++) {
                    int i=((z-zs)*ny+y-ys)*nx-xs;
                    Arrays.fill(data,i+x0,i+x1,part);
                }
            });
            for (double[] c:ceilings) Arrays.fill(c,999);
            int dz=nx*ny;
            var inv=h.basis().conjugate(new Quaterniond());
            var local=new Vector3d();
            for (int z=1;z<nz;z++) for (int y=1;y<ny;y++) {
                int row=(z*ny+y)*nx;
                boolean sample=(z%6==0 && y%6==0);
                int first=-1,last=-1,fg=-1,lg=-1;
                for (int x=1;x<nx;x++) {
                    int i=row+x,j=i-dz;
                    int m=data[i]|data[i-1]|data[i-nx]|data[i-nx-1]|data[j]|data[j-1]|data[j-nx]|data[j-nx-1];
                    if ((m&6)==0) continue;
                    int X=x+xs,Y=y+ys,Z=z+zs;
                    double d=h.depth(X,Y,Z);
                    int g=(m&2)==2?group:group+1;
                    if ((m&1)!=0) {
                        rootFront=Math.max(rootFront,d);
                        var sk=rig.bind(g,X,Y,Z);
                        if (sk.first()!=0 || sk.mix()!=0) mismatch++;
                        dock++;
                    }
                    if ((m&6)==6) {
                        jawFront=Math.max(jawFront,d);
                        if (!rig.bind(group,X,Y,Z).equals(rig.bind(group+1,X,Y,Z))) {
                            // Only zero-area contacts of a posterior tooth
                            // can have two charts. StormTeeth checks every face.
                            if (d>=-157.2 && !h.open()) split++;
                            else mismatch++;
                        }
                        seam++;
                    }
                    if (d>=h.rootDepth() && d<=(h.open()?CentralJaw.ROOT:StormRig.JAW_ROOT)) {
                        inv.transform(local.set(X,Y,Z).sub(h.eye()));
                        radius=Math.max(radius,Math.hypot(local.x,local.y));
                    }
                    if (d>=-130 && !h.open()) {
                        inv.transform(local.set(X,Y,Z).sub(h.eye()));
                        if ((m&2)!=0) top=Math.min(top,local.y);
                        if ((m&4)!=0) bottom=Math.max(bottom,local.y);
                    }
                    if (h.open() && d>=-162 && data[i]==2)
                        ceilings[x][(int)d+170]=Math.min(ceilings[x][(int)d+170],Y-h.eye().y());
                    if (sample && d> -360) {
                        if (fg<0) { first=X; fg=g; }
                        last=X; lg=g;
                    }
                    if (d>=-164 && (data[i]==2 && data[i-nx]!=2 || data[i-nx]==4 && data[i]!=4)) {
                        if (data[i]==2) roof.add(new Vertex(rig,group,X,Y,Z));
                        if (data[i-nx]==4) floor.add(new Vertex(rig,group+1,X,Y,Z));
                    }
                    if (x%6==0 && y%6==0 && z%3==0 && (data[i]&6)!=0 && d>h.rootDepth()-3 && d< -20)
                        cubes.add(new Vertex(rig,data[i]==2?group:group+1,X,Y,Z));
                }
                if (fg>=0) {
                    west.add(new Vertex(rig,fg,first,ys+y,zs+z));
                    east.add(new Vertex(rig,lg,last,ys+y,zs+z));
                }
            }
            System.out.printf("SEAM g=%d dock=%d jaw=%d mismatch=%d dockZ=%.4f jawZ=%.4f radius=%.3f cubes=%d%n",
                    group,dock,seam,mismatch,rootFront,jawFront,radius,cubes.size());
            if (!baseline) {
                require(split==(group==10?28:group==14?19:0),"unexpected dental contact set");
                require(dock>100000 && seam>10000 && mismatch==0,"ambiguous socket weights");
                require(!west.isEmpty() && !east.isEmpty() && cubes.size()>60000,"undersampled volume");
                double halfYaw=Math.toRadians(10.5), halfPitch=Math.toRadians(8.5), halfRoll=Math.toRadians(4.35);
                double maxAngle=2*Math.acos(Math.cos(halfYaw)*Math.cos(halfPitch)*Math.cos(halfRoll)-Math.sin(halfYaw)*Math.sin(halfPitch)*Math.sin(halfRoll));
                if (!h.open()) {
                    // cos(t/2)>=1-sum(a_i^2)/8-|a*b*c|/8 from Euler half angles.
                    // AM-GM bounds the cubic by the cube of norm/sqrt(3).
                    double n=Math.toRadians(StormHeads.jointLimit(index));
                    maxAngle=2*Math.acos(1-n*n/8-n*n*n/(24*Math.sqrt(3)));
                }
                double width=(h.open()?CentralJaw.ROOT:StormRig.JAW_ROOT)-h.rootDepth();
                double bound=1-radius*4*Math.tan(maxAngle/4)/((1-h.cheekRamp())*width);
                require(bound>.2,"inadequate neck Jacobian margin");
                System.out.printf("BOUND g=%d width=%.0f detLower=%.4f%n",group,width,bound);
            }
        }

        void eye() {
            var volume=rig.design().volume();
            var start=rig.rest().eye(index);
            var f=h.forward();
            double d=h.depth(start.x,start.y,start.z);
            var delta=new Vector3d(start).sub(h.eye());
            require(delta.cross(f).length()<1e-8,"optical axis offset");
            int[] materials=new int[2];
            for (int sign=0;sign<2;sign++) {
                var q=new Vector3d(start).fma(sign==0?-.0001:.0001,f);
                materials[sign]=volume.stateAt((int)Math.floor(q.x),(int)Math.floor(q.y),(int)Math.floor(q.z));
            }
            optical=materials[0]==15 && materials[1]==0;
            System.out.printf("EYE g=%d d=%.7f forward=%.7f/%.7f/%.7f states=%d/%d%n",
                    group,d,f.x(),f.y(),f.z(),materials[0],materials[1]);
        }
        // A lower tooth vertex is associated with its real material address.
        private Vertex marker(ArrayList<Vertex> candidates,double x,double y,double z) {
            var target=h.local(x,y,z);
            double best=1e9;
            Vertex result=null;
            for (var v:candidates) {
                double d=v.point.distanceSquared(target);
                if (d<best) { best=d; result=v; }
            }
            require(best<10,"missing enamel marker");
            return result;
        }

        // The middle jaw rotates around local X. Each upper column has its own floor.
        // Overestimate the lower tooth height by taking the higher end of each top edge.
        private double gap(StormFrame frame) {
            var a=new Vector3d();
            var b=new Vector3d();
            var inv=frame.orientation(group,1).conjugate(new Quaterniond());
            double min=999;
            for (var v:floor) {
                var point=v.point;
                if (point.z-h.eye().z() < -162) continue;
                inv.transform(v.at(frame,a).sub(h.pivot())).add(h.pivot()).sub(h.eye());
                b.set(point).add(0,0,1);
                var sk=rig.bind(group+1,b.x,b.y,b.z);
                inv.transform(frame.deform(sk,b).sub(h.pivot())).add(h.pivot()).sub(h.eye());
                int lo=(int)Math.floor(Math.min(a.z,b.z)+1e-7);
                int hi=(int)Math.ceil(Math.max(a.z,b.z)-1e-7);
                var c=ceilings[(int)point.x-xs];
                for (int z=lo;z<hi;z++) min=Math.min(min,c[z+170]-Math.max(a.y,b.y));
            }
            return min;
        }

        void watch() {
            var lower=marker(floor,h.open()?48:28,h.open()?-159:-60,-17);
            var upper=marker(roof,h.open()?46:42,h.open()?-64:-55,-14);
            double min=999,max=-999;
            int wide=0,samples=0;
            for (int t=0;t<24000;t+=13) {
                var frame=rig.frame(sample(t,idle()));
                var delta=upper.at(frame,new Vector3d()).sub(lower.at(frame,new Vector3d()));
                var up=h.basis().transform(new Vector3d(0,1,0));
                frame.orientation(group,1).transform(up);
                double separation=delta.dot(up);
                min=Math.min(min,separation); max=Math.max(max,separation);
                if (separation>55) wide++;
                samples++;
            }
            System.out.printf("WATCH_LIP g=%d lip=%.2f..%.2f wide=%d/%d%n",group,min,max,wide,samples);
            if (!baseline) require(min<35 && max>80 && wide>samples/5,"inactive idle jaw");
        }

        // Sample actual lower tooth material at the early part of the snap.
        // Compare with a *single* rigid rotation about the authored depth.
        void mandible() {
            if (h.open()) return;
            var frame=rig.frame(sample(889,new Cue(Beat.BITE,834,index,6,9,2,824)));
            var rigid=new StormRig.Skin(group,2,1);
            var volume=rig.design().volume();
            int enamel=volume.palette().indexOf("minecraft:sea_lantern");
            int calcite=volume.palette().indexOf("minecraft:calcite");
            int[] n={0,0};
            double[] sum={0,0,0};
            var p=new Vector3d();
            var q=new Vector3d();
            var z=new Vector3d();
            var up=frame.orientation(group,1).transform(h.basis().transform(new Vector3d(0,1,0)));
            volume.forGroup(group+1,(x,y,k,X,Y,K,state,g)->{
                if (state!=enamel && state!=calcite) return;
                for (int i=x;i<X;i++) for (int j=y;j<Y;j++) for (int l=k;l<K;l++) {
                    double depth=h.depth(i+.5,j+.5,l+.5);
                    if (depth < -120) continue;
                    p.set(i+.5,j+.5,l+.5);
                    frame.deform(rigid,q.set(p));
                    var skin=rig.bind(g,p.x,p.y,p.z);
                    frame.deform(skin,z.set(p));
                    if (depth>=-109) {
                        n[0]++;
                        sum[0]=Math.max(sum[0],q.distance(z));
                    }
                    if (depth < -100) {
                        n[1]++;
                        frame.deform(new StormRig.Skin(group,0,1),p);
                        sum[1]+=p.dot(up)-z.dot(up);
                        sum[2]+=p.dot(up)-q.dot(up);
                    }
                }
            });
            System.out.printf("MANDIBLE g=%d rigid=%d error=%.6f rear=%d drop=%.3f rigidDrop=%.3f%n",
                    group+1,n[0],sum[0],n[1],sum[1]/n[1],sum[2]/n[1]);
            require(n[0]>1000 && n[1]>500 && sum[0]<1e-8 && sum[1]>.8*sum[2] && sum[1]>19*n[1],
                    "mandible bends through the front teeth or opens only at the tip");
        }

        void bite() {
            var lower=marker(floor,h.open()?48:28,h.open()?-159:-60,-17);
            var upper=marker(roof,h.open()?46:42,h.open()?-64:-55,-14);
            double clearance=h.open()?999:top-bottom;
            double smallest=999,largest=-999,v=0,acc=0,old=0,speed=0;
            var cue=new Cue(Beat.BITE,0,index,-11,8,-1,4123);
            boolean closes=true;
            for (int i=0;i<=duration(Beat.BITE);i++) {
                var frame=rig.frame(sample(i,cue));
                if (h.open()) clearance=Math.min(clearance,gap(frame));
                var delta=upper.at(frame,new Vector3d()).sub(lower.at(frame,new Vector3d()));
                var up=h.basis().transform(new Vector3d(0,1,0));
                frame.orientation(group,1).transform(up);
                double separation=delta.dot(up);
                smallest=Math.min(smallest,separation); largest=Math.max(largest,separation);
                if (i>51 && i<=65 && separation>old+1e-9) closes=false;
                if (i>0) v=Math.max(v,Math.abs(separation-old));
                if (i>1) acc=Math.max(acc,Math.abs(separation-old-speed));
                speed=separation-old;
                old=separation;
            }
            System.out.printf("BITE g=%d clearance=%.3f lip=%.2f..%.2f speed=%.3f accel=%.3f monotone=%s%n",
                    group,clearance,smallest,largest,v,acc,closes);
            if (!baseline) require(clearance>2.5 && smallest>=4 && smallest<=12 && largest>68
                    && v<12 && acc<3 && closes,"unsafe or jerky jaw trajectory");
        }
    }

    // A separating direction for every occupied depth band. This gives a sampled
    // screening distance even if the neighbouring cheeks never share a Y/Z bin.
    private static void support(double[] table,ArrayList<Vertex> side,StormFrame pose,int sign,int direction) {
        Arrays.fill(table,-10000);
        var p=new Vector3d();
        for (var v:side) {
            v.at(pose,p);
            int k=((int)p.z>>3)*3;
            double x=p.x*sign, y=p.y*direction*sign;
            table[k]=Math.max(table[k],x);
            table[k+1]=Math.max(table[k+1],x+.5*y);
            table[k+2]=Math.max(table[k+2],x+y);
        }
    }

    private static double gap(double[] left,double[] right) {
        double min=999;
        for (int k=0;k<left.length;k+=3) {
            double a=-(left[k]+right[k]),b=-(left[k+1]+right[k+1]),c=-(left[k+2]+right[k+2]);
            min=Math.min(min,Math.max(a,Math.max(b/Math.sqrt(1.25),c/Math.sqrt(2))));
        }
        return min;
    }

    private static void lanes(Face[] heads) {
        var rig=heads[0].rig;
        double[] wall=new double[3*160], other=new double[wall.length], closest={999,999};
        String[] time=new String[2];
        double[] tilt=new double[3];
        StormFrame[] worst=new StormFrame[3];
        double lag=0;
        int frames=0;
        for (var beat:Beat.values()) for (int j=0;j<12;j++) {
            var cue=new Cue(beat,j/3*141,j%3,j%2==0?18:-18,j%4==0 || j%4==1?-12:12,10+j%6,239*j);
            boolean idle=beat==Beat.IDLE;
            if (idle && j>0) continue;
            for (int k=0;k<(idle?134000:duration(beat));k+=idle?12:beat==Beat.SWEEP?2:7) {
                var pose=rig.frame(sample(cue.start()+k,cue));
                frames++;
                for (int i=0;i<3;i++) {
                    var h=heads[i].h;
                    var f=pose.orientation(h.group(),1).transform(new Vector3d(h.forward()));
                    var theta=Math.acos(Math.clamp(f.dot(h.forward()),-1,1));
                    if (theta>tilt[i]) { tilt[i]=theta; worst[i]=pose; }
                    var axis=h.local(0,0,-12);
                    pose.project(rig.bind(h.group(),axis.x,axis.y,axis.z),axis);
                    lag=Math.max(lag,pose.eye(i).sub(axis).normalize().distance(pose.forward(i)));
                }
                for (int n=0;n<2;n++) {
                    support(wall,heads[n].east,pose,1,n==0?-1:1);
                    support(other,heads[n+1].west,pose,-1,n==0?-1:1);
                    double d=gap(wall,other);
                    if (d<closest[n]) {
                        closest[n]=d;
                        time[n]=beat+" j="+j+" k="+k;
                    }
                }
            }
        }
        System.out.printf("LANE frames=%d opticalDrift=%.3g left=%.3f (%s) right=%.3f (%s)%n",
                frames,lag,closest[0],time[0],closest[1],time[1]);
        if (!baseline) require(lag<1e-10 && closest[0]>8 && closest[1]>8 && closest[0]<999 && closest[1]<999,
                "lost optical alignment or sampled head spacing");
        for (int i=0;i<3;i++) {
            measure(heads[i],worst[i]);
            measure(heads[i],rig.frame(sample(i==1?65:46,new Cue(Beat.BITE,0,i,0,0,-1,98))));
        }
    }

    private static void measure(Face face,StormFrame pose) {
        double neck=999,jaw=999,joint=999,high=0,edge=999;
        int failures=0;
        var q=new Vector3d[8];
        for (int i=0;i<8;i++) q[i]=new Vector3d();
        for (var c:face.cubes) {
            int g=c.group;
            for (int j=0;j<8;j++) {
                var p=q[j].set(c.point).add(j&1,j>>1&1,j>>2);
                var sk=face.rig.bind(g,p.x,p.y,p.z);
                pose.deform(sk,p);
                if (j>0) p.sub(q[0]);
            }
            for (int j:new int[]{1,2,4}) edge=Math.min(edge,q[j].length());
            for (int j:new int[]{1,2,4}) {
                int next=j==4?1:j*2,prev=j==1?4:j/2;
                double min=q[j].cross(q[j+next],new Vector3d()).dot(q[7]);
                double max=q[j+prev].cross(q[j],new Vector3d()).dot(q[7]);
                if (min<=0 || max<=0) failures++;
                high=Math.max(high,Math.max(min,max));
                if (c.skin.first()<2) neck=Math.min(neck,Math.min(min,max));
                // The old lateral neck extended to -130. Its newly
                // mobile dark hinge has a stricter bound than that neck.
                else if (!face.h.open() && face.h.depth(c.point.x,c.point.y,c.point.z)<=-130)
                    joint=Math.min(joint,Math.min(min,max));
                else jaw=Math.min(jaw,Math.min(min,max));
            }
        }
        System.out.printf("TET g=%d neck=%.6f jaw=%.6f root=%.6f max=%.6f edge=%.6f flipped=%d pose=%s%n",
                face.group,neck,jaw,joint,high,edge,failures,pose.action().head(face.index));
        if (!baseline) require(neck>.30 && joint>.35 && jaw>.78 && high<1.8 && edge>.34 && failures==0,
                "fold or collapsed material");
    }

    // Project the forward half-line and the neighbouring eye onto the
    // eye's z plane. The result is a composition margin in model units,
    // unrelated to physical material clearance. These cameras are tests only.
    private static double eyeMargin(Vector3d camera,Vector3d eye,Vector3d d,Vector3d other) {
        double z=camera.z-eye.z;
        double dx=d.x-(camera.x-eye.x)*d.z/z;
        double dy=d.y-(camera.y-eye.y)*d.z/z;
        double x=camera.x-eye.x-(camera.x-other.x)*z/(camera.z-other.z);
        double y=camera.y-eye.y-(camera.y-other.y)*z/(camera.z-other.z);
        double t=Math.max(0,(x*dx+y*dy)/Math.max(1e-14,dx*dx+dy*dy));
        return Math.hypot(x-t*dx,y-t*dy);
    }

    private static void sweep(StormRig rig) {
        var cue=new Cue(Beat.SWEEP,443,2,6,9,2,430);
        var cameras=new Vector3d[]{new Vector3d(275,-540,2700),new Vector3d(0,-375,2700),
                new Vector3d(0,-850,3000),new Vector3d(-430,-560,2800),new Vector3d(450,-560,2800)};
        for (int k=0;k<cameras.length;k++) {
            var c=cameras[k];
            double margin=999,all=999,facing=1;
            for (int t=430;t<=656;t++) {
                var frame=rig.frame(sample(t,cue));
                for (int i=0;i<3;i++) {
                    var eye=frame.eye(i);
                    var dir=frame.forward(i);
                    facing=Math.min(facing,new Vector3d(c).sub(eye).normalize().dot(dir));
                    for (int j=0;j<3;j++) if (i!=j) {
                        double gap=eyeMargin(c,eye,dir,frame.eye(j));
                        all=Math.min(all,gap);
                        if (t>=475 && t<=635) margin=Math.min(margin,gap);
                    }
                }
            }
            System.out.printf("SWEEP view=%d margin=%.2f introAndExit=%.2f cosine=%.3f%n",k,margin,all,facing);
            require(margin>120 && facing>.51,"side eye or neighbour hidden during sweep");
            if (k==0) require(all>90 && margin>230 && facing>.70,"east sweep replay");
        }
    }

    private static void gestures() {
        var resting=sample(72,idle()).head(0);
        require(resting.yaw()>-14 && resting.pitch()<2 && resting.gape()<.67,"cheek buried at rest");
        var cue=new Cue(Beat.BITE,834,0,6,9,2,824);
        var ready=sample(863,cue);
        require(ready.head(0).gape()>.75 && ready.head(1).gape()>.40 && ready.head(1).pitch()<0,
                "western lunge lacks anticipation or neighbouring jaw closes too soon");
        for (int i=0;i<3;i++) {
            var bite=new Cue(Beat.BITE,0,i,6,9,2,824);
            double closed=i==1?.012:.075;
            for (int t=65;t<=68;t++) require(Math.abs(sample(t,bite).head(i).gape()-closed)<1e-10,
                    "jaw did not stop at contact");
        }
        var lift=sample(926,cue).head(0);
        require(lift.gape()>.38 && lift.power()==0,"no passive jaw recovery");
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        baseline=args.length>1 && args[1].equals("--baseline");
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        Face[] heads={new Face(rig,0),new Face(rig,1),new Face(rig,2)};
        for (var face:heads) {
            face.eye();
            if (!baseline) require(face.optical,"optical origin inside glass or floating");
        }
        for (var face:heads) face.bite();
        for (var face:heads) face.watch();
        lanes(heads);
        if (!baseline) {
            for (var face:heads) face.mandible();
            gestures();
            sweep(rig);
        }
    }
}
