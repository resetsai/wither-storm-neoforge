package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Conservative bounds in posed model coordinates, before the final rigid transform. */
final class StormSpatialBounds {
    private static final double EPS=1.e-7;
    private static final class Mark extends RuntimeException {
        private static final long serialVersionUID=1;
        Mark() { super(null,null,false,false); }
    }
    private static final Mark FOUND=new Mark();
    private static final StormVolume.BoxConsumer PRESENT=(x,y,z,X,Y,Z,s,g)->{ throw FOUND; };

    private final StormFrame frame;
    private final StormVolume volume;
    private final Chart[] charts=new Chart[21];
    private final Vector3d center=new Vector3d(),half=new Vector3d();
    private final Vector3d p=new Vector3d(),u=new Vector3d(),v=new Vector3d();
    private final Quaterniond q=new Quaterniond();
    private final double[] jawRange=new double[2];
    private final Matrix3d r=new Matrix3d();
    final Vector3d min=new Vector3d(),max=new Vector3d();

    StormSpatialBounds(StormFrame frame) {
        this.frame=frame;
        volume=frame.rig().design().volume();
    }

    boolean occupied(int group,Bounds b) {
        try {
            volume.forGroup(group,b,PRESENT);
            return false;
        } catch (Mark mark) { return true; }
    }

    boolean mixed(int owner,Bounds b) {
        var halo=new Bounds(b.x0()-1,b.y0()-1,b.z0()-1,b.x1()+1,b.y1()+1,b.z1()+1);
        for (int i=0;i<charts.length;i++) if (i!=owner && occupied(i,halo)) return true;
        return false;
    }

    // Include a rigid weld only for a possible foreign neighbour. Each corner of a
    // mixed tile can take a different binding, so the union must contain their hull.
    void includeSeams(int group,Bounds b) {
        min.min(p.set(b.x0(),b.y0(),b.z0()));
        max.max(p.set(b.x1(),b.y1(),b.z1()));
        if (group==11 || group==13 || group==15) {
            var head=frame.rig().head((group-10)/2);
            // Above cheek depth the inherited head has completed its turn. All
            // earlier depths are already included by the jaw's neck interval.
            envelope(group-1,0,head.pivot(),head.pivot(),1,1);
        }
    }

    void set(int group,Bounds b) {
        if (group<2) {
            min.set(b.x0(),b.y0(),b.z0());
            max.set(b.x1(),b.y1(),b.z1());
            return;
        }
        min.set(Double.POSITIVE_INFINITY);
        max.set(Double.NEGATIVE_INFINITY);
        center.set(b.x0()+b.x1(),b.y0()+b.y1(),b.z0()+b.z1()).mul(.5);
        half.set(b.x1()-b.x0(),b.y1()-b.y0(),b.z1()-b.z0()).mul(.5);
        if (group>=10 && group<16) head(group,b);
        else {
            var chart=charts[group];
            if (chart==null) charts[group]=chart=new Chart(frame.rig().arm(group));
            chart.include(frame.rig().arm(group));
        }
    }

    private void head(int group,Bounds b) {
        var h=frame.rig().head((group-10)/2);
        // A turned side jaw uses two independently monotone coordinates. The
        // actual extrema of depth and height can lie on different corners.
        double neckLo=1,neckHi=-1,jawLo=1,jawHi=-1;
        double d0=Double.POSITIVE_INFINITY,d1=-d0,y0=d0,y1=d1;
        boolean lateral=group==11 || group==15;
        for (int i=0;i<8;i++) {
            double x=(i&1)==0?b.x0():b.x1();
            double y=(i&2)==0?b.y0():b.y1();
            double z=(i&4)==0?b.z0():b.z1();
            if (lateral || group==13) {
                double d=h.depth(x,y,z),height=h.height(x,y,z);
                d0=Math.min(d0,d); d1=Math.max(d1,d);
                y0=Math.min(y0,height); y1=Math.max(y1,height);
            }
            var s=frame.rig().bind(group,x,y,z);
            if (s.first()==0) {
                neckLo=Math.min(neckLo,s.mix());
                neckHi=Math.max(neckHi,s.mix());
            } else {
                jawLo=Math.min(jawLo,s.mix());
                jawHi=Math.max(jawHi,s.mix());
            }
        }
        if (group==13 && d1>CentralJaw.ROOT) {
            // The dark attachment has interior extrema. A box can have all
            // eight corners on the skull and still contain a moving point.
            frame.rig().design().centralJaw.range(d0,d1,y0,y1,jawRange);
            jawLo=jawRange[0];
            jawHi=jawRange[1];
        } else if (lateral && jawHi>=0) {
            jawLo=neckHi>=0?0:Math.min(jawLo,StormRig.jawMix(d0-EPS,y0-EPS));
            jawHi=Math.max(jawHi,StormRig.jawMix(d1+EPS,y1+EPS));
        }
        if (neckHi>=0) {
            if (jawHi>=0) {
                jawLo=0;
                neckHi=1;
            }
            envelope(h.group(),0,h.pivot(),h.pivot(),neckLo,neckHi);
        }
        if (jawHi>=0) envelope(h.group(),2,h.hinge(),h.hinge(),jawLo,jawHi);
    }

    // F(w,p)=Rmid*p+(next(w)-Rmid*rest(w))+(R(w)-Rmid)*(p-rest(w)).
    // The displacement curve E(w)=next(w)-Rmid*rest(w) is a cubic Bézier curve
    // bounded by its 4 de Casteljau control points on [lo, hi].
    private final Vector3d r0=new Vector3d(),r1=new Vector3d(),r2=new Vector3d(),r3=new Vector3d();
    private final Vector3d n0=new Vector3d(),n1=new Vector3d(),n2=new Vector3d(),n3=new Vector3d();
    private final Vector3d[] rc={r0,r1,r2,r3}, nc={n0,n1,n2,n3};

    private void envelope(int g,int k,Vector3dc a,Vector3dc b,double lo,double hi) {
        double w=(lo+hi)*.5;
        var s=frame.station(g,k);
        var t=frame.station(g,k+1);
        var ms=frame.stationTangent(g,k);
        var mt=frame.stationTangent(g,k+1);
        var ra=frame.restStation(g,k);
        var rb=frame.restStation(g,k+1);
        var ma=frame.restTangent(g,k);
        var mb=frame.restTangent(g,k+1);
        var qa=frame.orientation(g,k);
        var qb=frame.orientation(g,k+1);
        q.set(qa).nlerp(qb,w);
        double dot=Math.min(1,Math.abs(qa.dot(qb)));
        double omega=4*Math.sqrt((1-dot)/(1+dot))+EPS;
        StormFrame.bezierSub(ra,ma,rb,mb,lo,hi,r0,r1,r2,r3);
        StormFrame.bezierSub(s,ms,t,mt,lo,hi,n0,n1,n2,n3);
        double radius=0;
        double ex0=Double.POSITIVE_INFINITY,ey0=ex0,ez0=ex0,ex1=-ex0,ey1=ex1,ez1=ex1;
        for (int c=0;c<4;c++) {
            radius=Math.max(radius,rc[c].distance(center));
            q.transform(u.set(rc[c]));
            double dx=nc[c].x-u.x, dy=nc[c].y-u.y, dz=nc[c].z-u.z;
            ex0=Math.min(ex0,dx); ex1=Math.max(ex1,dx);
            ey0=Math.min(ey0,dy); ey1=Math.max(ey1,dy);
            ez0=Math.min(ez0,dz); ez1=Math.max(ez1,dz);
        }
        double d=.5*(hi-lo)*(omega*(radius+half.length()))+EPS;
        q.transform(p.set(center));
        r.set(q);
        double x=Math.abs(r.m00)*half.x+Math.abs(r.m10)*half.y+Math.abs(r.m20)*half.z+d;
        double y=Math.abs(r.m01)*half.x+Math.abs(r.m11)*half.y+Math.abs(r.m21)*half.z+d;
        double z=Math.abs(r.m02)*half.x+Math.abs(r.m12)*half.y+Math.abs(r.m22)*half.z+d;
        min.min(u.set(p.x+ex0-x,p.y+ey0-y,p.z+ez0-z));
        max.max(v.set(p.x+ex1+x,p.y+ey1+y,p.z+ez1+z));
    }

    // Interval counterpart of ArmPath.coordinate. Do not select a single
    // nearest chord for the whole region, even for a one-block-wide elbow.
    private final class Chart {
        final Vector3dc[] normal;
        final double[] length,near,strip,span;
        final double[] chordBounds=new double[2];
        final int last;

        Chart(ArmPath path) {
            int n=path.markers();
            last=n-1;
            normal=new Vector3dc[n];
            length=new double[n];
            near=new double[n];
            strip=new double[n];
            span=new double[n];
            for (int i=0;i<n;i++) {
                normal[i]=path.normal(i);
                length[i]=path.position(i);
            }
        }

        double extent(Vector3dc m) {
            return Math.abs(m.x())*half.x+Math.abs(m.y())*half.y+Math.abs(m.z())*half.z;
        }

        void include(ArmPath path) {
            double radius=half.length()+EPS,nearest=Double.POSITIVE_INFINITY,always=nearest;
            double corridor=Double.POSITIVE_INFINITY;
            for (int j=0;j<=last;j++) {
                strip[j]=path.signedPlane(j,center.x,center.y,center.z);
                span[j]=extent(normal[j])+EPS;
                if (j==0) continue;
                near[j]=path.chordDistance(j,center.x,center.y,center.z);
                nearest=Math.min(nearest,near[j]);
                double a=strip[j-1]-span[j-1],b=strip[j]+span[j];
                // A region spanning a bend need not have ONE admissible
                // chord everywhere. Across any chain of strictly decreasing
                // planes with outer signs + and -, every point has at least
                // one admissible chord. Bound its distance uniformly.
                if (a>b) {
                    corridor=(j==1 || a>=0)?near[j]:Math.max(corridor,near[j]);
                    if (j==last || b<=0) always=Math.min(always,corridor);
                } else corridor=Double.POSITIVE_INFINITY;
            }
            for (int j=1;j<=last;j++) {
                if (near[j]>always+2*radius) continue;
                double a=strip[j-1]-span[j-1],A=strip[j-1]+span[j-1];
                double b=strip[j]-span[j],B=strip[j]+span[j];
                double left=1,right=0;
                if (path.admissible(j,A,b)) {
                    left=a<=0?0:b>=0?1:path.fraction(j,a,b);
                    right=B>=0?1:A<=0?0:path.fraction(j,A,B);
                }
                // If no chord is guaranteed admissible throughout, include
                // the Euclidean nearest-chord fallback. Distance is 1-Lipschitz.
                if (!Double.isFinite(always) && near[j]<=nearest+2*radius) {
                    path.chordRange(j,center.x,center.y,center.z,half.x,half.y,half.z,EPS,chordBounds);
                    left=Math.min(left,chordBounds[0]);
                    right=Math.max(right,chordBounds[1]);
                }
                if (left<=right) {
                    double step=length[j]-length[j-1];
                    double start=path.station(length[j-1]+step*left-EPS);
                    double end=path.station(length[j-1]+step*right+EPS);
                    for (int k=Math.min(path.last()-1,(int)start);k<=end && k<path.last();k++)
                        envelope(path.group(),k,path.point(k),path.point(k+1),Math.max(0,start-k),Math.min(1,end-k));
                }
            }
        }
    }
}
