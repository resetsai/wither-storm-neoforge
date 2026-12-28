package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Physical aperture of the small BODY chart. This class never authorizes or edits a block. */
final class BodySight {
    static final BlockPos EMITTER=new BlockPos(6,17,1);
    static final double RANGE=48;
    private BodySight() {}

    static Vec3 mouth(Lattice map) { return map.project(6.5,17.5,1); }
    static Vec3 axis(Lattice map) { return mouth(map).subtract(map.project(6.5,17.5,2)).normalize(); }

    // Undo yaw and pitch around the neck pivot, including the lateral shift of the rolled emitter.
    static BodyAction.Aim aim(PoseSample pose,Vec3 target) {
        Vec3 delta=target.subtract(pose.start());
        Vector3d d=new Quaterniond(pose.middle()).conjugate()
                .transform(new Vector3d(delta.x,delta.y,delta.z)).sub(.5,13.5,-.5);
        double roll=Math.toRadians(pose.angles().roll());
        double x=3.5*Math.sin(roll), y=3.5*Math.cos(roll);
        double h=Math.hypot(d.x,d.z);
        if (!d.isFinite() || h<=Math.abs(x) || d.lengthSquared()<=3.5*3.5+1.5*1.5)
            return new BodyAction.Aim(Double.NaN,Double.NaN);
        double depth=Math.sqrt(h*h-x*x);
        double yaw=Math.atan2(-d.x,-d.z)+Math.asin(x/h);
        double pitch=Math.atan2(d.y,depth)-Math.asin(y/Math.hypot(depth,d.y));
        return new BodyAction.Aim(Math.IEEEremainder(Math.toDegrees(yaw),360),Math.toDegrees(pitch));
    }

    record Ray(Vec3 mouth,Vec3 axis,Vec3 end,BlockHitResult hit,boolean eligible) {
        double error(Vec3 point) {
            Vec3 d=point.subtract(mouth);
            if (!(d.lengthSqr()>1e-12 && Double.isFinite(d.lengthSqr()))) return Double.POSITIVE_INFINITY;
            return Math.toDegrees(Math.atan2(axis.cross(d).length(),axis.dot(d)));
        }

        boolean sight(BoundingBox area) {
            return eligible && hit!=null && area!=null && area.isInside(hit.getBlockPos())
                    && (long)area.maxX()-area.minX()<9 && (long)area.maxY()-area.minY()<9
                    && (long)area.maxZ()-area.minZ()<9;
        }
    }

    static boolean present(ProjectedGrid grid) {
        var cells=grid.cells.surface();
        var state=cells.getBlockState(EMITTER);
        return grid.map instanceof BodyLattice && !state.isAir() && state.getFluidState().isEmpty()
                && state.isCollisionShapeFullBlock(cells,EMITTER);
    }

    static Ray trace(ServerLevel world,ServerPlayer owner,ProjectedGrid accepted) {
        if (owner==null || owner.serverLevel()!=world || !world.getServer().isSameThread()
                || accepted==null || !present(accepted) || !accepted.map.safe()) return null;
        Vec3 from=mouth(accepted.map), axis=axis(accepted.map), end=from.add(axis.scale(RANGE));
        if (!Double.isFinite(end.lengthSqr()) || axis.lengthSqr()<.99) return null;
        var own=accepted.pick(from.add(axis.scale(1e-5)),end);
        if (own!=null) end=own.world();
        // Vanilla clip can load chunks. Fail closed before it ever touches the world.
        AABB path=new AABB(from,end).inflate(.25);
        var a=BlockPos.containing(path.minX,path.minY,path.minZ);
        var b=BlockPos.containing(path.maxX,path.maxY,path.maxZ);
        if (!world.isInWorldBounds(a) || !world.isInWorldBounds(b)
                || !world.getWorldBorder().isWithinBounds(a) || !world.getWorldBorder().isWithinBounds(b)) return null;
        for (int x=a.getX()>>4;x<=b.getX()>>4;x++) for (int z=a.getZ()>>4;z<=b.getZ()>>4;z++)
            if (!world.hasChunk(x,z) || !world.isPositionEntityTicking(new BlockPos(x<<4,a.getY(),z<<4))) return null;

        var hit=world.clip(new ClipContext(from,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,owner));
        if (hit.getType()!=HitResult.Type.BLOCK || own!=null && hit.getLocation().distanceTo(end)<1e-5)
            return new Ray(from,axis,end,null,false);
        double distance=from.distanceTo(hit.getLocation());
        boolean eligible=!hit.isInside() && distance>=.5 && distance<=RANGE
                && BeamExcavation.natural(world.getBlockState(hit.getBlockPos()));
        return new Ray(from,axis,hit.getLocation(),hit,eligible);
    }
}
