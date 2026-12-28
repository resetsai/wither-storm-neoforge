package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.showcase.ShowcaseDirector;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Test-only camera steering and read-only server audit. Input still uses the normal client key mappings. */
@EventBusSubscriber(modid="witherstorm", value=Dist.CLIENT)
public final class RouteHarness {
    private static int checked;

    @SubscribeEvent
    public static void sample(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (!Boolean.getBoolean("witherstorm.showcase") || server == null || server.isPublished()
                || !server.getWorldData().getLevelName().startsWith("Showcase-") || mc.level == null || mc.player == null) return;
        var view = Replica.get(mc.level);
        if (ShowcaseDirector.tracked != null && view != null && mc.screen == null) {
            var delta = view.grid.map.project(ShowcaseDirector.tracked).subtract(mc.player.getEyePosition());
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
            mc.player.setYHeadRot(mc.player.getYRot());
            mc.player.setXRot((float)Math.toDegrees(-Math.atan2(delta.y,delta.horizontalDistance())));
        }
        if (checked == ShowcaseDirector.audit) return;
        int n = checked = ShowcaseDirector.audit;
        var id = mc.player.getUUID();
        server.execute(() -> {
            var p = server.getPlayerList().getPlayer(id);
            var rig = FlexRig.find(server.overworld());
            var grid = server.getLevel(Workshop.KEY);
            if (p == null || grid == null || rig == null || !rig.active()) {
                LogUtils.getLogger().warn("FLEX_AUDIT unavailable step={}",n);
                return;
            }
            int cargo = 0, chest = 0, wall = 0;
            for (int i = 3; i <= 8; i++) {
                if (grid.getBlockEntity(rig.origin().offset(i,1,4)) instanceof Container c) {
                    cargo += c.countItem(Items.DIAMOND);
                    if (i == 8) chest = c.countItem(Items.DIAMOND);
                }
            }
            for (int i = 1; i <= 2; i++) {
                if (grid.getBlockState(rig.origin().offset(9,i,2)).is(Blocks.DEEPSLATE_BRICKS)) wall++;
            }
            var hit = Aim.pick(p,rig.projected());
            LogUtils.getLogger().info("FLEX_AUDIT step={} id={} v={} angle={} player={} feet={} ground={} wall={} "
                            +"cargo={} chest={} diamonds={} bricks={} menu={} aim={}",n,rig.id(),rig.version(),
                    rig.pose().yaw(),p.getGameProfile().getName(),p.position(),p.onGround(),wall,cargo,chest,
                    p.getInventory().countItem(Items.DIAMOND),p.getInventory().countItem(Items.DEEPSLATE_BRICKS),
                    p.containerMenu instanceof ChestMenu,hit == null ? "miss" : hit.pos().toShortString());
        });
    }
}
