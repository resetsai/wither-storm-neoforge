package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.DropperBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** The shape is shared, but ownership stays exclusively in the original dimension. */
final class StormStorage {
    private StormStorage() {}

    static boolean accepts(BlockState state) {
        return state.is(Blocks.BARREL) || state.is(Blocks.HOPPER)
                || state.is(Blocks.DISPENSER) || state.is(Blocks.DROPPER)
                || state.is(Blocks.FURNACE) || state.is(Blocks.BLAST_FURNACE) || state.is(Blocks.SMOKER)
                || state.is(Blocks.CHEST) && state.getFluidState().isEmpty();
    }

    static BlockPos partner(BlockPos pos,BlockState state) {
        return state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                ? pos.relative(ChestBlock.getConnectedDirection(state)) : null;
    }

    static boolean matches(BlockState state,BlockEntity box) {
        if (box==null || !accepts(state)) return false;
        if (state.is(Blocks.BARREL)) return box.getClass()==BarrelBlockEntity.class;
        if (state.is(Blocks.HOPPER)) return box.getClass()==HopperBlockEntity.class;
        if (state.is(Blocks.DISPENSER)) return box.getClass()==DispenserBlockEntity.class;
        if (state.is(Blocks.DROPPER)) return box.getClass()==DropperBlockEntity.class;
        if (state.is(Blocks.FURNACE)) return box.getClass()==FurnaceBlockEntity.class;
        if (state.is(Blocks.BLAST_FURNACE)) return box.getClass()==BlastFurnaceBlockEntity.class;
        if (state.is(Blocks.SMOKER)) return box.getClass()==SmokerBlockEntity.class;
        return box.getClass()==ChestBlockEntity.class;
    }

    static boolean redstoneEntity(BlockState state) {
        return state.is(Blocks.COMPARATOR);
    }

    static boolean matchesEntity(BlockState state,BlockEntity box) {
        return matches(state,box) || redstoneEntity(state) && box!=null && box.getClass()==ComparatorBlockEntity.class;
    }

    // Paired double chests require both halves loaded, matching facing and opposite type.
    // Vanilla chest obstruction includes cats as well as solid blocks above either lid.
    static boolean isolated(ServerLevel world,BlockPos pos,BlockState state) {
        if (!state.is(Blocks.CHEST)) return true;
        if (!accepts(state) || world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null) return false;
        var type=state.getValue(ChestBlock.TYPE);
        if (type==ChestType.SINGLE) return !ChestBlock.isChestBlockedAt(world,pos);
        var mate=pos.relative(ChestBlock.getConnectedDirection(state));
        var col=world.getChunkSource().getChunkNow(mate.getX()>>4,mate.getZ()>>4);
        if (col==null) return false;
        var other=col.getBlockState(mate);
        if (!other.is(Blocks.CHEST) || !other.getFluidState().isEmpty()
                || other.getValue(ChestBlock.TYPE)!=type.getOpposite()
                || other.getValue(ChestBlock.FACING)!=state.getValue(ChestBlock.FACING)
                || !mate.relative(ChestBlock.getConnectedDirection(other)).equals(pos)) return false;
        return !ChestBlock.isChestBlockedAt(world,pos) && !ChestBlock.isChestBlockedAt(world,mate);
    }

    // Pre-write check before setBlock upgrades an adjacent SINGLE chest into LEFT/RIGHT.
    static boolean canPlace(ServerLevel world,BlockPos pos,BlockState state) {
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE)==ChestType.SINGLE)
            return isolated(world,pos,state);
        if (!accepts(state) || world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null) return false;
        var mate=pos.relative(ChestBlock.getConnectedDirection(state));
        var col=world.getChunkSource().getChunkNow(mate.getX()>>4,mate.getZ()>>4);
        if (col==null) return false;
        var other=col.getBlockState(mate);
        return other.is(Blocks.CHEST) && other.getFluidState().isEmpty()
                && other.getValue(ChestBlock.TYPE)==ChestType.SINGLE
                && other.getValue(ChestBlock.FACING)==state.getValue(ChestBlock.FACING)
                && !ChestBlock.isChestBlockedAt(world,pos) && !ChestBlock.isChestBlockedAt(world,mate);
    }
}
