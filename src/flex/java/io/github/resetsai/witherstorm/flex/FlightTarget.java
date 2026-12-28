package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One authentic, currently airborne unit. The sender never selects the ray's origin or range. */
record FlightTarget(UUID id,Vec3 center,double half) {
    double distance(Player player,ProjectedGrid scene) {
        if (scene==null || !player.isCreative() || !player.getMainHandItem().isEmpty()) return Double.POSITIVE_INFINITY;
        var eye=player.getEyePosition();
        double range=Math.min(32,player.blockInteractionRange());
        if (center.distanceToSqr(eye)>Math.pow(range+2*half,2)) return Double.POSITIVE_INFINITY;
        var end=eye.add(player.getViewVector(1).scale(range));
        var box=new AABB(center,center).inflate(half);
        var hit=box.contains(eye) ? eye : box.clip(eye,end).orElse(null);
        if (hit==null) return Double.POSITIVE_INFINITY;
        var line=new AABB(eye,hit);
        if (!player.level().hasChunksAt(BlockPos.containing(line.getMinPosition()),BlockPos.containing(line.getMaxPosition()))
                || scene.pick(eye,hit)!=null || !Aim.clear(player,eye,hit,true)) return Double.POSITIVE_INFINITY;
        return eye.distanceToSqr(hit);
    }

    boolean reachable(Player player,ProjectedGrid scene) {
        return Double.isFinite(distance(player,scene));
    }
}
