package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Authorize vanilla's implicit edits to adjacent track before any rail shape updates are delivered. */
final class RailPlacement {
    static boolean supported(Block block) {
        return block == Blocks.RAIL || block == Blocks.POWERED_RAIL || block == Blocks.DETECTOR_RAIL;
    }

    private static boolean flat(BlockState state) {
        return supported(state.getBlock()) && state.getFluidState().isEmpty()
                && !state.getValue(((BaseRailBlock) state.getBlock()).getShapeProperty()).isAscending();
    }

    // Reject branches, ramps and unsupported neighbours. A powered or detector rail cannot turn.
    private static boolean simple(VolumeAccess ctx, BlockPos p, BlockState state) {
        int count = 0;
        Direction.Axis axis = null;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var other = p.relative(dir);
            var at = ctx.address(other);
            if (!ctx.grid().isLoaded(at) || BaseRailBlock.isRail(ctx.grid(), at.above())
                    || BaseRailBlock.isRail(ctx.grid(), at.below())) return false;
            var adjacent = ctx.grid().getBlockState(at);
            if (!BaseRailBlock.isRail(adjacent)) continue;
            if (!ctx.rig().contains(other) || !flat(adjacent) || ++count > 2
                    || axis != null && axis != dir.getAxis() && !state.is(Blocks.RAIL)) return false;
            axis = dir.getAxis();
        }
        return true;
    }

    // For placement the target is already staged in MechanismPlacement's reversible snapshot.
    // On removal it still exists. In either case check the topology including the selected rail.
    static boolean permits(VolumeAccess ctx, BlockPos local, BlockState state, VolumeActionEvent.Operation operation) {
        if (!supported(state.getBlock())) return true;
        if (!flat(state) || !simple(ctx, local, state)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var other = local.relative(dir);
            var at = ctx.address(other);
            var neighbor = ctx.grid().getBlockState(at);
            if (!BaseRailBlock.isRail(neighbor)) continue;
            var point = Vec3.atLowerCornerOf(other).add(.5, .0625, .5);
            if (ctx.rig().projected().cells.getBlockState(other) != neighbor || !neighbor.canSurvive(ctx.grid(), at)
                    || !simple(ctx, other, neighbor) || !PairedAccess.visible(ctx, local, other, point, true)
                    || !ctx.permits(other, operation) || !ctx.live() || ctx.grid().getBlockState(at) != neighbor)
                return false;
        }
        return true;
    }

    static boolean canBreak(VolumeAccess ctx, BlockPos local, BlockState state) {
        var at = ctx.address(local);
        // Mining the support would drop the rail without its own permission, tool or loot checks.
        if (BaseRailBlock.isRail(ctx.grid(), at.above())) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var adjacent = ctx.grid().getBlockState(at.relative(dir));
            if (adjacent.getBlock() instanceof BaseRailBlock rail
                    && adjacent.getValue(rail.getShapeProperty()).isAscending()) return false;
        }
        return permits(ctx, local, state, VolumeActionEvent.Operation.BREAK);
    }

    private RailPlacement() {}
}
