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
    private static final BlockPos SOUTH_AIR = SITE.south();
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
                    fixture(h,this);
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
                                && emptyAir(this) && ledger.tissue.damaged(SITE),
                                "Sealed cavity was still repairable");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && lined(this) && ledger.stock().size()==1
                                && ledger.tissue.damaged(SITE) && emptyAir(this),
                                "Sealed glass consumed leftover or replaced lining");
                    }
                    case 1 -> {
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==1 && copy.tissue.damaged(SITE)
                                && copy.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && !copy.healFromStock(ctx) && grid.isEmptyBlock(target) && lined(this)
                                && emptyAir(this),
                                "Ledger reload lost the glass seal");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty south=empty stock={} world=0 reload=ledger",
                                copy.stock().size());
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
            Direction source;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    // Leave EAST, the last tissue face in Direction.values().
                    line(this,DOWN,UP,WEST);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        var front = ledger.front(rig,SITE);
                        source = front.source().orElseThrow();
                        h.assertTrue(front.reason()==WoundFront.Reason.READY && source==Direction.EAST
                                && glass(this,DOWN) && glass(this,UP) && glass(this,WEST)
                                && tissueFace(this,EAST) && grid.isEmptyBlock(target) && emptyAir(this),
                                "Half lining blocked the exposed face");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && glass(this,DOWN) && glass(this,UP) && glass(this,WEST)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE) && emptyAir(this),
                                "Half lining did not fill from the exposed face");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && glass(this,DOWN) && glass(this,UP) && glass(this,WEST)
                                && emptyAir(this) && rig.growth.stock().size()==0,"Half repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS half=filled source={} glass=down,up,west stock={} assimilated=1",
                                source.getName(),rig.growth.stock().size());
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
            Direction source;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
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
                                && lined(this) && emptyAir(this),"Cavity was not sealed before the breach");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),2);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && ledger.stock().size()==2 && ledger.tissue.damaged(SITE),
                                "Sealed cavity filled before breach");
                        rig.growth.read(ledger.save(),rig);
                        grid.removeBlock(opening,false);
                        rig.growth.protect(WEST);
                        ledger.read(rig.growth.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(ledger.front(rig,WEST).reason()==WoundFront.Reason.READY
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && ledger.front(rig,SITE).source().isEmpty()
                                && grid.isEmptyBlock(opening) && grid.isEmptyBlock(target)
                                && remainingGlass(this) && emptyAir(this),"Breach opened the wrong cell");
                        var veto = new GrowthTests.PlaceVeto(player,opening,false);
                        NeoForge.EVENT_BUS.register(veto);
                        try {
                            h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(opening)
                                    && grid.isEmptyBlock(target) && ledger.stock().size()==2
                                    && ledger.tissue.damaged(WEST) && remainingGlass(this) && emptyAir(this),
                                    "Breach veto left material in both places");
                        } finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(veto.calls==1,"Place veto never ran");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target) && ledger.stock().size()==1
                                && remainingGlass(this) && ledger.tissue.assimilated(WEST)
                                && !ledger.tissue.damaged(WEST) && emptyAir(this),
                                "Repair jumped past the breach opening");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 2 -> {
                        var front = ledger.front(rig,SITE);
                        source = front.source().orElseThrow();
                        h.assertTrue(front.reason()==WoundFront.Reason.READY && source==Direction.WEST
                                && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target) && emptyAir(this),
                                "Interior stayed blocked after the opening filled");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && remainingGlass(this) && ledger.stock().size()==0
                                && ledger.tissue.assimilated(SITE) && !ledger.tissue.damaged(SITE)
                                && ledger.tissue.assimilated(WEST) && emptyAir(this),
                                "Opening did not seed the interior");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 3 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.getBlockState(WEST).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && rig.projected().cells.surface().getBlockState(WEST).is(ShellBlocks.STORM.get())
                                && remainingGlass(this) && emptyAir(this) && rig.growth.stock().size()==0,
                                "Breach repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS breach=west opening=filled interior=filled glass=3 stock={} veto=rollback source={}",
                                rig.growth.stock().size(),source.getName());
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
            final BlockPos opening = origin.offset(WEST);
            int age;
            Direction source;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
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
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),2);
                        rig.growth.read(ledger.save(),rig);
                        var tag = rig.save(new CompoundTag(),world.registryAccess());
                        rig.release();
                        rig = FlexRig.read(tag,world.registryAccess());
                    }
                    case 1 -> {
                        ledger.read(rig.growth.save(),rig);
                        var live = access(player);
                        h.assertTrue(lined(this) && grid.isEmptyBlock(target) && ledger.stock().size()==2
                                && ledger.tissue.damaged(SITE) && emptyAir(this)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && !ledger.healFromStock(live) && grid.isEmptyBlock(target)
                                && lined(this) && ledger.stock().size()==2 && ledger.tissue.damaged(SITE),
                                "Reload let leftover cross glass");
                        grid.removeBlock(opening,false);
                        rig.growth.protect(WEST);
                        ledger.read(rig.growth.save(),rig);
                    }
                    case 2 -> {
                        var live = access(player);
                        h.assertTrue(ledger.front(rig,WEST).reason()==WoundFront.Reason.READY
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS_FACE
                                && grid.isEmptyBlock(opening) && grid.isEmptyBlock(target)
                                && remainingGlass(this) && emptyAir(this) && ledger.tissue.damaged(SITE),
                                "Reload breach opened the wrong cell");
                        h.assertTrue(ledger.healFromStock(live) && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target) && ledger.stock().size()==1
                                && remainingGlass(this) && ledger.tissue.assimilated(WEST)
                                && ledger.tissue.damaged(SITE) && emptyAir(this),
                                "Reload did not fill from the opened face");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 3 -> {
                        var live = access(player);
                        var front = ledger.front(rig,SITE);
                        source = front.source().orElseThrow();
                        h.assertTrue(front.reason()==WoundFront.Reason.READY && source==Direction.WEST
                                && grid.getBlockState(opening).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(target),"Reload interior stayed blocked");
                        h.assertTrue(ledger.healFromStock(live) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE) && remainingGlass(this) && emptyAir(this),
                                "Reload opening did not seed the interior");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 4 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && remainingGlass(this) && emptyAir(this) && rig.growth.stock().size()==0,
                                "Reload repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS reload=flexrig-save-read blocked=1 opening=filled interior=filled glass=3 stock={} source={}",
                                rig.growth.stock().size(),source.getName());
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
            Direction source;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this,SITE),"Registered wound was not ready");
                    // Seal EAST/DOWN and leave WEST/UP, the faces next to the diagonal glass.
                    line(this,EAST,DOWN,DIAGONAL);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        var front = ledger.front(rig,SITE);
                        source = front.source().orElseThrow();
                        h.assertTrue(front.reason()==WoundFront.Reason.READY && source==Direction.UP
                                && glass(this,EAST) && glass(this,DOWN) && glass(this,DIAGONAL)
                                && tissueFace(this,WEST) && tissueFace(this,UP)
                                && grid.isEmptyBlock(target) && emptyAir(this),
                                "Diagonal glass or native air blocked an exposed face");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && glass(this,DIAGONAL) && glass(this,EAST) && glass(this,DOWN)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                                && !ledger.tissue.damaged(SITE) && emptyAir(this),
                                "Diagonal glass blocked repair or native air was filled");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                                && glass(this,DIAGONAL) && glass(this,EAST) && glass(this,DOWN)
                                && emptyAir(this) && rig.growth.stock().size()==0,
                                "Diagonal glass changed after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_GLASS diagonal=ignored source={} nativeAir=empty south=empty stock={} assimilated=1",
                                source.getName(),rig.growth.stock().size());
                        return true;
                    }
                    default -> h.fail("Unexpected diagonal step");
                }
                return false;
            }
        }.run(465);
    }

    private static void fixture(GameTestHelper h,StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
        h.assertTrue(test.ledger.tissue.registered(SITE) && !test.ledger.tissue.damaged(SITE)
                && !test.grid.isEmptyBlock(test.origin.offset(SITE)),"SITE was not healthy tissue");
        for (var local : LINING)
            h.assertTrue(test.ledger.tissue.registered(local) && !test.ledger.tissue.damaged(local)
                    && !test.grid.isEmptyBlock(test.origin.offset(local)),"Lining cell was not healthy tissue "+local);
        h.assertTrue(test.ledger.tissue.registered(DIAGONAL) && !test.ledger.tissue.damaged(DIAGONAL)
                && !test.grid.getBlockState(test.origin.offset(DIAGONAL)).is(Blocks.GLASS)
                && !test.grid.isEmptyBlock(test.origin.offset(DIAGONAL)),"DIAGONAL was not healthy tissue");
        h.assertTrue(!test.ledger.tissue.registered(NATIVE_AIR) && test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR)),"Native air fixture drifted");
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
            if (!glass(test,local)) return false;
        return true;
    }

    private static boolean remainingGlass(StormIntakeTests.Test test) {
        return glass(test,EAST) && glass(test,UP) && glass(test,DOWN);
    }

    private static boolean glass(StormIntakeTests.Test test,BlockPos local) {
        return test.grid.getBlockState(test.origin.offset(local)).is(Blocks.GLASS);
    }

    private static boolean tissueFace(StormIntakeTests.Test test,BlockPos local) {
        return test.ledger.tissue.registered(local) && !test.ledger.tissue.damaged(local)
                && !test.grid.isEmptyBlock(test.origin.offset(local)) && !glass(test,local);
    }

    private static boolean emptyAir(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
    }
}
