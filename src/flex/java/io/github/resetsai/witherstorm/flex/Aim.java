package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Same nearest-surface test on both sides. The observer world wins ties. */
final class Aim {
    static ProjectedGrid.Hit pick(Player player, ProjectedGrid grid) {
        double reach = Math.min(32, player.blockInteractionRange());
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getViewVector(1).scale(reach));
        var hit = grid.pick(eye, end);
        return hit != null && clear(player,eye,hit.world(),true) ? hit : null;
    }

    static boolean clear(Player player, Vec3 eye, Vec3 point, boolean entities) {
        return clear(player,eye,point,entities,ClipContext.Block.OUTLINE);
    }

    static boolean clear(Player player, Vec3 eye, Vec3 point, boolean entities, ClipContext.Block blockMode) {
        Vec3 end = point.add(point.subtract(eye).normalize().scale(1e-5));
        var clip = player.level().clip(new ClipContext(eye, end, blockMode,
                ClipContext.Fluid.NONE, player));
        if (clip.getType() != HitResult.Type.MISS) return false;
        return !entities || ProjectileUtil.getEntityHitResult(player, eye, end, new AABB(eye,end).inflate(1),
                e -> !e.isSpectator() && e.isPickable(), eye.distanceToSqr(end)) == null;
    }

    private Aim() {}
}
