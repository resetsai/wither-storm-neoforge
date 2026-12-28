package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Indexed by authored block coordinates. No LOD vertices, scale approximations or entity dimensions here. */
final class StormChart extends ContactGrid.Chart {
    private static final double EPS = 1e-8;
    private static final int[][] ORDERS = {{1,2,4},{1,4,2},{2,1,4},{2,4,1},{4,1,2},{4,2,1}};
    private final BlockPos min;
    private final int width, area;
    private final Vec3[] corners;

    StormChart(StormSupport source, CellGrid material) {
        min=source.min();
        var max=source.max();
        width=max.getX()-min.getX()+2;
        area=width*(max.getY()-min.getY()+2);
        corners=new Vec3[area*(max.getZ()-min.getZ()+2)];
        for (var cell:material.occupied()) {
            var p=cell.pos();
            int base=index(p.getX(),p.getY(),p.getZ());
            for (int mask=0;mask<8;mask++) {
                int i=base+stride(mask);
                if (corners[i]==null) corners[i]=source.corner(p,mask);
            }
        }
    }

    private StormChart(StormChart a,StormChart b,double t) {
        min=a.min;
        width=a.width;
        area=a.area;
        corners=new Vec3[a.corners.length];
        for (int i=0;i<corners.length;i++) {
            var p=a.corners[i];
            if (p!=null) corners[i]=p.lerp(b.corners[i],t);
        }
    }

    /** The largest displacement of the corners also bounds every barycentric point. */
    double reach(StormChart next) {
        double far=0;
        for (int i=0;i<corners.length;i++) {
            var p=corners[i];
            if (p!=null) far=Math.max(far,p.distanceToSqr(next.corners[i]));
        }
        return Math.sqrt(far);
    }

    StormChart between(StormChart next,double fraction) {
        return new StormChart(this,next,fraction);
    }


    private int index(int x,int y,int z) {
        return x-min.getX()+width*(y-min.getY())+area*(z-min.getZ());
    }

    private int stride(int mask) {
        return (mask&1)+(mask>>1&1)*width+(mask>>2)*area;
    }

    /** Sorted non-zero fractional weights follow Facet's 000→111 tetrahedral subdivision.
     * On the outermost face do not even read a zero-weight corner outside the material. */
    @Override Vec3 project(double x,double y,double z) {
        int i=Mth.floor(x), j=Mth.floor(y), k=Mth.floor(z), base=index(i,j,k);
        double a=x-i,b=y-j,c=z-k;
        var origin=corners[base];
        if (a==0 && b==0 && c==0) return origin;
        int first=1,second=2,third=4;
        if (a<b) { double t=a; a=b; b=t; first=2; second=1; }
        if (b<c) { double t=b; b=c; c=t; third=second; second=4; }
        if (a<b) { double t=a; a=b; b=t; int n=first; first=second; second=n; }
        var p=corners[base+stride(first)];
        var partial=origin.add(p.subtract(origin).scale(a));
        if (b==0) return partial;
        var q=corners[base+stride(7-third)];
        partial=partial.add(q.subtract(p).scale(b));
        return c==0 ? partial : partial.add(corners[base+stride(7)].subtract(q).scale(c));
    }

    @Override Vec3 inverseInCell(Vec3 point,BlockPos pos) {
        int x=pos.getX(), y=pos.getY(), z=pos.getZ();
        int base=index(x,y,z);
        var origin=corners[base];
        var delta=point.subtract(origin);
        var end=corners[base+stride(7)];
        for (int[] order:ORDERS) {
            var a=corners[base+stride(order[0])];
            var b=corners[base+stride(7-order[2])];
            Vec3 u=a.subtract(origin), v=b.subtract(a), w=end.subtract(b);
            var normal=v.cross(w);
            double det=u.dot(normal);
            if (Math.abs(det)<EPS) continue;
            double f=delta.dot(normal)/det;
            if (f < -EPS || f > 1+EPS) continue;
            double g=delta.dot(w.cross(u))/det;
            if (g < -EPS || g > f+EPS) continue;
            double h=delta.dot(u.cross(v))/det;
            if (h >= -EPS && h <= g+EPS)
                return new Vec3(x+weight(order,1,f,g,h),y+weight(order,2,f,g,h),z+weight(order,4,f,g,h));
        }
        return null;
    }

    private static double weight(int[] order,int bit,double a,double b,double c) {
        return Math.clamp(order[0]==bit ? a : order[1]==bit ? b : c,0,1);
    }
}
