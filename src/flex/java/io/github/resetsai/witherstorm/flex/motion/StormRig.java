package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.HashSet;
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

    // A lower rear molar can touch the cheek at a point or edge, with no common
    // material face. Its displacement fades by one level per grid step.
    static final int MOLAR_LEVELS=9;
    private final StormVolume.Point[][] molars=new StormVolume.Point[3][];
    private final StormDesign design;
    private final ArmPath[] paths=new ArmPath[21];
    private final Mount[] heads=new Mount[3];
    private final Vector3dc[] up=new Vector3dc[3];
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
            up[(h.index()-10)/2]=basis.transform(new Vector3d(0,1,0));
            var pivot=new Vector3d(origin).fma(-182,forward);
            var hinge=basis.transform(new Vector3d(0,h.open()?-72:-65,h.hinge())).add(origin);
            int index=(h.index()-10)/2;
            heads[index]=new Mount(h.index(),origin,basis,forward,pivot,hinge,h.neck(),h.hinge(),h.open());
            if (!h.open()) molars[index]=contacts(design.volume(),heads[index]);
        }
    }

    private static StormVolume.Point[] contacts(StormVolume volume,Mount head) {
        var anchors=new HashSet<StormVolume.Point>();
        int enamel=volume.palette().indexOf("minecraft:sea_lantern");
        int cheek=volume.palette().indexOf("minecraft:obsidian");
        var inverse=head.basis().conjugate(new Quaterniond());
        volume.forGroup(head.group()+1,(x,y,z,X,Y,Z,state,group)->{
            if (state!=enamel) return;
            var halo=new StormVolume.Bounds(x-1,y-1,z-1,X+1,Y+1,Z+1);
            volume.forGroup(head.group(),halo,(a,b,c,A,B,C,material,other)->{
                if (material!=cheek) return;
                int i=Math.max(x,a),j=Math.max(y,b),k=Math.max(z,c);
                int u=Math.min(X,A),v=Math.min(Y,B),w=Math.min(Z,C);
                if (i>u || j>v || k>w || (i==u?1:0)+(j==v?1:0)+(k==w?1:0)<2) return;
                for (int p=i;p<=u;p++) for (int q=j;q<=v;q++) for (int r=k;r<=w;r++) {
                    var local=inverse.transform(new Vector3d(p,q,r).sub(head.eye()));
                    // The authored last side teeth are centred at (±76, -65.5, -150).
                    if (Math.abs(Math.abs(local.x)-76)<=6 && Math.abs(local.y+60)<=1
                            && Math.abs(local.z+150)<=8 && !sharedFace(volume,group,p,q,r))
                        anchors.add(new StormVolume.Point(p,q,r));
                }
            });
        });
        return anchors.toArray(StormVolume.Point[]::new);
    }

    private static boolean sharedFace(StormVolume volume,int jaw,int x,int y,int z) {
        int upper=0,lower=0;
        for (int i=0;i<8;i++) {
            int g=volume.groupAt(x-(i&1),y-(i>>1&1),z-(i>>2));
            if (g==jaw) lower|=1<<i;
            if (g==jaw-1) upper|=1<<i;
        }
        for (int i=0;i<8;i++) if ((lower&(1<<i))!=0)
            for (int d=1;d<=4;d*=2) if ((upper&(1<<(i^d)))!=0) return true;
        return false;
    }

    /** Bind a surface corner with its actual owning cell, preserving all face-connected seams. */
    public Skin surface(int ownerGroup,int common,int x,int y,int z) {
        var skin=bind(common,x,y,z);
        if ((ownerGroup!=11 && ownerGroup!=15) || skin.first()!=0 || skin.group()!=ownerGroup-1) return skin;
        int distance=MOLAR_LEVELS;
        for (var p:molars[(ownerGroup-11)/2]) {
            int d=Math.max(Math.abs(x-p.x()),Math.max(Math.abs(y-p.y()),Math.abs(z-p.z())));
            distance=Math.min(distance,d);
        }
        if (distance==MOLAR_LEVELS || (common!=ownerGroup && distance!=0)) return skin;
        return new Skin(skin.group(),2+2*(MOLAR_LEVELS-distance),skin.mix());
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

    // The last shared jaw corners are at -151.68 (sides) and -165 (middle).
    // Keep both sides of each socket on the head until it finishes turning.
    // The authored hinge is the centre of rotation, not the first movable section.
    // Integral of a cubic velocity ramp at each end. Peak slope 1/.90 rather than
    // 1.875 for a quintic step, so the short thick east neck cannot fold as easily.
    private static double turn(double u) {
        if (u<=0 || u>=1) return u<=0 ? 0 : 1;
        double edge=.10, d=Math.min(u,1-u), t=d/edge;
        double a=d>=edge ? d-.5*edge : edge*t*t*t*(1-.5*t);
        double value=a/(1-edge);
        return u<=.5 ? value : 1-value;
    }

    public Skin bind(int group,double x,double y,double z) {
        int f=family(group);
        if (f==0) return new Skin(0,0,0);
        if (f>=10 && f<=14) {
            var h=head((f-10)/2);
            double depth=h.depth(x,y,z);
            double cheek=h.open ? -162 : -130;
            if (group!=f && depth>cheek) {
                // Bias the section coordinate along the sloped rest jaw. Lower layers
                // start turning earlier, without shearing the tooth row at the tip.
                var u=up[(f-10)/2];
                double height=(x-h.eye.x())*u.x()+(y-h.eye.y())*u.y()+(z-h.eye.z())*u.z();
                double lag=h.open ? .20*(height+126) : .30*(height+112);
                // Spread the deeper side-jaw excursion over the rear mandible;
                // the front lip still reaches its full rotation.
                return new Skin(f,2,turn((depth-cheek-lag)/(h.open?132:96)));
            }
            return new Skin(f,0,turn((depth-h.rootDepth)/(cheek-h.rootDepth)));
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
