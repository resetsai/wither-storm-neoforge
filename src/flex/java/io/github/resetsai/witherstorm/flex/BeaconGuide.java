package io.github.resetsai.witherstorm.flex;

import java.util.Locale;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

/** Temporary, bounded steering input. Never owns an entity, an inventory or a persistent target. */
final class BeaconGuide {
    static final TagKey<Item> SIGNAL = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath("witherstorm","guide_items"));
    private static final double REACH = 48, GAP = 6;
    private static final int TIMEOUT = 1200;
    private int ticks;
    private double remaining;
    private String mode;

    boolean active() { return ticks > 0; }

    void start() {
        ticks = TIMEOUT;
        remaining = TravelPlan.RANGE;
        mode = "等待信物";
    }

    void stop() { ticks = 0; }

    String status() {
        return active() ? String.format(Locale.ROOT," · 信物引导 %s · 余 %.2f 格 / %.1f 秒",mode,remaining,ticks/20.) : "";
    }

    private Vec3 hold(String reason) {
        mode = reason;
        return Vec3.ZERO;
    }

    Vec3 steer(ServerLevel world, ProjectedGrid scene) {
        if (!active()) return Vec3.ZERO;
        if (--ticks == 0) return hold("已超时");
        var tip = scene.map.project(44,1,3);
        ServerPlayer target = null;
        for (var player : world.players()) {
            if (player.serverLevel() != world || !player.isAlive() || player.isSpectator()
                    || player.hasDisconnected() || !player.isHolding(s -> s.is(SIGNAL))
                    || player.position().distanceToSqr(tip) > REACH*REACH) continue;
            if (target != null) return hold("多人持有");
            target = player;
        }
        if (target == null) return hold("无近处持有者");
        var body = target.getBoundingBox().inflate(.12);
        // Reject riders as well as guides standing in a doorway or a hollow. No chasing one's own deck.
        if (scene.bounds.intersects(body)) {
            for (var part : scene.parts) if (part.bounds().intersects(body)) return hold("持有者贴近结构");
        }
        var delta = target.position().subtract(tip);
        double length = delta.length();
        if (!(length > GAP)) return hold("已接近");
        mode = "跟随中";
        return delta.scale(Math.min(length - GAP, remaining)/length);
    }

    void accept(double distance) {
        remaining -= distance;
        if (remaining <= 1e-6) stop();
    }
}
