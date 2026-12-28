package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

/** Validate both positions before either write. Changes to chest type keep the original block entity. */
final class MechanismPlacement {
    private record Extra(BlockPos local, BlockState before, BlockState after, ChestBlockEntity existing) {}

    static boolean clear(VolumeAccess ctx, BlockPos p) {
        var grid = ctx.grid();
        var at = ctx.address(p);
        if (!grid.isEmptyBlock(at) || grid.getBlockEntity(at) != null
                || !ctx.rig().projected().cells.getBlockState(p).isAir()) return false;
        var bounds = ctx.rig().projected().bounds(p).deflate(1e-6);
        return ctx.world().noCollision(bounds) && ctx.world().getEntities((Entity)null, bounds,
                e -> !e.isSpectator() && e.blocksBuilding).isEmpty();
    }

    private static Extra partner(VolumeAccess ctx, BlockPos local, BlockState state) {
        boolean door = DoorSafety.supported(state);
        var p = door ? local.above() : local.relative(ChestBlock.getConnectedDirection(state));
        if (!ctx.permits(p, VolumeActionEvent.Operation.PLACE) || !ctx.live()) return null;
        var eye = ctx.player().getEyePosition();
        var aim = ctx.center(p);
        double reach = Math.min(8, ctx.player().blockInteractionRange());
        if (eye.distanceToSqr(aim) > reach*reach || !Aim.clear(ctx.player(), eye, aim, true)) return null;
        var hit = ctx.rig().projected().pick(eye, aim);
        if (hit != null && !hit.pos().equals(p)) return null;
        var old = ctx.grid().getBlockState(ctx.address(p));
        if (door) {
            if (!clear(ctx, p)) return null;
            return new Extra(p, old, state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), null);
        }
        if (ctx.rig().growth.tissue.assimilated(p) || !old.is(Blocks.CHEST) || old.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || state.getValue(ChestBlock.FACING) != old.getValue(ChestBlock.FACING)
                || !(ctx.grid().getBlockEntity(ctx.address(p)) instanceof ChestBlockEntity box)
                || !box.canOpen(ctx.player())) return null;
        var type = state.getValue(ChestBlock.TYPE) == ChestType.LEFT ? ChestType.RIGHT : ChestType.LEFT;
        return new Extra(p, old, old.setValue(ChestBlock.TYPE, type), box);
    }

    static boolean place(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand, BlockPos local, BlockState next) {
        var grid = ctx.grid();
        var at = ctx.address(local);
        var player = ctx.player();
        var item = player.getItemInHand(hand);
        int count = item.getCount();
        boolean paired = DoorSafety.supported(next) || next.is(Blocks.CHEST) && next.getValue(ChestBlock.TYPE) != ChestType.SINGLE;
        var other = paired ? partner(ctx, local, next) : null;
        if (paired && other == null || !ctx.live() || player.getItemInHand(hand) != item
                || !grid.isEmptyBlock(at) || grid.getBlockEntity(at) != null
                || !next.canSurvive(grid, at) || grid.captureBlockSnapshots || grid.restoringBlockSnapshots
                || !grid.capturedBlockSnapshots.isEmpty()) return false;
        var extra = paired ? ctx.address(other.local) : null;
        var changes = new ArrayList<BlockSnapshot>(2);
        boolean accepted = false;
        try {
            grid.captureBlockSnapshots = true;
            try {
                if (!grid.setBlock(at, next, Block.UPDATE_ALL)) return false;
                if (paired && (grid.getBlockState(extra) != other.before || grid.getBlockEntity(extra) != other.existing
                        || !grid.setBlock(extra, other.after, Block.UPDATE_ALL))) return false;
            } finally {
                grid.captureBlockSnapshots = false;
                changes.addAll(grid.capturedBlockSnapshots);
                grid.capturedBlockSnapshots.clear();
            }
            if (changes.size() != (paired ? 2 : 1) || !changes.getFirst().getPos().equals(at)
                    || paired && !changes.getLast().getPos().equals(extra)) return false;
            if (!RailPlacement.permits(ctx, local, next, VolumeActionEvent.Operation.PLACE)) return false;
            if (paired ? EventHooks.onMultiBlockPlace(player, changes, hit.face())
                    : EventHooks.onBlockPlace(player, changes.getFirst(), hit.face())) return false;
            if (!ctx.live() || grid.getBlockState(at) != next || player.getItemInHand(hand) != item
                    || item.getCount() != count || item.isEmpty() || !item.isComponentsPatchEmpty()
                    || paired && (ctx.rig().growth.tissue.assimilated(other.local)
                            || grid.getBlockState(extra) != other.after || grid.getBlockEntity(extra) != other.existing))
                return false;
            accepted = true;
        } finally {
            if (!accepted) {
                grid.restoringBlockSnapshots = true;
                try {
                    // Restoring a captured chest NBT would overwrite an intervening inventory change.
                    for (var snap : changes.reversed()) {
                        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
                        if (paired && other.existing != null && snap.getPos().equals(extra)) {
                            if (grid.getBlockEntity(extra) == other.existing && grid.getBlockState(extra) == other.after)
                                grid.setBlock(extra, other.before, flags);
                        } else snap.restore(flags);
                    }
                } finally {
                    grid.restoringBlockSnapshots = false;
                }
            }
        }
        var old = changes.getFirst().getState();
        // Both door halves already exist. Calling DoorBlock.setPlacedBy would write the upper half twice.
        if (!DoorSafety.supported(next)) next.getBlock().setPlacedBy(grid, at, next, player, item);
        next.onPlace(grid, at, old, false);
        grid.markAndNotifyBlock(at, grid.getChunkAt(at), old, next, Block.UPDATE_ALL, 512);
        if (paired) {
            if (other.existing == null) other.after.onPlace(grid, extra, other.before, false);
            grid.markAndNotifyBlock(extra, grid.getChunkAt(extra), other.before, other.after, Block.UPDATE_ALL, 512);
            ctx.rig().growth.protect(other.local);
        }
        return true;
    }

    private MechanismPlacement() {}
}
