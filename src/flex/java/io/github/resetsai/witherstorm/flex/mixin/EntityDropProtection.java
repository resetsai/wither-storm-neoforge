package io.github.resetsai.witherstorm.flex.mixin;

import io.github.resetsai.witherstorm.flex.RingKnockdown;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityDropProtection {
    @Inject(method = "spawnAtLocation(Lnet/minecraft/world/item/ItemStack;F)Lnet/minecraft/world/entity/item/ItemEntity;", at = @At("RETURN"))
    private void witherstorm$propagateKnockdownProtect(ItemStack stack,float offsetY,CallbackInfoReturnable<ItemEntity> cir) {
        RingKnockdown.propagateDropProtection((Entity)(Object)this,cir.getReturnValue());
    }
}
