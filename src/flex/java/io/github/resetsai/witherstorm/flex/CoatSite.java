package io.github.resetsai.witherstorm.flex;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;

/** Fixed empty outer cells backed by intact 3x3 panels. No flood fill into arbitrary air. */
record CoatSite(BlockPos target, Direction inward, String panel) {
    // Read each panel from top to bottom and in increasing local X (arm) or Z (room).
    private static final List<CoatSite> ARM = List.of(
            new CoatSite(new BlockPos(19,1,0),Direction.SOUTH,"V#O#VOOOO"),
            new CoatSite(new BlockPos(27,1,0),Direction.SOUTH,"OOOVOOOVO"),
            new CoatSite(new BlockPos(36,0,5),Direction.NORTH,"OV##OO#O#"),
            new CoatSite(new BlockPos(40,1,5),Direction.NORTH,"VOVOOVVOO"));
    private static final List<CoatSite> ROOM = List.of(
            new CoatSite(new BlockPos(-1,2,1),Direction.EAST,"BBBBBBBBB"),
            new CoatSite(new BlockPos(-1,2,4),Direction.EAST,"BBBBBBBBB"));

    static CoatSite at(FlexRig rig, BlockPos p) {
        for (var site : rig.arm() ? ARM : ROOM) if (site.target.equals(p)) return site;
        return null;
    }

    /** Choose before checking protection. A refusal must not silently redirect the transfer. */
    static BlockPos nearest(VolumeAccess ctx, Set<BlockPos> grown) {
        BlockPos result = null;
        double best = Double.POSITIVE_INFINITY;
        for (var site : ctx.rig().arm() ? ARM : ROOM) {
            if (grown.contains(site.target)) continue;
            double distance = ctx.center(site.target).distanceToSqr(ctx.player().getEyePosition());
            if (distance < best) {
                best = distance;
                result = site.target;
            }
        }
        if (result == null) throw new IllegalStateException("外表面附着位已用完，不回填旧位置");
        return result;
    }

    boolean allowed(VolumeAccess ctx, Set<BlockPos> reserved, Set<BlockPos> grown) {
        var eye = ctx.player().getEyePosition();
        var center = ctx.center(target);
        if (eye.distanceToSqr(center) > 32*32) return false;
        var path = new AABB(eye,center);
        if (!ctx.world().hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                BlockPos.containing(path.maxX,path.maxY,path.maxZ))) return false;

        for (int i = 0; i < 9; i++) {
            var outside = target.above(1-i/3).relative(inward.getAxis() == Direction.Axis.Z
                    ? Direction.EAST : Direction.SOUTH,i%3-1);
            var inside = outside.relative(inward);
            if (!untouched(ctx,outside,reserved,grown) || !untouched(ctx,inside,reserved,grown)
                    || !ctx.grid().isEmptyBlock(ctx.address(outside))
                    || ctx.grid().getBlockState(ctx.address(inside)) != material(panel.charAt(i)).defaultBlockState())
                return false;
        }

        var cells = GrowthRules.current(ctx);
        if (!GrowthRules.attached(ctx,cells,target.relative(inward)) || pistonConflict(cells)) return false;
        var projected = ctx.rig().projected();
        if (cells != projected.cells) projected = new ProjectedGrid(cells,projected.map);
        return projected.pick(eye,center) == null && Aim.clear(ctx.player(),eye,center,true)
                && clearOfWorldPistons(ctx,projected.bounds(target));
    }

    private static boolean untouched(VolumeAccess ctx, BlockPos p, Set<BlockPos> reserved, Set<BlockPos> grown) {
        return ctx.rig().contains(p) && !reserved.contains(p) && !grown.contains(p)
                && ctx.grid().isPositionEntityTicking(ctx.address(p)) && ctx.grid().getBlockEntity(ctx.address(p)) == null;
    }

    private static Block material(char symbol) {
        return switch (symbol) {
            case 'B' -> Blocks.POLISHED_BLACKSTONE_BRICKS;
            case '#' -> Blocks.BLACKSTONE;
            case 'O' -> ShellBlocks.PLATE.get();
            case 'V' -> ShellBlocks.VEIN.get();
            default -> throw new IllegalStateException("未知的外表面材料");
        };
    }

    private boolean includes(BlockPos p) {
        int x = p.getX()-target.getX(), y = p.getY()-target.getY(), z = p.getZ()-target.getZ();
        return Math.abs(x) <= 1 && Math.abs(y) <= 1 && Math.abs(z) <= 1
                && x*inward.getStepX() + z*inward.getStepZ() >= 0;
    }

    // The overworld also permits sticky branches. Bound the head plus every pushed block
    // without assuming a straight train or probing unloaded chunks.
    private static boolean clearOfWorldPistons(VolumeAccess ctx, AABB bounds) {
        var world = ctx.world();
        var margin = bounds.inflate(PistonStructureResolver.MAX_PUSH_DEPTH+1);
        var lo = BlockPos.containing(margin.minX,margin.minY,margin.minZ);
        var hi = BlockPos.containing(margin.maxX,margin.maxY,margin.maxZ);
        var area = BoundingBox.fromCorners(lo,hi);
        boolean[] blocked = {false};
        for (int x = lo.getX() >> 4; x <= hi.getX() >> 4; x++) for (int z = lo.getZ() >> 4; z <= hi.getZ() >> 4; z++) {
            var chunk = world.getChunkSource().getChunkNow(x,z);
            if (chunk == null) return false;
            // findBlocks skips sections without a matching state in their palette.
            chunk.findBlocks(s -> s.getBlock() instanceof PistonBaseBlock || s.is(Blocks.MOVING_PISTON)
                    || s.is(Blocks.PISTON_HEAD), (p,s) -> { if (area.isInside(p)) blocked[0] = true; });
            if (blocked[0]) return false;
        }
        return true;
    }

    private boolean pistonConflict(CellGrid cells) {
        // PistonLimits permits only straight pushes. Include the head and all possible destinations,
        // even for an unpowered piston, an incomplete train or a sticky return stroke.
        for (var cell : cells.occupied()) {
            var p = cell.pos();
            var state = cell.state();
            if (state.getBlock() instanceof PistonBaseBlock) {
                var face = state.getValue(PistonBaseBlock.FACING);
                for (int i = 1; i <= PistonStructureResolver.MAX_PUSH_DEPTH+1; i++)
                    if (includes(p.relative(face,i))) return true;
            }
            if (state.is(Blocks.MOVING_PISTON) || state.is(Blocks.PISTON_HEAD))
                for (var side : Direction.values()) if (includes(p.relative(side))) return true;
            for (var overhang : cell.overhang()) if (includes(overhang)) return true;
        }
        return false;
    }
}
