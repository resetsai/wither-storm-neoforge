package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Additional checks for the other half. Interactions.handle already verified the selected face. */
final class PairedAccess {
    static boolean visible(VolumeAccess ctx, BlockPos selected, BlockPos other, Vec3 point, boolean opening) {
        var player = ctx.player();
        var scene = ctx.rig().projected();
        var eye = player.getEyePosition();
        var target = scene.map.project(point);
        double limit = Math.min(8, player.blockInteractionRange() + (opening ? 0 : 1));
        if (eye.distanceToSqr(target) > limit*limit || !Aim.clear(player, eye, target, false)) return false;
        // The near half of the same chest or door may hide its neighbour when seen from the side.
        var first = scene.pick(eye, target.add(target.subtract(eye).scale(1e-4)));
        return first != null && (first.pos().equals(selected) || first.pos().equals(other));
    }

    static boolean door(VolumeAccess ctx, ProjectedGrid.Hit hit, BlockState state) {
        if (!(state.getBlock() instanceof DoorBlock door) || !door.type().canOpenByHand()
                || !BuiltInRegistries.BLOCK.getKey(door).getNamespace().equals("minecraft")) return false;
        var local = hit.pos();
        boolean lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
        var other = doorPartner(local, state);
        if (!ctx.permits(other, VolumeActionEvent.Operation.USE) || !ctx.live()) return false;
        var partner = state.setValue(DoorBlock.HALF, lower ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER);
        if (ctx.grid().getBlockState(ctx.address(local)) != state || ctx.grid().getBlockState(ctx.address(other)) != partner
                || ctx.rig().projected().cells.getBlockState(other) != partner
                || !visible(ctx, local, other, hit.local().add(0, lower ? 1 : -1, 0), true)) return false;
        if (DoorSafety.occupied(ctx.rig(),ctx.world(),local,state,!state.getValue(DoorBlock.OPEN))) return false;
        // One vanilla use updates the other half, emits game events and preserves redstone behaviour.
        boolean used = state.useWithoutItem(ctx.grid(), ctx.player(), ctx.localHit(hit)).consumesAction();
        if (used) LogUtils.getLogger().debug("FLEX_DOOR v={} local={} open={}", ctx.rig().version(),
                local.toShortString(), !state.getValue(DoorBlock.OPEN));
        return used;
    }

    static BlockPos doorPartner(BlockPos local, BlockState state) {
        return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? local.above() : local.below();
    }

    static boolean canBreak(VolumeAccess ctx, ProjectedGrid.Hit hit, BlockState state) {
        boolean door = DoorSafety.supported(state);
        if (!door && !(state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE)) return true;
        var local = hit.pos();
        var other = door ? doorPartner(local, state) : local.relative(ChestBlock.getConnectedDirection(state));
        if (!ctx.permits(other, VolumeActionEvent.Operation.BREAK) || !ctx.live()) return false;
        var at = ctx.address(other);
        var companion = ctx.grid().getBlockState(at);
        if (ctx.rig().projected().cells.getBlockState(other) != companion) return false;
        if (door) {
            var half = other.getY() > local.getY() ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER;
            if (companion != state.setValue(DoorBlock.HALF, half)
                    || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(ctx.grid(), at, companion, ctx.player())).isCanceled()
                    || !ctx.live() || ctx.grid().getBlockState(at) != companion) return false;
        } else if (ctx.rig().growth.tissue.assimilated(local) || ctx.rig().growth.tissue.assimilated(other)
                || !companion.is(Blocks.CHEST) || companion.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                || companion.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING)
                || !other.relative(ChestBlock.getConnectedDirection(companion)).equals(local)
                || !(ctx.grid().getBlockEntity(at) instanceof ChestBlockEntity)) return false;
        var point = door ? hit.local().add(0, other.getY()-local.getY(), 0) : Vec3.atCenterOf(other);
        return visible(ctx, local, other, point, true);
    }

    private PairedAccess() {}
}
