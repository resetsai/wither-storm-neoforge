package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
    static final int TIMEOUT = 100; // Client lease. Renew only while this server still has a pending contact.
    static final int MAX_WAIT = 400; // Main-world activation first, then up to 300 ticks for GridLease.
    private static final String KEY = "witherstorm:footing";
    private final Map<ServerPlayer,Pending> waiting = new HashMap<>();
    private record Pending(Footing support,int start) {}

    boolean waiting(ServerPlayer p) { return waiting.containsKey(p); }

    private static boolean eligible(ServerPlayer p) {
        return p.serverLevel().dimension() == Level.OVERWORLD && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && !p.isPassenger() && !p.getAbilities().flying && !p.isFallFlying() && !p.isSleeping();
    }

    @SubscribeEvent
    public static void remember(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var rig = eligible(p) ? FlexRig.find(p.serverLevel()) : null;
        var data = p.getPersistentData();
        if (rig != null && rig.landings.waiting(p)) return;
        if (rig != null && rig.active() && p.fallDistance < .5 && p.getDeltaMovement().y <= .05) {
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
        if (rig != null) rig.landings.begin(rig,p);
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) p.getPersistentData().remove(KEY);
    }

    void begin(FlexRig rig,ServerPlayer p) {
        if (!eligible(p) || waiting(p)) return;
        var support = Footing.read(p.getPersistentData().getCompound(KEY),rig.id(),p.position());
        if (support == null || !rig.contains(support.cell())) return;
        if (!rig.canRestore()) {
            failed(p);
            return;
        }
        waiting.put(p,new Pending(support,p.getServer().getTickCount()));
        PacketDistributor.sendToPlayer(p,new LandingPacket(true));
        LogUtils.getLogger().info("FLEX_LANDING_WAIT id={} local={} feet={}",rig.id(),support.cell().toShortString(),p.position());
    }

    private static void failed(ServerPlayer p) {
        p.getPersistentData().remove(KEY);
        p.sendSystemMessage(Component.literal("未能恢复原落脚点，已恢复正常移动，请注意脚下。"));
    }

    // Called after the baseline packet is sent. Never use an expired or occupied contact.
    void update(FlexRig rig) {
        waiting.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            var pending = entry.getValue();
            if (p.isRemoved() || p.hasDisconnected() || p.level().dimension() != Level.OVERWORLD) return true;
            int age = p.getServer().getTickCount()-pending.start;
            var old = pending.support;
            boolean valid = eligible(p) && rig.canRestore() && age < MAX_WAIT && p.getPersistentData().contains(KEY)
                    && rig.id().equals(old.rig()) && p.position().distanceToSqr(old.saved()) <= .3*.3;
            if (valid && !rig.active()) {
                if (age > 0 && age % 20 == 0) PacketDistributor.sendToPlayer(p,new LandingPacket(true));
                if (age == TIMEOUT) p.displayClientMessage(Component.literal("正在等待脚下的结构加载…"),true);
                return false;
            }
            Vec3 target = valid ? old.landing(rig.projected(),p.getBoundingBox()) : null;
            var level = p.serverLevel();
            if (target != null) {
                var path = p.getBoundingBox().expandTowards(target.subtract(p.position()));
                if (target.distanceToSqr(old.saved()) > .5*.5 || target.distanceToSqr(p.position()) > .5*.5
                        || !level.isPositionEntityTicking(BlockPos.containing(target)) || !level.getWorldBorder().isWithinBounds(path)
                        || !level.noCollision(p,path.deflate(1e-5))) target = null;
            }
            if (target != null) {
                p.connection.teleport(target.x,target.y,target.z,p.getYRot(),p.getXRot());
                p.setDeltaMovement(Vec3.ZERO);
                p.fallDistance = 0;
            } else if (eligible(p)) failed(p);
            PacketDistributor.sendToPlayer(p,new LandingPacket(false));
            LogUtils.getLogger().info("FLEX_LANDING_END id={} waited={} target={}",rig.id(),age,target);
            return true;
        });
    }
}
