package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

/** Computes and emits overworld harvest drops for assimilated body_v1 cells under ADR 0004 NBT safety rules. */
final class BodyTissueHarvest {
    private BodyTissueHarvest() {}

    static ItemStack rewardForBreak(ServerLevel body, BlockPos at, ItemStack tool, BlockCargo cargo) {
        if (body == null || cargo == null) {
            return ItemStack.EMPTY;
        }
        var silk = body.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolderOrThrow(Enchantments.SILK_TOUCH);
        boolean exact = tool != null && EnchantmentHelper.getItemEnchantmentLevel(silk, tool) > 0;
        if (exact) {
            return cargo.silk(body.registryAccess());
        }
        return new ItemStack(ShellBlocks.STORM.get());
    }

    static boolean emitOverworldDrop(
            ServerLevel overworld,
            ServerLevel body,
            BlockPos at,
            Vec3 center,
            ServerPlayer player,
            ItemStack tool,
            BlockCargo cargo) {
        if (overworld == null || body == null || cargo == null || (player != null && player.isCreative())) {
            return false;
        }
        ItemStack reward = rewardForBreak(body, at, tool, cargo);
        if (reward.isEmpty()) {
            return false;
        }
        var drop = new ItemEntity(overworld, center.x, center.y, center.z, reward);
        drop.setDefaultPickUpDelay();
        return overworld.addFreshEntity(drop);
    }
}
