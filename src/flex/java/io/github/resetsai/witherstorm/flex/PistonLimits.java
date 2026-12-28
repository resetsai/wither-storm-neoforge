package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.PistonEvent;

/** Check the stroke at execution time, not just when a player places the piston. */
@EventBusSubscriber(modid = "witherstorm")
public final class PistonLimits {
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void before(PistonEvent.Pre e) {
        if (!(e.getLevel() instanceof ServerLevel grid) || grid.dimension() != Workshop.KEY) return;
        var rig = FlexRig.find(grid.getServer().overworld());
        if (rig == null || !allowed(e, grid, rig)) e.setCanceled(true);
    }

    static boolean fits(FlexRig rig, BlockPos local, Direction face, boolean sticky) {
        return rig.contains(local.relative(face)) && (!sticky || rig.contains(local.relative(face, 2)));
    }

    static boolean allowed(PistonEvent.Pre e, ServerLevel grid, FlexRig rig) {
        var base = e.getPos();
        var local = base.subtract(rig.origin());
        var face = e.getDirection();
        var piston = grid.getBlockState(base);
        boolean sticky = piston.is(Blocks.STICKY_PISTON);
        if (!rig.active() || !rig.contains(local) || !(sticky || piston.is(Blocks.PISTON))
                || face != piston.getValue(PistonBaseBlock.FACING) || !fits(rig, local, face, sticky)) return false;
        if (!e.getPistonMoveType().isExtend) {
            // The head is still present in Pre. Vanilla removes it before resolving a pull.
            var head = grid.getBlockState(base.relative(face));
            if (!head.isAir() && !head.is(Blocks.PISTON_HEAD) && !head.is(Blocks.MOVING_PISTON)) return false;
            if (!sticky) return true;
            var at = base.relative(face, 2);
            var state = grid.getBlockState(at);
            return state.isAir() || !PistonBaseBlock.isPushable(state, grid, at, face.getOpposite(), false, face)
                    || payload(grid, at);
        }
        var plan = e.getStructureHelper();
        if (plan == null || !plan.resolve() || !plan.getToDestroy().isEmpty()) return false;
        for (var source : plan.getToPush()) {
            var p = source.subtract(rig.origin());
            if (!rig.contains(p) || !rig.contains(p.relative(face)) || !payload(grid, source)) return false;
        }
        return true;
    }

    // A single straight train of ordinary cubes. No sticky branches or attached machinery.
    private static boolean payload(ServerLevel grid, BlockPos p) {
        var state = grid.getBlockState(p);
        if (!BlockEdits.ordinary(state.getBlock()) || !state.isCollisionShapeFullBlock(grid, p)
                || !state.getFluidState().isEmpty() || grid.getBlockEntity(p) != null) return false;
        for (var face : Direction.values()) {
            var adjacent = grid.getBlockState(p.relative(face));
            if (adjacent.is(Blocks.LADDER) || adjacent.is(Blocks.LEVER) || adjacent.is(Blocks.REDSTONE_WALL_TORCH)
                    || face == Direction.UP && (adjacent.is(Blocks.REDSTONE_WIRE) || adjacent.is(Blocks.REDSTONE_TORCH)
                    || adjacent.getBlock() instanceof DiodeBlock || adjacent.getBlock() instanceof BaseRailBlock
                    || adjacent.getBlock() instanceof DoorBlock)) return false;
        }
        return true;
    }

    private PistonLimits() {}
}
