package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Harvest an explicitly assimilated cell, bypassing all normal loot and inventory scatter. */
final class TissueHarvest {
    private TissueHarvest() {}

    static boolean destroy(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state) {
        var player = ctx.player();
        var local = hit.pos();
        var grid = ctx.grid();
        var at = ctx.address(local);
        var tool = player.getMainHandItem();
        var old = tool.copy();
        var book = ctx.rig().growth.tissue;
        if (!ctx.live() || !gridReady(grid,at) || !book.owns(ctx.rig(),local,state)
                || !tool.isEmpty() && !tool.getItem().canAttackBlock(state,grid,at,player)
                || !player.isCreative() && !state.canHarvestBlock(grid,at,player)) return false;
        var silk = grid.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.SILK_TOUCH);
        boolean exact = EnchantmentHelper.getItemEnchantmentLevel(silk,tool)>0;
        if (state.is(ShellBlocks.STORM.get())) {
            return destroyStormBlock(ctx,hit,state,tool,old,exact);
        }
        var cargo = BlockCargo.capture(grid,at);
        if (cargo.state()!=state || !ctx.permits(local,VolumeActionEvent.Operation.BREAK)
                || !book.owns(ctx.rig(),local,state) || !cargo.matches(grid,at)
                || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(grid,at,state,player)).isCanceled()
                || !valid(ctx,hit,cargo,tool,old)) return false;
        var reward = exact ? cargo.silk(grid.registryAccess()) : new ItemStack(ShellBlocks.STORM.get());
        return emitAndCommit(ctx,hit,state,tool,old,exact,reward,() -> {
            if (!valid(ctx,hit,cargo,tool,old)) return false;
            cargo.remove(grid,at);
            return true;
        });
    }

    private static boolean destroyStormBlock(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state,
            ItemStack tool,ItemStack old,boolean exact) {
        var player = ctx.player();
        var local = hit.pos();
        var grid = ctx.grid();
        var at = ctx.address(local);
        var book = ctx.rig().growth.tissue;
        if (!gridReady(grid,at) || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || grid.getBlockEntity(at)!=null
                || !ctx.permits(local,VolumeActionEvent.Operation.BREAK)
                || !book.owns(ctx.rig(),local,state)
                || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(grid,at,state,player)).isCanceled()
                || !validStorm(ctx,hit,state,tool,old)) return false;
        var reward = new ItemStack(ShellBlocks.STORM.get());
        return emitAndCommit(ctx,hit,state,tool,old,exact,reward,() -> {
            if (!validStorm(ctx,hit,state,tool,old)) return false;
            require(grid.removeBlock(at,false) && grid.isEmptyBlock(at) && grid.getBlockEntity(at)==null,
                    "方块移除不明确，暂停核账");
            return true;
        });
    }

    @FunctionalInterface
    private interface Remover {
        boolean remove();
    }

    private static boolean emitAndCommit(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state,
            ItemStack tool,ItemStack old,boolean exact,ItemStack reward,Remover remover) {
        var player = ctx.player();
        var local = hit.pos();
        var grid = ctx.grid();
        var at = ctx.address(local);
        var exit = hit.world().add(player.getEyePosition().subtract(hit.world()).normalize().scale(.32));
        var world = ctx.world();
        var p = BlockPos.containing(exit);
        if (world.noSave || !world.isPositionEntityTicking(p) || !world.hasChunkAt(p) || !world.getWorldBorder().isWithinBounds(p))
            return false;
        var item = new Output(world,exit,reward.copy());
        try {
            if (!world.noCollision(item,item.getBoundingBox()) || !world.addFreshEntity(item)
                    || !item.isAlive() || world.getEntity(item.getUUID())!=item || !item.position().equals(exit)
                    || !ItemStack.matches(reward,item.getItem()) || !remover.remove()) return false;
            item.committed = true;
            item.setDefaultPickUpDelay();
        } finally {
            if (!item.committed) item.discard();
        }
        ctx.rig().growth.protect(local);
        ctx.rig().setDirty();
        if (!player.isCreative()) {
            tool.mineBlock(grid,state,at,player);
            if (tool.isEmpty() && !old.isEmpty()) EventHooks.onPlayerDestroyItem(player,old,InteractionHand.MAIN_HAND);
        }
        grid.gameEvent(GameEvent.BLOCK_DESTROY,at,GameEvent.Context.of(player,state));
        LogUtils.getLogger().info("FLEX_TISSUE_HARVEST rig={} local={} silk={} output={} drops=1",
                ctx.rig().id(),local.toShortString(),exact,reward.getItem());
        return true;
    }

    private static boolean validCommon(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state,ItemStack tool,ItemStack old) {
        var player = ctx.player();
        var local = hit.pos();
        var grid = ctx.grid();
        var at = ctx.address(local);
        var book = ctx.rig().growth.tissue;
        if (!ctx.live() || !book.owns(ctx.rig(),local,state)
                || player.getMainHandItem()!=tool || !ItemStack.matches(tool,old)
                || !grid.mayInteract(player,at) || !ctx.world().mayInteract(player,BlockPos.containing(ctx.center(local)))
                || !grid.getBlockState(at).getFluidState().isEmpty()
                || !RailPlacement.canBreak(ctx,local,state)
                || grid.getBlockState(at.above()).is(Blocks.STONE_PRESSURE_PLATE)
                || grid.getBlockState(at.above()).getBlock() instanceof DoorBlock
                || GrowthRules.current(ctx)!=ctx.rig().projected().cells) return false;
        var aim = Aim.pick(player,ctx.rig().projected());
        return aim!=null && aim.pos().equals(local) && aim.world().distanceToSqr(hit.world()) < 1e-6;
    }

    private static boolean valid(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockCargo cargo,ItemStack tool,ItemStack old) {
        var grid = ctx.grid();
        var at = ctx.address(hit.pos());
        return gridReady(grid,at) && validCommon(ctx,hit,cargo.state(),tool,old) && cargo.matches(grid,at);
    }

    private static boolean gridReady(ServerLevel grid,BlockPos at) {
        return grid!=null
                && grid.getServer().isSameThread()
                && !grid.noSave
                && grid.isInWorldBounds(at)
                && grid.isPositionEntityTicking(at)
                && grid.hasChunkAt(at);
    }

    private static boolean validStorm(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state,ItemStack tool,ItemStack old) {
        var grid = ctx.grid();
        var at = ctx.address(hit.pos());
        return gridReady(grid,at)
                && validCommon(ctx,hit,state,tool,old)
                && grid.getBlockState(at)==state
                && grid.getBlockEntity(at)==null
                && !grid.getBlockTicks().hasScheduledTick(at,state.getBlock())
                && !grid.getBlockTicks().willTickThisTick(at,state.getBlock());
    }

    private static final class Output extends ItemEntity {
        private boolean committed;
        Output(ServerLevel world,Vec3 at,ItemStack stack) {
            super(world,at.x,at.y,at.z,stack,0,0,0);
            setNeverPickUp();
        }
        @Override public boolean shouldBeSaved() { return committed && super.shouldBeSaved(); }
    }
}
