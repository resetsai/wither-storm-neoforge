package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.RingKnockdown;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockEntity.class)
abstract class FallingBlockLanding {
    @Inject(method = "tick", at = @At("RETURN"))
    private void witherstorm$recordLandingProtect(CallbackInfo ci) {
        RingKnockdown.recordLandingProtection((FallingBlockEntity)(Object)this);
    }
}
