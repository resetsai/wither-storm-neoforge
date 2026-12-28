package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;

record VolumeAccess(FlexRig rig, ServerLevel world, ServerLevel grid, ServerPlayer player) {
    boolean live() {
        return rig.active() && grid != null && grid != world && player.serverLevel() == world && player.isAlive()
                && !player.isRemoved() && !player.hasDisconnected() && !player.isSpectator() && player.mayBuild();
    }

    BlockPos address(BlockPos local) { return rig.origin().offset(local); }
    Vec3 center(BlockPos local) { return rig.projected().map.project(Vec3.atCenterOf(local)); }

    BlockHitResult localHit(ProjectedGrid.Hit hit) {
        return new BlockHitResult(hit.local().add(Vec3.atLowerCornerOf(rig.origin())),hit.face(),address(hit.pos()),false);
    }

    boolean permits(BlockPos local, VolumeActionEvent.Operation operation) {
        if (!live() || !Workshop.contains(local)) return false;
        BlockPos at = address(local);
        Vec3 center = center(local);
        var visible = BlockPos.containing(center);
        if (!grid.isPositionEntityTicking(at) || !world.isPositionEntityTicking(visible)
                || !grid.mayInteract(player,at) || !world.mayInteract(player,visible)
                || !world.getWorldBorder().isWithinBounds(visible) || !grid.getWorldBorder().isWithinBounds(at)) return false;
        var mode = player.gameMode.getGameModeForPlayer();
        if (player.blockActionRestricted(grid,at,mode) || player.blockActionRestricted(world,visible,mode)) return false;
        return !NeoForge.EVENT_BUS.post(new VolumeActionEvent(operation,rig.id(),player,grid,at,center)).isCanceled();
    }
}
