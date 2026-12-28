package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** The TWIN span, a seven-cell neck and an extruded head share integer material vertices. */
final class BodyLattice extends Lattice {
    private static final double EPS = 1e-8;
    private static final int[][] ORDERS = {{1,2,4},{1,4,2},{2,1,4},{2,4,1},{4,1,2},{4,2,1}};
    private static final int H = 13; // Y = 13..25, with a one-cell overhang allowance
    private final Vec3[] neck = new Vec3[6*8*5], head = new Vec3[H*20];
    private final Vec3 ex,ey,ez,right;
    private final boolean valid;
    private double determinant = Double.POSITIVE_INFINITY;

    static boolean domain(BlockPos p) {
        int x=p.getX(), y=p.getY(), z=p.getZ();
        if (y<7) return GridLayout.TWIN.contains(p);
        if (y<14) return x>=4 && x<=8 && z>=1 && z<=4
                || (x<=2 || x>=10) && GridLayout.TWIN.contains(p);
        return y<=23 && x>=-3 && x<=15 && z>=-7 && z<=9 && (z>=1 || y<=15 || y>=18);
    }

    BodyLattice(PoseSample pose,BodyAngles angles) {
        super(pose,2*GridLayout.REACH,.5,3,GridLayout.TWIN.min(),GridLayout.TWIN.max(),
                GridLayout.ROOT-GridLayout.REACH,GridLayout.ROOT,1);
        if (pose.controls().size()!=9 || pose.stretch()!=1) throw new IllegalArgumentException("Invalid body span");
        var root=pose.middle();
        ex=axis(root,1,0,0);
        ey=axis(root,0,1,0);
        ez=axis(root,0,0,1);
        var tilt=new Quaterniond().rotationY(Math.toRadians(angles.yaw()))
                .rotateX(Math.toRadians(angles.pitch())).rotateZ(-Math.toRadians(angles.roll()));
        var facing=new Quaterniond(root).mul(tilt);
        right=axis(facing,1,0,0);
        Vec3 pivot=pose.start().add(axis(root,.5,13.5,-.5));
        for (int z=-8;z<=11;z++) for (int y=13;y<=25;y++) {
            double u=y, v=z;
            if (z<1 && y!=17) {
                double k=Math.toRadians(y>=18 ? angles.upper() : -angles.lower())/8;
                if (k!=0) {
                    int hinge=y>=18 ? 18 : 16;
                    double a=k*(1-z), s=Math.sin(a), h=Math.sin(a*.5);
                    u=hinge+2*h*h/k+(y-hinge)*Math.cos(a);
                    v=1-s/k+(y-hinge)*s;
                }
            }
            head[index(y,z)]=pivot.add(axis(facing,0,u-14,v-2.5));
        }

        // Integrate the rotating tangent, close the endpoint drift and distribute the remaining
        // small compression across the neck. Neither end is allowed to move off its mating face.
        Vec3[] path=new Vec3[8];
        path[0]=Vec3.ZERO;
        for (int j=1;j<=7;j++) path[j]=path[j-1].add(axis(new Quaterniond().slerp(tilt,(j-.5)/7),0,1,0));
        double drop=3.5*(1-axis(tilt,0,1,0).y);
        for (int j=0;j<=7;j++) {
            double t=j/7.;
            var layer=new Quaterniond(root).mul(new Quaterniond().slerp(tilt,t));
            var delta=path[j].subtract(path[7].scale(t)).scale(.9).add(.5,6.5+j-drop*t*(1-t),-.5);
            var center=pose.start().add(axis(root,delta.x,delta.y,delta.z));
            for (int z=1;z<=5;z++) for (int x=4;x<=9;x++) {
                Vec3 bottom=super.project(x,7,z);
                int i=x-4+6*j+48*(z-1);
                if (j==0) neck[i]=bottom;
                else if (j==7) neck[i]=upper(x,14,z);
                else {
                    Vec3 error=bottom.subtract(pose.start().add(axis(root,x-6,6.5,z-3)));
                    neck[i]=center.add(axis(layer,x-6.5,0,z-2.5)).add(error.scale(1-t));
                }
            }
        }
        valid=super.safe() && certificate(null);
    }

    // Render and collision interpolation follow the same straight segment for each material point.
    private BodyLattice(BodyLattice a,BodyLattice b,double t) {
        super(a,b,t);
        ex=a.ex; ey=a.ey; ez=a.ez;
        right=a.right.lerp(b.right,t);
        for (int i=0;i<neck.length;i++) neck[i]=a.neck[i].lerp(b.neck[i],t);
        for (int i=0;i<head.length;i++) head[i]=a.head[i].lerp(b.head[i],t);
        valid=a.valid && b.valid;
    }

    @Override Lattice between(Lattice other,double t) {
        if (!(other instanceof BodyLattice b)) throw new IllegalArgumentException("Incompatible lattice charts");
        if (t<=0 || this==b) return this;
        return t>=1 ? b : new BodyLattice(this,b,t);
    }

    @Override boolean safe() { return valid; }
    @Override double minDet() { return Math.min(super.minDet(),determinant); }

    @Override boolean safeTo(Lattice other) {
        return other instanceof BodyLattice b && valid && b.valid
                && (this==b || super.safeTo(b) && certificate(b));
    }

    @Override boolean withinStep(Lattice other,double limit) {
        if (!(other instanceof BodyLattice b) || !(limit>=0) || !super.withinStep(b,limit)) return false;
        double max=limit*limit;
        for (int i=0;i<neck.length;i++) if (neck[i].distanceToSqr(b.neck[i])>max) return false;
        // The entire head is affine along X. Check its two ends at every shared Y/Z vertex.
        var span=right.subtract(b.right).scale(9.5);
        for (int z=-7;z<=10;z++) for (int y=14;y<=24;y++) {
            if (y==17 && z<1) continue; // intentional mouth opening
            int i=index(y,z);
            var d=head[i].subtract(b.head[i]);
            if (d.add(span).lengthSqr()>max || d.subtract(span).lengthSqr()>max) return false;
        }
        return true;
    }

    private static int index(int y,int z) { return y-13+H*(z+8); }

    private Vec3 upper(double x,int y,int z) {
        var p=head[index(Math.clamp(y,13,25),Math.clamp(z,-8,11))];
        double d=x-6.5;
        return p.add(right.x*d,right.y*d,right.z*d);
    }

    private Vec3 vertex(int x,int y,int z) {
        if (y>=14) return upper(x,y,z);
        if (y>=7 && x>=4 && x<=9 && z>=1 && z<=5) return neck[x-4+6*(y-7)+48*(z-1)];
        if (y<=9) return super.project(x,y,z);
        // Only model overhangs may sample empty space outside the neck.
        if (y==13) return upper(x,y,z);
        int a=Math.clamp(x,4,9), c=Math.clamp(z,1,5);
        return neck[a-4+6*(y-7)+48*(c-1)].add(ex.scale(x-a)).add(ez.scale(z-c));
    }

    private Vec3 corner(int x,int y,int z,int mask) {
        return vertex(x+(mask&1),y+((mask>>1)&1),z+(mask>>2));
    }

    /** Sorted fractional coordinates select the exact simplex used by Facet.cut. */
    @Override Vec3 project(double x,double y,double z) {
        if (y<=7 || y<=9 && (x<=3 || x>=10)) return super.project(x,y,z);
        int i=Mth.floor(x), j=Mth.floor(y), k=Mth.floor(z);
        double a=x-i,b=y-j,c=z-k;
        var origin=vertex(i,j,k);
        if (a==0 && b==0 && c==0) return origin;
        int first=1,second=2,third=4;
        if (a<b) { double t=a; a=b; b=t; first=2; second=1; }
        if (b<c) { double t=b; b=c; c=t; third=second; second=4; }
        if (a<b) { double t=a; a=b; b=t; int n=first; first=second; second=n; }
        var p=corner(i,j,k,first);
        var q=corner(i,j,k,7-third);
        var r=corner(i,j,k,7);
        return origin.add(p.subtract(origin).scale(a)).add(q.subtract(p).scale(b)).add(r.subtract(q).scale(c));
    }

    @Override Vec3 inverseInCell(Vec3 point,BlockPos pos) {
        if (!domain(pos)) return null;
        int x=pos.getX(), y=pos.getY(), z=pos.getZ();
        if (y<7 || y<=8 && (x<=2 || x>=10)) return super.inverseInCell(point,pos);
        var origin=vertex(x,y,z);
        var delta=point.subtract(origin);
        var end=vertex(x+1,y+1,z+1);
        for (int[] order : ORDERS) {
            var a=corner(x,y,z,order[0]);
            var b=corner(x,y,z,7-order[2]);
            Vec3 u=a.subtract(origin), v=b.subtract(a), w=end.subtract(b);
            var normal=v.cross(w);
            double det=u.dot(normal);
            if (Math.abs(det)<EPS) continue;
            double f=delta.dot(normal)/det;
            if (f < -EPS || f > 1+EPS) continue;
            double g=delta.dot(w.cross(u))/det;
            if (g < -EPS || g > f+EPS) continue;
            double h=delta.dot(u.cross(v))/det;
            if (h >= -EPS && h <= g+EPS) return new Vec3(x+coord(order,1,f,g,h),
                    y+coord(order,2,f,g,h),z+coord(order,4,f,g,h));
        }
        return null;
    }

    private static double coord(int[] order,int bit,double a,double b,double c) {
        return order[0]==bit ? a : order[1]==bit ? b : c;
    }

    private void neckColumns(int i,int[] order,Vec3[] out) {
        int a=i+stride(order[0]), b=i+55-stride(order[2]);
        out[order[0]]=neck[a].subtract(neck[i]);
        out[order[1]]=neck[b].subtract(neck[a]);
        out[order[2]]=neck[i+55].subtract(neck[b]);
    }

    private static int stride(int bit) { return bit==1 ? 1 : bit==2 ? 6 : 48; }

    private void headColumns(int i,int which,Vec3[] out) {
        out[1]=right;
        out[2]=head[i+1+which*H].subtract(head[i+which*H]);
        out[4]=head[i+H+1-which].subtract(head[i+1-which]);
    }

    /** All six tetrahedra in every neck cell. In an X extrusion only the Y/Z order matters. */
    private boolean certificate(BodyLattice next) {
        var a=new Vec3[5];
        var b=next==null ? null : new Vec3[5];
        for (int z=0;z<4;z++) for (int y=0;y<7;y++) for (int x=0;x<5;x++) {
            int i=x+6*y+48*z;
            for (int[] order : ORDERS) {
                neckColumns(i,order,a);
                if (next!=null) next.neckColumns(i,order,b);
                if (!check(a,b)) return false;
            }
        }
        for (int z=-7;z<=9;z++) for (int y=14;y<=23;y++) {
            if (z<1 && (y==16 || y==17)) continue;
            int i=index(y,z);
            for (int which=0;which<=1;which++) {
                headColumns(i,which,a);
                if (next!=null) next.headColumns(i,which,b);
                if (!check(a,b)) return false;
            }
        }
        return true;
    }

    private boolean check(Vec3[] old,Vec3[] next) {
        Vec3 x=old[1],y=old[2],z=old[4];
        Vec3 u=next==null ? x : next[1], v=next==null ? y : next[2], w=next==null ? z : next[4];
        if (!positive(ex.dot(u),ey.dot(v),ez.dot(w),.5*(ex.dot(v)+ey.dot(u)),
                .5*(ex.dot(w)+ez.dot(u)),.5*(ey.dot(w)+ez.dot(v)),0)) return false;
        if (next!=null) return positive(x.dot(u)-.64,y.dot(v)-.64,z.dot(w)-.64,
                .5*(x.dot(v)+y.dot(u)),.5*(x.dot(w)+z.dot(u)),.5*(y.dot(w)+z.dot(v)),0);
        double det=x.dot(y.cross(z));
        determinant=Math.min(determinant,det);
        double a=x.lengthSqr(),b=y.lengthSqr(),c=z.lengthSqr(),d=x.dot(y),e=x.dot(z),f=y.dot(z);
        return det>0 && positive(a-.64,b-.64,c-.64,d,e,f,0)
                && positive(1.44-a,1.44-b,1.44-c,-d,-e,-f,0);
    }
}
