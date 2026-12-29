package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Isolated integrated-server probe. Exactly one initial drop per explicit command.
 * Subsequent movement is entirely ordinary simulation and recorded user input. */
@EventBusSubscriber(modid="witherstorm",value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfFloorLanding {
    private static volatile UUID player,item;
    private static volatile long start;
    private static final BlockPos JAW=new BlockPos(2,-579,993);
    private static final BlockPos ARM=new BlockPos(-949,-334,245);
    private static volatile BlockPos mark=JAW;

    private static Vec3 top(StormSupport s,BlockPos mark) {
        return s.corner(mark,2).lerp(s.corner(mark,7),.5);
    }

    static boolean allowed(CommandSourceStack src) {
        return src.hasPermission(2) && src.getPlayer()!=null
                && src.getServer() instanceof IntegratedServer host
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile()) && !host.isPublished()
                && host.getWorldData().getLevelName().startsWith("Showcase-")
                && src.getLevel()==host.overworld();
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("stormfoot")
                .requires(PerfFloorLanding::allowed)
                .executes(ctx->place(ctx.getSource(),JAW))
                .then(Commands.literal("arm").executes(ctx->place(ctx.getSource(),ARM))));
    }

    private static int place(CommandSourceStack src,BlockPos goal) {
        var level=src.getLevel();
        var p=src.getPlayer();
        var s=StormSupport.at(level,p.position());
        mark=goal;
        if (s==null || s.frame().action()==null || s.state(mark)<=0 || s.state(mark.above())!=0
                || s.state(mark.west(2))<=0 || s.state(mark.west(2).above())!=0)
            throw new IllegalStateException("Missing real floor");
        var pos=top(s,mark).add(0,.70,0);
        var other=top(s,mark.west(2)).add(0,.60,0);
        var drop=new ItemEntity(level,other.x,other.y,other.z,new ItemStack(Items.STONE,5));
        drop.setDeltaMovement(Vec3.ZERO);
        drop.setPickUpDelay(1800);
        if (!level.addFreshEntity(drop)) return 0;
        start=level.getGameTime();
        item=drop.getUUID();
        player=p.getUUID();
        p.getAbilities().flying=false;
        p.onUpdateAbilities();
        p.connection.teleport(pos.x,pos.y,pos.z,180,51);
        LogUtils.getLogger().info("FOOT_BEGIN t={} pose={} mark={} pos={} depth={} item={}",
                start,s.tick(),mark.toShortString(),pos,s.revision(),other);
        return 1;
    }

    @SubscribeEvent public static void after(EntityTickEvent.Post event) {
        var e=event.getEntity();
        if (player==null) return;
        var level=e.level();
        boolean acting=e.getUUID().equals(player);
        if (!acting && (level.isClientSide || !e.getUUID().equals(item))) return;
        long age=level.getGameTime()-start;
        if (age<0 || age>300) return;
        var s=StormSupport.at(level,e.position());
        String label=!acting?"item":level.isClientSide?"client":"server";
        LogUtils.getLogger().info("FOOT actor={} age={} pose={} pos={} ground={} speedY={} mark={} count={}",
                label,age,s==null?-1:s.tick(),e.position(),e.onGround(),e.getDeltaMovement().y,
                s==null || s.state(mark)<=0?null:top(s,mark),e instanceof ItemEntity itemActor?itemActor.getItem().getCount():0);
    }

    private PerfFloorLanding() {}
}
