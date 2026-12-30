package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.BodyWoundWatch;
import io.github.resetsai.witherstorm.flex.StormScars;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observe committed chunk writes, including commands and writes without neighbour notifications. */
@Mixin(LevelChunk.class)
abstract class AuthoredSection {
    @Inject(method="setBlockState", at=@At("RETURN"))
    private void witherstorm$observe(BlockPos pos,BlockState next,boolean moving,CallbackInfoReturnable<BlockState> result) {
        if (result.getReturnValue()!=null) {
            var chunk = (LevelChunk)(Object)this;
            StormScars.observe(chunk, pos);
            BodyWoundWatch.observe(chunk, pos, result.getReturnValue());
        }
    }
}
