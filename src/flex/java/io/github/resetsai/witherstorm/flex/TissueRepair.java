package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.Comparator;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

/** One natural block, one exposed wound. The caller owns the ledger's reentry lock. */
record TissueRepair(BlockPos local,BlockState state) {
    enum Route { REPAIR_DIRECT, ORBIT_INJECTION, LINED_BLOCKED }

    record Dispatch(Route route,BlockPos target,double standoff) {}

    /**
     * Throat split routing (~0.3s compression decision): checks natural-material whitelist,
     * refreshes ADR 003 LINED_BLOCKED glass debounce state, and selects REPAIR_DIRECT,
     * LINED_BLOCKED (0.5-block micro-voxel spark deflect), or ORBIT_INJECTION.
     */
    static Dispatch routeThroat(GrowthLedger ledger,FlexRig rig,BlockState candidate,
            Vec3 unitPos,Set<BlockPos> linedBlockedWounds) {
        if (candidate==null || !BeamExcavation.natural(candidate)) {
            return new Dispatch(Route.ORBIT_INJECTION,null,0);
        }
        var wounds = ledger.tissue.wounds();
        linedBlockedWounds.removeIf(p -> !wounds.contains(p) || !ledger.front(rig,p).linedBlocked());
        BlockPos bestReady = null;
        double bestReadyDist = Double.MAX_VALUE;
        BlockPos newlyBlocked = null;
        double bestBlockedDist = Double.MAX_VALUE;
        for (var p : wounds) {
            var front = ledger.front(rig,p);
            double d = rig.projected().bounds(p).getCenter().distanceToSqr(unitPos);
            if (front.linedBlocked()) {
                if (linedBlockedWounds.add(p) && d<bestBlockedDist) {
                    bestBlockedDist = d;
                    newlyBlocked = p;
                }
                continue;
            }
            if (front.reason()==WoundFront.Reason.READY
                    && (d<bestReadyDist || d==bestReadyDist && (bestReady==null || p.compareTo(bestReady)<0))) {
                bestReadyDist = d;
                bestReady = p;
            }
        }
        if (bestReady!=null) return new Dispatch(Route.REPAIR_DIRECT,bestReady,0);
        if (newlyBlocked!=null) {
            return new Dispatch(Route.LINED_BLOCKED,newlyBlocked,WoundFront.GLASS_DEFLECT_STANDOFF);
        }
        return new Dispatch(Route.ORBIT_INJECTION,null,0);
    }

    /** Re-verify an in-flight repair unit on arrival; glass placed mid-flight triggers LINED_BLOCKED rebound. */
    static Route verifyRepairArrival(GrowthLedger ledger,FlexRig rig,BlockPos target,
            Set<BlockPos> linedBlockedWounds) {
        var front = ledger.front(rig,target);
        if (front.linedBlocked()) {
            linedBlockedWounds.add(target);
            return Route.LINED_BLOCKED;
        }
        linedBlockedWounds.remove(target);
        return front.reason()==WoundFront.Reason.READY ? Route.REPAIR_DIRECT : Route.ORBIT_INJECTION;
    }

    static TissueRepair install(GrowthLedger ledger,VolumeAccess ctx,ItemEntity item) {
        if (!(item.getItem().getItem() instanceof BlockItem block)) return null;
        var state = block.getBlock().defaultBlockState();
        var rig = ctx.rig();
        var cells = rig.projected().cells;
        if (!BeamExcavation.natural(state) || !ctx.live() || ctx.grid().noSave
                || rig.core.denial(cells,rig.connectivity())!=null || GrowthRules.current(ctx)!=cells) return null;
        var local = ledger.tissue.wounds().stream()
                .filter(p -> ledger.front(rig,p).reason()==WoundFront.Reason.READY)
                .min(Comparator.<BlockPos>comparingDouble(p -> ctx.center(p).distanceToSqr(item.position()))
                        .thenComparing(BlockPos::compareTo)).orElse(null);
        if (local==null || !clear(ledger,ctx,item,local) || !safeStroke(cells,local)) return null;
        // A veto on the chosen cell never authorizes a fallback placement elsewhere.
        if (!ctx.permits(local,VolumeActionEvent.Operation.ABSORB)
                || !ctx.permits(local,VolumeActionEvent.Operation.PLACE)
                || !clear(ledger,ctx,item,local) || GrowthRules.current(ctx)!=cells) return null;
        var face = ledger.front(rig,local).source().orElseThrow().getOpposite();
        var repair = new TissueRepair(local,state);
        return repair.place(ledger,ctx,item,face,cells) ? repair : null;
    }

    private static boolean clear(GrowthLedger ledger,VolumeAccess ctx,ItemEntity item,BlockPos local) {
        var grid = ctx.grid();
        var at = ctx.address(local);
        if (!ctx.live() || grid.noSave || !BeamExcavation.delivered(ctx.player(),item)
                || !ctx.rig().contains(local) || !grid.isPositionEntityTicking(at)
                || !grid.getWorldBorder().isWithinBounds(at) || !grid.mayInteract(ctx.player(),at)
                || grid.getBlockEntity(at)!=null || grid.captureBlockSnapshots || grid.restoringBlockSnapshots
                || !grid.capturedBlockSnapshots.isEmpty() || ledger.front(ctx.rig(),local).source().isEmpty()) return false;
        return GrowthRules.clear(ctx,local,item)
                && CoatSite.clearOfWorldPistons(ctx,ctx.rig().projected().bounds(local));
    }

    private static boolean safeStroke(CellGrid cells,BlockPos target) {
        for (var cell : cells.occupied()) {
            if (cell.overhang().contains(target)) return false;
            var state = cell.state();
            if (state.getBlock() instanceof PistonBaseBlock) {
                var face = state.getValue(PistonBaseBlock.FACING);
                for (int i=1;i<=PistonStructureResolver.MAX_PUSH_DEPTH+1;i++)
                    if (cell.pos().relative(face,i).equals(target)) return false;
            }
            if ((state.is(Blocks.MOVING_PISTON) || state.is(Blocks.PISTON_HEAD))
                    && cell.pos().distManhattan(target)<=1) return false;
        }
        return true;
    }

    private boolean place(GrowthLedger ledger,VolumeAccess ctx,ItemEntity item,Direction face,CellGrid previous) {
        var at = ctx.address(local);
        var grid = ctx.grid();
        var before = grid.getBlockState(at);
        if (!before.is(Blocks.AIR) || !state.canSurvive(grid,at)) return false;
        var changes = new java.util.ArrayList<BlockSnapshot>(1);
        boolean committed = false;
        try {
            grid.captureBlockSnapshots = true;
            try {
                if (!grid.setBlock(at,state,Block.UPDATE_ALL)) return false;
            } finally {
                grid.captureBlockSnapshots = false;
                changes.addAll(grid.capturedBlockSnapshots);
                grid.capturedBlockSnapshots.clear();
            }
            if (changes.size()!=1 || !changes.getFirst().getPos().equals(at)
                    || changes.getFirst().getState()!=before
                    || EventHooks.onBlockPlace(ctx.player(),changes.getFirst(),face)
                    || !clear(ledger,ctx,item,local) || grid.getBlockState(at)!=state) return false;
            // Events may also have removed the source face or disconnected the root.
            for (var p : BlockPos.betweenClosed(Workshop.MIN,Workshop.max(ctx.rig().arm()))) {
                if (p.equals(local)) continue;
                var absolute = ctx.address(p);
                if (!grid.hasChunkAt(absolute) || grid.getBlockState(absolute)!=previous.getBlockState(p)) return false;
            }
            item.discard();
            committed = true;
        } finally {
            // Never undo a third party's replacement, even on veto.
            if (!committed && changes.size()==1 && changes.getFirst().getPos().equals(at)
                    && grid.getBlockState(at)==state && grid.getBlockEntity(at)==null) {
                grid.restoringBlockSnapshots = true;
                try {
                    int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
                    require(changes.getFirst().restore(flags) && grid.getBlockState(at)==before,"修复回滚不明确");
                } finally {
                    grid.restoringBlockSnapshots = false;
                }
            }
        }
        state.onPlace(grid,at,before,false);
        grid.markAndNotifyBlock(at,grid.getChunkAt(at),before,state,Block.UPDATE_ALL,512);
        return true;
    }
}
