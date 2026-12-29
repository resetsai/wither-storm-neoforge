package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Harvest a leftover-repaired workshop cell, and keep player chests on the ordinary path. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueHarvestRepairTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final BlockPos SOUTH_AIR = SITE.south();
    private static final BlockPos WEST = SITE.west();
    @GameTest(template = "joint",timeoutTicks = 500)
    public static void harvestRepairPrecise(GameTestHelper h) { harvest(h,530,true); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void harvestRepairOrdinary(GameTestHelper h) { harvest(h,531,false); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void harvestPlayerChest(GameTestHelper h) { playerChest(h,532); }

    private static void harvest(GameTestHelper h,int index,boolean silk) {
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
                    addLeftover(this);
                    h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CALCITE)
                            && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                            && !ledger.tissue.damaged(SITE),"Leftover did not fill the registered wound");
                    rig.growth.read(ledger.save(),rig);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(repaired(this),"Repair missing after refresh");
                        var hit = point(h,ctx,SITE);
                        var state = grid.getBlockState(target);
                        h.assertTrue(state.is(Blocks.CALCITE) && ledger.tissue.owns(rig,SITE,state),
                                "Repaired cell lost assimilation");
                        lookAway(ctx);
                        h.assertTrue(!BlockEdits.destroy(ctx,hit,state) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && ledger.tissue.assimilated(SITE) && drops(ctx).isEmpty(),
                                "Stale aim harvested the repaired cell");
                        tool(this,silk);
                        var aimed = point(h,ctx,SITE);
                        h.assertTrue(BlockEdits.destroy(ctx,aimed,state),"Cannot harvest repaired cell");
                        h.assertTrue(!BlockEdits.destroy(ctx,aimed,state),"Repeated harvest replayed");
                    }
                    case 1 -> {
                        refresh(this);
                        var items = drops(ctx);
                        h.assertTrue(grid.isEmptyBlock(target) && items.size()==1
                                && grid.getEntitiesOfClass(ItemEntity.class,new AABB(target).inflate(2)).isEmpty()
                                && ledger.stock().size()==0 && !ledger.tissue.assimilated(SITE),
                                "Harvest left the cell, stock or extra drops");
                        var result = items.getFirst().getItem();
                        h.assertTrue(result.getCount()==1 && (silk ? result.is(Items.CALCITE)
                                : result.is(ShellBlocks.STORM.get().asItem()) && !result.is(Items.CALCITE)),
                                "Wrong harvest output");
                        items.getFirst().discard();
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.stock().size()==0 && !copy.tissue.assimilated(SITE)
                                && grid.isEmptyBlock(target) && emptyAir(this),
                                "Reload restored the harvested cell or leftover");
                        LogUtils.getLogger().info(
                                silk ? "FLEX_REPAIR_HARVEST precise=calcite drops=1 stock=0 assimilated=0 replay=0"
                                        : "FLEX_REPAIR_HARVEST ordinary=storm_block drops=1 calcite=0 stock=0 assimilated=0 replay=0");
                        return true;
                    }
                    default -> h.fail("Unexpected harvest step");
                }
                return false;
            }
        }.run(465);
    }

    private static void playerChest(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final ItemStack gems = new ItemStack(Items.EMERALD,6);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    var stack = new ItemStack(Items.CHEST);
                    player.setItemInHand(InteractionHand.MAIN_HAND,stack);
                    var hit = placeAgainst(h,ctx,WEST,SITE);
                    h.assertTrue(BlockEdits.place(ctx,hit,InteractionHand.MAIN_HAND)
                            && grid.getBlockState(target).is(Blocks.CHEST) && stack.getCount()==1
                            && !ledger.tissue.assimilated(SITE),"Player chest was assimilated or not placed");
                    var box = (ChestBlockEntity)grid.getBlockEntity(target);
                    h.assertTrue(box!=null,"Missing player chest");
                    box.setItem(5,gems.copy());
                    rig.growth.protect(SITE);
                    ledger.read(rig.growth.save(),rig);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(grid.getBlockState(target).is(Blocks.CHEST)
                                && !ledger.tissue.assimilated(SITE) && ledger.tissue.damaged(SITE)
                                && emptyAir(this),"Player chest claimed tissue");
                        addLeftover(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && grid.getBlockState(target).is(Blocks.CHEST)
                                && ledger.stock().size()==1 && !ledger.tissue.assimilated(SITE),
                                "Leftover overwrote the player chest");
                        player.setGameMode(GameType.SURVIVAL);
                        player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                        var hit = point(h,ctx,SITE);
                        var state = grid.getBlockState(target);
                        h.assertTrue(BlockEdits.destroy(ctx,hit,state),"Cannot break player chest");
                    }
                    case 1 -> {
                        refresh(this);
                        var items = drops(ctx);
                        int chests = 0, emeralds = 0, storms = 0;
                        for (var drop : items) {
                            var stack = drop.getItem();
                            if (stack.is(Items.CHEST)) chests += stack.getCount();
                            else if (stack.is(Items.EMERALD)) emeralds += stack.getCount();
                            else if (stack.is(ShellBlocks.STORM.get().asItem())) storms += stack.getCount();
                        }
                        h.assertTrue(grid.isEmptyBlock(target) && chests==1 && emeralds==6 && storms==0
                                && ledger.stock().size()==1 && !ledger.tissue.assimilated(SITE)
                                && emptyAir(this),"Player chest used assimilation destroy rules");
                        items.forEach(ItemEntity::discard);
                        LogUtils.getLogger().info(
                                "FLEX_REPAIR_HARVEST playerChest=ordinary chest=1 gems=6 storm=0 assimilated=0 stock=1");
                        return true;
                    }
                    default -> h.fail("Unexpected player-chest step");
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

    private static boolean repaired(StormIntakeTests.Test test) {
        return test.rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                && test.rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                && test.rig.growth.tissue.covered().contains(SITE) && !test.rig.growth.tissue.damaged(SITE)
                && test.rig.growth.stock().size()==0;
    }

    private static boolean emptyAir(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
    }

    private static ProjectedGrid.Hit point(GameTestHelper h,VolumeAccess ctx,BlockPos local) {
        var c = ctx.center(local);
        PlayerFixture.look(ctx.player(),c.add(0,0,-3),c);
        var hit = Aim.pick(ctx.player(),ctx.rig().projected());
        h.assertTrue(hit!=null && hit.pos().equals(local),"Did not hit " + local);
        return hit;
    }

    private static ProjectedGrid.Hit placeAgainst(GameTestHelper h,VolumeAccess ctx,BlockPos solid,BlockPos empty) {
        var from = ctx.center(empty);
        var onto = ctx.center(solid);
        PlayerFixture.look(ctx.player(),from,onto);
        var hit = Aim.pick(ctx.player(),ctx.rig().projected());
        h.assertTrue(hit!=null && hit.pos().equals(solid),"Did not hit placement face " + solid);
        return hit;
    }

    private static void lookAway(VolumeAccess ctx) {
        var c = ctx.center(SITE);
        PlayerFixture.look(ctx.player(),c.add(0,0,-3),c.add(8,0,0));
    }

    private static void tool(StormIntakeTests.Test test,boolean silk) {
        if (!silk) {
            test.player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            return;
        }
        var pick = new ItemStack(Items.DIAMOND_PICKAXE);
        pick.enchant(test.world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolderOrThrow(Enchantments.SILK_TOUCH),1);
        test.player.setItemInHand(InteractionHand.MAIN_HAND,pick);
    }

    private static List<ItemEntity> drops(VolumeAccess ctx) {
        var center = ctx.center(SITE);
        return ctx.world().getEntitiesOfClass(ItemEntity.class,new AABB(center,center).inflate(2));
    }
}
