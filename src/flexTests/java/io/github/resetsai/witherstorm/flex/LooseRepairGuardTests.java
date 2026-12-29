package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Loose items and falling sand stay pickupable and never become workshop repair stock. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LooseRepairGuardTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final BlockPos SOUTH_AIR = SITE.south();

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void looseItemNotRepair(GameTestHelper h) {
        new StormIntakeTests.Test(h,534) {
            final BlockPos target = origin.offset(SITE);
            final LooseItemFlow flow = new LooseItemFlow();
            ItemEntity calcite, sword;
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    var mouth = Vec3.atCenterOf(source).add(2,0,0);
                    calcite = drop(this,mouth,new ItemStack(Items.CALCITE,3));
                    sword = drop(this,mouth.add(0.4,0,0),new ItemStack(Items.DIAMOND_SWORD));
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(ready(this) && calcite.isAlive() && sword.isAlive()
                                && calcite.getItem().getCount()==3,"Loose items vanished before repair checks");
                        h.assertTrue(!ledger.heal(ctx,calcite) && !ledger.heal(ctx,sword)
                                && !ledger.healFromStock(ctx) && grid.isEmptyBlock(target)
                                && ledger.stock().size()==0 && ledger.tissue.damaged(SITE)
                                && calcite.isAlive() && sword.isAlive() && calcite.getItem().getCount()==3
                                && sword.getItem().is(Items.DIAMOND_SWORD),
                                "Loose item or equipment repaired the wound");
                        var center = Vec3.atCenterOf(source);
                        var report = flow.tick(world,List.of(center),i -> true,(from,to,box) -> true);
                        h.assertTrue(calcite.isAlive() && sword.isAlive() && calcite.getItem().getCount()==3
                                && ledger.stock().size()==0 && grid.isEmptyBlock(target),
                                "Airflow consumed loose items "+report);
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(!ledger.heal(ctx,calcite) && !ledger.healFromStock(ctx)
                                && grid.isEmptyBlock(target) && ledger.stock().size()==0
                                && calcite.isAlive() && calcite.getItem().getCount()==3,
                                "Repeated repair attempt consumed loose items");
                        calcite.setNoPickUpDelay();
                        calcite.playerTouch(player);
                        h.assertTrue(!calcite.isAlive() && player.getInventory().countItem(Items.CALCITE)==3
                                && sword.isAlive() && grid.isEmptyBlock(target) && ledger.stock().size()==0
                                && emptyAir(this),"Loose calcite was not pickupable");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==0 && copy.tissue.damaged(SITE)
                                && grid.isEmptyBlock(target) && !copy.healFromStock(ctx),
                                "Reload treated loose items as warehouse stock");
                        LogUtils.getLogger().info(
                                "FLEX_LOOSE_GUARD looseItem=pickupable notRepair=1 equipment=kept stock=0 wound=empty");
                        return true;
                    }
                    default -> h.fail("Unexpected loose-item step");
                }
                return false;
            }
            @Override void cleanup() {
                flow.clear();
                if (calcite!=null && calcite.isAlive()) calcite.discard();
                if (sword!=null && sword.isAlive()) sword.discard();
                super.cleanup();
            }
        }.run(465);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void sandLandNotRepair(GameTestHelper h) {
        new StormIntakeTests.Test(h,535) {
            final BlockPos target = origin.offset(SITE);
            FallingBlockEntity sand;
            BlockPos pad, start;
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    pad = source.east(3).below();
                    start = pad.above(6);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    h.assertTrue(world.isEmptyBlock(pad) && world.setBlockAndUpdate(pad,Blocks.STONE.defaultBlockState()),
                            "Missing sand pad");
                    h.assertTrue(world.isEmptyBlock(start) && world.setBlockAndUpdate(start,Blocks.SAND.defaultBlockState()),
                            "Missing falling fixture");
                    sand = FallingBlockEntity.fall(world,start,Blocks.SAND.defaultBlockState());
                    h.assertTrue(sand.isAlive(),"Missing sand entity");
                    return false;
                }
                if (sand.isAlive() && age<40) {
                    age++;
                    h.assertTrue(grid.isEmptyBlock(target) && ledger.stock().size()==0
                            && ledger.tissue.damaged(SITE) && !ledger.healFromStock(ctx),
                            "Falling sand repaired the wound");
                    return false;
                }
                refresh(this);
                h.assertTrue(sand!=null && !sand.isAlive() && world.getBlockState(pad.above()).is(Blocks.SAND)
                        && world.isEmptyBlock(start) && grid.isEmptyBlock(target) && ledger.stock().size()==0
                        && ledger.tissue.damaged(SITE) && emptyAir(this)
                        && !ledger.healFromStock(ctx) && grid.isEmptyBlock(target),
                        "Sand did not land as vanilla or became repair stock");
                LogUtils.getLogger().info("FLEX_LOOSE_GUARD sandLand=landed notRepair=1 stock=0 wound=empty");
                return true;
            }
            @Override void cleanup() {
                if (sand!=null && sand.isAlive()) sand.discard();
                if (start!=null) world.removeBlock(start,false);
                if (pad!=null) {
                    world.removeBlock(pad.above(),false);
                    world.removeBlock(pad,false);
                }
                super.cleanup();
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

    private static void refresh(StormIntakeTests.Test test) {
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static boolean ready(StormIntakeTests.Test test) {
        return test.ledger.tissue.damaged(SITE) && test.grid.isEmptyBlock(test.origin.offset(SITE))
                && test.ledger.front(test.rig,SITE).reason()==WoundFront.Reason.READY;
    }

    private static boolean emptyAir(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
    }

    private static ItemEntity drop(StormIntakeTests.Test test,Vec3 at,ItemStack stack) {
        var item = new ItemEntity(test.world,at.x,at.y,at.z,stack,0,0,0);
        test.h.assertTrue(test.world.addFreshEntity(item),"Cannot add loose item");
        return item;
    }
}
