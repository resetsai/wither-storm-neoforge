package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/** One optionally armed direct hit. No explosion, no owner proxy, no homing. */
@EventBusSubscriber(modid="witherstorm")
record StormMark(LivingEntity subject,BlockPos center,UUID identity) {
    StormMark(LivingEntity subject,BlockPos center) {
        this(subject,center.immutable(),subject.getUUID());
    }

    boolean allowed(ServerLevel world,ServerPlayer pilot,UUID stage,BlockPos aim) {
        double radius=StormStage.huntRange(world);
        if (!(radius>0 && radius<=24 && pilot.distanceToSqr(Vec3.atCenterOf(center))<=96*96)
                || new net.minecraft.world.phys.AABB(aim).distanceToSqr(Vec3.atCenterOf(center))>radius*radius
                || !identity.equals(subject.getUUID()) || subject==pilot || !subject.isAlive()
                || subject instanceof Player && !world.getServer().isPvpAllowed()
                || !TendrilTrace.loaded(world,center) || !TendrilTrace.loaded(world,aim)
                || !StormHunt.eligible(world,center,subject)
                || StormStage.protectedByBond(world,stage,subject)) return false;
        BlockPos at=BlockPos.containing(subject.getBoundingBox().getCenter());
        return TendrilTrace.loaded(world,at) && world.mayInteract(pilot,at)
                && StormStage.permittedTarget(world,stage,at);
    }

    private boolean atSite(ServerLevel world,EntityHitResult hit) {
        double radius=StormStage.huntRange(world);
        return hit.getLocation().distanceToSqr(Vec3.atCenterOf(center))<=radius*radius
                && TendrilTrace.loaded(world,BlockPos.containing(hit.getLocation()));
    }

    String hit(ServerLevel world,EntityHitResult hit,Vec3 velocity,BooleanSupplier still) {
        if (hit.getEntity()!=subject || !atSite(world,hit) || !still.getAsBoolean()) return "blocked";
        // Context only. Never spawned. Never use the operator, a bonded player or
        // a targeting delegate as owner, direct entity or causing entity.
        var projectile=new WitherSkull(EntityType.WITHER_SKULL,world);
        projectile.setPos(hit.getLocation());
        projectile.setDeltaMovement(velocity);
        if (EventHooks.onProjectileImpact(projectile,hit)) return "cancelled";
        var source=new Strike(world,projectile,identity,()->!projectile.isRemoved() && projectile.getOwner()==null
                && !projectile.isAddedToLevel() && atSite(world,hit) && still.getAsBoolean());
        try {
            if (!source.current(subject)) return "invalidated";
            return subject.hurt(source,2f)?"marked":"resisted";
        } finally {
            source.check=null;
        }
    }

    /** Source-local guard. Release the stage, pilot and target as soon as the
     * damage call returns, even if a combat tracker retains the damage source. */
    private static final class Strike extends DamageSource {
        private BooleanSupplier check;
        private final UUID target;
        private boolean admitted;

        Strike(ServerLevel world,WitherSkull projectile,UUID id,BooleanSupplier check) {
            super(world.damageSources().mobProjectile(projectile,null).typeHolder(),projectile,null);
            target=id;
            this.check=check;
        }
        boolean current(LivingEntity e) {
            return check!=null && target.equals(e.getUUID()) && check.getAsBoolean();
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void incoming(LivingIncomingDamageEvent event) {
        if (event.getSource() instanceof Strike strike) {
            if (strike.admitted || !strike.current(event.getEntity())) event.setCanceled(true);
            strike.admitted=true;
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void pre(LivingDamageEvent.Pre event) {
        if (event.getSource() instanceof Strike s && !s.current(event.getEntity())) event.setNewDamage(0);
    }
}
