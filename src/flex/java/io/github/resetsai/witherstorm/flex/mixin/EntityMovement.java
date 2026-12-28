package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.FlexBodies;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityMovement {
    @Inject(method = "collide", at = @At("RETURN"), cancellable = true)
    private void witherstorm$collide(Vec3 requested, CallbackInfoReturnable<Vec3> result) {
        var before = result.getReturnValue();
        var after = FlexBodies.collide((Entity)(Object)this,before);
        if (after != before) result.setReturnValue(after);
    }
}
