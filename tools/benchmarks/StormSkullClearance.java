package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.nio.file.Path;
import java.util.Locale;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Conservative oral clearance in a frozen reference frame, independent of any projectile or attack logic. */
public final class StormSkullClearance {
    private static final double EPS=1.e-6;
    private static final int[] WIDTHS={12,16,20};
    private static final double[] STAGE={-26,-46,-70};
    private final StormFrame f;
    private final int head;
    private final StormSpatialBounds bounds;
    private final Vector3d origin, lo=new Vector3d(), hi=new Vector3d(), t=new Vector3d();
    private final Quaterniond inv;
    private final double[][] floor=new double[STAGE.length][WIDTHS.length], roof=new double[STAGE.length][WIDTHS.length];
    private int foreign, visited;
    private String obstacle,lateBlock;

    // Freeze the test line in world space even if the mount moves afterwards.
    // The eye is only a coordinate reference. Place the trial box in the mouth.
    private StormSkullClearance(StormFrame f,StormFrame reference,int lead) {
        this.f=f;
        var h=f.rig().head(lead);
        head=h.group();
        origin=reference.transform(reference.deform(new StormRig.Skin(head,0,1),new Vector3d(h.eye())));
        inv=new Quaterniond(reference.rotation()).mul(reference.orientation(head,1))
                .mul(h.basis()).conjugate();
        bounds=new StormSpatialBounds(f);
        for (int i=0;i<STAGE.length;i++) for (int j=0;j<WIDTHS.length;j++) {
            floor[i][j]=-230;
            roof[i][j]=-10;
        }
        var groups=f.rig().design().volume().groups();
        for (int g=0;g<groups.size();g++) scan(g,groups.get(g).bounds());
        if (foreign!=0 || visited==0 || obstacle==null) throw new AssertionError("Unexpected obstruction or empty fixture");
    }

    private void include() {
        inv.transform(f.transform(t).sub(origin));
        lo.min(t);
        hi.max(t);
    }

    private boolean near() {
        return hi.x>=-10-EPS && lo.x<=10+EPS && hi.y>=-230-EPS && lo.y<=-10+EPS
                && hi.z>=-80-EPS && lo.z<=106+EPS;
    }

    private boolean chart() {
        lo.set(Double.POSITIVE_INFINITY);
        hi.set(Double.NEGATIVE_INFINITY);
        for (int i=0;i<8;i++) {
            t.set((i&1)==0?bounds.min.x:bounds.max.x,(i&2)==0?bounds.min.y:bounds.max.y,
                    (i&4)==0?bounds.min.z:bounds.max.z);
            include();
        }
        return near();
    }

    private void scan(int g,Bounds b) {
        bounds.set(g,b);
        if (!chart()) {
            if (g<2) return;
            bounds.includeSeams(g,b);
            if (!chart() || !bounds.mixed(g,b)) return;
        }
        if (!bounds.occupied(g,b)) return;
        int x=b.x0(),y=b.y0(),z=b.z0(),X=b.x1(),Y=b.y1(),Z=b.z1();
        int a=X-x,r=Y-y,c=Z-z;
        if (a<=5 && r<=5 && c<=5) {
            boolean adjacent=bounds.mixed(g,b);
            f.rig().design().volume().forGroup(g,b,(u,v,w,U,V,W,state,owner)->{
                for (int i=u;i<U;i++) for (int j=v;j<V;j++) for (int k=w;k<W;k++) cell(owner,i,j,k,adjacent);
            });
        } else if (a>=r && a>=c) {
            scan(g,new Bounds(x,y,z,x+a/2,Y,Z));
            scan(g,new Bounds(x+a/2,y,z,X,Y,Z));
        } else if (r>=c) {
            scan(g,new Bounds(x,y,z,X,y+r/2,Z));
            scan(g,new Bounds(x,y+r/2,z,X,Y,Z));
        } else {
            scan(g,new Bounds(x,y,z,X,Y,z+c/2));
            scan(g,new Bounds(x,y,z+c/2,X,Y,Z));
        }
    }

    private void cell(int g,int x,int y,int z,boolean adjacent) {
        lo.set(Double.POSITIVE_INFINITY);
        hi.set(Double.NEGATIVE_INFINITY);
        for (int i=0;i<8;i++) {
            int u=x+(i&1),v=y+(i>>1&1),w=z+(i>>2);
            int common=g;
            if (adjacent) for (int j=0;j<8;j++) {
                int other=f.rig().design().volume().groupAt(u-(j&1),v-(j>>1&1),w-(j>>2));
                common=StormRig.common(common,other);
            }
            f.deform(f.rig().surface(g,common,u,v,w),t.set(u,v,w));
            include();
        }
        if (!near()) return;
        visited++;
        // Negative control. A raised 12-wide prism at y=-42 actually encloses
        // all eight corners of a real upper-jaw voxel, not just its AABB.
        if (g==head && obstacle==null && lo.x>=-6 && hi.x<=6 && lo.y>=-48 && hi.y<=-36
                && lo.z>=-26 && hi.z<=96) obstacle=x+","+y+","+z;
        if (g!=head && g!=head+1) {
            foreign++;
            return;
        }
        double line=head==12?-114:-102;
        if (g==head && lateBlock==null && lo.x>=-8 && hi.x<=8 && lo.y>=line-8 && hi.y<=line+8
                && lo.z>=-46 && hi.z<=96) lateBlock=x+","+y+","+z;
        for (int i=0;i<STAGE.length;i++) for (int j=0;j<WIDTHS.length;j++) {
            double half=WIDTHS[j]*.5+EPS;
            if (hi.x< -half || lo.x>half || hi.z<STAGE[i]-half || lo.z>96+half) continue;
            if (g==head) roof[i][j]=Math.min(roof[i][j],lo.y);
            else floor[i][j]=Math.max(floor[i][j],hi.y);
        }
    }

    private static StormFrame pose(StormRig rig,int lead,double tick) {
        return rig.frame(StormScore.sample(tick,new StormScore.Cue(StormScore.Beat.BITE,834,lead,6,9,2,824)));
    }

    private double clearance(int depth,int width,double center) {
        return Math.min(center-floor[depth][width],roof[depth][width]-center)-WIDTHS[width]*.5;
    }

    private static void staticCase(StormRig rig,int lead,int tick) {
        var current=pose(rig,lead,tick);
        var gate=new StormSkullClearance(current,current,lead);
        double center=lead==1 ? -100:-86;
        for (int i=0;i<STAGE.length;i++) {
            System.out.printf("GATE t=%d h=%d open=%.4f visited=%d blockedCell=%s z=%.0f y=%.0f",
                    tick,lead,current.action().head(lead).gape(),gate.visited,gate.obstacle,STAGE[i],center);
            for (int j=0;j<WIDTHS.length;j++) {
                double a=gate.floor[i][j],b=gate.roof[i][j];
                double room=gate.clearance(i,j,center);
                if (a<=-230 || b>=-10 || !Double.isFinite(room)) throw new AssertionError("Unbounded opening");
                if (tick==899 ? room>=0 : room<=0) throw new AssertionError("Unexpected clearance "+room);
                if (gate.clearance(i,j,-42)>=0) throw new AssertionError("Upper material missed");
                System.out.printf(" w%d=%.2f/%.2f",WIDTHS[j],b-a,room);
            }
            System.out.println();
        }
    }

    private static void moving(StormRig rig,int lead) {
        var reference=pose(rig,lead,882);
        double minimum=Double.POSITIVE_INFINITY,when=0;
        // Test the whole prism at seven sample times. A later obstruction
        // is an actual occupied cell, not a negative margin alone.
        for (int j=0;j<=6;j++) {
            double t=882+j*.5;
            var gate=new StormSkullClearance(pose(rig,lead,t),reference,lead);
            double clearance=gate.clearance(1,1,lead==1?-114:-102);
            if (!(clearance>0)) throw new AssertionError("Path closed at "+t);
            if (clearance<minimum) { minimum=clearance; when=t; }
        }
        var late=new StormSkullClearance(pose(rig,lead,887),reference,lead);
        if (late.lateBlock==null) throw new AssertionError("Late negative control missing");
        System.out.printf("FIXED h=%d width=16 samples=7 interval=882..885 minMargin=%.3f when=%.1f lateSolid=%s%n",
                lead,minimum,when,late.lateBlock);
    }

    private static void route(StormRig rig) {
        int cases=0,steps=0;
        for (int h=0;h<3;h++) for (int yaw:new int[]{-15,0,15}) for (int pitch:new int[]{-10,0,10}) {
            long start=1200+cases*713;
            long release=start+StormDischarge.RELEASE;
            var test=new StormScore.Cue(StormScore.Beat.PULL,start,h,yaw,pitch,11+2*h,cases);
            var view=rig.frame(StormScore.sample(release,test));
            var target=StormDischarge.mouth(view,h).fma(216,view.forward(h)).floor().add(.5,.5,.5);
            var cue=StormDischarge.plan(rig,h,target,start,cases);
            if (cue==null || !cue.discharge()) throw new AssertionError("Acquisition "+test);
            var frame=rig.frame(StormScore.interrupt(release,StormScore.idle(),cue));
            var p=StormDischarge.mouth(frame,h);
            var d=frame.forward(h);
            if (!StormDischarge.aligned(frame,cue,target) || !StormDischarge.outlet(frame,h)
                    || StormDischarge.aligned(rig.frame(StormScore.sample(release+1,cue)),cue,target)
                    || StormDischarge.aligned(frame,cue,new Vector3d(target).add(0,1,0))
                    || StormDischarge.plan(rig,h,p,start,cases)!=null
                    || StormDischarge.plan(rig,h,new Vector3d(p).fma(390,d),start,cases)!=null
                    || StormDischarge.outlet(pose(rig,h,899),h))
                throw new AssertionError("Invalid oral gate "+test);
            for (int j=0;j<9;j++) {
                var next=new Vector3d(p).fma(16,d);
                for (int sample=0;sample<=2;sample++) {
                    var current=rig.frame(StormScore.sample(release+j+.5*sample,cue));
                    if (current.action().head(h).gape()<.98 || !StormDischarge.clear(current,p,next))
                        throw new AssertionError("Dynamic obstruction "+test+" step="+j+" sample="+sample);
                }
                p=next;
                steps++;
            }
            cases++;
        }
        System.out.printf("OUTLET poses=%d sweptSteps=%d width=%d from=-46 to=98 speed=16 held=9%n",
                cases,steps,StormDischarge.WIDTH);
    }

    private static void controls(StormRig rig) {
        var rest=rig.rest();
        var jaw=new Vector3d(2.5,-581.5,998.5);
        var arm=rig.arm(3);
        var probe=arm.point(arm.last()-3);
        if (StormSpatial.contactBox(rest,jaw,jaw,null,3).hit()==null
                || StormSpatial.contactBox(rest,jaw,jaw,null,13).clear()
                || StormSpatial.box(rest,probe,probe).hit()==null
                || !StormSpatial.contactBox(rest,probe,probe,null,3).clear()
                || StormSpatial.contactBox(rest,probe,probe,null,2).hit()==null)
            throw new AssertionError("A working tip may not whitelist the jaw or a second arm");
        int cancelled=0;
        for (int h=0;h<3;h++) for (int age:new int[]{1,17,31,45,71,72}) {
            var active=new StormScore.Cue(StormScore.Beat.PULL,180,h,8,-11,11+2*h,777);
            int start=180+age;
            var ice=StormScore.withdraw(start,h);
            var prior=StormScore.interrupt(start,StormScore.idle(),active);
            var a=prior.head(h);
            for (int j=0;j<=32;j++) {
                var out=StormScore.interrupt(start+j,active,ice);
                var idle=StormScore.sample(start+j,StormScore.idle());
                var b=idle.head(h);
                var got=out.head(h);
                if (got.power()!=b.power() || ice.discharge()
                        || Math.abs(got.gape()-StormScore.mix(a.gape(),b.gape(),StormScore.ease(j/19.)))>1.e-9
                        || Math.abs(got.yaw()-StormScore.mix(a.yaw(),b.yaw(),StormScore.ease(j/19.)))>1.e-9
                        || Math.abs(out.dx()-StormScore.mix(prior.dx(),idle.dx(),StormScore.ease(j/32.)))>1.e-9)
                    throw new AssertionError("Revoked target replayed at "+age+" + "+j);
            }
            cancelled++;
        }
        System.out.printf("WITHDRAW targets=%d duration=32 clips=0 carryOver=0 ownJaw=blocked arm3=tool otherArm=blocked%n",
                cancelled);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        controls(rig);
        route(rig);
        for (int tick:new int[]{884,889,899}) for (int lead=0;lead<3;lead++) staticCase(rig,lead,tick);
        for (int lead=0;lead<3;lead++) moving(rig,lead);
    }
}
