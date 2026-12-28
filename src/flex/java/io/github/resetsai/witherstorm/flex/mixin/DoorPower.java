package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.DoorSafety;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DoorBlock.class)
abstract class DoorPower {
    @Inject(method = "neighborChanged", at = @At("HEAD"), cancellable = true)
    private void witherstorm$power(BlockState state, Level level, BlockPos pos, Block source, BlockPos from,
                                   boolean moving, CallbackInfo callback) {
        if (level instanceof ServerLevel grid && !state.is(source) && DoorSafety.defer(grid,pos,state))
            callback.cancel();
    }
}
