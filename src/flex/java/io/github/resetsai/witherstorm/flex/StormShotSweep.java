package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Translating world-aligned solid cube versus actual collision shapes. Never a centre ray. */
final class StormShotSweep {
    record Contact(double fraction,HitResult hit,BlockState state) {}
    static final Contact UNKNOWN=new Contact(-1,null,null);
    static final Contact CLEAR=new Contact(1,null,null);
    private final Vec3 from,step;
    private final double radius;
    private final BlockPos target;
    private Contact first=CLEAR;
    private int budget=65_536;
    private StormShotSweep(Vec3 from,Vec3 step,double radius,BlockPos target) {
        this.from=from;
        this.step=step;
        this.radius=radius;
        this.target=target;
    }

    static boolean loaded(ServerLevel level,AABB box) {
        if (!level.getWorldBorder().isWithinBounds(box)) return false;
        int x0=Mth.floor(box.minX)>>4, x1=Mth.floor(box.maxX)>>4;
        int z0=Mth.floor(box.minZ)>>4, z1=Mth.floor(box.maxZ)>>4;
        if (x1-x0>6 || z1-z0>6) return false;
        for (int z=z0;z<=z1;z++) for (int x=x0;x<=x1;x++)
            if (level.getChunkSource().getChunkNow(x,z)==null) return false;
        return true;
    }

    static Contact scan(ServerLevel level,Vec3 from,Vec3 step,double radius,BlockPos target) {
        var test=new StormShotSweep(from,step,radius,target);
        var span=new AABB(from,from.add(step)).inflate(radius+1.e-7);
        if (!loaded(level,span.inflate(2))) return UNKNOWN;
        for (var e:level.getEntities((Entity)null,span)) {
            if (e.isSpectator() || e.isRemoved()) continue;
            if (--test.budget<0) return UNKNOWN;
            test.intersect(e.getBoundingBox(),null,null,e);
        }
        int lo=Math.max(level.getMinBuildHeight(),Mth.floor(span.minY)-1);
        int hi=Math.min(level.getMaxBuildHeight()-1,Mth.floor(span.maxY)+1);
        if (lo>hi) return test.first;
        for (var pos:BlockPos.betweenClosed(Mth.floor(span.minX)-1,lo,Mth.floor(span.minZ)-1,
                Mth.floor(span.maxX)+1,hi,Mth.floor(span.maxZ)+1)) {
            if (--test.budget<0) return UNKNOWN;
            BlockState state=level.getBlockState(pos);
            if (state.isAir()) continue;
            var shape=state.getCollisionShape(level,pos,CollisionContext.empty());
            if (shape.isEmpty()) {
                // A fluid, plant or unclassified non-solid cell is not verified empty space.
                test.intersect(new AABB(pos),pos,state,null);
            } else {
                for (var part:shape.toAabbs()) {
                    if (--test.budget<0) return UNKNOWN;
                    test.intersect(part.move(pos),pos,state,null);
                }
            }
        }
        return test.first;
    }

    private void intersect(AABB surface,BlockPos block,BlockState state,Entity entity) {
        AABB volume=surface.inflate(radius);
        double lo=0, hi=first.fraction;
        Direction side=null;
        for (Direction.Axis axis:AXES) {
            double at=from.get(axis), speed=step.get(axis);
            double a=volume.min(axis)-at, b=volume.max(axis)-at;
            if (speed==0) {
                if (a>0 || b<0) return;
                continue;
            }
            double near=(speed>0?a:b)/speed;
            double far=(speed>0?b:a)/speed;
            if (near>lo) {
                lo=near;
                side=Direction.fromAxisAndDirection(axis,speed>0 ?
                        Direction.AxisDirection.NEGATIVE:Direction.AxisDirection.POSITIVE);
            }
            hi=Math.min(hi,far);
            if (hi<lo) return;
        }
        // Entities win a tie. On a continuous wall the designated cell wins
        // only an exact tie, never a later intersection behind another block.
        if (lo==first.fraction && first.hit!=null
                && (entity==null && (!target.equals(block) || first.hit instanceof EntityHitResult))) return;
        var center=from.add(step.scale(lo));
        var point=new Vec3(Mth.clamp(center.x,surface.minX,surface.maxX),
                Mth.clamp(center.y,surface.minY,surface.maxY),Mth.clamp(center.z,surface.minZ,surface.maxZ));
        HitResult hit=entity!=null ? new EntityHitResult(entity,point)
                : new BlockHitResult(point,side==null?Direction.UP:side,block.immutable(),side==null);
        first=new Contact(lo,hit,state);
    }
    private static final Direction.Axis[] AXES=Direction.Axis.values();
}
