package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** First world hit on an aperture axis, including cold boundaries. Never requests a chunk. */
record StormRay(double length,BlockPos block,boolean stopped) {
    static final double MAX=6144;
    private static final double EPS=1.e-6;
    static final StormRay CLOSED=new StormRay(0,null,true);

    static StormRay cast(ServerLevel world,Vec3 from,Vec3 direction,double reach) {
        return cast(world,from,direction,reach,null);
    }

    static StormRay cast(ServerLevel world,Vec3 from,Vec3 direction,double reach,StormFrame pose) {
        if (!(reach>0 && reach<=MAX) || !FlowPath.valid(from)
                || !(Math.abs(direction.lengthSqr()-1)<1.e-6)) return CLOSED;
        Vec3 end=from.add(direction.scale(reach));
        if (!FlowPath.valid(end)) return CLOSED;
        double t=StormBarrier.first(world,pose,from,end,0);
        if (!(t>0)) return CLOSED;
        double stop=reach*Math.min(1,t);
        var result=terrain(world,from,direction,stop);
        return t<=1 && result.length()+EPS>=stop?new StormRay(stop,null,true):result;
    }

    private static StormRay terrain(ServerLevel world,Vec3 from,Vec3 direction,double reach) {
        int low=world.getMinBuildHeight(), high=world.getMaxBuildHeight();
        double begin=0,finish=reach;
        // Outside the vanilla build interval the level cannot contain ordinary blocks.
        // Cut the test to the interval. Do not query or ticket distant columns in empty sky.
        if (Math.abs(direction.y)<1.e-10) {
            if (from.y<low || from.y>=high) return new StormRay(reach,null,false);
        } else {
            double a=(low-from.y)/direction.y, b=(high-from.y)/direction.y;
            begin=Math.max(0,Math.min(a,b)+EPS);
            finish=Math.min(reach,Math.max(a,b)-EPS);
            if (begin>=finish) return new StormRay(reach,null,false);
        }
        Vec3 start=from.add(direction.scale(begin));
        if (!TendrilTrace.loaded(world,BlockPos.containing(start))) return new StormRay(begin,null,true);
        if (!world.getBlockState(BlockPos.containing(start)).isAir())
            return new StormRay(begin,BlockPos.containing(start),true);
        // Trace uses conservative edge and corner rules. For a solid/ambiguous start cell,
        // a Sable intersection or an unknown column, the beam cannot advance that section.
        for (double t=begin;t<finish;) {
            double next=Math.min(t+4.75,finish);
            var p=from.add(direction.scale(next));
            var hit=TendrilTrace.first(world,new TendrilCut.Sweep(start,p));
            if (hit!=null) {
                if (hit==TendrilTrace.BLOCKED) return new StormRay(t,null,true);
                var contact=new AABB(hit.pos()).clip(start,p);
                if (contact.isEmpty()) return new StormRay(t,null,true);
                return new StormRay(contact.get().distanceTo(from),hit.pos().immutable(),false);
            }
            t=next;
            start=p;
        }
        return new StormRay(reach,null,false);
    }

    /** Re-check a short final section for the transfer journal, without moving an endpoint past the centre. */
    TendrilCut.Sweep last(Vec3 from,Vec3 axis) {
        return new TendrilCut.Sweep(from.add(axis.scale(Math.max(0,length-.25))),
                from.add(axis.scale(length+.08)));
    }
}
