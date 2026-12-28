package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Development only, only runs on a locally created showcase world. */
@EventBusSubscriber(modid = "witherstorm")
public final class WorkshopProof {
    private static FlexProbe proof;
    private static MinecraftServer active;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase")) return;
        var cmd = Commands.literal("flexverify").requires(s -> s.hasPermission(2));
        for (String mode : new String[]{"start", "restore"}) {
            cmd.then(Commands.literal(mode).executes(c -> {
                var server = c.getSource().getServer();
                if (server.isDedicatedServer() || !server.getWorldData().getLevelName().startsWith("Showcase-")
                        || proof != null) return 0;
                var world = server.overworld();
                var grid = server.getLevel(Workshop.KEY);
                var rig = FlexRig.find(world);
                if (grid == null || rig == null) {
                    LogUtils.getLogger().error("FLEX_PROOF_ERROR missing registry or workshop");
                    return 0;
                }
                proof = new FlexProbe(world, grid, rig, mode.equals("restore"));
                active = server;
                return 1;
            }));
        }
        event.getDispatcher().register(cmd);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if (event.getServer() != active || proof == null) return;
        try {
            if (proof.advance(FlexRig.find(active.overworld()))) reset();
        } catch (RuntimeException e) {
            LogUtils.getLogger().error("FLEX_PROOF_ERROR", e);
            reset();
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        if (active == event.getServer()) reset();
    }

    private static void reset() {
        active = null;
        proof = null;
    }
}
