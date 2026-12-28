package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Free items still move in ItemEntity.tick. Account only for the surface's subsequent motion. */
final class DeckItems {
    // Vanilla Entity.move discards a movement shorter than sqrt(1e-7).
    private static final double CONTACT = .0005;
    private static final double MAX_RISE = .23;

    static void move(ServerLevel world, ProjectedGrid previous, ProjectedGrid accepted, Grip grip) {
        if (previous == null || previous == accepted) return;
        var area = previous.bounds.minmax(accepted.bounds).inflate(CONTACT);
        var cargo = grip.cargo();
        var before = new SurfaceMotion(previous);
        var after = new SurfaceMotion(accepted);
        for (var item : world.getEntitiesOfClass(ItemEntity.class, area)) {
            if (item.getType() != EntityType.ITEM || !item.isAlive() || item.getItem().isEmpty()
                    || item.noPhysics || item.isPassenger() || item.isVehicle() || item.isNoGravity()
                    || item.isInWater() || item.isInLava() || !world.isPositionEntityTicking(item.blockPosition())) continue;
            if (cargo != null && item.getUUID().equals(cargo.id())) continue;
            var box = item.getBoundingBox();
            var speed = item.getDeltaMovement();
            // Same horizontal threshold as the vanilla grounded-item sleep optimization.
            if (item.onGround() && speed.y <= 0 && speed.horizontalDistanceSqr() <= 1e-5) {
                var contact = before.support(box, CONTACT, CONTACT);
                if (contact != null) {
                    if (accepted.cells.getBlockState(contact.cell()).isAir()) {
                        if (after.support(box, CONTACT, CONTACT) == null) item.setOnGround(false);
                    } else {
                        var delta = SurfaceMotion.carry(previous, accepted, box);
                        if (delta.lengthSqr() > 1e-14 && transport(world, item, box, delta, after)) continue;
                    }
                }
            }

            // A rising plate can cross the gap after the item has already finished its fall step.
            // Resolve just that overlap, never add a second horizontal step to an airborne throw.
            var contact = after.support(box, 0, MAX_RISE);
            if (contact == null || contact.point().y <= box.minY + 1e-7
                    || previous.cells.getBlockState(contact.cell()).isAir()
                    || previous.map.project(contact.local()).y > box.minY + CONTACT) continue;
            var lift = new Vec3(0, contact.point().y - box.minY, 0);
            if (transport(world, item, box, lift, after) && speed.y <= 0) {
                item.setDeltaMovement(speed.x, 0, speed.z);
                item.setOnGround(true);
                item.resetFallDistance();
            }
        }
    }

    private static boolean transport(ServerLevel world, ItemEntity item, AABB box, Vec3 wanted, SurfaceMotion after) {
        var sweep = box.expandTowards(wanted);
        if (!world.getWorldBorder().isWithinBounds(sweep)
                || !world.isPositionEntityTicking(BlockPos.containing(item.position().add(wanted)))) return false;
        var step = Entity.collideBoundingBox(item, wanted, box, world, world.getEntityCollisions(item, sweep));
        var end = box.move(step);
        if (after.intersects(end.deflate(CONTACT)) || after.support(end, CONTACT, CONTACT) == null
                || !world.noCollision(item, end.deflate(1e-6))) return false;
        item.setPos(item.position().add(step));
        item.hasImpulse = true;
        return true;
    }

    private DeckItems() {}
}
