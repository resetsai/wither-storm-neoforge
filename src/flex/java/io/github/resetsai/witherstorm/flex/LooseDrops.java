package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.MinecartHopper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;

/** Project ordinary, settled drops left by vanilla block updates after storage machines have ticked. */
public final class LooseDrops {
    /** A protection hook for the proposed transfer, before either level is changed. */
    public static final class Offer extends Event implements ICancellableEvent {
        public final UUID structure, item;
        public final ServerPlayer observer;
        public final ServerLevel storage;
        public final BlockPos address;
        public final Vec3 destination;

        private Offer(VolumeAccess ctx, ItemEntity source, Vec3 point) {
            structure = ctx.rig().id();
            item = source.getUUID();
            observer = ctx.player();
            storage = ctx.grid();
            address = source.blockPosition();
            destination = point;
        }
    }

    static void tick(FlexRig rig, ServerLevel world, ServerLevel grid) {
        if (world.getGameTime() % 5 == 0) transfer(rig, world, grid, world.players());
    }

    static int transfer(FlexRig rig, ServerLevel world, ServerLevel grid, List<ServerPlayer> observers) {
        if (grid == null || grid == world || grid.noSave || world.noSave || !rig.active() || observers.isEmpty()
                || !world.getServer().isSameThread() || world.getServer().overworld() != world) return 0;
        var area = AABB.encapsulatingFullBlocks(rig.origin().offset(Workshop.MIN),
                rig.origin().offset(Workshop.max(rig.arm())));
        int moved = 0;
        for (var item : grid.getEntitiesOfClass(ItemEntity.class, area)) {
            if (!eligible(item, area)) continue;
            var local = item.position().subtract(Vec3.atLowerCornerOf(rig.origin()));
            var point = rig.projected().map.project(local);
            ServerPlayer observer = null;
            double distance = Double.MAX_VALUE;
            for (var player : observers) {
                if (player.serverLevel() != world || !player.isAlive() || player.isRemoved() || player.isSpectator()
                        || player.hasDisconnected() || player.distanceToSqr(Vec3.atCenterOf(rig.anchor())) > 128 * 128) continue;
                double d = player.distanceToSqr(point);
                if (d < distance) {
                    observer = player;
                    distance = d;
                }
            }
            if (observer == null) continue;
            var ctx = new VolumeAccess(rig, world, grid, observer);
            try {
                if (offer(ctx, item, area, point)) moved++;
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("FLEX_LOOSE_ERROR rig={} item={}", rig.id(), item.getUUID(), ex);
            }
        }
        return moved;
    }

    private static boolean eligible(ItemEntity item, AABB area) {
        var box = item.getBoundingBox();
        return item.getClass() == ItemEntity.class && item.isAlive() && !item.getItem().isEmpty()
                && item.getAge() >= 12 && item.getAge() < item.lifespan && !item.hasPickUpDelay()
                && item.onGround() && item.getDeltaMovement().horizontalDistanceSqr() <= 1e-5
                && !item.noPhysics && !item.isPassenger() && !item.isVehicle() && !item.isNoGravity()
                && !item.isInWater() && !item.isInLava() && !item.isOnFire() && !item.isInvulnerable()
                && item.getTarget() == null && !item.hasCustomName() && item.getTags().isEmpty()
                && !item.hasAttachments() && item.getPersistentData().isEmpty()
                && area.minX <= box.minX && area.minY <= box.minY && area.minZ <= box.minZ
                && area.maxX >= box.maxX && area.maxY >= box.maxY && area.maxZ >= box.maxZ;
    }

    private static boolean reserved(ServerLevel grid, AABB box) {
        // A locked, full or cooling-down hopper still owns its intake. Never read or empty its slots.
        var low = BlockPos.containing(box.minX, box.minY - 2, box.minZ);
        var high = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        for (var p : BlockPos.betweenClosed(low, high)) {
            if (!grid.isPositionEntityTicking(p)) return true;
            if (grid.getBlockState(p).is(Blocks.HOPPER) && Hopper.SUCK_AABB.move(p).intersects(box)) return true;
        }
        return !grid.getEntitiesOfClass(MinecartHopper.class, box.inflate(1, 2, 1)).isEmpty();
    }

    private static boolean loaded(ServerLevel world, AABB box) {
        if (!world.getWorldBorder().isWithinBounds(box)) return false;
        var low = BlockPos.containing(box.minX, box.minY, box.minZ);
        var high = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        for (var p : BlockPos.betweenClosed(low, high))
            if (!world.isInWorldBounds(p) || !world.isPositionEntityTicking(p)) return false;
        return true;
    }

    private static boolean offer(VolumeAccess ctx, ItemEntity source, AABB area, Vec3 point) {
        var grid = ctx.grid();
        var world = ctx.world();
        var view = ctx.rig().projected();
        var start = source.position();
        var local = source.blockPosition().subtract(ctx.rig().origin());
        var stack = source.getItem();
        var box = source.getBoundingBox();
        if (!ctx.live() || !loaded(grid, box) || reserved(grid, box)
                || !grid.noCollision(source, box.deflate(1e-5))) return false;
        var info = new CompoundTag();
        source.addAdditionalSaveData(info);
        if (info.hasUUID("Thrower") || info.getShort("Health") != 5) return false;

        // A horizontal item box may touch a pitched deck at its highest corner.
        var target = box.move(point.subtract(start));
        var surface = new SurfaceMotion(view);
        var contact = surface.support(target, .001, .2);
        if (contact == null || Math.abs(contact.local().y + ctx.rig().origin().getY() - start.y) > .001) return false;
        double correction = contact.point().y - target.minY;
        var end = target.move(0, correction, 0);
        var feet = point.add(0, correction, 0);
        if (!loaded(world, end) || surface.intersects(end.deflate(.0005)) || !world.noCollision(null, end)
                || world.getEntity(source.getUUID()) != null || !ctx.permits(local, VolumeActionEvent.Operation.USE)) return false;
        var visible = BlockPos.containing(feet);
        if (!world.mayInteract(ctx.player(), visible)
                || ctx.player().blockActionRestricted(world, visible, ctx.player().gameMode.getGameModeForPlayer())
                || NeoForge.EVENT_BUS.post(new Offer(ctx, source, feet)).isCanceled()
                || !CommonHooks.onTravelToDimension(source, world.dimension())) return false;
        // Recheck identity, support and both endpoints after cancellable hooks.
        if (!ctx.live() || view != ctx.rig().projected() || !eligible(source, area)
                || grid.getEntity(source.getUUID()) != source || !source.position().equals(start) || source.getItem() != stack
                || !loaded(grid, box) || !loaded(world, end) || reserved(grid, box) || world.getEntity(source.getUUID()) != null
                || !grid.noCollision(source, box.deflate(1e-5)) || !world.noCollision(null, end)
                || grid.getBlockState(ctx.address(contact.cell())) != view.cells.getBlockState(contact.cell())) return false;
        return move(ctx, source, feet);
    }

    /** Vanilla changeDimension removes the source before the target join hook can reject it.
     * Keep the original entity registered and give exactly one entity the stack at any time. */
    private static boolean move(VolumeAccess ctx, ItemEntity source, Vec3 feet) {
        var target = new ItemEntity(EntityType.ITEM, ctx.world());
        var id = source.getUUID();
        target.setUUID(id);
        target.setPos(feet);
        target.lifespan = source.lifespan - source.getAge();
        var stack = source.getItem();
        boolean accepted = false;
        try {
            source.setItem(ItemStack.EMPTY);
            target.setItem(stack);
            accepted = ctx.world().addFreshEntity(target) && ctx.world().getEntity(id) == target
                    && target.isAlive() && target.getItem() == stack && target.position().equals(feet);
            if (!accepted) return false;
        } finally {
            if (!accepted) {
                target.setItem(ItemStack.EMPTY);
                source.setItem(stack);
                if (target.isAddedToLevel()) target.discard();
            }
        }
        source.remove(Entity.RemovalReason.CHANGED_DIMENSION);
        target.setOnGround(true);
        LogUtils.getLogger().debug("FLEX_LOOSE rig={} item={} count={} destination={}",
                ctx.rig().id(), id, stack.getCount(), feet);
        return true;
    }

    private LooseDrops() {}
}
