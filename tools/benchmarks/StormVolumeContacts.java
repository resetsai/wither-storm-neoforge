package io.github.resetsai.witherstorm.flex.volume;

import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.BoxConsumer;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Group;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Point;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static java.lang.Math.*;

/** Exhaustive inter-group face audit on the supplied, undeformed model. No cell expansion. */
public final class StormVolumeContacts {
    private static final double[] LIMIT = {
        0, 0, .09, .08, .14, .24, .22, .20, .20, .15,
        -256, -161, -300, -160, -236, -161, .06, .06, .10, .09, .06
    };

    private record Segment(double x,double y,double z,double dx,double dy,double dz,
                           double length2,double length,double prefix) {
        static Segment of(Point a,Point b,double prefix) {
            double dx=b.x()-a.x(), dy=b.y()-a.y(), dz=b.z()-a.z();
            double d=dx*dx+dy*dy+dz*dz;
            if (d==0) throw new AssertionError("Repeated path point");
            return new Segment(a.x()+.5,a.y()+.5,a.z()+.5,dx,dy,dz,d,sqrt(d),prefix);
        }
    }

    private static final class Contact implements BoxConsumer {
        final Bounds target;
        final Segment[] segments;
        final Point eye;
        final double nx,ny,nz,total,limit;
        long certificates, subdivisions;
        int maxDepth;
        int a,b,c,d,e,f;
        long boxes,faces,edges,vertices;
        double max=Double.NEGATIVE_INFINITY;
        Point witness;

        Contact(Group child,Group other,double limit) {
            this.limit=limit;
            target=other.bounds();
            Group frame=child.eye()==null ? other : child;
            eye=frame.eye();
            List<Double> angles=frame.rotationYxzDeg();
            double yaw=eye==null ? 0 : toRadians(angles.get(0));
            double pitch=eye==null ? 0 : toRadians(angles.get(1));
            // R = Ry Rx Rz. Dot with R(0,0,1) for the Z coordinate of R^-1(p-eye).
            nx=sin(yaw)*cos(pitch); ny=-sin(pitch); nz=cos(yaw)*cos(pitch);
            var path=child.path();
            segments=new Segment[max(0,path.size()-1)];
            double length=0;
            for (int i=0;i<segments.length;i++) {
                segments[i]=Segment.of(path.get(i),path.get(i+1),length);
                length+=segments[i].length();
            }
            total=length;
        }

        double projection(double x,double y,double z) {
            double best=Double.POSITIVE_INFINITY, at=0;
            for (var s : segments) {
                double u=x-s.x, v=y-s.y, w=z-s.z;
                double t=clamp((u*s.dx+v*s.dy+w*s.dz)/s.length2,0.,1.);
                u-=t*s.dx; v-=t*s.dy; w-=t*s.dz;
                double dist=u*u+v*v+w*w;
                if (dist<best) { best=dist; at=s.prefix+s.length*t; }
            }
            return at/total;
        }

        // A maximum of a nearest-polyline projection need not occur at a corner.
        // Over a ball of radius r both distance functions vary by at most r.
        // Exclude the entire suffix, including ties, over each rectangle.
        void certify(double x,double y,double z,double X,double Y,double Z,int depth) {
            double u=(x+X)*.5,v=(y+Y)*.5,w=(z+Z)*.5;
            double all=Double.POSITIVE_INFINITY,suffix=Double.POSITIVE_INFINITY;
            for (var s : segments) {
                double a=u-s.x,b=v-s.y,c=w-s.z;
                double t=clamp((a*s.dx+b*s.dy+c*s.dz)/s.length2,0.,1.);
                all=min(all,square(a-t*s.dx)+square(b-t*s.dy)+square(c-t*s.dz));
                double start=(limit*total-s.prefix)/s.length;
                if (start>1) continue;
                t=max(t,start);
                suffix=min(suffix,square(a-t*s.dx)+square(b-t*s.dy)+square(c-t*s.dz));
            }
            double diameter=sqrt(square(X-x)+square(Y-y)+square(Z-z));
            if (sqrt(all)+diameter+1e-6<sqrt(suffix) && Double.isFinite(suffix)) {
                certificates++;
                maxDepth=max(maxDepth,depth);
                return;
            }
            if (depth>=22 || ++subdivisions>2_000_000)
                throw new AssertionError("Unresolved face at "+u+","+v+","+w);
            if (X-x>=max(Y-y,Z-z)) {
                certify(x,y,z,u,Y,Z,depth+1);
                certify(u,y,z,X,Y,Z,depth+1);
            } else if (Y-y>=Z-z) {
                certify(x,y,z,X,v,Z,depth+1);
                certify(x,v,z,X,Y,Z,depth+1);
            } else {
                certify(x,y,z,X,Y,w,depth+1);
                certify(x,y,w,X,Y,Z,depth+1);
            }
        }

        static double square(double v) { return v*v; }

        void corner(int x,int y,int z) {
            if (eye==null && segments.length==0) return;
            double v=eye==null ? projection(x,y,z) : (x-eye.x())*nx+(y-eye.y())*ny+(z-eye.z())*nz;
            if (v>max) { max=v; witness=new Point(x,y,z); }
        }

        // Source box [a,d) x [b,e) x [c,f). A one-cell halo ensures query clipping
        // cannot move a neighbor's endpoint onto the source face.
        void scan(StormVolume v,int other,int x,int y,int z,int X,int Y,int Z) {
            if (x>target.x1() || X<target.x0() || y>target.y1() || Y<target.y0()
                    || z>target.z1() || Z<target.z0()) return;
            a=x; b=y; c=z; d=X; e=Y; f=Z;
            v.forGroup(other,new Bounds(a-1,b-1,c-1,d+1,e+1,f+1),this);
        }

        @Override public void accept(int x,int y,int z,int X,int Y,int Z,int state,int group) {
            int l=max(a,x), r=min(d,X), u=max(b,y), v=min(e,Y), h=max(c,z), k=min(f,Z);
            if (l==r && u<v && h<k) {
                faces+=(long)(v-u)*(k-h);
                corner(l,u,h); corner(l,u,k); corner(l,v,h); corner(l,v,k);
            } else if (u==v && l<r && h<k) {
                faces+=(long)(r-l)*(k-h);
                corner(l,u,h); corner(l,u,k); corner(r,u,h); corner(r,u,k);
            } else if (h==k && l<r && u<v) {
                faces+=(long)(v-u)*(r-l);
                corner(l,u,h); corner(l,v,h); corner(r,u,h); corner(r,v,h);
            } else {
                if (l==r && u==v && h==k) vertices++;
                else if (l<=r && u<=v && h<=k) edges++;
                return; // Edges and isolated points have no shared area.
            }
            if (limit>0) certify(l,u,h,r,v,k,0);
            boxes++;
        }
    }

    public static void main(String[] args) throws Exception {
        var v=StormVolume.load(Path.of(args[0]));
        var groups=v.groups();
        if (groups.size()!=LIMIT.length) throw new AssertionError("Expected storm-v1 groups");
        long faces=0, boxes=0, extraFaces=0, extraBoxes=0;
        int extraPairs=0, pairs=0;
        boolean pass=true;
        long certified=0, splits=0, curved=0;
        long edges=0, vertices=0, extraEdges=0, extraVertices=0;
        int deepest=0;
        for (int i=1;i<groups.size();i++) {
            var child=groups.get(i);
            int parent=v.groupIndex(child.parent());
            if (parent<0 || parent>=i) throw new AssertionError("Expected parent before child");
            Contact[] contacts=new Contact[i];
            for (int j=0;j<i;j++) contacts[j]=new Contact(child,groups.get(j),j==parent ? LIMIT[i] : 0);
            v.forGroup(i,(x,y,z,X,Y,Z,s,g)->{
                for (int j=0;j<contacts.length;j++) contacts[j].scan(v,j,x,y,z,X,Y,Z);
            });
            for (int j=0;j<i;j++) {
                var t=contacts[j];
                if (j!=parent) {
                    extraEdges+=t.edges;
                    extraVertices+=t.vertices;
                    if (t.boxes==0 && t.edges==0 && t.vertices==0) continue;
                    if (t.boxes>0) extraPairs++;
                    extraBoxes+=t.boxes; extraFaces+=t.faces;
                    System.out.printf("SVOL_EXTRA %s %s rectangles=%d faces=%d edgePairs=%d pointPairs=%d%n",
                            child.id(),groups.get(j).id(),t.boxes,t.faces,t.edges,t.vertices);
                    continue;
                }
                pairs++; boxes+=t.boxes; faces+=t.faces;
                edges+=t.edges; vertices+=t.vertices;
                boolean verified=t.faces==child.attachment().faces()
                        && (i==1 || t.witness!=null && t.max<LIMIT[i]);
                if (LIMIT[i]>0) {
                    if (t.eye!=null || t.certificates!=t.boxes+t.subdivisions)
                        throw new AssertionError("Missing surface proof");
                    certified+=t.certificates;
                    curved+=t.boxes;
                    splits+=t.subdivisions;
                    deepest=max(deepest,t.maxDepth);
                }
                pass&=verified;
                String detail=i==1 ? "static" : String.format(Locale.ROOT,
                        "max%s=%.12f limit=%.2f at=%s",t.eye==null ? "S" : "Z",t.max,LIMIT[i],t.witness);
                System.out.printf("SVOL_CONTACT %d %s %s rectangles=%d faces=%d %s valid=%s%n",
                        i,child.id(),groups.get(j).id(),t.boxes,t.faces,detail,verified);
            }
        }
        System.out.printf("SVOL_CONTACT_SUM parentPairs=%d rectangles=%d faces=%d corners=%d extraPairs=%d extraRectangles=%d extraFaces=%d%n",
                pairs,boxes,faces,boxes*4,extraPairs,extraBoxes,extraFaces);
        System.out.printf("SVOL_PATH_BOUND rectangles=%d splits=%d patches=%d maxDepth=%d%n",
                curved,splits,certified,deepest);
        System.out.printf("SVOL_LOWER_DIM parentEdgePairs=%d parentPointPairs=%d extraEdgePairs=%d extraPointPairs=%d%n",
                edges,vertices,extraEdges,extraVertices);
        if (!pass || pairs!=20 || boxes!=425984 || faces!=5568552 || extraPairs!=0) throw new AssertionError("Unexpected seams");
    }
}
