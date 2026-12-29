package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Translating world-aligned solid cube versus actual collision shapes. Never a centre ray. */
final class StormShotSweep {
    record Contact(double fraction,HitResult hit,BlockState state,boolean passive) {
        Contact(double fraction,HitResult hit,BlockState state) { this(fraction,hit,state,false); }
    }
    static final Contact UNKNOWN=new Contact(-1,null,null);
    static final Contact CLEAR=new Contact(1,null,null);
    private final Vec3 from,step;
    private final double radius;
    private final BlockPos target;
    private final StormShotWard ward;
    private StormMark mark;
    private Contact first=CLEAR;
    private int budget=65_536;

    // Uncertainty can stop a flight, never authorize contact. Use the same
    // sub-voxel margin as the broad phase, expressed in segment time.
    private static final double EPS=1.e-7;
    private final double slack;
    private double doubtful=Double.POSITIVE_INFINITY;
    // Earliest obstacle NOT on each candidate plane, independent of chunk order.
    private final double[] offPlane={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};

    private StormShotSweep(Vec3 from,Vec3 step,double radius,BlockPos target,StormShotWard ward) {
        this.ward=ward;
        this.from=from;
        this.step=step;
        this.slack=EPS/Math.max(1,Math.max(Math.abs(step.x),Math.max(Math.abs(step.y),Math.abs(step.z))));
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
        return scan(level,from,step,radius,target,null);
    }

    static Contact scan(ServerLevel level,Vec3 from,Vec3 step,double radius,BlockPos target,StormShotWard ward) {
        return scan(level,from,step,radius,target,ward,null);
    }

    static Contact scan(ServerLevel level,Vec3 from,Vec3 step,double radius,BlockPos target,
                        StormShotWard ward,StormMark mark) {
        return scan(level,from,step,radius,target,ward,mark,null);
    }

    static Contact excluding(ServerLevel level,Vec3 from,Vec3 step,double radius,BlockPos target,
                             StormShotWard ward,StormMark mark) {
        return scan(level,from,step,radius,target,ward,mark,mark.subject());
    }

    private static Contact scan(ServerLevel level,Vec3 from,Vec3 step,double radius,BlockPos target,
                                StormShotWard ward,StormMark mark,Entity exclude) {
        var test=new StormShotSweep(from,step,radius,target,ward);
        test.mark=mark;
        var span=new AABB(from,from.add(step)).inflate(radius+EPS);
        if (!loaded(level,span.inflate(2))) return UNKNOWN;
        var actors=new ArrayList<Entity>();
        level.getEntities(EntityTypeTest.forClass(Entity.class),span,
                e->e!=exclude && !e.isSpectator() && !e.isRemoved(),actors,StormShotMotion.LIMIT+1);
        if (actors.size()>StormShotMotion.LIMIT) return UNKNOWN;
        for (var e:actors) {
            if (--test.budget<0) return UNKNOWN;
            test.intersect(e.getBoundingBox(),null,null,e);
        }
        int lo=Math.max(level.getMinBuildHeight(),Mth.floor(span.minY)-1);
        int hi=Math.min(level.getMaxBuildHeight()-1,Mth.floor(span.maxY)+1);
        if (lo>hi) return test.finish(level);
        int x0=Mth.floor(span.minX)-1,x1=Mth.floor(span.maxX)+1;
        int z0=Mth.floor(span.minZ)-1,z1=Mth.floor(span.maxZ)+1;
        // The entire span is known to be loaded. Empty sections need no voxel
        // samples, but remain part of the footprint and inspection budget.
        test.budget-=(x1+1-x0)*(hi+1-lo)*(z1+1-z0);
        if (test.budget<0) return UNKNOWN;
        var pos=new BlockPos.MutableBlockPos();
        for (int cx=x0>>4;cx<=(x1>>4);cx++) for (int cz=z0>>4;cz<=(z1>>4);cz++) {
            var chunk=level.getChunkSource().getChunkNow(cx,cz);
            if (chunk==null) return UNKNOWN;
            for (int sy=lo>>4;sy<=(hi>>4);sy++) {
                var section=chunk.getSection(level.getSectionIndexFromSectionY(sy));
                if (section.hasOnlyAir()) continue;
                for (int y=Math.max(lo,sy*16);y<=Math.min(hi,sy*16+15);y++)
                    for (int z=Math.max(z0,cz*16);z<=Math.min(z1,cz*16+15);z++)
                        for (int x=Math.max(x0,cx*16);x<=Math.min(x1,cx*16+15);x++) {
                            var state=section.getBlockState(x&15,y&15,z&15);
                            if (state.isAir()) continue;
                            if (!test.cell(level,pos.set(x,y,z),state)) return UNKNOWN;
                        }
            }
        }
        return test.finish(level);
    }

    private Contact finish(ServerLevel world) {
        // Do not cancel a real first hit because of an obstacle *behind* it.
        // Uncertain or occupied projected intervals never pay for an impact.
        var stop=from.add(step.scale(first.fraction));
        if (StormBarrier.first(world,null,from,stop,radius)<=1) return UNKNOWN;
        double end=first.fraction+slack;
        // A flat wall of eligible cells may share a first face. A side
        // pillar, stair or other protected shape is not part of that face.
        boolean cross=first.hit instanceof BlockHitResult block && target.equals(block.getBlockPos())
                && StormImpact.ordinary(first.state) && offPlane[0]<=end && offPlane[1]<=end && offPlane[2]<=end;
        if (doubtful<=end || cross)
            return first==CLEAR?UNKNOWN:new Contact(first.fraction,first.hit,first.state,true);
        return first;
    }

    private boolean cell(ServerLevel level,BlockPos pos,BlockState state) {
        var shape=state.getCollisionShape(level,pos,CollisionContext.empty());
        if (shape.isEmpty()) {
            // A fluid, plant or unclassified non-solid cell is not verified empty space.
            intersect(new AABB(pos),pos,state,null);
        } else {
            for (var part:shape.toAabbs()) {
                if (--budget<0) return false;
                intersect(part.move(pos),pos,state,null);
            }
        }
        return true;
    }

    private void intersect(AABB surface,BlockPos block,BlockState state,Entity entity) {
        AABB volume=surface.inflate(radius);
        double lo=0, hi=1;
        int faces=0;
        boolean fringe=false;
        Direction side=null;
        for (Direction.Axis axis:AXES) {
            double at=from.get(axis), speed=step.get(axis);
            double a=volume.min(axis)-at, b=volume.max(axis)-at;
            if (speed==0) {
                if (a>EPS || b<-EPS) return;
                fringe|=a>0 || b<0;
                continue;
            }
            double near=(speed>0?a:b)/speed;
            double far=(speed>0?b:a)/speed;
            if (near>lo) {
                lo=near;
                faces=1<<axis.ordinal();
                side=Direction.fromAxisAndDirection(axis,speed>0 ?
                        Direction.AxisDirection.NEGATIVE:Direction.AxisDirection.POSITIVE);
            } else if (near==lo) faces|=1<<axis.ordinal();
            hi=Math.min(hi,far);
            if (lo>first.fraction+slack || lo>hi+slack) return;
        }
        // A rounded corner can miss by one ULP (enter > exit). Never
        // promote the widened interval to an event, removal or damage.
        if (fringe || hi<lo) doubtful=Math.min(doubtful,lo);
        if (entity!=null || !StormImpact.wallMaterial(state)) faces=0;
        for (int i=0;i<3;i++) if ((faces&(1<<i))==0) offPlane[i]=Math.min(offPlane[i],lo);
        if (lo>first.fraction) return;
        // Never replace a protected first contact with a simultaneous bystander.
        if (lo==first.fraction && ward!=null && first.hit instanceof EntityHitResult e
                && ward.protectedContact(e.getEntity())) return;
        // Entities win a tie. On a continuous wall the designated cell wins
        // only an exact tie, never a later intersection behind another block.
        if (lo==first.fraction && first.hit!=null) {
            // A marked strike requires an unambiguous first victim. A tied wall
            // or bystander wins regardless of broadphase iteration order.
            if (mark!=null) {
                if (entity==mark.subject()) return;
            } else if (entity==null && (!target.equals(block) || first.hit instanceof EntityHitResult)) return;
        }
        var center=from.add(step.scale(lo));
        var point=new Vec3(Mth.clamp(center.x,surface.minX,surface.maxX),
                Mth.clamp(center.y,surface.minY,surface.maxY),Mth.clamp(center.z,surface.minZ,surface.maxZ));
        HitResult hit=entity!=null ? new EntityHitResult(entity,point)
                : new BlockHitResult(point,side==null?Direction.UP:side,block.immutable(),side==null);
        first=new Contact(lo,hit,state);
    }
    private static final Direction.Axis[] AXES=Direction.Axis.values();
}
