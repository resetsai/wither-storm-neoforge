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

    // Only the four original attachment panels use the dedicated shell materials.
    // Keep their exact support states and address tests identical in existing saves.
    static boolean armBacking(BlockPos p) {
        for (var site : ARM) {
            var middle = site.target.relative(site.inward);
            if (p.getZ() == middle.getZ() && Math.abs(p.getX()-middle.getX()) <= 1
                    && Math.abs(p.getY()-middle.getY()) <= 1) return true;
        }
        return false;
    }

    static CoatSite at(FlexRig rig, BlockPos p) {
        for (var site : rig.arm() ? ARM : ROOM) if (site.target.equals(p)) return site;
        return null;
    }

    /** Choose before checking protection. A refusal must not silently redirect the transfer. */
    static CoatSite nearest(VolumeAccess ctx, Set<BlockPos> grown) {
        CoatSite result = null;
        double best = Double.POSITIVE_INFINITY;
        for (var site : ctx.rig().arm() ? ARM : ROOM) {
            if (grown.contains(site.target)) continue;
            double distance = ctx.center(site.target).distanceToSqr(ctx.player().getEyePosition());
            if (distance < best) {
                best = distance;
                result = site;
            }
        }
        if (result == null) throw new IllegalStateException("外表面附着位已用完，不回填旧位置");
        return result;
    }

    /** Null means the geometry and local protection permit this site. No permission event here. */
    String conflict(VolumeAccess ctx, Set<BlockPos> reserved, Set<BlockPos> grown) {
        return conflict(ctx,reserved,grown,null);
    }

    /**
     * Warehouse intake still flies to this coat cell, but the leftover is not placed on the panel.
     * A non-null intake book skips only the 3×3 reserved and original-support checks.
     */
    String conflict(VolumeAccess ctx, Set<BlockPos> reserved, Set<BlockPos> grown, TissueBook intake) {
        boolean requireIntactPanel=intake==null;
        var eye = ctx.player().getEyePosition();
        var center = ctx.center(target);
        if (eye.distanceToSqr(center) > 32*32) return "距离超过 32 格";
        var path = new AABB(eye,center);
        if (!ctx.world().hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                BlockPos.containing(path.maxX,path.maxY,path.maxZ))) return "视线路径未加载";

        for (int i = 0; i < 9; i++) {
            var outside = target.above(1-i/3).relative(inward.getAxis() == Direction.Axis.Z
                    ? Direction.EAST : Direction.SOUTH,i%3-1);
            var inside = outside.relative(inward);
            if (requireIntactPanel && (reserved.contains(outside) || reserved.contains(inside)))
                return "外表面或支撑区域已预留";
            // A paid repair on the inner panel can support the next delivery.
            // It never frees the outside slot or exempts a foreign block or machine.
            if (!untouched(ctx,outside,grown) || !untouched(ctx,inside,grown) &&
                    !(intake!=null && ctx.rig().contains(inside)
                      && ctx.grid().isPositionEntityTicking(ctx.address(inside))
                      && ctx.grid().getBlockEntity(ctx.address(inside))==null
                      && intake.owns(ctx.rig(),inside,ctx.grid().getBlockState(ctx.address(inside)))))
                return "保护区内有设备、历史附着或未加载格";
            if (!ctx.grid().isEmptyBlock(ctx.address(outside))) return "外层被占用 " + outside.toShortString();
            if (requireIntactPanel && ctx.grid().getBlockState(ctx.address(inside)) != material(panel.charAt(i)).defaultBlockState())
                return "原始支撑已改变 " + inside.toShortString();
        }

        var cells = GrowthRules.current(ctx);
        var support = target.relative(inward);
        // Coat placement needs the support cell itself. Intake may fly while that cell is an open wound,
        // but a rooted neighbour must still prove the panel belongs to the live structure.
        if (!GrowthRules.attached(ctx,cells,support)
                && (requireIntactPanel || !storeAttached(ctx,cells,support))) return "缺少连通支撑";
        if (pistonConflict(cells)) return "工作区活塞行程或伸出部件冲突";
        var projected = ctx.rig().projected();
        if (cells != projected.cells) projected = new ProjectedGrid(cells,projected.map);
        if (projected.pick(eye,center) != null || !Aim.clear(ctx.player(),eye,center,true)) return "附着位被遮挡";
        if (!clearOfWorldPistons(ctx,projected.bounds(target))) return "主世界附近有活塞或区块未加载";
        return GrowthRules.clear(ctx,target) ? null : "附着位被占用、不可交互或未加载";
    }

    private static boolean storeAttached(VolumeAccess ctx, CellGrid cells, BlockPos support) {
        for (var face : Direction.values())
            if (GrowthRules.attached(ctx,cells,support.relative(face))) return true;
        return false;
    }

    private static boolean untouched(VolumeAccess ctx, BlockPos p, Set<BlockPos> grown) {
        return ctx.rig().contains(p) && !grown.contains(p)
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
    static boolean clearOfWorldPistons(VolumeAccess ctx, AABB bounds) {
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
