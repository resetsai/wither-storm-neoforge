package io.github.resetsai.witherstorm.flex;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Delay an unsafe vanilla power transition. No synthetic OPEN or POWERED writes. */
public final class DoorSafety {
    private static final ThreadLocal<Map<FlexRig,ServerLevel>> ACTIVE = ThreadLocal.withInitial(IdentityHashMap::new);
    private final Set<BlockPos> waiting = new HashSet<>();
    private boolean restored;

    static boolean supported(BlockState state) {
        return state.is(Blocks.OAK_DOOR) || state.is(Blocks.IRON_DOOR);
    }

    private static boolean powered(ServerLevel grid,BlockPos low) {
        return grid.hasNeighborSignal(low) || grid.hasNeighborSignal(low.above());
    }

    // Before closing, wait for the full doorway. Before opening, check the destination
    // panel only, so someone standing in front of the closed door can still open it.
    static boolean occupied(FlexRig rig,ServerLevel world,BlockPos local,BlockState state,boolean opening) {
        var low = state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER ? local : local.below();
        var view = rig.projected();
        var region = view.bounds(low).minmax(view.bounds(low.above())).inflate(.003);
        SurfaceMotion shape = null;
        for (var player : world.players()) {
            var body = player.getBoundingBox();
            if (!player.isAlive() || player.noPhysics || player.isSpectator() || !region.intersects(body)) continue;
            if (shape==null) {
                var cells = CellGrid.of(low,low.above(),p -> opening ? state.setValue(DoorBlock.OPEN,true)
                        .setValue(DoorBlock.HALF,p.equals(low) ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER)
                        : Blocks.STONE.defaultBlockState());
                shape = new SurfaceMotion(new ProjectedGrid(cells,view.map));
            }
            if (shape.intersects(body.inflate(.003))) return true;
        }
        return false;
    }

    public static boolean defer(ServerLevel grid,BlockPos at,BlockState state) {
        if (!supported(state) || grid==grid.getServer().overworld() || !grid.getServer().isSameThread()) return false;
        for (var entry : ACTIVE.get().entrySet()) {
            var rig = entry.getKey();
            if (entry.getValue()!=grid || !rig.contains(at.subtract(rig.origin()))) continue;
            var low = state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER ? at : at.below();
            var local = low.subtract(rig.origin());
            if (!rig.contains(local) || !rig.contains(local.above())
                    || grid.getBlockState(low)!=state.setValue(DoorBlock.HALF,DoubleBlockHalf.LOWER)
                    || grid.getBlockState(low.above())!=state.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER)) return true;
            boolean signal = powered(grid,low);
            if (signal!=state.getValue(DoorBlock.POWERED) && signal!=state.getValue(DoorBlock.OPEN)
                    && (rig.projected()==null || occupied(rig,grid.getServer().overworld(),local,state,signal))) {
                rig.doors.waiting.add(low.immutable());
                return true;
            }
            break;
        }
        return false;
    }

    void tick(FlexRig rig,ServerLevel grid) {
        if (grid==grid.getServer().overworld()) return;
        // Plate recovery can emit a neighbour update before the first projected pose.
        ACTIVE.get().put(rig,grid);
        if (!rig.active()) return;
        // A save or unload can interrupt a delayed signal. Recover only the decision
        // to recheck, never an old instruction to open or close a replacement block.
        if (!restored) {
            restored = true;
            for (var cell : rig.projected().cells.occupied()) {
                var state = cell.state();
                if (supported(state) && state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER)
                    waiting.add(rig.origin().offset(cell.pos()));
            }
        }
        if (waiting.isEmpty()) return;
        var pending = Set.copyOf(waiting);
        waiting.clear();
        for (var low : pending) {
            var state = grid.getBlockState(low);
            if (supported(state) && state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER
                    && state.getValue(DoorBlock.POWERED)!=powered(grid,low))
                grid.neighborChanged(low,grid.getBlockState(low.below()).getBlock(),low.below());
        }
    }

    void release(FlexRig rig) {
        ACTIVE.get().remove(rig);
        restored = false;
        waiting.clear();
    }
}
