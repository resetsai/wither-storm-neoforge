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

    // F(w,p)=T(w)+R(w)(p-P(w)). Relative to the midpoint, separate the
    // affine term dT-Rmid*dP from the change in rotation. Shortest nlerp's
    // angular speed never exceeds 4*tan(angle/4) per unit weight.
    private void envelope(int g,int k,Vector3dc a,Vector3dc b,double lo,double hi) {
        double w=(lo+hi)*.5;
        var s=frame.station(g,k);
        var t=frame.station(g,k+1);
        var qa=frame.orientation(g,k);
        var qb=frame.orientation(g,k+1);
        q.set(qa).nlerp(qb,w);
        double dot=Math.min(1,Math.abs(qa.dot(qb)));
        double omega=4*Math.sqrt((1-dot)/(1+dot))+EPS;
        double radius=Math.max(a.lerp(b,lo,p).distance(center),a.lerp(b,hi,p).distance(center));
        double drift=q.transform(b.sub(a,u)).distance(t.sub(s,v));
        double d=.5*(hi-lo)*(drift+omega*(radius+half.length()))+EPS;
        q.transform(p.set(center).fma(w-1,a).fma(-w,b)).fma(1-w,s).fma(w,t);
        r.set(q);
        double x=Math.abs(r.m00)*half.x+Math.abs(r.m10)*half.y+Math.abs(r.m20)*half.z+d;
        double y=Math.abs(r.m01)*half.x+Math.abs(r.m11)*half.y+Math.abs(r.m21)*half.z+d;
        double z=Math.abs(r.m02)*half.x+Math.abs(r.m12)*half.y+Math.abs(r.m22)*half.z+d;
        min.min(u.set(p).sub(x,y,z));
        max.max(v.set(p).add(x,y,z));
    }

    // Interval counterpart of ArmPath.coordinate. Do not select a single
    // nearest chord for the whole region, even for a one-block-wide elbow.
    private final class Chart {
        final Vector3dc[] raw,normal;
        final double[] length,near,strip,span;
        final int last;

        Chart(ArmPath path) {
            int n=path.markers();
            last=n-1;
            raw=new Vector3dc[n];
            normal=new Vector3dc[n];
            length=new double[n];
            near=new double[n];
            strip=new double[n];
            span=new double[n];
            for (int i=0;i<n;i++) {
                raw[i]=path.marker(i);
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
                strip[j]=center.sub(raw[j],u).dot(normal[j]);
                span[j]=extent(normal[j])+EPS;
                if (j==0) continue;
                raw[j].sub(raw[j-1],v);
                center.sub(raw[j-1],u);
                double t=Math.clamp(u.dot(v)/v.lengthSquared(),0,1);
                near[j]=u.fma(-t,v).length();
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
                if ((j==1 || A>=0) && (j==last || b<=0) && A>b) {
                    left=a<=0?0:b>=0?1:path.fraction(j,a,b);
                    right=B>=0?1:A<=0?0:path.fraction(j,A,B);
                }
                // If no chord is guaranteed admissible throughout, include
                // the Euclidean nearest-chord fallback. Distance is 1-Lipschitz.
                if (!Double.isFinite(always) && near[j]<=nearest+2*radius) {
                    raw[j].sub(raw[j-1],v);
                    double d=center.sub(raw[j-1],u).dot(v),r=extent(v)+EPS;
                    left=Math.min(left,Math.clamp((d-r)/v.lengthSquared(),0,1));
                    right=Math.max(right,Math.clamp((d+r)/v.lengthSquared(),0,1));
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
