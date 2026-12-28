package io.github.resetsai.witherstorm;

import com.mojang.logging.LogUtils;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(WitherStorm.MOD_ID)
public final class WitherStorm {
    public static final String MOD_ID = "witherstorm";
    private static final DeferredRegister<EntityType<?>> TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, MOD_ID);
    public static final DeferredHolder<EntityType<?>, EntityType<TendrilEntity>> TENDRIL =
        TYPES.register("tendril", () -> EntityType.Builder.<TendrilEntity>of(TendrilEntity::new, MobCategory.MISC)
            .sized(0.1f, 0.1f).fireImmune().clientTrackingRange(16).updateInterval(10).build(MOD_ID + ":tendril"));
    private static final Map<ServerPlayer, Long> NEXT_ATTACK = new WeakHashMap<>();

    public WitherStorm(IEventBus bus) {
        TYPES.register(bus);
        bus.addListener(WitherStorm::payloads);
        NeoForge.EVENT_BUS.addListener(TendrilCommands::register);
        LogUtils.getLogger().info("Wither Storm initialized");
    }

    private record Attack(int id) implements CustomPacketPayload {
        static final Type<Attack> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MOD_ID, "attack_tendril"));

        @Override
        public Type<Attack> type() {
            return TYPE;
        }
    }

    public static void attack(TendrilEntity entity) {
        PacketDistributor.sendToServer(new Attack(entity.getId()));
    }

    private static void payloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(Attack.TYPE, ByteBufCodecs.VAR_INT.map(Attack::new, Attack::id),
            (message, context) -> {
                if (context.player() instanceof ServerPlayer player) handleAttack(player, message.id());
            });
    }

    private static void handleAttack(ServerPlayer player, int id) {
        if (player.isSpectator() || !player.isAlive()) return;
        var level = player.serverLevel();
        long tick = level.getGameTime();
        if (tick < NEXT_ATTACK.getOrDefault(player, 0L)) return;
        NEXT_ATTACK.put(player, tick + 4);
        if (!(level.getEntity(id) instanceof TendrilEntity target) || !target.isAlive()) return;
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        if (!target.getBoundingBoxForCulling().intersects(new AABB(eye, end).inflate(0.01))) return;
        var hit = visibleHit(player, target, end);
        if (hit == null) return;
        Vec3 point = target.position().add(hit.point());
        // Other tendrils are invisible to vanilla's entity selection.
        double distance = point.distanceToSqr(eye);
        for (var other : level.getEntitiesOfClass(TendrilEntity.class, new AABB(eye, point).inflate(56))) {
            if (other == target || !other.getBoundingBoxForCulling().intersects(new AABB(eye, point).inflate(0.01))) continue;
            var nearer = other.mesh(0).hit(eye.subtract(other.position()), point.subtract(other.position()));
            if (nearer != null && other.position().add(nearer.point()).distanceToSqr(eye) < distance) return;
        }
        if (target.cut(hit.cell())) player.resetAttackStrengthTicker();
    }

    static TendrilMesh.Hit visibleHit(ServerPlayer player, TendrilEntity target, Vec3 end) {
        Vec3 eye = player.getEyePosition();
        var level = player.serverLevel();
        Vec3 limit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player)).getLocation();
        var blocker = ProjectileUtil.getEntityHitResult(player, eye, limit, new AABB(eye, limit).inflate(1),
            e -> !e.isSpectator() && e.isPickable(), eye.distanceToSqr(limit));
        if (blocker != null) limit = blocker.getLocation();
        return target.mesh(0).hit(eye.subtract(target.position()), limit.subtract(target.position()));
    }
}
