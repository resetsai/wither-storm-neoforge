package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/** Test-only. Cancel a single event and count physical inventory without exposing NBT. */
@EventBusSubscriber(modid="witherstorm",value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfNativeCheck {
    private static final BlockPos MARK=new BlockPos(-949,-333,245);
    private static ServerPlayer veto;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("stormnative").requires(PerfFloorLanding::allowed);
        root.then(Commands.literal("cancel").executes(ctx->{
            veto=ctx.getSource().getPlayer();
            return 1;
        }));
        root.then(Commands.literal("status").executes(ctx->{
            var server=ctx.getSource().getServer();
            var actor=ctx.getSource().getPlayer();
            var level=server.getLevel(StormGenerator.KEY);
            if(level==null) return 0;
            var chunk=level.getChunkSource().getChunkNow(MARK.getX()>>4,MARK.getZ()>>4);
            var box=chunk==null?null:chunk.getBlockEntities().get(MARK);
            int items=box instanceof RandomizableContainerBlockEntity b && b.getLootTable()==null?b.countItem(Items.COBBLESTONE):-1;
            var sample=StormSupport.at(actor.serverLevel(),actor.position());
            LogUtils.getLogger().info("STORM_STORE t={} held={} loaded={} air={} menu={} stored={} inventory={} "
                    +"cursor={} revision={} veto={} state={}",server.overworld().getGameTime(),actor.getMainHandItem(),
                    chunk!=null,chunk!=null && chunk.getBlockState(MARK).isAir(),
                    actor.containerMenu instanceof ChestMenu,items,actor.getInventory().countItem(Items.COBBLESTONE),
                    actor.containerMenu.getCarried().getCount(),sample==null?-1:sample.revision(),veto!=null,chunk!=null?chunk.getBlockState(MARK):null);
            return 1;
        }));
        event.getDispatcher().register(root);
    }

    @SubscribeEvent public static void cancel(BlockEvent.EntityPlaceEvent e) {
        if (veto==null || e.getEntity()!=veto || !e.getPos().equals(MARK)
                || e.getLevel()!=veto.getServer().getLevel(StormGenerator.KEY)) return;
        e.setCanceled(true);
        veto=null;
        LogUtils.getLogger().info("STORM_STORE_VETO pos={}",MARK.toShortString());
    }

    @SubscribeEvent public static void stop(ServerStoppedEvent event) { veto=null; }
    private PerfNativeCheck() {}
}
