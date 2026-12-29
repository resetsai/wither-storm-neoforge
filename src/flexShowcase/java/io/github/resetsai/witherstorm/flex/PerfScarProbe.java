package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Compare the near-field replicas on their own threads. Never touches a saved chunk. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfScarProbe {
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase")) return;
        event.getDispatcher().register(Commands.literal("stormsense")
                .requires(src->src.hasPermission(2) && src.getPlayer()!=null
                        && src.getServer() instanceof IntegratedServer host && src.getLevel()==host.overworld()
                        && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
                        && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .executes(ctx->{
                    var level=ctx.getSource().getLevel();
                    long sample=level.getGameTime();
                    inspect(level,sample,"server",ctx.getSource().getPlayer().position());
                    Minecraft.getInstance().execute(()->{
                        var mc=Minecraft.getInstance();
                        if (mc.player!=null) inspect(mc.level,sample,"client",mc.player.position());
                    });
                    return 1;
                }));
    }

    private static void inspect(Level level,long sample,String side,net.minecraft.world.phys.Vec3 at) {
        var scene=StormSupport.at(level,at);
        if (scene==null) {
            LogUtils.getLogger().info("STORM_SENSE sample={} side={} unavailable",sample,side);
            return;
        }
        int count=0,hash=1;
        for (var p:BlockPos.betweenClosed(scene.min(),scene.max())) {
            int value=scene.state(p);
            if (value>0) count++;
            hash=31*hash+value;
        }
        var front=new BlockPos(2,-582,998);
        var deck=new BlockPos(2,-579,996);
        var lip=new BlockPos(2,-579,992);
        LogUtils.getLogger().info("STORM_SENSE sample={} side={} stage={} t={} revision={} solid={} hash={} front={} deck={} lip={}",
                sample,side,scene.id(),scene.tick(),scene.revision(),count,hash,scene.state(front),scene.state(deck),
                scene.state(lip)>0?scene.corner(lip,2):null);
    }
}
