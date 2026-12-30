package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.RingFallWatch;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Record the vanilla place or drop that ends a tagged ring fall. */
@Mixin(FallingBlockEntity.class)
abstract class RingFalling {
    @Inject(method="tick", at=@At("RETURN"))
    private void witherstorm$outcome(CallbackInfo ci) {
        RingFallWatch.observe((FallingBlockEntity)(Object)this);
    }
}
