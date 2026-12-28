package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** A player returning to a moving deck must wait for real support, never for a guessed world-space floor. */
@EventBusSubscriber(modid = "witherstorm")
public final class Landings {
    static final int TIMEOUT = 100;
    private static final String KEY = "witherstorm:footing";
    private final Map<ServerPlayer,Pending> waiting = new HashMap<>();
    private record Pending(Footing support,int start) {}

    private static boolean eligible(ServerPlayer p) {
        return p.serverLevel().dimension() == Level.OVERWORLD && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && !p.isPassenger() && !p.getAbilities().flying && !p.isFallFlying() && !p.isSleeping();
    }

    @SubscribeEvent
    public static void remember(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var rig = eligible(p) ? FlexRig.find(p.serverLevel()) : null;
        var data = p.getPersistentData();
        if (rig != null && rig.landings.waiting.containsKey(p)) return;
        if (rig != null && rig.active() && p.getDeltaMovement().y <= .05) {
            var footing = Footing.capture(rig.id(),rig.projected(),p.position(),p.getBoundingBox());
            if (footing != null) {
                data.put(KEY,footing.save());
                return;
            }
        }
        data.remove(KEY);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !eligible(p)) return;
        var data = p.getPersistentData();
        if (!data.contains(KEY)) return;
        var rig = FlexRig.find(p.serverLevel());
        if (rig == null || !rig.canRestore()) return;
        var support = Footing.read(data.getCompound(KEY),rig.id(),p.position());
        if (support == null) return;
        rig.landings.waiting.put(p,new Pending(support,p.tickCount));
        PacketDistributor.sendToPlayer(p,new LandingPacket(true));
        LogUtils.getLogger().info("FLEX_LANDING_WAIT id={} local={} feet={}",rig.id(),support.cell().toShortString(),p.position());
    }

    // Called after the baseline packet is sent. Never use an expired or occupied contact.
    void update(FlexRig rig) {
        waiting.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            var pending = entry.getValue();
            if (p.isRemoved() || p.hasDisconnected()) return true;
            int age = p.tickCount-pending.start;
            var old = pending.support;
            boolean valid = eligible(p) && rig.canRestore() && age <= TIMEOUT && p.position().distanceToSqr(old.saved()) < 1;
            if (valid && !rig.active()) return false;
            Vec3 target = valid ? old.landing(rig.projected(),p.getBoundingBox()) : null;
            var level = p.serverLevel();
            if (target != null) {
                var body = p.getBoundingBox().move(target.subtract(p.position()));
                if (!level.isPositionEntityTicking(BlockPos.containing(target)) || !level.getWorldBorder().isWithinBounds(body)
                        || !level.noCollision(p,body.deflate(1e-5))) target = null;
            }
            if (target != null) {
                p.connection.teleport(target.x,target.y,target.z,p.getYRot(),p.getXRot());
                p.setDeltaMovement(Vec3.ZERO);
                p.fallDistance = 0;
            }
            PacketDistributor.sendToPlayer(p,new LandingPacket(false));
            LogUtils.getLogger().info("FLEX_LANDING_END id={} waited={} target={}",rig.id(),age,target);
            return true;
        });
    }
}
