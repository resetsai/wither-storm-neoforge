package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** The shape is shared, but ownership stays exclusively in the original dimension. */
final class StormStorage {
    private StormStorage() {}

    static boolean accepts(BlockState state) {
        return state.is(Blocks.BARREL) || state.is(Blocks.HOPPER) || state.is(Blocks.CHEST)
                && state.getValue(ChestBlock.TYPE)==ChestType.SINGLE && state.getFluidState().isEmpty();
    }

    static boolean matches(BlockState state,BlockEntity box) {
        if (box==null || !accepts(state)) return false;
        if (state.is(Blocks.BARREL)) return box.getClass()==BarrelBlockEntity.class;
        if (state.is(Blocks.HOPPER)) return box.getClass()==HopperBlockEntity.class;
        return box.getClass()==ChestBlockEntity.class;
    }

    // No implicit joining, even if a neighbour currently points away. Vanilla
    // chest obstruction includes cats as well as solid blocks above the lid.
    static boolean isolated(ServerLevel world,BlockPos pos,BlockState state) {
        if (!state.is(Blocks.CHEST)) return true;
        if (!accepts(state) || world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null) return false;
        for (var dir:Direction.Plane.HORIZONTAL) {
            var next=pos.relative(dir);
            var col=world.getChunkSource().getChunkNow(next.getX()>>4,next.getZ()>>4);
            if (col==null || col.getBlockState(next).getBlock() instanceof ChestBlock) return false;
        }
        return !ChestBlock.isChestBlockedAt(world,pos);
    }
}
