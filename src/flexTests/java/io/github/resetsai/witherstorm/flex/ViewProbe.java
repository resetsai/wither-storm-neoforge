package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Optical regression for flex-view.txt. The camera may move independently of the test ray. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class ViewProbe {
    private static long last = -1;

    @SubscribeEvent
    public static void check(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("witherstorm.viewProbe")) return;
        var world = Minecraft.getInstance().level;
        if (world == null) return;
        var view = Replica.get(world);
        if (view == null || view.version == last) return;
        var grid = view.grid;
        var chest = new BlockPos(8,1,4);
        var seam = new BlockPos(3,0,3);
        var hit = grid.pick(grid.map.project(10,1.45,4.5),grid.map.project(8.5,1.45,4.5));
        if (hit == null || !hit.pos().equals(chest) || hit.face() != Direction.EAST
                || !grid.cells.getBlockState(chest).is(Blocks.CHEST)
                || hit.world().distanceTo(grid.map.project(hit.local())) > 1e-6
                || Block.shouldRenderFace(grid.cells.getBlockState(seam),grid.cells,seam,Direction.EAST,seam.east()))
            throw new IllegalStateException("Client view disagrees with source geometry at " + view.version);
        last = view.version;
        if (last % 10 == 0) LogUtils.getLogger().info("FLEX_VIEW id={} v={} r={} cell={} face={} surface={} gap={} seamHidden=true",
                view.id,last,view.revision,hit.pos().toShortString(),hit.face(),hit.world(),
                grid.cells.getBlockState(new BlockPos(8,1,5)).isAir());
    }
}
