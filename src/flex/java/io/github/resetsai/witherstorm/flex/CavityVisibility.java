package io.github.resetsai.witherstorm.flex;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.phys.Vec3;

/** Air connectivity of one baked mesh. Only opaque, geometrically sealed unit cells form walls. */
final class CavityVisibility {
    static final int ALL = -2, OUTSIDE = 1;
    private static final int WALL = -1;
    private static final int LIMIT = 131072;
    private final BlockPos min;
    private final int width, height, depth, plane;
    private final int[] labels;
    private BlockPos last;

    /** Return null for open meshes, unbounded allocations or views without an interior. */
    static CavityVisibility bake(CellGrid cells, Set<BlockPos> sealed) {
        if (sealed.isEmpty()) return null;
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0;
        int x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (var p : sealed) {
            x0 = Math.min(x0,p.getX()); y0 = Math.min(y0,p.getY()); z0 = Math.min(z0,p.getZ());
            x1 = Math.max(x1,p.getX()); y1 = Math.max(y1,p.getY()); z1 = Math.max(z1,p.getZ());
        }
        long w = 1L+x1-x0, h = 1L+y1-y0, d = 1L+z1-z0;
        if (w<3 || h<3 || d<3 || w>LIMIT || w*h>LIMIT || w*h*d>LIMIT) return null;
        var result = new CavityVisibility(new BlockPos(x0,y0,z0),(int)w,(int)h,(int)d);
        for (var p : sealed) {
            var state = cells.getBlockState(p);
            if (!state.hasBlockEntity() && !(state.getBlock() instanceof PistonBaseBlock))
                result.labels[result.index(p)] = WALL;
        }
        return result.partition() ? result : null;
    }

    private CavityVisibility(BlockPos min, int width, int height, int depth) {
        this.min = min;
        this.width = width;
        this.height = height;
        this.depth = depth;
        plane = width*height;
        labels = new int[plane*depth];
    }

    private int index(BlockPos p) {
        int x = p.getX()-min.getX(), y = p.getY()-min.getY(), z = p.getZ()-min.getZ();
        return x<0 || y<0 || z<0 || x>=width || y>=height || z>=depth ? -1 : x+y*width+z*plane;
    }

    private int area(BlockPos p) {
        int i = index(p);
        return i<0 ? OUTSIDE : labels[i];
    }

    // One flood per open component on a material edit. All boundary openings share the outside.
    private boolean partition() {
        int[] queue = new int[labels.length];
        int next = OUTSIDE+1;
        for (int i=0; i<labels.length; i++) {
            if (labels[i]!=0) continue;
            boolean exterior = false;
            queue[0] = i;
            labels[i] = next;
            int n = 1;
            for (int head=0; head<n; head++) {
                int p = queue[head], x = p%width, y = p/width%height, z = p/plane;
                if (x==0 || y==0 || z==0 || x==width-1 || y==height-1 || z==depth-1) exterior = true;
                if (x>0) n = visit(queue,n,p-1,next);
                if (x<width-1) n = visit(queue,n,p+1,next);
                if (y>0) n = visit(queue,n,p-width,next);
                if (y<height-1) n = visit(queue,n,p+width,next);
                if (z>0) n = visit(queue,n,p-plane,next);
                if (z<depth-1) n = visit(queue,n,p+plane,next);
            }
            if (exterior) for (int j=0; j<n; j++) labels[queue[j]] = OUTSIDE;
            else next++;
        }
        return next>OUTSIDE+1;
    }

    private int visit(int[] queue, int n, int i, int label) {
        if (labels[i]==0) {
            labels[i] = label;
            queue[n++] = i;
        }
        return n;
    }

    int face(BlockPos owner, Direction outward) {
        if (area(owner)!=WALL) return ALL;
        int region = area(owner.relative(outward));
        return region==WALL ? ALL : region;
    }

    // Keep everything at solid boundaries and the near clip plane. Also covers edge and corner ties.
    private int classify(BlockPos cell, Vec3 point) {
        last = cell;
        int region = area(cell);
        if (region==WALL) return ALL;
        for (int x=Mth.floor(point.x-.2); x<=Mth.floor(point.x+.2); x++)
            for (int y=Mth.floor(point.y-.2); y<=Mth.floor(point.y+.2); y++)
                for (int z=Mth.floor(point.z-.2); z<=Mth.floor(point.z+.2); z++)
                    if (area(new BlockPos(x,y,z))!=region) return ALL;
        return region;
    }

    /** distanceSquared is to the current projected mesh AABB, including all its hidden vertices. */
    int camera(Lattice map, Vec3 eye, double distanceSquared) {
        if (!map.safe() || !Double.isFinite(distanceSquared) || !Double.isFinite(eye.lengthSqr())) return ALL;
        if (distanceSquared>.04) return OUTSIDE;
        // BODY has non-planar X sections. A nearby eye cannot use the planar-slab shortcut.
        if (map instanceof BodyLattice) return ALL;
        if (last!=null) {
            var point = map.inverseInCell(eye,last);
            if (point!=null) return classify(last,point);
        }

        // Every integer X section is planar. An eye in a slab lies between its oriented end planes.
        // On the left plane the in-plane coordinates are within 1.2/.8 cells of their true values
        // by the lattice stretch bounds. Verify a small neighborhood with the exact tetrahedral inverse.
        int y0 = min.getY(), z0 = min.getZ();
        double previous = Double.NEGATIVE_INFINITY, cy = 0, cz = 0;
        for (int x=min.getX(); x<=min.getX()+width; x++) {
            var origin = map.project(x,y0,z0);
            var up = map.project(x,y0+1,z0).subtract(origin);
            var side = map.project(x,y0,z0+1).subtract(origin);
            var normal = up.cross(side);
            double determinant = normal.lengthSqr();
            if (!(determinant>.4)) return ALL;
            var delta = eye.subtract(origin);
            double distance = delta.dot(normal);
            if (previous>=-1e-7 && distance<=1e-7) {
                int j = Mth.floor(cy), k = Mth.floor(cz);
                for (int y=Math.max(0,j-2); y<=Math.min(height-1,j+2); y++)
                    for (int z=Math.max(0,k-2); z<=Math.min(depth-1,k+2); z++) {
                        var cell = new BlockPos(x-1,y0+y,z0+z);
                        var point = map.inverseInCell(eye,cell);
                        if (point!=null) return classify(cell,point);
                    }
            }
            previous = distance;
            cy = delta.dot(side.cross(normal))/determinant;
            cz = delta.dot(normal.cross(up))/determinant;
        }
        // A bent body's world-space bounding box also contains open exterior space.
        // Every interior or wall point has a candidate above by the planar slab bounds.
        return OUTSIDE;
    }
}
