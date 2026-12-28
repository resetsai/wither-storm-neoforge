package io.github.resetsai.witherstorm.flex.motion;

import java.util.List;
import java.util.Objects;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** One immutable binding of a complete user-built volume. The 21 group numbers are selection IDs. */
public final class StormRig {
    public static final int CAPACITY=48;
    public record Mount(int group,Vector3dc eye,Quaterniondc basis,Vector3dc forward,Vector3dc pivot,
                        Vector3dc hinge,double rootDepth,double hingeDepth,boolean open) {
        double depth(double x,double y,double z) {
            return (x-eye.x())*forward.x()+(y-eye.y())*forward.y()+(z-eye.z())*forward.z();
        }
        public Vector3d local(double x,double y,double z) {
            return basis.transform(new Vector3d(x,y,z)).add(eye);
        }
    }

    /** The shader uses the same two frame indices and fraction as CPU projection. */
    public record Skin(int group,int first,double mix) {
        public Skin {
            if (group<0 || group>=21 || first<0 || first>=CAPACITY-1 || !(mix>=0 && mix<=1))
                throw new IllegalArgumentException("Invalid material binding");
        }
    }

    private final StormDesign design;
    private final ArmPath[] paths=new ArmPath[21];
    private final Mount[] heads=new Mount[3];
    private final List<ArmPath> branches;

    public StormRig(StormDesign design) {
        this.design=Objects.requireNonNull(design);
        branches=design.arms().stream().map(a->{
            var path=new ArmPath(a,design.volume().groups().get(a.index()).path());
            paths[a.index()]=path;
            return path;
        }).toList();
        for (var h:design.heads()) {
            var head=design.volume().groups().get(h.index());
            var p=head.eye();
            // The authored eye is a frame origin, not the centre of its named sample block.
            var origin=new Vector3d(p.x(),p.y(),p.z());
            var r=head.rotationYxzDeg();
            var basis=new Quaterniond().rotationYXZ(Math.toRadians(r.get(0)),Math.toRadians(r.get(1)),Math.toRadians(r.get(2)));
            var forward=basis.transform(new Vector3d(0,0,1));
            var pivot=new Vector3d(origin).fma(-182,forward);
            var hinge=basis.transform(new Vector3d(0,h.open()?-72:-65,h.hinge())).add(origin);
            heads[(h.index()-10)/2]=new Mount(h.index(),origin,basis,forward,pivot,hinge,h.neck(),h.hinge(),h.open());
        }
    }

    public StormDesign design() { return design; }
    public List<ArmPath> arms() { return branches; }
    public ArmPath arm(int group) { return paths[group]; }
    public Mount head(int i) { return heads[i]; }
    public static int family(int group) { return group==1 ? 0 : (group>=10 && group<16 ? group&~1:group); }

    /**
     * An address shared by several groups gets a single binding, including corner-only contacts.
     * Jaws inherit the head before opening. All other branch junctions follow the trunk.
     */
    public static int common(int a,int b) {
        if (a<0) return b;
        if (b<0 || a==b) return a;
        return family(a)==family(b) ? family(a) : 0;
    }

    public Skin corner(int x,int y,int z) {
        int g=-1;
        var volume=design.volume();
        for (int i=0;i<8;i++) {
            g=common(g,volume.groupAt(x-(i&1),y-(i>>1&1),z-(i>>2)));
            if (g==0) break;
        }
        return bind(Math.max(0,g),x,y,z);
    }

    public Skin bind(int group,double x,double y,double z) {
        int f=family(group);
        if (f==0) return new Skin(0,0,0);
        if (f>=10 && f<=14) {
            var h=head((f-10)/2);
            double depth=h.depth(x,y,z);
            if (group!=f && depth>h.hingeDepth) {
                double w=ArmPath.smooth((depth-h.hingeDepth)/79.0);
                return new Skin(f,2,w);
            }
            return new Skin(f,0,ArmPath.smooth((depth-h.rootDepth)/(-170-h.rootDepth)));
        }
        var a=paths[f];
        double s=a.coordinate(x,y,z);
        double k=a.station(s);
        int i=Math.min(a.last()-1,(int)k);
        return new Skin(f,i,k-i);
    }

    public StormFrame rest() { return new StormFrame(this,null,null); }
    public StormFrame frame(StormScore.Pose pose) { return new StormFrame(this,Objects.requireNonNull(pose),null); }
    public StormFrame frame(StormScore.Pose pose,StormFrame.Control control) {
        return new StormFrame(this,Objects.requireNonNull(pose),control);
    }

    /** Yaw moves +Z toward +X; positive pitch raises the look direction. All inputs in degrees. */
    static Quaterniond rotate(double yaw,double pitch,double roll) {
        return new Quaterniond().rotationYXZ(Math.toRadians(yaw),Math.toRadians(-pitch),Math.toRadians(roll));
    }
}
