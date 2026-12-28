package io.github.resetsai.witherstorm.flex.mixin;

import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reuse the live counters supplied to vanilla furnace menus. Never replace or mirror them. */
@Mixin(AbstractFurnaceBlockEntity.class)
public interface FurnaceData {
    @Accessor("dataAccess")
    ContainerData witherstorm$furnaceData();
}
