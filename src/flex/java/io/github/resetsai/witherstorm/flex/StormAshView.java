package io.github.resetsai.witherstorm.flex;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Vector3f;

/** Ambient client-only ash drift near an active stage. Never alters sky, fog, weather, or light. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class StormAshView {
    private static final int MAX_PER_TICK = 4;
    private static final double MAX_DISTANCE = 288.0;
    private static final double FULL_SCALE_DISTANCE = 2800.0;
    private static final DustParticleOptions CHAR_DUST =
            new DustParticleOptions(new Vector3f(0.20f, 0.16f, 0.24f), 1.35f);
    private static final DustParticleOptions EMBER_DUST =
            new DustParticleOptions(new Vector3f(0.46f, 0.22f, 0.52f), 0.95f);

    private static long lastGameTime = Long.MIN_VALUE;

    private StormAshView() {}

    static void clear() {
        lastGameTime = Long.MIN_VALUE;
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clear();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (Boolean.getBoolean("witherstorm.noAsh")) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused() || mc.level == null) return;
        ParticleStatus status = mc.options.particles().get();
        if (status == ParticleStatus.MINIMAL) return;

        ClientLevel world = mc.level;
        if (world.dimension() != Level.OVERWORLD) return;
        if (StormView.activeLevel() != world) return;
        StormPacket state = StormView.activePacket();
        if (state == null) return;
        if (state.mode() != StormPacket.Mode.LIVE && state.mode() != StormPacket.Mode.DEMO) return;

        long gameTime = world.getGameTime();
        if (gameTime == lastGameTime) return;
        lastGameTime = gameTime;

        Entity viewer = mc.getCameraEntity();
        if (viewer == null) viewer = mc.player;
        if (viewer == null) return;

        BlockPos origin = state.origin();
        double ox = origin.getX() + 0.5;
        double oy = origin.getY() + 0.5;
        double oz = origin.getZ() + 0.5;
        double dx = viewer.getX() - ox;
        double dy = viewer.getY() - oy;
        double dz = viewer.getZ() - oz;
        double maxDist = Math.max(MAX_DISTANCE, FULL_SCALE_DISTANCE / Math.max(1, state.divisor()));
        if (dx * dx + dy * dy + dz * dz > maxDist * maxDist) return;

        int budget = status == ParticleStatus.ALL ? MAX_PER_TICK : MAX_PER_TICK / 2;
        RandomSource rng = world.getRandom();
        double vxBase = viewer.getX();
        double vyBase = viewer.getY();
        double vzBase = viewer.getZ();

        for (int i = 0; i < budget; i++) {
            double px = vxBase + (rng.nextDouble() - 0.5) * 48.0;
            double py = vyBase + 2.0 + rng.nextDouble() * 20.0;
            double pz = vzBase + (rng.nextDouble() - 0.5) * 48.0;
            double vx = (rng.nextDouble() - 0.5) * 0.02;
            double vy = -0.02 - rng.nextDouble() * 0.015;
            double vz = (rng.nextDouble() - 0.5) * 0.02;

            int roll = rng.nextInt(4);
            if (roll < 2) {
                world.addParticle(ParticleTypes.ASH, px, py, pz, vx, vy, vz);
            } else if (roll == 2) {
                world.addParticle(CHAR_DUST, px, py, pz, vx, vy, vz);
            } else {
                world.addParticle(EMBER_DUST, px, py, pz, vx, vy, vz);
            }
        }
    }
}
