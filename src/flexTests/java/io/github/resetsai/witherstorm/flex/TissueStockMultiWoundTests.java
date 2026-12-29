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

/** Two leftover warehouse blocks filling two registered wounds, one verified write at a time. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueStockMultiWoundTests {
    private static final BlockPos FIRST = new BlockPos(19,1,1);
    private static final BlockPos SECOND = new BlockPos(26,1,1);
    private static final BlockPos LAYER = FIRST.east();
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockTwoWoundsRepaired(GameTestHelper h) { exercise(h,485,Mode.SUCCESS); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockChainedLayerWaitsSnapshot(GameTestHelper h) { exercise(h,486,Mode.CHAIN); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void stockMultiWoundRejected(GameTestHelper h) { exercise(h,487,Mode.REJECT); }

    private enum Mode { SUCCESS, CHAIN, REJECT }

    private static void exercise(GameTestHelper h,int index,Mode mode) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos firstAt = origin.offset(FIRST);
            final BlockPos secondLocal = mode==Mode.CHAIN ? LAYER : SECOND;
            final BlockPos secondAt = origin.offset(secondLocal);
            BlockPos chosen, other;
            int age;

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    ledger.read(rig.growth.save(),rig);
                    look();
                    if (mode!=Mode.REJECT) {
                        open(FIRST);
                        open(secondLocal);
                        if (mode==Mode.CHAIN) reserveLayerSources();
                        ledger.read(rig.growth.save(),rig);
                    }
                    return false;
                }
                if (mode==Mode.REJECT) return reject(ctx,frame);
                if (frame==1) {
                    h.assertTrue(ready(FIRST) && grid.isEmptyBlock(firstAt) && grid.isEmptyBlock(secondAt),
                            "Registered wounds were not ready");
                    if (mode==Mode.CHAIN) {
                        h.assertTrue(ledger.front(rig,LAYER).reason()!=WoundFront.Reason.READY
                                && ledger.front(rig,LAYER).source().isEmpty(),
                                "Second layer had a repair source before the first fill");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),2);
                    } else {
                        h.assertTrue(ready(SECOND),"Second independent wound was not ready");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    }
                    h.assertTrue(ledger.stock().size()==(mode==Mode.CHAIN ? 2 : 1),"Missing leftovers");
                    return false;
                }
                return mode==Mode.CHAIN ? chain(ctx) : success(ctx);
            }

            private boolean success(VolumeAccess ctx) {
                switch (age++) {
                    case 0 -> {
                        chosen = nearer(ctx);
                        other = chosen.equals(FIRST) ? SECOND : FIRST;
                        h.assertTrue(chosen.equals(FIRST),"Nearest wound was not the first site");
                        h.assertTrue(healOne(ctx,chosen,other,0),"First leftover did not fill exactly one wound");
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(other))
                                && ledger.stock().size()==0 && ledger.tissue.damaged(other),
                                "Same-tick second leftover filled before a new snapshot");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(snapshotFilled(chosen) && ready(other)
                                && rig.projected().cells.surface().getBlockState(chosen).is(ShellBlocks.STORM.get())
                                && ledger.stock().size()==0 && !ledger.healFromStock(ctx)
                                && grid.isEmptyBlock(origin.offset(other)) && ledger.tissue.damaged(other),
                                "First fill missing from the next snapshot");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        h.assertTrue(ledger.stock().size()==1,"Missing second leftover");
                    }
                    case 2 -> {
                        h.assertTrue(healOne(ctx,other,chosen,0),"Second leftover did not fill the remaining wound");
                        h.assertTrue(!ledger.healFromStock(ctx) && ledger.stock().size()==0,
                                "Same leftover succeeded twice");
                        rig.growth.read(ledger.save(),rig);
                    }
                    default -> {
                        h.assertTrue(snapshotFilled(FIRST) && snapshotFilled(SECOND)
                                && rig.growth.stock().size()==0,"Repair missing after refresh");
                        reloadHolds(ctx);
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_MULTI first={} second={} leftover=2 consumed=2 stock=0 assimilated=2 shell=storm_block sameTick=blocked oneStock=blocked replay=0 reload=ok",
                                chosen.toShortString(),other.toShortString());
                        return true;
                    }
                }
                return false;
            }

            private boolean chain(VolumeAccess ctx) {
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(healOne(ctx,FIRST,LAYER,1),"First leftover did not fill the rooted wound");
                        h.assertTrue(ledger.front(rig,LAYER).reason()!=WoundFront.Reason.READY
                                && ledger.front(rig,LAYER).source().isEmpty()
                                && !ledger.healFromStock(ctx) && grid.isEmptyBlock(secondAt)
                                && ledger.stock().size()==1 && ledger.tissue.damaged(LAYER),
                                "Second layer grew before the first fill entered a new snapshot");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(snapshotFilled(FIRST)
                                && ledger.front(rig,LAYER).reason()==WoundFront.Reason.READY
                                && ledger.front(rig,LAYER).source().orElse(null)==Direction.WEST,
                                "First fill did not become the next-layer source");
                    }
                    case 2 -> {
                        h.assertTrue(healOne(ctx,LAYER,FIRST,0),"Second leftover did not fill the next layer");
                        h.assertTrue(!ledger.healFromStock(ctx) && ledger.stock().size()==0,
                                "Same leftover succeeded twice");
                        rig.growth.read(ledger.save(),rig);
                    }
                    default -> {
                        h.assertTrue(snapshotFilled(FIRST) && snapshotFilled(LAYER)
                                && rig.growth.tissue.assimilated(LAYER)
                                && rig.connectivity().controlled(LAYER)
                                && rig.growth.stock().size()==0,"Chained repair missing after refresh");
                        reloadHolds(ctx);
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_MULTI chain=19,1,1->20,1,1 waitSnapshot=blocked nextFace=west leftover=2 consumed=2 stock=0 assimilated=2 reload=ok");
                        return true;
                    }
                }
                return false;
            }

            private boolean reject(VolumeAccess ctx,int frame) {
                if (frame==1) {
                    h.assertTrue(!ledger.tissue.registered(NATIVE_AIR) && grid.isEmptyBlock(origin.offset(NATIVE_AIR))
                            && ledger.tissue.wounds().isEmpty(),"Native air was registered");
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(NATIVE_AIR))
                            && ledger.stock().size()==1,"Unregistered air consumed leftover");
                    ledger.stock().take(Blocks.CALCITE.defaultBlockState());
                    open(FIRST);
                    open(SECOND);
                    ledger.read(rig.growth.save(),rig);
                    return false;
                }
                if (frame==2) {
                    h.assertTrue(ready(FIRST) && ready(SECOND),"Registered wounds were not ready");
                    h.assertTrue(ledger.stock().size()==0 && !ledger.healFromStock(ctx) && emptyWounds(),
                            "Empty warehouse filled a wound");
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),2);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        chosen = nearer(ctx);
                        other = chosen.equals(FIRST) ? SECOND : FIRST;
                        h.assertTrue(chosen.equals(FIRST),"Nearest wound was not the first site");
                        h.assertTrue(healOne(ctx,chosen,other,1),"First leftover did not fill exactly one wound");
                        h.assertTrue(filledCount()==1 && !ledger.healFromStock(ctx) && filledCount()==1
                                && ledger.stock().size()==1,"One call or same-tick retry filled two wounds");
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        var open = openWound();
                        h.assertTrue(open!=null && filledCount()==1,"Need one filled wound and one gap");
                        grid.setBlockAndUpdate(origin.offset(open),Blocks.GLASS.defaultBlockState());
                        ledger.protect(open);
                    }
                    case 2 -> {
                        var glass = glassWound();
                        h.assertTrue(glass!=null && ledger.front(rig,glass).reason()==WoundFront.Reason.GLASS
                                && !ledger.healFromStock(ctx) && grid.getBlockState(origin.offset(glass)).is(Blocks.GLASS)
                                && ledger.stock().size()==1 && filledCount()==1,"Glass consumed leftover");
                        grid.removeBlock(origin.offset(glass),false);
                        ledger.protect(glass);
                    }
                    case 3 -> {
                        var open = openWound();
                        h.assertTrue(open!=null && ready(open),"Wound did not reopen");
                        grid.setBlockAndUpdate(origin.offset(open),Blocks.STONE.defaultBlockState());
                        ledger.protect(open);
                    }
                    case 4 -> {
                        var filled = occupiedWound();
                        h.assertTrue(filled!=null && ledger.front(rig,filled).reason()==WoundFront.Reason.OCCUPIED
                                && !ledger.tissue.assimilated(filled) && !rig.growth.tissue.assimilated(filled)
                                && !ledger.healFromStock(ctx) && grid.getBlockState(origin.offset(filled)).is(Blocks.STONE)
                                && ledger.stock().size()==1 && filledCount()==1,"Player fill consumed leftover");
                        grid.removeBlock(origin.offset(filled),false);
                        ledger.protect(filled);
                    }
                    case 5 -> {
                        var open = openWound();
                        h.assertTrue(open!=null && ready(open),"Player fill did not reopen");
                        var veto = new GrowthTests.PlaceVeto(player,origin.offset(open),false);
                        NeoForge.EVENT_BUS.register(veto);
                        try {
                            h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(open))
                                    && ledger.stock().size()==1 && ledger.tissue.damaged(open) && filledCount()==1,
                                    "Write failure left material in both warehouse and world");
                        } finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(veto.calls==1,"Place veto never ran");
                        ledger.reserve(rig,open,open);
                    }
                    case 6 -> {
                        var open = openWound();
                        h.assertTrue(open!=null && ledger.front(rig,open).reason()==WoundFront.Reason.PROTECTED
                                && !ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(open))
                                && ledger.stock().size()==1 && filledCount()==1
                                && snapshotFilled(chosen) && ledger.tissue.assimilated(chosen)
                                && stages.size()==1,"Reserved cell consumed leftover");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==1 && copy.tissue.assimilated(chosen)
                                && copy.tissue.damaged(open) && !copy.healFromStock(ctx)
                                && grid.isEmptyBlock(origin.offset(open)) && ledger.stock().size()==1,
                                "Reload copied leftover or lost the remaining wound");
                        LogUtils.getLogger().info(
                                "FLEX_STOCK_MULTI empty=blocked nativeAir=blocked oneCall=one sameTick=blocked glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback stock=1 worldFilled=1 reload=ok chosen={}",
                                chosen.toShortString());
                        return true;
                    }
                    default -> h.fail("Unexpected reject step");
                }
                return false;
            }

            private void open(BlockPos local) {
                grid.removeBlock(origin.offset(local),false);
                rig.growth.protect(local);
            }

            private void reserveLayerSources() {
                for (var face : Direction.values()) {
                    var p = LAYER.relative(face);
                    if (!p.equals(FIRST) && rig.growth.tissue.registered(p)) rig.growth.reserve(rig,p,p);
                }
            }

            private boolean ready(BlockPos local) {
                return ledger.tissue.damaged(local) && grid.isEmptyBlock(origin.offset(local))
                        && ledger.front(rig,local).reason()==WoundFront.Reason.READY;
            }

            private boolean snapshotFilled(BlockPos local) {
                return rig.projected().cells.getBlockState(local).is(Blocks.CALCITE)
                        && rig.projected().cells.surface().getBlockState(local).is(ShellBlocks.STORM.get())
                        && rig.growth.tissue.covered().contains(local) && !rig.growth.tissue.damaged(local);
            }

            private boolean healOne(VolumeAccess ctx,BlockPos expect,BlockPos other,int stockLeft) {
                int before = filledCount();
                boolean otherWasEmpty = grid.isEmptyBlock(origin.offset(other));
                boolean ok = ledger.healFromStock(ctx);
                boolean otherHeld = otherWasEmpty ? grid.isEmptyBlock(origin.offset(other))
                        : grid.getBlockState(origin.offset(other)).is(Blocks.CALCITE);
                return ok && filledCount()==before+1 && grid.getBlockState(origin.offset(expect)).is(Blocks.CALCITE)
                        && otherHeld && ledger.stock().size()==stockLeft
                        && ledger.tissue.assimilated(expect) && !ledger.tissue.damaged(expect)
                        && (otherWasEmpty ? ledger.tissue.damaged(other) : ledger.tissue.assimilated(other));
            }

            private int filled(BlockPos local) {
                return grid.getBlockState(origin.offset(local)).is(Blocks.CALCITE) ? 1 : 0;
            }

            private int filledCount() { return filled(FIRST)+filled(secondLocal); }

            private boolean emptyWounds() {
                return grid.isEmptyBlock(firstAt) && grid.isEmptyBlock(secondAt);
            }

            private BlockPos nearer(VolumeAccess ctx) {
                return ctx.center(FIRST).distanceToSqr(ctx.player().getEyePosition())
                        <= ctx.center(SECOND).distanceToSqr(ctx.player().getEyePosition()) ? FIRST : SECOND;
            }

            private BlockPos openWound() {
                if (grid.isEmptyBlock(firstAt) && ledger.tissue.damaged(FIRST)) return FIRST;
                if (grid.isEmptyBlock(secondAt) && ledger.tissue.damaged(SECOND)) return SECOND;
                return null;
            }

            private BlockPos glassWound() {
                if (grid.getBlockState(firstAt).is(Blocks.GLASS)) return FIRST;
                if (grid.getBlockState(secondAt).is(Blocks.GLASS)) return SECOND;
                return null;
            }

            private BlockPos occupiedWound() {
                if (grid.getBlockState(firstAt).is(Blocks.STONE)) return FIRST;
                if (grid.getBlockState(secondAt).is(Blocks.STONE)) return SECOND;
                return null;
            }

            private void reloadHolds(VolumeAccess ctx) {
                var copy = new GrowthLedger((c,l) -> {});
                copy.read(rig.growth.save(),rig);
                h.assertTrue(copy.stock().size()==0 && copy.tissue.assimilated(FIRST)
                        && copy.tissue.assimilated(secondLocal) && !copy.tissue.damaged(FIRST)
                        && !copy.tissue.damaged(secondLocal) && grid.getBlockState(firstAt).is(Blocks.CALCITE)
                        && grid.getBlockState(secondAt).is(Blocks.CALCITE) && !copy.healFromStock(ctx),
                        "Reload copied leftover or lost the fill");
            }
        }.run(465);
    }
}
