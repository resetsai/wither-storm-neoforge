package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.List;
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
            if (chart==null) charts[group]=chart=new Chart(volume.groups().get(group).path());
            chart.include(frame.rig().arm(group));
        }
    }

    private void head(int group,Bounds b) {
        var h=frame.rig().head((group-10)/2);
        // Both depth and (depth - lag) are affine. On either side of the
        // cheek plane, turn() is monotone. If the box straddles the plane,
        // include the entire jaw transition as well as the completed neck.
        double neckLo=1,neckHi=-1,jawLo=1,jawHi=-1;
        for (int i=0;i<8;i++) {
            var s=frame.rig().bind(group,(i&1)==0?b.x0():b.x1(),
                    (i&2)==0?b.y0():b.y1(),(i&4)==0?b.z0():b.z1());
            if (s.first()==0) {
                neckLo=Math.min(neckLo,s.mix());
                neckHi=Math.max(neckHi,s.mix());
            } else {
                jawLo=Math.min(jawLo,s.mix());
                jawHi=Math.max(jawHi,s.mix());
            }
        }
        if (neckHi>=0) {
            if (jawHi>=0) {
                jawLo=0;
                jawHi=neckHi=1;
            }
            envelope(h.group(),0,h.pivot(),h.pivot(),neckLo,neckHi);
            // Molar levels retain the neck orientations. Their displacement
            // is a scaled interpolation of the last level's two translations,
            // so its hull is the triangle (0, u, v), not a 5.4-wide cube.
            if (group==11 || group==15) {
                int k=2+2*StormRig.MOLAR_LEVELS;
                frame.station(group,k).sub(frame.station(group,0),u);
                frame.station(group,k+1).sub(frame.station(group,1),v);
                min.add(p.zero().min(u).min(v));
                max.add(p.zero().max(u).max(v));
            }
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
        final Vector3d[] raw,normal;
        final double[] length,near,strip,span;
        final int last;

        Chart(List<StormVolume.Point> points) {
            int n=points.size();
            last=n-1;
            raw=new Vector3d[n];
            normal=new Vector3d[n];
            length=new double[n];
            near=new double[n];
            strip=new double[n];
            span=new double[n];
            for (int i=0;i<n;i++) {
                var cell=points.get(i);
                raw[i]=new Vector3d(cell.x()+.5,cell.y()+.5,cell.z()+.5);
                if (i>0) length[i]=length[i-1]+raw[i].distance(raw[i-1]);
            }
            for (int i=0;i<n;i++) {
                var m=normal[i]=new Vector3d();
                if (i>0) m.add(raw[i].sub(raw[i-1],u).normalize());
                if (i<last) m.add(raw[i+1].sub(raw[i],u).normalize());
                m.normalize();
                length[i]/=length[last];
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
                    left=a<=0?0:b>=0?1:a/(a-b);
                    right=B>=0?1:A<=0?0:A/(A-B);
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
