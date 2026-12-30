package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** Indexed by authored block coordinates. No LOD vertices, scale approximations or entity dimensions here. */
final class StormChart extends ContactGrid.Chart {
    private static final double EPS = 1e-8;
    private static final int[][] ORDERS = {{1,2,4},{1,4,2},{2,1,4},{2,4,1},{4,1,2},{4,2,1}};
    private final BlockPos min;
    private final int width, area;
    private final Vec3[] corners;

    private final Pins pins;

    /** Immutable model-space weights. An interpolated, dirty, reattached or
     * otherwise different material chart cannot supply weights to a new one. */
    private record Pins(StormFixtures fixtures,CellGrid material,StormRig rig,StormRig.Skin[] weights) {
        boolean matches(StormSupport sample,CellGrid cells) {
            return sample.cells()==fixtures && material==cells && sample.frame().rig()==rig;
        }
    }

    StormChart(StormSupport source, CellGrid material) {
        this(source,material,null);
    }

    StormChart(StormSupport source,CellGrid material,StormChart previous) {
        min=source.min();
        var max=source.max();
        width=max.getX()-min.getX()+2;
        area=width*(max.getY()-min.getY()+2);
        corners=new Vec3[area*(max.getZ()-min.getZ()+2)];
        if (previous!=null && previous.pins!=null && previous.pins.matches(source,material)) {
            pins=previous.pins;
        } else {
            var weights=new StormRig.Skin[corners.length];
            var rig=source.frame().rig();
            for (var cell:material.occupied()) {
                var p=cell.pos();
                int owner=source.group(p);
                if (owner<0) throw new IllegalArgumentException("Invalid body corner");
                pinCell(source,rig,weights,p,owner);
                for (var over:cell.overhang()) pinCell(source,rig,weights,over,owner);
            }
            pins=new Pins(source.cells(),material,rig,weights);
        }
        // Reproject every occupied corner at the exact new accepted pose,
        // including root motion. Never retain positions or swept triangles.
        var frame=source.frame();
        var origin=source.origin();
        var point=new org.joml.Vector3d();
        int i=0;
        for (int z=min.getZ();z<=max.getZ()+1;z++)
            for (int y=min.getY();y<=max.getY()+1;y++)
                for (int x=min.getX();x<=max.getX()+1;x++,i++) {
                    var weight=pins.weights[i];
                    if (weight==null) continue;
                    var v=frame.project(weight,point.set(x,y,z));
                    corners[i]=new Vec3(v.x+origin.getX(),v.y+origin.getY(),v.z+origin.getZ());
                }
    }

    private void pinCell(StormSupport source,StormRig rig,StormRig.Skin[] weights,BlockPos p,int owner) {
        int base=index(p.getX(),p.getY(),p.getZ());
        for (int mask=0;mask<8;mask++) {
            int i=base+stride(mask);
            if (weights[i]==null) weights[i]=source.cells().corner(rig,owner,
                    p.getX()+(mask&1),p.getY()+(mask>>1&1),p.getZ()+(mask>>2));
        }
    }

    /** Builds the local 0..1 cell-to-camera affine matrix from its eight deformed corners.
     * Returns null if the deformed frame is degenerate or inverted. */
    static Matrix4f affineBasis(Vector3d[] v) {
        if (v==null || v.length<8) return null;
        var o=v[0];
        float exx=(float)(v[1].x-o.x), exy=(float)(v[1].y-o.y), exz=(float)(v[1].z-o.z);
        float eyx=(float)(v[2].x-o.x), eyy=(float)(v[2].y-o.y), eyz=(float)(v[2].z-o.z);
        float ezx=(float)(v[4].x-o.x), ezy=(float)(v[4].y-o.y), ezz=(float)(v[4].z-o.z);
        var m=new Matrix4f(
                exx, exy, exz, 0f,
                eyx, eyy, eyz, 0f,
                ezx, ezy, ezz, 0f,
                (float)o.x, (float)o.y, (float)o.z, 1f);
        return m.determinant()>1e-6f ? m : null;
    }

    boolean sharesPins(StormChart m) { return pins!=null && pins==m.pins; }

    private StormChart(StormChart a,StormChart b,double t) {
        pins=null;
        min=a.min;
        width=a.width;
        area=a.area;
        corners=new Vec3[a.corners.length];
        for (int i=0;i<corners.length;i++) {
            var p=a.corners[i];
            if (p!=null) corners[i]=p.lerp(b.corners[i],t);
        }
    }

    // Each contact tetra uses the sorted-fraction corner order of project().
    // At an intermediate time each column is a convex blend of its endpoints.
    // The determinant is trilinear, so positivity of all eight mixed triples
    // certifies the entire interpolation, not merely its two instants.
    boolean positive(CellGrid material,StormChart next) {
        for (var cell:material.occupied()) {
            if (!positiveCell(cell.pos(),next)) return false;
            for (var over:cell.overhang()) if (!positiveCell(over,next)) return false;
        }
        return true;
    }

    private boolean positiveCell(BlockPos p,StormChart next) {
        int base=index(p.getX(),p.getY(),p.getZ());
        for (int i=0;i<ORDERS.length;i++) {
            int[] o=ORDERS[i];
            int x=base+stride(o[0]),y=base+stride(o[0]|o[1]),z=base+stride(7);
            int sign=i==0 || i==3 || i==4 ? 1 : -1;
            for (int m=0;m<(next==this?1:8);m++) {
                var a=(m&1)==0?corners:next.corners;
                var b=(m&2)==0?corners:next.corners;
                var c=(m&4)==0?corners:next.corners;
                if (!(sign*det(a[base],a[x],b[x],b[y],c[y],c[z])>EPS)) return false;
            }
        }
        return true;
    }

    private static double det(Vec3 a,Vec3 b,Vec3 c,Vec3 d,Vec3 e,Vec3 f) {
        double x=b.x-a.x,y=b.y-a.y,z=b.z-a.z;
        double u=d.x-c.x,v=d.y-c.y,w=d.z-c.z;
        double p=f.x-e.x,q=f.y-e.y,r=f.z-e.z;
        return x*(v*r-w*q)+y*(w*p-u*r)+z*(u*q-v*p);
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
