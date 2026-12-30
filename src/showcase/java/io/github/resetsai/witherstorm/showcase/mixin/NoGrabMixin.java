package io.github.resetsai.witherstorm.showcase.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Development-only opt-out so background showcase runs never lock the user's cursor. */
@Mixin(MouseHandler.class)
abstract class NoGrabMixin {
    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void witherstorm$noGrab(CallbackInfo ci) {
        if (Boolean.getBoolean("witherstorm.noMouseGrab")) ci.cancel();
    }
}
