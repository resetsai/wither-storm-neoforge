package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.PlateContacts;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PressurePlateBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PressurePlateBlock.class)
abstract class StonePlate {
    @Inject(method = "getSignalStrength", at = @At("RETURN"), cancellable = true)
    private void witherstorm$contact(Level level, BlockPos pos, CallbackInfoReturnable<Integer> result) {
        if ((Object)this == Blocks.STONE_PRESSURE_PLATE && result.getReturnValueI() == 0
                && level instanceof ServerLevel grid && PlateContacts.pressed(grid,pos))
            result.setReturnValue(15);
    }
}
