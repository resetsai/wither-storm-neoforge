package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** An immutable, inventory-free snapshot of one transient piston part. Positions are local. */
record PistonSample(BlockPos pos,BlockState moved,Direction direction,boolean extending,boolean source,float progress) {
    static PistonSample of(BlockPos local,PistonMovingBlockEntity part) {
        return new PistonSample(local.immutable(),part.getMovedState(),part.getDirection(),
                part.isExtending(),part.isSourcePiston(),part.getProgress(1));
    }

    /** Vanilla MovingPistonBlock asks BlockGetter for a piston to obtain the exact composite shape.
     * This standalone reader has no world, inventory, tick or network identity. Only these five
     * known properties are reconstructed; no arbitrary BE tags travel across dimensions. */
    PistonMovingBlockEntity shapeReader(BlockState state) {
        if (!state.is(Blocks.MOVING_PISTON)) throw new IllegalStateException("缺少活塞占位");
        var part = new PistonMovingBlockEntity(pos,state,moved,direction,extending,source);
        var tag = new CompoundTag();
        tag.put("blockState",NbtUtils.writeBlockState(moved));
        tag.putInt("facing",direction.get3DDataValue());
        tag.putFloat("progress",progress);
        tag.putBoolean("source",source);
        tag.putBoolean("extending",extending);
        part.loadCustomOnly(tag,RegistryAccess.EMPTY);
        return part;
    }

    void write(RegistryFriendlyByteBuf b) {
        b.writeBlockPos(pos);
        b.writeVarInt(Block.getId(moved));
        b.writeEnum(direction);
        b.writeBoolean(extending);
        b.writeBoolean(source);
        b.writeFloat(progress);
    }

    static PistonSample read(RegistryFriendlyByteBuf b,boolean arm) {
        return read(b,GridLayout.of(arm));
    }

    static PistonSample read(RegistryFriendlyByteBuf b,GridLayout layout) {
        var pos = b.readBlockPos();
        int id = b.readVarInt();
        var state = Block.stateById(id);
        var dir = b.readEnum(Direction.class);
        boolean extending = b.readBoolean(), source = b.readBoolean();
        float value = b.readFloat();
        if (!layout.contains(pos) || id < 0 || Block.getId(state) != id
                || !Float.isFinite(value) || value < 0 || value > 1)
            throw new DecoderException("Invalid piston sample");
        return new PistonSample(pos,state,dir,extending,source,value);
    }
}
