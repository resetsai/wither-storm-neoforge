package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import static io.github.resetsai.witherstorm.flex.StormShotSweep.*;

/** One segment of local history. A crossing can veto an impact, never authorize one. */
final class StormShotMotion {
    private static final int MARGIN=32;
    static final int LIMIT=256;
    private static final Direction.Axis[] AXES=Direction.Axis.values();
    private record Start(Entity entity,UUID id,AABB box) {}
    private final ArrayList<Start> samples=new ArrayList<>();
    private final long time;

    private StormShotMotion(long time) { this.time=time; }

    static StormShotMotion capture(ServerLevel world,Vec3 from,Vec3 step,double radius) {
        var box=new AABB(from,from.add(step)).inflate(radius+MARGIN+1e-7);
        var actors=new ArrayList<Entity>();
        world.getEntities(EntityTypeTest.forClass(Entity.class),box,
                e->!e.isRemoved() && !e.isSpectator(),actors,LIMIT+1);
        if (actors.size()>LIMIT) return null;
        var history=new StormShotMotion(world.getGameTime());
        for (var actor:actors) history.samples.add(new Start(actor,actor.getUUID(),actor.getBoundingBox()));
        return history;
    }

    // The two inequalities on each axis are linear even if, for example,
    // a rider crouched. All six must hold at the SAME instant.
    static double enter(Vec3 from,Vec3 step,double r,AABB old,AABB now) {
        double lo=0,hi=1;
        for (var axis:AXES) {
            double p=from.get(axis),v=step.get(axis);
            double a=old.min(axis)-p-r, da=v-(now.min(axis)-old.min(axis));
            if (da>0) lo=Math.max(lo,a/da);
            else if (da<0) hi=Math.min(hi,a/da);
            else if (a>0) return Double.POSITIVE_INFINITY;
            double b=p-old.max(axis)-r, db=(now.max(axis)-old.max(axis))-v;
            if (db>0) lo=Math.max(lo,b/db);
            else if (db<0) hi=Math.min(hi,b/db);
            else if (b>0) return Double.POSITIVE_INFINITY;
            if (hi<lo) return Double.POSITIVE_INFINITY;
        }
        return lo;
    }

    private static boolean bounded(AABB a,AABB b) {
        for (var axis:AXES) {
            if (!(Math.abs(a.min(axis)-b.min(axis))<=MARGIN && Math.abs(a.max(axis)-b.max(axis))<=MARGIN))
                return false;
        }
        return true;
    }

    private static double clamp(double at,AABB a,AABB b,double t,Direction.Axis axis) {
        return Mth.clamp(at,Mth.lerp(t,a.min(axis),b.min(axis)),Mth.lerp(t,a.max(axis),b.max(axis)));
    }

    Contact review(ServerLevel level,Vec3 from,Vec3 step,double r,BlockPos target,StormShotWard ward,
                   StormMark mark,Contact current) {
        if (current==UNKNOWN || time==level.getGameTime()) return current;
        if (level.getGameTime()!=time+1) return UNKNOWN;
        var named=mark!=null && current.hit() instanceof EntityHitResult e && e.getEntity()==mark.subject();
        double subject=Double.POSITIVE_INFINITY,first=Double.POSITIVE_INFINITY;
        Start blocker=null;
        for (var entry:samples) {
            var actor=entry.entity;
            if (actor.level()!=level || actor.isRemoved() || actor.isSpectator()) continue;
            var old=entry.box;
            var now=actor.getBoundingBox();
            double t=enter(from,step,r,old,now);
            if (!(t<=1)) continue;
            if (named && actor==mark.subject()) {
                if (!entry.id.equals(actor.getUUID()) || !bounded(old,now)) return UNKNOWN;
                subject=t;
            } else if (t<first && !old.equals(now)) {
                blocker=entry;
                first=t;
            }
        }
        // Marked damage requires both the original live-box witness and a real
        // temporal overlap. Check the later interval too if the subject moved
        // toward the projectile. Never promote a swept-only hit to damage.
        if (named) {
            if (subject>1) return UNKNOWN;
            if (subject>current.fraction()) {
                if (first<=subject && first>current.fraction()) return UNKNOWN;
                var other=StormShotSweep.excluding(level,from,step,r,target,ward,mark);
                if (other!=CLEAR && other.fraction()<=subject) return UNKNOWN;
            }
        }
        if (blocker==null || first>current.fraction()) return current;
        var actor=blocker.entity;
        var old=blocker.box;
        var now=actor.getBoundingBox();
        if (!blocker.id.equals(actor.getUUID()) || !bounded(old,now)) return UNKNOWN;
        var p=from.add(step.scale(first));
        var point=new Vec3(clamp(p.x,old,now,first,Direction.Axis.X),
                clamp(p.y,old,now,first,Direction.Axis.Y),clamp(p.z,old,now,first,Direction.Axis.Z));
        return new Contact(first,new EntityHitResult(actor,point),null,true);
    }
}
