package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueTransferTests {
    private static final BlockPos SITE = new BlockPos(19,1,0);
    private enum Hook { DEBIT, REFUND, VETO, INSTALL }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void debitReplacement(GameTestHelper h) { attempt(h,225,Hook.DEBIT); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void refundReplacement(GameTestHelper h) { attempt(h,226,Hook.REFUND); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void vetoReplacement(GameTestHelper h) { attempt(h,227,Hook.VETO); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void saveReplacement(GameTestHelper h) { attempt(h,228,Hook.INSTALL); }

    public static final class Swap {
        final Hook hook;
        final ServerLevel level;
        final BlockPos at;
        ChestBlockEntity replacement;

        Swap(Hook hook,ServerLevel level,BlockPos at) { this.hook = hook; this.level = level; this.at = at; }

        private void swap() {
            if (replacement!=null || !(level.getBlockEntity(at) instanceof ChestBlockEntity box)) return;
            var stack = box.removeItemNoUpdate(4);
            var state = box.getBlockState();
            level.removeBlockEntity(at);
            replacement = new ChestBlockEntity(at,state);
            level.setBlockEntity(replacement);
            replacement.setItem(4,stack);
        }

        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (hook==Hook.DEBIT && event.getLevel()==level && event.getPos().equals(at)) swap();
        }

        @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent event) {
            if ((hook==Hook.REFUND || hook==Hook.VETO) && event.getLevel()==level && event.getPos().equals(at)) {
                swap();
                if (hook==Hook.VETO) event.setCanceled(true);
            }
        }

        @SubscribeEvent public void onSave(ChunkDataEvent.Save event) {
            if (hook==Hook.INSTALL && event.getLevel()==level && event.getChunk().getPos().equals(new net.minecraft.world.level.ChunkPos(at)))
                swap();
        }
    }

    private static void attempt(GameTestHelper h,int index,Hook hook) {
        new StormIntakeTests.Test(h,index) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                var at = origin.offset(SITE);
                world.setBlockAndUpdate(source,Blocks.CHEST.defaultBlockState());
                var gems = new ItemStack(Items.DIAMOND,4);
                ((ChestBlockEntity)world.getBlockEntity(source)).setItem(4,gems.copy());
                var swap = hook==Hook.INSTALL ? new Swap(hook,grid,at) : new Swap(hook,world,source);
                NeoForge.EVENT_BUS.register(swap);
                try {
                    if (hook==Hook.DEBIT) deny(() -> ledger.beginFlight(ctx,source,p -> {}));
                    else {
                        var flight = ledger.beginFlight(ctx,source,p -> {});
                        if (hook==Hook.INSTALL) deny(() -> ledger.arrive(ctx,flight,() -> {}));
                        else {
                            ledger.release(flight);
                            deny(() -> ledger.refund(ctx));
                        }
                        deny(() -> ledger.recover(ctx));
                    }
                } finally { NeoForge.EVENT_BUS.unregister(swap); }
                var expected = switch (hook) {
                    case DEBIT -> "EMPTY";
                    case INSTALL -> "INSTALLING";
                    case REFUND,VETO -> "REFUNDING";
                };
                boolean blank = hook==Hook.REFUND || hook==Hook.VETO;
                h.assertTrue(swap.replacement!=null && swap.level.getBlockEntity(swap.at)==swap.replacement
                        && ItemStack.matches(swap.replacement.getItem(4),blank ? ItemStack.EMPTY : gems)
                        && ledger.save().getString("Stage").equals(expected) && !ledger.tissue.assimilated(SITE)
                        && world.getEntitiesOfClass(ItemEntity.class,new AABB(source).inflate(2)).isEmpty()
                        && grid.getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(2)).isEmpty(),
                        "Replaced chest was removed, credited or overwritten at " + hook);
                LogUtils.getLogger().info("FLEX_TISSUE_TRANSFER hook={} stage={} foreignContents={} drops=0 claimed=false",
                        hook,expected,swap.replacement.getItem(4).getCount());
                return true;
            }

            @Override void cleanup() {
                if (source!=null && world.getBlockEntity(source) instanceof ChestBlockEntity box) box.clearContent();
                super.cleanup();
            }
        }.run(470);
    }
}
