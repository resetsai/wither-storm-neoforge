package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Player fill, rehit and empty-stock refusal on a registered workshop wound. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissuePlayerFillTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final BlockPos SOUTH_AIR = SITE.south();

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void playerFillRejected(GameTestHelper h) { fill(h,520); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void playerFillRehit(GameTestHelper h) { rehit(h,521); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void noStockWoundOpen(GameTestHelper h) { noStock(h,522); }

    private static void fill(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    placeStone(this);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerStone(this) && ledger.tissue.damaged(SITE)
                                && !ledger.tissue.assimilated(SITE)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.OCCUPIED
                                && emptyAir(this),"Player stone was assimilated or the wound closed");
                        addLeftover(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && playerStone(this)
                                && ledger.stock().size()==1 && ledger.tissue.damaged(SITE)
                                && !ledger.tissue.assimilated(SITE) && emptyAir(this),
                                "Leftover overwrote player stone or consumed stock");
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && playerStone(this)
                                && ledger.stock().size()==1 && !ledger.tissue.assimilated(SITE)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.OCCUPIED,
                                "Repeated leftover attempt replaced player stone");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==1 && copy.tissue.damaged(SITE)
                                && !copy.tissue.assimilated(SITE) && playerStone(this)
                                && copy.front(rig,SITE).reason()==WoundFront.Reason.OCCUPIED
                                && !copy.healFromStock(ctx),"Ledger reload lost the player fill");
                        h.assertTrue(copy.stock().size()==1 && playerStone(this)
                                && !copy.tissue.assimilated(SITE) && copy.tissue.damaged(SITE),
                                "Reload leftover attempt changed stock, stone or assimilation");
                        LogUtils.getLogger().info(
                                "FLEX_PLAYER_FILL playerFill=blocked stone=kept assimilated=0 stock={} world=stone reload=ledger",
                                copy.stock().size());
                        return true;
                    }
                    default -> h.fail("Unexpected player-fill step");
                }
                return false;
            }
        }.run(465);
    }

    private static void rehit(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    placeStone(this);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerStone(this) && !ledger.tissue.assimilated(SITE)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.OCCUPIED,
                                "Player stone was not occupying the wound");
                        addLeftover(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && playerStone(this) && ledger.stock().size()==1,
                                "Leftover overwrote player stone before rehit");
                        grid.removeBlock(target,false);
                        rig.growth.protect(SITE);
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(ready(this) && ledger.stock().size()==1 && emptyAir(this),
                                "Rehit wound was not ready");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE) && !ledger.healFromStock(ctx),
                                "Leftover did not refill the reopened wound once");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 2 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && rig.growth.tissue.covered().contains(SITE) && !rig.growth.tissue.damaged(SITE)
                                && rig.growth.stock().size()==0 && emptyAir(this),
                                "Rehit repair missing after refresh");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(rig.growth.save(),rig);
                        h.assertTrue(copy.stock().size()==0 && copy.tissue.assimilated(SITE)
                                && !copy.tissue.damaged(SITE) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && !copy.healFromStock(ctx),"Reload copied leftover or lost the rehit fill");
                        LogUtils.getLogger().info(
                                "FLEX_PLAYER_FILL rehit=filled source=ready stock=0 assimilated=1 shell=storm_block replay=0 reload=ok");
                        return true;
                    }
                    default -> h.fail("Unexpected rehit step");
                }
                return false;
            }
        }.run(465);
    }

    private static void noStock(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    look();
                    addLeftover(this);
                    h.assertTrue(ledger.tissue.wounds().isEmpty() && !ledger.healFromStock(ctx)
                            && ledger.stock().size()==1 && !grid.isEmptyBlock(target)
                            && emptyAir(this),"Intact tissue consumed leftover");
                    ledger.stock().take(Blocks.CALCITE.defaultBlockState());
                    rig.growth.read(ledger.save(),rig);
                    h.assertTrue(ledger.stock().size()==0 && ledger.stock().peekNatural()==null
                            && emptySource(this),"Warehouse still held natural leftover");
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    refresh(this);
                    h.assertTrue(ready(this) && ledger.stock().size()==0 && emptySource(this),
                            "Registered wound was not ready");
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(ready(this) && ledger.stock().size()==0 && emptySource(this)
                                && !ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && ledger.tissue.damaged(SITE) && !ledger.tissue.assimilated(SITE)
                                && emptyAir(this),"Empty warehouse filled a wound");
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && ledger.stock().size()==0 && ledger.tissue.damaged(SITE)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY
                                && emptySource(this),
                                "Repeated empty-stock attempt filled the wound");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==0 && copy.tissue.damaged(SITE)
                                && grid.isEmptyBlock(target) && !copy.tissue.assimilated(SITE)
                                && copy.front(rig,SITE).reason()==WoundFront.Reason.READY
                                && !copy.healFromStock(ctx) && grid.isEmptyBlock(target),
                                "Reload filled the wound without leftover");
                        h.assertTrue(copy.stock().size()==0 && copy.tissue.damaged(SITE)
                                && !copy.tissue.assimilated(SITE) && emptyAir(this) && emptySource(this),
                                "Reload empty-stock attempt changed the wound or leftover");
                        LogUtils.getLogger().info(
                                "FLEX_PLAYER_FILL noStock=blocked wound=empty stock=0 assimilated=0 intact=blocked reload=ledger");
                        return true;
                    }
                    default -> h.fail("Unexpected no-stock step");
                }
                return false;
            }
        }.run(465);
    }

    private static void fixture(GameTestHelper h,StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
        h.assertTrue(test.ledger.tissue.registered(SITE) && !test.ledger.tissue.damaged(SITE)
                && !test.grid.isEmptyBlock(test.origin.offset(SITE)),"SITE was not healthy tissue");
        h.assertTrue(!test.ledger.tissue.registered(NATIVE_AIR) && test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR)),"Native air fixture drifted");
        test.look();
    }

    private static void openWound(StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
        test.look();
        test.grid.removeBlock(test.origin.offset(SITE),false);
        test.rig.growth.protect(SITE);
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static void placeStone(StormIntakeTests.Test test) {
        test.grid.setBlockAndUpdate(test.origin.offset(SITE),Blocks.STONE.defaultBlockState());
        test.rig.growth.protect(SITE);
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static void refresh(StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static void addLeftover(StormIntakeTests.Test test) {
        test.ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
        test.rig.growth.read(test.ledger.save(),test.rig);
    }

    private static boolean ready(StormIntakeTests.Test test) {
        return test.ledger.tissue.damaged(SITE) && test.grid.isEmptyBlock(test.origin.offset(SITE))
                && test.ledger.front(test.rig,SITE).reason()==WoundFront.Reason.READY;
    }

    private static boolean playerStone(StormIntakeTests.Test test) {
        return test.grid.getBlockState(test.origin.offset(SITE)).is(Blocks.STONE);
    }

    private static boolean emptyAir(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
    }

    private static boolean emptySource(StormIntakeTests.Test test) {
        var saved = test.ledger.save();
        return test.player.getMainHandItem().isEmpty()
                && saved.getString("Stage").equals("EMPTY") && !saved.contains("Cargo");
    }
}
