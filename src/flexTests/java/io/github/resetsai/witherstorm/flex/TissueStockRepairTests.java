package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Leftover warehouse material filling one registered wound in the GameTest workshop. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueStockRepairTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockWoundRepaired(GameTestHelper h) { exercise(h,480,false); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockRepairRejected(GameTestHelper h) { exercise(h,481,true); }

    private static void exercise(GameTestHelper h,int index,boolean reject) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final BlockPos nativeAt = origin.offset(NATIVE_AIR);
            BlockPos other;
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    ledger.read(rig.growth.save(),rig);
                    look();
                    if (!reject) {
                        grid.removeBlock(target,false);
                        rig.growth.protect(SITE);
                        ledger.read(rig.growth.save(),rig);
                    }
                    return false;
                }
                if (frame==1) {
                    if (!reject) {
                        h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                                "Registered wound was not ready");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.stock().size()==1,"Missing leftover");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE) && !ledger.healFromStock(ctx),
                                "Leftover did not fill the registered wound once");
                        rig.growth.read(ledger.save(),rig);
                        return false;
                    }
                    h.assertTrue(!ledger.tissue.registered(NATIVE_AIR) && grid.isEmptyBlock(nativeAt)
                            && ledger.tissue.wounds().isEmpty(),"Native air was registered");
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(nativeAt) && ledger.stock().size()==1,
                            "Unregistered air consumed leftover");
                    grid.removeBlock(target,false);
                    rig.growth.protect(SITE);
                    ledger.read(rig.growth.save(),rig);
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    return false;
                }
                if (reject && frame==2) {
                    h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                            && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                            "Registered wound was not ready");
                    ledger.stock().take(Blocks.CALCITE.defaultBlockState());
                    h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target) && ledger.stock().size()==0,
                            "Empty warehouse filled a wound");
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                    ledger.protect(SITE);
                    return false;
                }
                if (!reject) {
                    h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                            && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                            && rig.growth.tissue.covered().contains(SITE) && !rig.growth.tissue.damaged(SITE)
                            && rig.growth.stock().size()==0,"Repair missing after refresh");
                    var copy = new GrowthLedger((c,l) -> {});
                    copy.read(rig.growth.save(),rig);
                    h.assertTrue(copy.stock().size()==0 && copy.tissue.assimilated(SITE)
                            && !copy.tissue.damaged(SITE) && grid.getBlockState(target).is(Blocks.CALCITE)
                            && !copy.healFromStock(ctx),"Reload copied leftover or lost the fill");
                    LogUtils.getLogger().info(
                            "FLEX_STOCK_REPAIR leftover=1 consumed=1 wound=filled assimilated=1 shell=storm_block replay=0 reload=ok stock=0");
                    return true;
                }
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS
                                && !ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.GLASS)
                                && ledger.stock().size()==1,"Glass consumed leftover");
                        grid.removeBlock(target,false);
                        ledger.protect(SITE);
                    }
                    case 1 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.READY
                                && grid.isEmptyBlock(target),"Wound did not reopen");
                        ledger.reserve(rig,SITE,SITE);
                    }
                    case 2 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.PROTECTED
                                && !ledger.healFromStock(ctx) && grid.isEmptyBlock(target) && ledger.stock().size()==1,
                                "Reserved cell consumed leftover");
                        other = neighbour(ledger);
                        h.assertTrue(other!=null,"Missing neighbour tissue");
                        grid.removeBlock(origin.offset(other),false);
                        ledger.protect(other);
                    }
                    case 3 -> {
                        h.assertTrue(ledger.front(rig,other).reason()==WoundFront.Reason.READY,"Second wound not ready");
                        var veto = new GrowthTests.PlaceVeto(player,origin.offset(other),false);
                        NeoForge.EVENT_BUS.register(veto);
                        try {
                            h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(other))
                                    && ledger.stock().size()==1 && ledger.tissue.damaged(other)
                                    && grid.isEmptyBlock(target),"Write failure left material in both warehouse and world");
                        } finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(veto.calls==1,"Place veto never ran");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_REPAIR empty=blocked nativeAir=blocked glass=blocked reserved=blocked placeVeto=rollback stock=1 world=0");
                        return true;
                    }
                    default -> h.fail("Unexpected reject step");
                }
                return false;
            }

            private static BlockPos neighbour(GrowthLedger book) {
                for (var face : Direction.values()) {
                    var p = SITE.relative(face);
                    if (book.tissue.registered(p) && !book.tissue.damaged(p)) return p;
                }
                return null;
            }
        }.run(465);
    }
}
