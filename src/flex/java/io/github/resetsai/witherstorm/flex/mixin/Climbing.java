package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.FlexBodies;
import net.minecraft.world.entity.LivingEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class Climbing {
    @Inject(method = "onClimbable", at = @At("RETURN"), cancellable = true)
    private void witherstorm$ladder(CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValue() && FlexBodies.ladder((LivingEntity)(Object)this)) result.setReturnValue(true);
    }
}
