package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.StormNativeMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class NativeMenuEntity {
    @Inject(method="canInteractWithBlock(Lnet/minecraft/core/BlockPos;D)Z",
            at=@At("HEAD"),cancellable=true)
    private void witherstorm$nativeCanInteractWithBlock(BlockPos pos,double distance,
                                                        CallbackInfoReturnable<Boolean> cir) {
        var result=StormNativeMenu.checkBlockPos((Player)(Object)this,pos);
        if (result!=null) cir.setReturnValue(result);
    }
}
