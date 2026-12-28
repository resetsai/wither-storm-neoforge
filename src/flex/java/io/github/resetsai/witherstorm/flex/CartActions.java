package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;

/** Actions on real workshop carts. Vehicles never move to the observer's level. */
final class CartActions {
    static boolean supported(ItemStack held) {
        return held.is(Items.MINECART) || held.is(Items.CHEST_MINECART);
    }

    /** Called only after Interactions has validated the player's direct hit on the track. */
    static boolean place(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand) {
        var grid = ctx.grid();
        var user = ctx.player();
        var local = hit.pos();
        var at = ctx.address(local);
        var item = user.getItemInHand(hand);
        var rail = grid.getBlockState(at);
        if (!supported(item) || !item.isComponentsPatchEmpty() || !item.isItemEnabled(grid.enabledFeatures())
                || !RailPlacement.supported(rail.getBlock()) || !rail.getFluidState().isEmpty()
                || rail.getValue(((BaseRailBlock)rail.getBlock()).getShapeProperty()).isAscending()
                || !ctx.permits(local, VolumeActionEvent.Operation.PLACE) || !ctx.live()
                || grid.getBlockState(at) != rail || !rail.canSurvive(grid, at) || user.getItemInHand(hand) != item
                || item.isEmpty() || ctx.rig().projected().cells.getBlockState(local) != rail) return false;
        var area = AABB.encapsulatingFullBlocks(ctx.address(Workshop.MIN), ctx.address(Workshop.max(ctx.rig().arm())));
        if (grid.getEntitiesOfClass(AbstractMinecart.class, area).size() >= CartPacket.LIMIT) return false;
        var type = item.is(Items.CHEST_MINECART) ? AbstractMinecart.Type.CHEST : AbstractMinecart.Type.RIDEABLE;
        var cart = AbstractMinecart.createMinecart(grid, at.getX()+.5, at.getY()+.0625, at.getZ()+.5, type, item, user);
        var box = cart.getBoundingBox();
        var visible = ctx.rig().projected().bounds(local).deflate(1e-5);
        if (!grid.noCollision(cart, box) || !grid.getEntitiesOfClass(AbstractMinecart.class, box).isEmpty()
                || !ctx.world().noCollision(visible)
                || !ctx.world().getEntities((Entity)null, visible, e -> !e.isSpectator() && e.blocksBuilding).isEmpty()
                || !grid.addFreshEntity(cart)) return false;
        // A cancelled EntityJoinLevelEvent never consumes a player's item.
        var used = item.getItem();
        item.consume(1, user);
        user.awardStat(Stats.ITEM_USED.get(used));
        grid.gameEvent(GameEvent.ENTITY_PLACE, at, GameEvent.Context.of(user, rail));
        return true;
    }

    private static CartAim.Hit pick(VolumeAccess ctx, UUID tracking) {
        if (!ctx.live()) return null;
        var scene = ctx.rig().projected();
        var cars = CartBroadcast.capture(ctx.rig(), ctx.grid()).cars();
        return CartAim.pick(ctx.player(), scene, scene.map, cars, tracking);
    }

    static boolean blocks(VolumeAccess ctx) { return pick(ctx, null) != null; }

    private record Binding(VolumeAccess ctx, Object activation, AbstractMinecart cart) {
        boolean valid(Player player, VolumeActionEvent.Operation action) {
            var grid = ctx.grid();
            if (player != ctx.player() || !ctx.live() || activation != ctx.rig().activation() || !cart.isAlive()
                    || grid.getEntity(cart.getUUID()) != cart || cart.isVehicle() || cart.isPassenger()) return false;
            boolean keep = action == VolumeActionEvent.Operation.KEEP_OPEN;
            var hit = pick(ctx, keep ? cart.getUUID() : null);
            if (hit == null || !hit.car().id().equals(cart.getUUID())) return false;
            double range = Math.min(32, player.entityInteractionRange() + (keep ? 1 : 0));
            if (player.getEyePosition().distanceToSqr(hit.point()) > range * range) return false;
            var local = hit.car().rail();
            var position = cart.position();
            if (!keep && !ctx.permits(local, VolumeActionEvent.Operation.USE)) return false;
            if (!ctx.permits(local, action)) return false;
            return ctx.live() && activation == ctx.rig().activation() && cart.isAlive() && !cart.isPassenger()
                    && !cart.isVehicle() && grid.getEntity(cart.getUUID()) == cart && cart.position().equals(position)
                    && ctx.rig().projected().cells.getBlockState(local) == grid.getBlockState(ctx.address(local));
        }
    }

    static boolean interact(VolumeAccess ctx, CartIntent intent) {
        var user = ctx.player();
        var rig = ctx.rig();
        if (!ctx.live() || !rig.id().equals(intent.id()) || intent.version() <= 0 || intent.version() > rig.version()
                || rig.version() - intent.version() > 8 || rig.revision() != intent.revision()
                || !rig.projected().cells.current(ctx.grid(), rig.origin())
                || !(ctx.grid().getEntity(intent.vehicle()) instanceof AbstractMinecart cart)) return false;
        var binding = new Binding(ctx, rig.activation(), cart);
        if (intent.attack()) {
            if (!binding.valid(user, VolumeActionEvent.Operation.BREAK)) return false;
            // Keep vanilla cooldown, attack hooks, inventory discharge, game rules and vehicle drops.
            float before = cart.getDamage();
            user.attack(cart);
            return cart.isRemoved() || cart.getDamage() > before;
        }
        if (!(cart instanceof MinecartChest chest) || !binding.valid(user, VolumeActionEvent.Operation.OPEN)) return false;
        var result = user.openMenu(new SimpleMenuProvider((id, inventory, player) -> {
            if (!binding.valid(player, VolumeActionEvent.Operation.KEEP_OPEN)) return null;
            return new ChestMenu(MenuType.GENERIC_9x3, id, inventory, chest, 3) {
                @Override public boolean stillValid(Player p) {
                    return binding.valid(p, VolumeActionEvent.Operation.KEEP_OPEN);
                }
            };
        }, chest.getDisplayName()));
        if (result.isPresent()) ctx.grid().gameEvent(GameEvent.CONTAINER_OPEN, chest.position(), GameEvent.Context.of(user));
        return result.isPresent();
    }

    private CartActions() {}
}
