package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

/** Restore the original block and its sealed payload at its original overworld address, never to an inventory or drop. */
final class GrowthRefund {
    private GrowthRefund() {}

    static void check(VolumeAccess ctx, BlockPos p, BlockCargo cargo) {
        var world = ctx.world();
        require(!world.captureBlockSnapshots && !world.restoringBlockSnapshots && world.capturedBlockSnapshots.isEmpty(),
                "主世界正在处理其他方块操作");
        require(world.getBlockState(p).is(Blocks.AIR) && world.getBlockEntity(p) == null
                && world.noCollision(new AABB(p).deflate(1e-6)), "原来源格被占用");
        cargo.destination(world,p);
        clear(ctx,p);
    }

    private static void clear(VolumeAccess ctx, BlockPos p) {
        GrowthRules.sourceAccess(ctx,p);
        GrowthRules.sourceNeighbors(ctx,p);
        var eye = ctx.player().getEyePosition();
        var center = Vec3.atCenterOf(p);
        var box = new AABB(p);
        var volume = box.deflate(1e-6);
        require(ctx.world().getWorldBorder().isWithinBounds(p) && GrowthRules.unoccupied(ctx,volume),
                "原来源格越界或存在实体");
        var cells = GrowthRules.current(ctx);
        require(cells != null, "工作区未加载");
        var projected = ctx.rig().projected();
        if (cells != projected.cells) projected = new ProjectedGrid(cells,projected.map);
        for (var part : projected.parts)
            require(!part.bounds().intersects(volume), "原来源格与活动结构重叠");
        var edge = box.clip(eye,center).orElseThrow(() -> new IllegalStateException("请离开原来源格"));
        var end = edge.lerp(eye,1e-4);
        require(eye.distanceToSqr(center) <= 32*32 && projected.pick(eye,end) == null
                && Aim.clear(ctx.player(),eye,end,true), "请靠近并保持到原来源格的视线畅通");
    }

    /** Null on success. A normal refusal guarantees the exact source air was restored. */
    static String place(VolumeAccess ctx, BlockPos p, BlockCargo cargo) {
        check(ctx,p,cargo);
        var world = ctx.world();
        var state = cargo.state();
        var changes = new ArrayList<BlockSnapshot>(1);
        world.captureBlockSnapshots = true;
        try {
            require(world.setBlock(p,state,Block.UPDATE_ALL), "退还写入不明确，暂停核账");
        } finally {
            world.captureBlockSnapshots = false;
            changes.addAll(world.capturedBlockSnapshots);
            world.capturedBlockSnapshots.clear();
        }
        require(changes.size() == 1 && changes.getFirst().getPos().equals(p)
                && changes.getFirst().getState().is(Blocks.AIR) && world.getBlockState(p) == state,
                "退还快照不明确，暂停核账");
        var prior = changes.getFirst();
        var shell = world.getBlockEntity(p);
        boolean accepted = false;
        try {
            var toward = ctx.player().getEyePosition().subtract(Vec3.atCenterOf(p));
            var face = Direction.getNearest(toward.x,toward.y,toward.z);
            if (EventHooks.onBlockPlace(ctx.player(),prior,face)) return "原来源拒绝放置";
            try {
                clear(ctx,p);
            } catch (IllegalStateException denied) {
                return denied.getMessage();
            }
            require(world.hasChunkAt(p) && world.getBlockEntity(p)==shell && cargo.emptyShell(world,p),
                    "退还过程中来源改变，暂停核账");
            accepted = true;
        } finally {
            if (!accepted) {
                require(world.hasChunkAt(p) && world.getBlockEntity(p)==shell && cargo.emptyShell(world,p),
                        "退还过程中来源改变，暂停核账");
                world.restoringBlockSnapshots = true;
                try {
                    int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
                    require(prior.restore(flags) && world.getBlockState(p) == prior.getState(), "退还回滚不明确，暂停核账");
                } finally {
                    world.restoringBlockSnapshots = false;
                }
            }
        }
        cargo.restore(world,p);
        state.onPlace(world,p,prior.getState(),false);
        world.markAndNotifyBlock(p,world.getChunkAt(p),prior.getState(),state,Block.UPDATE_ALL,512);
        return null;
    }
}
