package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.FlexBodies;
import net.minecraft.world.entity.player.Player;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
abstract class SneakEdge {
    @Inject(method = "canFallAtLeast", at = @At("RETURN"), cancellable = true)
    private void witherstorm$sneak(double x, double z, float distance, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValue() && FlexBodies.supported((Player)(Object)this,x,z,distance)) result.setReturnValue(false);
    }
}
