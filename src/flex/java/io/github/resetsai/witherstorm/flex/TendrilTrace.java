package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** First cell touched by a material point. No search outside the segment and its exact grid crossings. */
record TendrilTrace(BlockPos pos,Direction face) {
    static final TendrilTrace BLOCKED = new TendrilTrace(null,null);
    private static final double EPS = 1e-8;

    static boolean loaded(ServerLevel world,BlockPos p) {
        return world.isInWorldBounds(p) && world.getWorldBorder().isWithinBounds(p)
                && world.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null
                && world.isPositionEntityTicking(p) && !SubLevelContainer.getContainer(world).inBounds(p);
    }

    private static int crossings(double[] times,int n,double from,double to) {
        if (from==to) return n;
        double min = Math.min(from,to), max = Math.max(from,to);
        for (int plane=(int)Math.ceil(min);plane<=max;plane++) {
            double t = (plane-from)/(to-from);
            if (t>0 && t<=1) times[n++] = t;
        }
        return n;
    }

    static boolean valid(TendrilCut.Sweep sweep) {
        if (sweep==null || sweep.from()==null || sweep.to()==null) return false;
        Vec3 a = sweep.from(), b = sweep.to();
        return a.distanceToSqr(b)<=36 && Math.abs(a.x)<=30_000_000 && Math.abs(a.z)<=30_000_000
                && Math.abs(a.y)<=2048;
    }

    // A freshly assembled Sable 2.0.7 body may not yet be in the spatial cache.
    // Reject even conservative overlap with its transformed plot bounds. No chunk reads.
    static boolean occupied(ServerLevel world,AABB region) {
        var old = FlexRig.find(world);
        if (old!=null && old.projected()!=null && old.projected().bounds.intersects(region)) return true;
        return occupiedSubLevel(world,region);
    }

    static boolean occupiedSubLevel(ServerLevel world,AABB region) {
        var spaces = SubLevelContainer.getContainer(world);
        if (spaces.getLoadedCount()>512) return true;
        for (var body : spaces.getAllSubLevels()) {
            var b = body.getPlot().getBoundingBox();
            var q = new BoundingBox3d(region).transformInverse(body.logicalPose());
            if (!(q.minX>=b.maxX()+1 || q.maxX<=b.minX() || q.minY>=b.maxY()+1 || q.maxY<=b.minY()
                    || q.minZ>=b.maxZ()+1 || q.maxZ<=b.minZ())) return true;
        }
        return false;
    }

    /** Null means clear. Any initial penetration, unloaded cell or non-air edge graze seals the lane. */
    static TendrilTrace first(ServerLevel world,TendrilCut.Sweep sweep) {
        if (!valid(sweep) || occupied(world,new AABB(sweep.from(),sweep.to()).inflate(EPS))) return BLOCKED;
        return terrain(world,sweep);
    }

    /** Native terrain only. StormRay checks moving obstacles on its entire
     * sight segment first. Actual material debits must still use first(). */
    static TendrilTrace terrain(ServerLevel world,TendrilCut.Sweep sweep) {
        if (!valid(sweep)) return BLOCKED;
        Vec3 from = sweep.from(), to = sweep.to();
        if (at(world,from,Vec3.ZERO)!=null) return BLOCKED;
        if (from.equals(to)) return null;
        // |to-from| <= 6. At most six crossed integer planes on each axis after t=0.
        double[] times = new double[18];
        int n = crossings(times,0,from.x,to.x);
        n = crossings(times,n,from.y,to.y);
        n = crossings(times,n,from.z,to.z);
        Arrays.sort(times,0,n);
        var delta = to.subtract(from);
        for (int i=0;i<n;i++) {
            if (i>0 && times[i]==times[i-1]) continue;
            var hit = at(world,from.lerp(to,times[i]),delta);
            if (hit!=null) return hit;
        }
        return null;
    }

    private static int edge(double p) {
        return Math.abs(Math.rint(p)-p)<=EPS ? 1 : 0;
    }

    // Visit all cells touching the boundary point, including both sides of any stationary
    // coordinate on a grid plane. Edge and corner contacts have no unique entering face.
    private static TendrilTrace at(ServerLevel world,Vec3 p,Vec3 delta) {
        int dx=edge(p.x), dy=edge(p.y), dz=edge(p.z);
        int x=dx==0 ? (int)Math.floor(p.x) : (int)Math.rint(p.x);
        int y=dy==0 ? (int)Math.floor(p.y) : (int)Math.rint(p.y);
        int z=dz==0 ? (int)Math.floor(p.z) : (int)Math.rint(p.z);
        TendrilTrace hit = null;
        for (int a=x-dx;a<=x;a++) for (int b=y-dy;b<=y;b++) for (int c=z-dz;c<=z;c++) {
            var cell = new BlockPos(a,b,c);
            if (!loaded(world,cell)) return BLOCKED;
            if (world.getBlockState(cell).isAir() && world.getBlockEntity(cell)==null) continue;
            if (hit!=null || dx+dy+dz!=1) return BLOCKED;
            var face = dx!=0 ? (a==x ? Direction.WEST : Direction.EAST)
                    : dy!=0 ? (b==y ? Direction.DOWN : Direction.UP)
                    : (c==z ? Direction.NORTH : Direction.SOUTH);
            if (delta.dot(Vec3.atLowerCornerOf(face.getNormal()))>=0) return BLOCKED;
            hit = new TendrilTrace(cell,face);
        }
        return hit;
    }
}
