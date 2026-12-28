package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Independent JOML sweep of actual material tetrahedra. No world, asset or pose writes. */
final class NeckEnvelope {
    enum Model { BLEND, ROTATE, SMOOTH, CLOSE, BALANCED, FREE }
    record Base(String name,Vector3d[] lower,Vector3d[] vertical) {}
    static final Vector3d Y=new Vector3d(0,1,0);
    static final Quaterniond I=new Quaterniond();
    static final double RAD=Math.PI/180;
    static final int[][] P={{1,2,4},{1,4,2},{2,1,4},{2,4,1},{4,1,2},{4,2,1}};
    static class Bounds {
        double lo=1,hi=1,det=1;
        String where,top;
        int n,fail,mixedFailed,frameFailed;
        static boolean positive(double x,double y,double z,double a,double b,double c) {
            return x>0 && x*y>a*a && x*(y*z-c*c)-a*(a*z-b*c)+b*(a*c-b*y)>0;
        }
        void check(Vector3d dx,Vector3d dy,Vector3d dz,String name,int x,int y,int z,int order) {
            double xx=dx.lengthSquared(),yy=dy.lengthSquared(),zz=dz.lengthSquared();
            double a=dx.dot(dy),b=dx.dot(dz),c=dy.dot(dz);
            double d=dx.x*(dy.y*dz.z-dz.y*dy.z)+dx.y*(dy.z*dz.x-dz.z*dy.x)+dx.z*(dy.x*dz.y-dy.y*dz.x);
            det=Math.min(det,d);
            n++;
            boolean safe=d>0 && positive(xx-.64,yy-.64,zz-.64,a,b,c) && positive(1.44-xx,1.44-yy,1.44-zz,-a,-b,-c);
            if (!safe) fail++;
            if (!positive(dx.x,dy.y,dz.z,.5*(dx.y+dy.x),.5*(dx.z+dz.x),.5*(dy.z+dz.y))) frameFailed++;
            if (positive(xx-lo,yy-lo,zz-lo,a,b,c) && positive(hi-xx,hi-yy,hi-zz,-a,-b,-c)) return;
            double m=(xx+yy+zz)/3,u=xx-m,v=yy-m,w=zz-m;
            double p=Math.sqrt((u*u+v*v+w*w+2*(a*a+b*b+c*c))/6);
            if (p<1e-14) { lo=Math.min(lo,m); hi=Math.max(hi,m); return; }
            double r=(u*(v*w-c*c)-a*(a*w-b*c)+b*(a*c-b*v))/(2*p*p*p);
            double theta=Math.acos(Math.clamp(r,-1.,1.))/3;
            double low=m+2*p*Math.cos(theta+2*Math.PI/3),high=m+2*p*Math.cos(theta);
            if (low<lo) where=name+" at "+x+","+y+","+z+" order="+order;
            if (high>hi) top=name+" at "+x+","+y+","+z+" order="+order;
            lo=Math.min(lo,low);
            hi=Math.max(hi,high);
        }
        void all(Vector3d[] v,int X,int H,int Z,int x0,int y0,int z0,String name) {
            all(v,X,H,Z,x0,y0,z0,name,null);
        }
        void all(Vector3d[] v,int X,int H,int Z,int x0,int y0,int z0,String name,Vector3d[] old) {
            int[] stride={0,1,X,1+X,H*X,1+H*X,X+H*X,1+X+H*X};
            var edges=new Vector3d[]{null,new Vector3d(),new Vector3d(),null,new Vector3d()};
            var prev=new Vector3d[]{null,new Vector3d(),new Vector3d(),null,new Vector3d()};
            for (int z=0;z<Z-1;z++) for (int y=0;y<H-1;y++) for (int x=0;x<X-1;x++) {
                int i=x+X*(y+H*z);
                for (int k=0;k<6;k++) {
                    var path=P[k];
                    int p=path[0],q=path[1],r=path[2];
                    v[i+stride[p]].sub(v[i],edges[p]);
                    v[i+stride[p+q]].sub(v[i+stride[p]],edges[q]);
                    v[i+stride[7]].sub(v[i+stride[p+q]],edges[r]);
                    check(edges[1],edges[2],edges[4],name,x+x0,y+y0,z+z0,k);
                    if (old!=null) {
                        old[i+stride[p]].sub(old[i],prev[p]);
                        old[i+stride[p+q]].sub(old[i+stride[p]],prev[q]);
                        old[i+stride[7]].sub(old[i+stride[p+q]],prev[r]);
                        if (!positive(prev[1].dot(edges[1])-.64,prev[2].dot(edges[2])-.64,prev[4].dot(edges[4])-.64,
                                .5*(prev[1].dot(edges[2])+prev[2].dot(edges[1])),
                                .5*(prev[1].dot(edges[4])+prev[4].dot(edges[1])),
                                .5*(prev[2].dot(edges[4])+prev[4].dot(edges[2])))) mixedFailed++;
                    }
                }
            }
        }
        boolean safe() { return fail==0 && mixedFailed==0 && frameFailed==0; }
        void print(String mode) {
            System.out.printf(Locale.ROOT,"%s lower=%.6f upper=%.6f det=%.6f failed=%d/%d min=%s%n",
                    mode,Math.sqrt(lo),Math.sqrt(hi),det,fail,n,where+" top="+top);
        }
    }

    /** Radius-one stations on either side of the identity hub use the original integrated tangent. */
    static Base bottom(String label,List<Quaterniondc> q) {
        var plane=new Vector3d[30];
        var up=new Vector3d[6];
        for (int sign : new int[]{-1,1}) {
            var c=new Vector3d(6,.5,3);
            var neighbour=q.get(4+sign);
            for (int j=0;j<=(sign<0?2:3);j++) {
                int x=6+sign*j;
                if (j>0) {
                    var mid=I.slerp(neighbour,(j-.5)/9.5,new Quaterniond());
                    var axis=mid.transform(new Vector3d(sign,0,0));
                    var normal=new Vector3d(neighbour.x(),neighbour.y(),neighbour.z());
                    if (normal.lengthSquared()>1e-14) {
                        normal.normalize();
                        double half=Math.acos(Math.clamp(neighbour.w(),-1.,1.))/9.5;
                        double sinc=half<1e-7 ? 1 : Math.sin(half)/half;
                        double dot=axis.dot(normal);
                        axis.mul(sinc).fma(dot*(1-sinc),normal);
                    }
                    c.add(axis);
                }
                var rotation=I.slerp(neighbour,j/9.5,new Quaterniond());
                up[x-4]=rotation.transform(Y,new Vector3d());
                for (int z=1;z<=5;z++) plane[(x-4)+6*(z-1)]=rotation.transform(new Vector3d(0,6.5,z-3)).add(c);
            }
        }
        return new Base(label,plane,up);
    }

    static List<Base> sample() {
        var arm=new PairedMotion();
        var result=new ArrayList<Base>();
        result.add(bottom("rest",java.util.Collections.nCopies(9,I)));
        for (int t=1;t<=610;t++) {
            var stage=t<70?Motion.Stage.DONE:t<106?Motion.Stage.LOAD:t<270?Motion.Stage.REACH:
                    t<340?Motion.Stage.CONTACT:t<448?Motion.Stage.HOLD:Motion.Stage.RETURN;
            var q=arm.update(t,stage,-17,t==345?1:t==364?-1:0);
            arm.resolve(true);
            if (t%32==0 || t==394 || t==421) result.add(bottom("arm"+t,q));
        }
        return result;
    }

    static Vector3d[] neck(Base base,Quaterniond Q,Model model) {
        var v=new Vector3d[6*8*5];
        var pivot=new Vector3d(6.5,14,2.5);
        var path=new Vector3d[8];
        path[0]=new Vector3d();
        for (int j=1;j<=7;j++) path[j]=I.slerp(Q,(j-.5)/7,new Quaterniond())
                .transform(Y,new Vector3d()).add(path[j-1]);
        double dropHeight=3.5*(1-Q.transform(Y,new Vector3d()).y);
        for (int j=0;j<=7;j++) {
            double t=j/7.,smooth=t*t*(3-2*t);
            var layer=I.slerp(Q,model==Model.SMOOTH?smooth:t,new Quaterniond());
            for (int z=1;z<=5;z++) for (int x=4;x<=9;x++) {
                var ideal=new Vector3d(x,7,z);
                var actual=base.lower[x-4+6*(z-1)];
                var point=new Vector3d(x-6.5,0,z-2.5);
                if (model==Model.BLEND) {
                    point.y=j-7;
                    Q.transform(point).add(pivot);
                    point=new Vector3d(actual).fma(j,base.vertical[x-4]).lerp(point,smooth);
                } else {
                    layer.transform(point).add(6.5,7,2.5);
                    if (model==Model.CLOSE) point.add(path[j]).fma(-t,path[7]).add(0,j,0);
                    else if (model==Model.BALANCED) {
                        double drop=dropHeight*t*(1-t);
                        point.fma(.9,path[j]).fma(-.9*t,path[7]).add(0,j-drop,0);
                    } else if (model==Model.FREE) point.add(path[j]);
                    else point.add(0,j,0);
                    point.fma(1-t,new Vector3d(actual).sub(ideal));
                }
                v[x-4+6*(j+8*(z-1))]=point;
            }
        }
        return v;
    }

    static Bounds sweep(List<Base> lower,Model model,double scale) {
        var check=new Bounds();
        for (var base : lower) for (int yaw : new int[]{-17,0,17}) for (int pitch : new int[]{-12,0,12})
            for (int roll : new int[]{-6,0,6}) {
                var Q=new Quaterniond().rotationY(yaw*RAD*scale).rotateX(pitch*RAD*scale).rotateZ(-roll*RAD*scale);
                var v=neck(base,Q,model);
                check.all(v,6,8,5,4,7,1,base.name+" ypr="+yaw+","+pitch+","+roll);
            }
        return check;
    }

    static Vector3d jawPoint(double x,double y,double z,double hinge,double range) {
        double s=1-z,k=range*RAD/8;
        if (k==0 || s<=0) return new Vector3d(x,y,z);
        double h=Math.sin(.5*k*s),d=Math.sin(k*s);
        return new Vector3d(x,hinge+2*h*h/k+(y-hinge)*Math.cos(k*s),1-d/k+(y-hinge)*d);
    }

    static Vector3d[] jawGrid(int min,int max,double hinge,double range) {
        int H=max-min+1;
        var v=new Vector3d[2*H*9];
        for (int z=-7;z<=1;z++) for (int y=min;y<=max;y++) for (int x=0;x<=1;x++)
            v[x+2*(y-min+H*(z+7))]=jawPoint(x,y,z,hinge,range);
        return v;
    }

    static void jaw(int min,int max,double hinge,double range) {
        var check=new Bounds();
        Vector3d[] previous=null;
        for (int i=0;i<=100;i++) {
            var v=jawGrid(min,max,hinge,range*i/100);
            check.all(v,2,max-min+1,9,0,min,-7,"f="+i,previous);
            previous=v;
        }
        check.print("jaw y="+min+".."+max+" h="+hinge+" angle="+range);
        if (!check.safe()) throw new AssertionError("Jaw material envelope");
    }

    static void run() {
        var lower=sample();
        for (var mode : Model.values()) {
            var check=sweep(lower,mode,1);
            check.print(mode+" scale=1");
            if (!check.safe()) {
                double a=0,b=1;
                for (int k=0;k<9;k++) {
                    double t=.5*(a+b);
                    if (sweep(lower,mode,t).safe()) a=t;
                    else b=t;
                }
                System.out.printf(Locale.ROOT,"%s last passing factor=%.4f%n",mode,a);
            }
        }
        sweep(lower,Model.CLOSE,.95).print("CLOSE scale=.95");
        sweep(lower,Model.BALANCED,.95).print("BALANCED scale=.95");
        for (double h : new double[]{17,18,21}) jaw(18,24,h,12);
        for (double h : new double[]{15,16,17}) jaw(14,16,h,-27);
    }
}
