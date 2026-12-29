package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Integrated test meter. Reads fixed test volumes before and after one real impact. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfFireRange {
    private static int height;

    @SubscribeEvent public static void opening(ExplosionEvent.Start e) {
        if (!Boolean.getBoolean("witherstorm.rangeMeter")
                || !(e.getLevel() instanceof ServerLevel level) || level!=level.getServer().overworld()
                || !(e.getExplosion().getDirectSourceEntity() instanceof WitherSkull)) return;
        var p=BlockPos.containing(e.getExplosion().center());
        if (p.getX()!=122 || p.getZ()!=1340) return;
        // A grazing roof hit may report the top edge, one above the selected block.
        height=switch (p.getY()) {
            case 265,266 -> 265;
            case 270,295 -> p.getY();
            default -> 0;
        };
        if (height==0) return;
        count(level,"before");
    }

    @SubscribeEvent public static void finish(ServerTickEvent.Post e) {
        if (height!=0) {
            count(e.getServer().overworld(),"after");
            height=0;
        }
    }

    private static void count(ServerLevel level,String when) {
        boolean rock=height==295;
        int n=rock?12:4,back=rock?15:8,first=height==265?-12:0;
        int bottom=rock?-12:height==265?-9:-2,top=rock?12:height==265?0:3;
        for (int x=(122-n)>>4;x<=(122+n)>>4;x++)
            for (int z=(1340+first)>>4;z<=(1340+back)>>4;z++)
                if (level.getChunkSource().getChunkNow(x,z)==null) return;
        var pos=new BlockPos.MutableBlockPos();
        int stone=0,oak=0,dirt=0,granite=0,cobble=0,unknown=0,front=0,end=0,depth=0;
        for (int x=-n;x<=n;x++) for (int y=bottom;y<=top;y++) for (int z=first;z<=back;z++) {
            var s=level.getBlockState(pos.set(122+x,height+y,1340+z));
            if (s.isAir()) {
                if (rock) depth=Math.max(depth,z+1);
                continue;
            }
            if (z==0) front++;
            if (z==back) end++;
            if (s.is(Blocks.STONE)) stone++;
            else if (s.is(Blocks.GRANITE)) granite++;
            else if (s.is(Blocks.OAK_PLANKS)) oak++;
            else if (s.is(Blocks.COBBLESTONE)) cobble++;
            else if (s.is(Blocks.DIRT)) dirt++;
            else unknown++;
        }
        LogUtils.getLogger().info("STORM_FIRE_RANGE y={} phase={} front={} back={} stone={} granite={} oak={} cobble={} dirt={} unknown={} depth={}",
                height,when,front,end,stone,granite,oak,cobble,dirt,unknown,depth);
    }

    private PerfFireRange() {}
}
