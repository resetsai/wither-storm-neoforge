package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.FlexBodies;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerMovement {
    @Inject(method = "noBlocksAround", at = @At("RETURN"), cancellable = true)
    private void witherstorm$near(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValue() && (FlexBodies.supported(entity,0,0,.18) || FlexBodies.ladder(entity)))
            result.setReturnValue(false);
    }

    @Inject(method = "isPlayerCollidingWithAnythingNew", at = @At("RETURN"), cancellable = true)
    private void witherstorm$validate(LevelReader level, AABB from, double x, double y, double z,
                                      CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValue() && FlexBodies.crossed(((ServerGamePacketListenerImpl)(Object)this).player,from,x,y,z))
            result.setReturnValue(true);
    }
}
