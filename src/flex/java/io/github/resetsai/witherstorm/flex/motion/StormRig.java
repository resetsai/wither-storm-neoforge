package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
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
        // Western rear corners stay welded longer. The shorter eastern
        // socket needs a longer constant-speed section to stay monotone.
        double cheekRamp() { return group==10 ? .15 : group==14 ? .022 : .10; }
        double height(double x,double y,double z) {
            double qx=basis.x(), qy=basis.y(), qz=basis.z(), qw=basis.w();
            return 2*(qx*qy-qz*qw)*(x-eye.x())+(1-2*(qx*qx+qz*qz))*(y-eye.y())+2*(qy*qz+qx*qw)*(z-eye.z());
        }
        double depth(double x,double y,double z) {
            return (x-eye.x())*forward.x()+(y-eye.y())*forward.y()+(z-eye.z())*forward.z();
        }
        public Vector3d local(double x,double y,double z) {
            return basis.transform(new Vector3d(x,y,z)).add(eye);
        }
        /** Physical angle, in radians, from the authored position. */
        double angle(double gape) {
            return Math.toRadians(open ? -CentralJaw.DEGREES*(1-Math.max(.012,gape)) : 32.5*gape);
        }
    }

    /** The shader uses the same two frame indices and fraction as CPU projection. */
    public record Skin(int group,int first,double mix) {
        public Skin {
            if (group<0 || group>=21 || first<0 || first>=CAPACITY-1 || !(mix>=0 && mix<=1))
                throw new IllegalArgumentException("Invalid material binding");
        }
    }

    // Last shared dark socket z=-167.36, first full dental halo z=-158.594.
    static final double JAW_ROOT=-167.32;
    static final double JAW_BLEND=8.70;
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
            // Both types of mandible rotate about a single transverse
            // axis fitted to the original tooth rows and their sockets.
            double z=h.open() ? CentralJaw.Z : -167.25;
            var hinge=basis.transform(new Vector3d(0,h.open()?CentralJaw.Y:-71.70,z)).add(origin);
            int index=(h.index()-10)/2;
            // The shorter eastern socket can start 6.5 cells earlier
            // and still clears the last body interface at local z = -242.73.
            double start=h.index()==14 ? h.neck()-6.5 : h.neck();
            heads[index]=new Mount(h.index(),origin,basis,forward,pivot,hinge,start,z,h.open());
        }
    }

    // Face neighbours have the same weight. Only 47 posterior edge/point
    // contacts have distinct upper and lower owners at the same address.
    public Skin surface(int ownerGroup,int common,int x,int y,int z) {
        if ((ownerGroup==11 || ownerGroup==15) && common==ownerGroup-1)
            return bind(ownerGroup,x,y,z);
        return bind(common,x,y,z);
    }

    @FunctionalInterface public interface Surface {
        Skin at(int common,int x,int y,int z);
    }

    /** Restrict candidate arm segments while preserving the owner and binding of each corner. */
    public Surface surface(int owner,Bounds box) {
        var path=paths[owner];
        if (path==null) return (common,x,y,z)->surface(owner,common,x,y,z);
        long candidates=path.candidates(box);
        return (common,x,y,z)->{
            if (common!=owner || x<box.x0() || x>box.x1() || y<box.y0() || y>box.y1()
                    || z<box.z0() || z>box.z1()) return surface(owner,common,x,y,z);
            return armSkin(path,path.coordinate(candidates,x,y,z));
        };
    }

    public StormDesign design() { return design; }
    public List<ArmPath> arms() { return branches; }
    public ArmPath arm(int group) { return paths[group]; }
    public Mount head(int i) { return heads[i]; }
    public static int family(int group) { return group==1 ? 0 : (group>=10 && group<16 ? group&~1:group); }

    /**
     * Resolve the reference chart. Use surface() with the actual owner for material vertices.
     * Jaws inherit the head before opening. All other branch junctions follow the trunk.
     */
    public static int common(int a,int b) {
        if (a<0) return b;
        if (b<0 || a==b) return a;
        return family(a)==family(b) ? family(a) : 0;
    }

    /** Only the two hinged side-jaw seams (10&lt;-&gt;11, 14&lt;-&gt;15) split vertex ownership;
     * all tentacle-root, neck and torso junctions share a single continuous skin. */
    public static boolean joinedMask(int mask,int group) {
        if (group<0) return false;
        if (group==10 && (mask&(1<<11))!=0 || group==11 && (mask&(1<<10))!=0) return false;
        if (group==14 && (mask&(1<<15))!=0 || group==15 && (mask&(1<<14))!=0) return false;
        return true;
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

    // Integral of a cubic velocity ramp at each end. Peak slope
    // 1/(1-edge) bounds the local depth derivative of the rotated section.
    private static double turn(double u,double edge) {
        if (u<=0 || u>=1) return u<=0 ? 0 : 1;
        double d=Math.min(u,1-u), t=d/edge;
        double a=d>=edge ? d-.5*edge : edge*t*t*t*(1-.5*t);
        double value=a/(1-edge);
        return u<=.5 ? value : 1-value;
    }

    // At tooth height the entire transition fits behind the root halo.
    // The deeper underside needs room for a much longer sweep about the
    // hinge. Spread that sweep over a fan, reducing the angular derivative
    // toward its front. A smooth minimum keeps the two slopes from forming
    // a ridge. Both inputs are monotone, as required by StormSpatialBounds.
    static double jawMix(double depth,double height) {
        double d=depth-JAW_ROOT;
        if (d<=0) return 0;
        double angle=Math.atan2(d,Math.max(0,-72.7-height));
        double flat=d/JAW_BLEND;
        double arc=.985*angle-.657*Math.max(0,angle-.746);
        double b=Math.min(flat,arc);
        if (arc>=1) return turn(flat,.009);
        double width=Math.min(.18*(flat+arc),1.85*(1-arc));
        double s=Math.max(width-Math.abs(flat-arc),0);
        return turn(b-s*s/(4*width),.009);
    }

    public Skin bind(int group,double x,double y,double z) {
        int f=family(group);
        if (f==0) return new Skin(0,0,0);
        if (f>=10 && f<=14) {
            var h=head((f-10)/2);
            double depth=h.depth(x,y,z);
            double cheek=h.open ? CentralJaw.ROOT : JAW_ROOT;
            if (group!=f && depth>cheek) {
                double height=h.height(x,y,z);
                if (!h.open) return new Skin(f,2,jawMix(depth,height));
                double w=design.centralJaw.mix(depth,height);
                // The socket shares canonical head addresses on both sides.
                if (w>0) return new Skin(f,2,w);
            }
            return new Skin(f,0,turn((depth-h.rootDepth)/(cheek-h.rootDepth),h.cheekRamp()));
        }
        var a=paths[f];
        return armSkin(a,a.coordinate(x,y,z));
    }

    private static Skin armSkin(ArmPath a,double s) {
        double k=a.station(s);
        int i=Math.min(a.last()-1,(int)k);
        return new Skin(a.group(),i,k-i);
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
