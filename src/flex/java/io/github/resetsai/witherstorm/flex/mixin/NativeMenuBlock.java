package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.StormNativeMenu;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerMenu.class)
public abstract class NativeMenuBlock {
    @Inject(method="stillValid(Lnet/minecraft/world/inventory/ContainerLevelAccess;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/block/Block;)Z",
            at=@At("HEAD"),cancellable=true)
    private static void witherstorm$nativeStillValid(ContainerLevelAccess access,Player player,Block targetBlock,
                                                     CallbackInfoReturnable<Boolean> cir) {
        Boolean[] hit={null};
        access.evaluate((level,pos)->{
            hit[0]=StormNativeMenu.checkBlock(player,level,pos,targetBlock);
            return Boolean.TRUE;
        });
        if (hit[0]!=null) cir.setReturnValue(hit[0]);
    }
}
