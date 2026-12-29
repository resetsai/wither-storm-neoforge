package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Stock repair writes against real glass lining in the GameTest workshop. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueStockGlassTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final BlockPos WEST = SITE.west();
    private static final BlockPos EAST = SITE.east();
    private static final BlockPos UP = SITE.above();
    private static final BlockPos DOWN = SITE.below();
    private static final BlockPos DIAGONAL = WEST.above();
    private static final BlockPos[] LINING = {WEST,EAST,UP,DOWN};

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockGlassSealed(GameTestHelper h) { sealed(h,490); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockGlassHalf(GameTestHelper h) { half(h,491); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockGlassBreach(GameTestHelper h) { breach(h,492); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockGlassReload(GameTestHelper h) { reload(h,493); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockGlassDiagonal(GameTestHelper h) { diagonal(h,494); }

    private static void sealed(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    line(this,LINING);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && lined(this) && grid.isEmptyBlock(target)
                                && grid.isEmptyBlock(origin.offset(NATIVE_AIR)),
                                "Sealed cavity was still repairable");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && lined(this) && ledger.stock().size()==1
                                && !grid.getBlockState(target).is(Blocks.GLASS),
                                "Sealed glass consumed leftover or replaced lining");
                    }
                    case 1 -> {
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==1 && copy.tissue.damaged(SITE)
                                && copy.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && !copy.healFromStock(ctx) && grid.isEmptyBlock(target) && lined(this),
                                "Ledger reload lost the glass seal");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty stock=1 world=0 reload=ledger");
                        return true;
                    }
                    default -> h.fail("Unexpected sealed step");
                }
                return false;
            }
        }.run(465);
    }

    private static void half(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    line(this,WEST);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        var front = ledger.front(rig,SITE);
                        h.assertTrue(front.reason()==WoundFront.Reason.READY
                                && front.source().orElseThrow()!=Direction.WEST
                                && grid.getBlockState(origin.offset(WEST)).is(Blocks.GLASS)
                                && grid.isEmptyBlock(target),"Half lining blocked the exposed face");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && grid.getBlockState(origin.offset(WEST)).is(Blocks.GLASS)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE),"Half lining did not fill from the exposed face");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && grid.getBlockState(origin.offset(WEST)).is(Blocks.GLASS)
                                && rig.growth.stock().size()==0,"Half repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS half=filled source=exposed glass=west stock=0 assimilated=1");
                        return true;
                    }
                    default -> h.fail("Unexpected half step");
                }
                return false;
            }
        }.run(465);
    }

    private static void breach(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final BlockPos opening = origin.offset(WEST);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    line(this,LINING);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && lined(this),"Cavity was not sealed before the breach");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),2);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && ledger.stock().size()==2,"Sealed cavity filled before breach");
                        rig.growth.read(ledger.save(),rig);
                        grid.removeBlock(opening,false);
                        rig.growth.protect(WEST);
                        ledger.read(rig.growth.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(ready(this,WEST) && ledger.front(rig,SITE).source().isEmpty()
                                && grid.isEmptyBlock(opening) && grid.isEmptyBlock(target)
                                && remainingGlass(this),"Breach opened the wrong cell");
                        var veto = new GrowthTests.PlaceVeto(player,opening,false);
                        NeoForge.EVENT_BUS.register(veto);
                        try {
                            h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(opening)
                                    && grid.isEmptyBlock(target) && ledger.stock().size()==2
                                    && ledger.tissue.damaged(WEST),"Breach veto left material in both places");
                        } finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(veto.calls==1,"Place veto never ran");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target) && ledger.stock().size()==1
                                && remainingGlass(this),"Repair jumped past the breach opening");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 2 -> {
                        h.assertTrue(ready(this,SITE) && ledger.front(rig,SITE).source().orElseThrow()==Direction.WEST
                                && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target),"Interior stayed blocked after the opening filled");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && remainingGlass(this) && ledger.stock().size()==0
                                && ledger.tissue.assimilated(SITE),"Opening did not seed the interior");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 3 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.getBlockState(WEST).is(Blocks.CALCITE)
                                && remainingGlass(this) && rig.growth.stock().size()==0,
                                "Breach repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS breach=west opening=filled interior=filled glass=3 stock=0 veto=rollback");
                        return true;
                    }
                    default -> h.fail("Unexpected breach step");
                }
                return false;
            }
        }.run(465);
    }

    private static void reload(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    line(this,LINING);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE && lined(this),
                                "Cavity was not sealed before reload");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        rig.growth.read(ledger.save(),rig);
                        var tag = rig.save(new CompoundTag(),world.registryAccess());
                        rig.release();
                        rig = FlexRig.read(tag,world.registryAccess());
                    }
                    case 1 -> {
                        ledger.read(rig.growth.save(),rig);
                        h.assertTrue(lined(this) && grid.isEmptyBlock(target) && ledger.stock().size()==1
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && !ledger.healFromStock(access(player)) && grid.isEmptyBlock(target)
                                && lined(this) && ledger.stock().size()==1,
                                "Reload let leftover cross glass");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS reload=blocked glass=4 stock=1 world=0");
                        return true;
                    }
                    default -> h.fail("Unexpected reload step");
                }
                return false;
            }
        }.run(465);
    }

    private static void diagonal(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    line(this,DIAGONAL);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ready(this,SITE)
                                && grid.getBlockState(origin.offset(DIAGONAL)).is(Blocks.GLASS)
                                && grid.isEmptyBlock(origin.offset(NATIVE_AIR))
                                && grid.isEmptyBlock(origin.offset(SITE.south())),
                                "Diagonal glass or native air blocked an exposed face");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && grid.getBlockState(origin.offset(DIAGONAL)).is(Blocks.GLASS)
                                && grid.isEmptyBlock(origin.offset(NATIVE_AIR)) && ledger.stock().size()==0,
                                "Diagonal glass blocked repair or native air was filled");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(grid.getBlockState(origin.offset(DIAGONAL)).is(Blocks.GLASS)
                                && grid.isEmptyBlock(origin.offset(NATIVE_AIR)) && rig.growth.stock().size()==0,
                                "Diagonal glass changed after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS diagonal=ignored nativeAir=empty stock=0");
                        return true;
                    }
                    default -> h.fail("Unexpected diagonal step");
                }
                return false;
            }
        }.run(465);
    }

    private static void openWound(StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
        test.look();
        test.grid.removeBlock(test.origin.offset(SITE),false);
        test.rig.growth.protect(SITE);
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static boolean ready(StormIntakeTests.Test test,BlockPos local) {
        return test.ledger.tissue.damaged(local) && test.grid.isEmptyBlock(test.origin.offset(local))
                && test.ledger.front(test.rig,local).reason()==WoundFront.Reason.READY;
    }

    private static void line(StormIntakeTests.Test test,BlockPos... cells) {
        for (var local : cells) {
            test.grid.setBlockAndUpdate(test.origin.offset(local),Blocks.GLASS.defaultBlockState());
            test.rig.growth.protect(local);
        }
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static boolean lined(StormIntakeTests.Test test) {
        for (var local : LINING)
            if (!test.grid.getBlockState(test.origin.offset(local)).is(Blocks.GLASS)) return false;
        return true;
    }

    private static boolean remainingGlass(StormIntakeTests.Test test) {
        return test.grid.getBlockState(test.origin.offset(EAST)).is(Blocks.GLASS)
                && test.grid.getBlockState(test.origin.offset(UP)).is(Blocks.GLASS)
                && test.grid.getBlockState(test.origin.offset(DOWN)).is(Blocks.GLASS);
    }
}
