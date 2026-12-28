package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.DoubleFunction;
import org.joml.Vector3d;

/** Offline: centroid, attachment movement and temporal validation against the original material. */
public final class StormBodyAudit {
    private static double seam;
    private static int cases, interruptions, locked;

    private static void require(boolean ok,String error) {
        if (!ok) throw new AssertionError(error);
    }

    private static Vector3d centroid(StormVolume volume) {
        var total=new long[4];
        volume.forEach((x,y,z,X,Y,Z,state,group)-> {
            long count=(long)(X-x)*(Y-y)*(Z-z);
            total[0]+=count;
            total[1]+=(x+X)*count;
            total[2]+=(y+Y)*count;
            total[3]+=(z+Z)*count;
        });
        var c=new Vector3d(total[1],total[2],total[3]).div(2.*total[0]);
        System.out.printf("MATERIAL count=%d centroid=(%.9f,%.9f,%.9f)%n",total[0],c.x,c.y,c.z);
        require(total[0]==volume.blockCount() && c.distance(StormBody.CX,StormBody.CY,StormBody.CZ)<1e-6,
                "bind centroid");
        return c;
    }

    // One point at the material centroid, 16 load-bearing attachments and
    // 8 corners bounding the root's affine contribution on the bind domain.
    private static Vector3d[] landmarks(StormRig rig) {
        var volume=rig.design().volume();
        var points=new ArrayList<Vector3d>();
        points.add(centroid(volume));
        for (int group=2;group<21;group++) {
            if (group==11 || group==13 || group==15) continue;
            var p=volume.groups().get(group).attachment().parent();
            require(volume.stateAt(p.x(),p.y(),p.z())!=0,"empty dock");
            points.add(new Vector3d(p.x()+.5,p.y()+.5,p.z()+.5));
        }
        var b=volume.bounds();
        for (int i=0;i<8;i++) points.add(new Vector3d((i&1)==0?b.x0():b.x1(),
                (i&2)==0?b.y0():b.y1(),(i&4)==0?b.z0():b.z1()));
        return points.toArray(Vector3d[]::new);
    }

    private static class Peaks {
        int count;
        double speed,acceleration;
        void add(Vector3d point,Vector3d prev,Vector3d older) {
            require(point.isFinite(),"invalid motion");
            if (prev==null) return;
            count++;
            speed=Math.max(speed,point.distance(prev));
            if (older!=null) acceleration=Math.max(acceleration,new Vector3d(point).fma(-2,prev).add(older).length());
        }
        public String toString() { return String.format("%.4f/%.4f",speed,acceleration); }
    }

    private static class Track {
        final Peaks mass=new Peaks(),dock=new Peaks(),bound=new Peaks();
        double angle,speed;
        void path(Vector3d[] points,DoubleFunction<Pose> action,int frames) {
            var prev=new Vector3d[points.length];
            var older=new Vector3d[points.length];
            Pose last=null;
            for (int i=-1;i<=frames+1;i++) {
                var p=action.apply(i);
                var rotation=StormRig.rotate(p.yaw(),p.pitch(),p.roll());
                var offset=new Vector3d(p.dx(),p.dy(),p.dz());
                angle=Math.max(angle,max(p.yaw(),p.pitch(),p.roll()));
                require(max(p.dx(),p.dy(),p.dz())<217 && angle<8.5,"envelope exceeded");
                if (last!=null) speed=Math.max(speed,max(p.yaw()-last.yaw(),p.pitch()-last.pitch(),p.roll()-last.roll()));
                last=p;
                for (int k=0;k<points.length;k++) {
                    var q=rotation.transform(new Vector3d(points[k])).add(offset);
                    (k==0?mass:k<=16?dock:bound).add(q,prev[k],older[k]);
                    older[k]=prev[k];
                    prev[k]=q;
                }
            }
        }
        void report(String label) {
            System.out.printf("%9s steps=%d angle=%.4f deg/tick=%.4f mass=%s dock=%s box=%s%n",
                    label,mass.count,angle,speed,mass,dock,bound);
        }
    }

    private static double max(double x,double y,double z) {
        return Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
    }

    private static double[] six(Pose p) {
        return new double[]{p.dx(),p.dy(),p.dz(),p.yaw(),p.pitch(),p.roll()};
    }

    private static void transition(DoubleFunction<Pose> path,double t,Pose expected) {
        double h=.001;
        var a=six(path.apply(t-h));
        var b=six(path.apply(t));
        var c=six(path.apply(t+h));
        var ref=six(expected);
        for (int i=0;i<6;i++) {
            require(Math.abs(b[i]-ref[i])<1e-10,"position seam");
            seam=Math.max(seam,Math.abs((c[i]+a[i]-2*b[i])/h));
        }
    }

    private static void lock(Cue cue) {
        int hand=cue.lead()==0 ? -1 : cue.lead()==2 ? 1 : (int)Math.signum(cue.yaw());
        for (double t=49;t<=130;t+=.25) {
            var p=sample(cue.start()+t,cue);
            require(max(p.dx()-4*hand-.72*Math.sin(t*(2*Math.PI/97)+.2),
                    p.dy()+8-1.3*Math.sin(t*(2*Math.PI/127)+1),
                    p.dz()-39-2.1*Math.sin(t*(2*Math.PI/149)+2))<1e-10,"unexpected pull offset");
            require(max(p.yaw(),p.pitch(),p.roll())==0,"optical lock");
            locked++;
        }
    }

    private static void tracks(Vector3d[] points,int variants) {
        var hurt=new Track();
        for (var beat:Beat.values()) {
            var track=new Track();
            for (int j=0;j<(beat==Beat.IDLE?1:variants);j++) {
                double start=j*197.625-514.875;
                var cue=new Cue(beat,start,j%3,(j&1)==0?-18:18,(j&2)==0?-12:12,(j*7)%21,j*1289L);
                DoubleFunction<Pose> action=t->sample(start+t,cue);
                track.path(points,action,beat==Beat.IDLE?6000:duration(beat));
                if (beat==Beat.IDLE) continue;
                cases++;
                for (int t:new int[]{0,duration(beat)}) transition(action,t,sample(start+t,idle()));
                if (beat==Beat.PULL) lock(cue);
                for (int phase:new int[]{1,3,5,7,9}) {
                    double cut=start+duration(beat)*phase/10.;
                    var hit=new Cue(Beat.HURT,cut,2,0,0,(j+phase)%2==0?2:15,phase*473L);
                    DoubleFunction<Pose> mixed=t->interrupt(cut+t,cue,hit);
                    transition(mixed,0,sample(cut,cue));
                    transition(mixed,INTERRUPT_TICKS,sample(cut+INTERRUPT_TICKS,hit));
                    hurt.path(points,mixed,INTERRUPT_TICKS);
                    interruptions++;
                }
            }
            track.report(beat.name());
            require(track.speed<.36 && track.mass.speed<11 && track.dock.acceleration<1.6,"root impulse");
        }
        hurt.report("cut->HURT");
        require(hurt.speed<.8 && hurt.dock.speed<23 && hurt.dock.acceleration<3.2,"interruption impulse");
        require(seam<.006,"velocity seam");
        System.out.printf("cycles=%d interrupts=%d lock=%d seam=%.7f%n",cases,interruptions,locked,seam);
    }

    private static Vector3d[] observed(StormRig rig,Pose p) {
        var frame=rig.frame(p);
        var points=new Vector3d[4];
        points[0]=frame.project(rig.bind(13,-58.5,-490.5,873.5),new Vector3d(-58.5,-490.5,873.5));
        for (int i=0;i<3;i++) points[i+1]=frame.eye(i);
        for (var arm:rig.arms()) require(frame.station(arm.group(),arm.root()).distance(arm.point(arm.root()))<1e-8,
                "displaced shoulder");
        return points;
    }

    private static void material(StormRig rig) {
        require(rig.design().volume().groupAt(-59,-491,873)==13,"original jaw light");
        var jaw=new Peaks();
        var eyes=new Peaks();
        for (var action:Beat.values()) {
            var cue=new Cue(action,0,1,13,-8,3,179);
            Vector3d[] prev=null,older=null;
            for (int i=0;i<=(action==Beat.IDLE?450:duration(action));i++) {
                var current=observed(rig,sample(i,cue));
                for (int k=0;k<4;k++) (k==0?jaw:eyes).add(current[k],prev==null?null:prev[k],older==null?null:older[k]);
                older=prev;
                prev=current;
            }
        }
        System.out.printf("MOUNT jaw=%s eyes=%s frames=%d%n",jaw,eyes,jaw.count);
    }

    private static double[] delta(Cue cue,int t,Vector3d center) {
        var p=sample(t,cue);
        var idle=sample(t,idle());
        var mass=StormRig.rotate(p.yaw(),p.pitch(),p.roll()).transform(new Vector3d(center)).add(p.dx(),p.dy(),p.dz());
        mass.sub(StormRig.rotate(idle.yaw(),idle.pitch(),idle.roll()).transform(new Vector3d(center))
                .add(idle.dx(),idle.dy(),idle.dz()));
        System.out.printf("%6s t=%3d mass=(%7.2f,%7.2f,%7.2f) angles=(%5.2f,%5.2f,%5.2f)%n",cue.beat(),t,
                mass.x,mass.y,mass.z,p.yaw()-idle.yaw(),p.pitch()-idle.pitch(),p.roll()-idle.roll());
        return new double[]{mass.x,mass.y,mass.z,p.yaw()-idle.yaw(),p.pitch()-idle.pitch(),p.roll()-idle.roll()};
    }

    private static void character(Vector3d center) {
        var bite=new Cue(Beat.BITE,0,2,12,-8,3,510);
        var start=delta(bite,29,center);
        var end=delta(bite,67,center);
        var back=delta(bite,90,center);
        require(start[2]<-39 && start[4]>1.8 && end[2]>95 && end[4]<-2 && back[4]>.34,"bite phases");
        var sweep=new Cue(Beat.SWEEP,0,2,12,-8,3,510);
        var left=delta(sweep,60,center);
        var right=delta(sweep,153,center);
        require(left[0]<-85 && right[0]>85 && left[3]<-4.5 && right[3]>4.5,"lateral drive");
        var pull=new Cue(Beat.PULL,0,2,12,-8,3,510);
        require(delta(pull,10,center)[1]<-11 && delta(pull,23,center)[1]>3,"lift preparation");
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var points=landmarks(rig);
        for (var point:points) require(rig.rest().transform(new Vector3d(point)).distance(point)==0,"changed BIND");
        tracks(points,args.length>1?4:24);
        character(points[0]);
        material(rig);
    }
}
