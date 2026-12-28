package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class GrowthChunkTests {
    public static final class Counter {
        final ServerLevel level;
        final ChunkPos wanted;
        int saves;
        boolean main = true;
        final UUID marker = UUID.randomUUID();

        Counter(ServerLevel level, BlockPos p) {
            this.level = level;
            wanted = new ChunkPos(p);
        }

        @SubscribeEvent public void onSave(ChunkDataEvent.Save event) {
            if (event.getLevel() == level) {
                main &= level.getServer().isSameThread();
                saves++;
                if (event.getChunk().getPos().equals(wanted)) event.getData().putUUID("GrowthProbe",marker);
            }
        }
    }

    private static CompoundTag read(ServerLevel level, BlockPos p) {
        return level.getChunkSource().chunkMap.read(new ChunkPos(p)).join().orElseThrow();
    }

    private static void reject(GameTestHelper h, Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { return; }
        h.fail("accepted invalid growth receipt");
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void oneGrowthChunk(GameTestHelper h) {
        new RigFixture(h,83) {
            final BlockPos donor = anchor.offset(5,2,-5);
            @Override boolean sample() {
                var untouched = donor.east(16);
                if (!world.isPositionEntityTicking(untouched) || !world.isPositionEntityTicking(donor)) return false;
                var other = world.getChunkAt(untouched);
                other.setUnsaved(true);
                world.setBlockAndUpdate(donor,Blocks.GRANITE.defaultBlockState());
                var watch = new Counter(world,donor);
                NeoForge.EVENT_BUS.register(watch);
                long start = System.nanoTime();
                try { GrowthChunk.confirm(world,donor,Blocks.GRANITE.defaultBlockState()); }
                finally { NeoForge.EVENT_BUS.unregister(watch); }
                long elapsed = (System.nanoTime()-start)/1000;
                h.assertTrue(watch.saves == 1 && watch.main && other.isUnsaved() && world.getChunkAt(donor).isUnsaved(),
                        "touched unrelated dirty chunk, cleared dirty state or ran save hook off thread");
                var before = read(world,donor);
                h.assertTrue(watch.marker.equals(before.getUUID("GrowthProbe")), "missing NeoForge save event data");
                GrowthChunk.verify(before,donor,Blocks.GRANITE.defaultBlockState());
                reject(h,() -> GrowthChunk.verify(before,donor,Blocks.AIR.defaultBlockState()));
                reject(h,() -> GrowthChunk.verify(before,untouched,Blocks.GRANITE.defaultBlockState()));
                var absent = before.copy();
                absent.remove("sections");
                reject(h,() -> GrowthChunk.verify(absent,donor,Blocks.GRANITE.defaultBlockState()));
                // Fixture positions grow along X. Check a cold chunk on a different Z row.
                var far = donor.north(16384);
                h.assertTrue(!world.hasChunkAt(far),"Unloaded-chunk control was already warm");
                reject(h,() -> GrowthChunk.confirm(world,far,Blocks.AIR.defaultBlockState()));
                h.assertTrue(!world.hasChunkAt(far),"loaded an absent chunk");

                world.removeBlock(donor,false);
                GrowthChunk.confirm(world,donor,Blocks.AIR.defaultBlockState());
                GrowthChunk.verify(read(world,donor),donor,Blocks.AIR.defaultBlockState());
                var at = origin.offset(12,0,2);
                grid.setBlockAndUpdate(at,Blocks.ANDESITE.defaultBlockState());
                GrowthChunk.confirm(grid,at,Blocks.ANDESITE.defaultBlockState());
                GrowthChunk.verify(read(grid,at),at,Blocks.ANDESITE.defaultBlockState());
                LogUtils.getLogger().info("FLEX_GROWTH_IO saves={} retainedDirty=true main=true hook=roundTrip "
                        + "readback=granite/air/andesite rejected=state,pos,section,unloaded firstUs={}",watch.saves,elapsed);
                return true;
            }

            @Override void cleanup() { world.removeBlock(donor,false); }
        }.run(470);
    }
}
