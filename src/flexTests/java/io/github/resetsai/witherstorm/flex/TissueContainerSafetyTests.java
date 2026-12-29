package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Reject, cancel, disconnect and ledger reload must not empty a player chest. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueContainerSafetyTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final BlockPos SOUTH_AIR = SITE.south();
    private static final BlockPos WEST = SITE.west();
    private static final BlockState CHEST = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.WEST);
    private static final BlockState NEIGHBOR = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
    private static final int DIRECT = net.minecraft.world.level.block.Block.UPDATE_CLIENTS
            | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void rejectKeep(GameTestHelper h) { reject(h,560); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void cancelKeep(GameTestHelper h) { cancel(h,561); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void disconnectKeep(GameTestHelper h) { disconnect(h,562); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void reloadKeep(GameTestHelper h) { reload(h,563); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void neighborChestKeep(GameTestHelper h) { neighbor(h,564); }

    private static void reject(GameTestHelper h,int index) {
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
                    placeChest(h,this,ctx,gems);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems),"Player chest missing before reject");
                        addLeftover(this);
                        h.assertTrue(!ledger.healFromStock(ctx) && playerChest(this,gems)
                                && ledger.stock().size()==1 && !ledger.tissue.assimilated(SITE),
                                "Rejected repair emptied or assimilated the player chest");
                        player.setGameMode(GameType.SPECTATOR);
                        var hit = point(h,ctx,SITE);
                        var state = grid.getBlockState(target);
                        h.assertTrue(!ctx.live() && !BlockEdits.destroy(ctx,hit,state) && playerChest(this,gems)
                                && drops(ctx,SITE).isEmpty(),"Spectator harvest emptied the player chest");
                        player.setGameMode(GameType.CREATIVE);
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems) && ledger.stock().size()==1
                                && !ledger.tissue.assimilated(SITE) && emptyAir(this),
                                "Reject path lost the player chest after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_CONTAINER_SAFE rejectKeep=1 playerChest=6 assimilated=0 stock=1 spectator=blocked drops=0");
                        return true;
                    }
                    default -> h.fail("Unexpected reject step");
                }
                return false;
            }
        }.run(465);
    }

    private static void cancel(GameTestHelper h,int index) {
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
                    placeChest(h,this,ctx,gems);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems),"Player chest missing before cancel");
                        player.setGameMode(GameType.SURVIVAL);
                        player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                        var hit = point(h,ctx,SITE);
                        var state = grid.getBlockState(target);
                        var veto = new CancelBreak(target);
                        NeoForge.EVENT_BUS.register(veto);
                        try {
                            h.assertTrue(!BlockEdits.destroy(ctx,hit,state) && veto.fired
                                    && playerChest(this,gems) && drops(ctx,SITE).isEmpty(),
                                    "Canceled break emptied the player chest");
                        } finally {
                            NeoForge.EVENT_BUS.unregister(veto);
                        }
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems) && !ledger.tissue.assimilated(SITE)
                                && emptyAir(this),"Canceled break lost the player chest after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_CONTAINER_SAFE cancelKeep=1 playerChest=6 assimilated=0 drops=0");
                        return true;
                    }
                    default -> h.fail("Unexpected cancel step");
                }
                return false;
            }
        }.run(465);
    }

    private static void disconnect(GameTestHelper h,int index) {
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
                    placeChest(h,this,ctx,gems);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems),"Player chest missing before disconnect");
                        addLeftover(this);
                        disconnected = true;
                        h.assertTrue(!ctx.live() && !ledger.healFromStock(ctx) && playerChest(this,gems)
                                && ledger.stock().size()==1,"Disconnected repair emptied the player chest");
                        var hit = point(h,ctx,SITE);
                        var state = grid.getBlockState(target);
                        h.assertTrue(!BlockEdits.destroy(ctx,hit,state) && playerChest(this,gems)
                                && drops(ctx,SITE).isEmpty(),"Disconnected harvest emptied the player chest");
                        disconnected = false;
                    }
                    case 1 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems) && ledger.stock().size()==1
                                && !ledger.tissue.assimilated(SITE) && emptyAir(this),
                                "Disconnect path lost the player chest after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_CONTAINER_SAFE disconnectKeep=1 playerChest=6 assimilated=0 stock=1 drops=0");
                        return true;
                    }
                    default -> h.fail("Unexpected disconnect step");
                }
                return false;
            }
        }.run(465);
    }

    private static void reload(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final BlockPos assimilatedAt = origin.offset(NATIVE_AIR);
            final ItemStack gems = new ItemStack(Items.EMERALD,6);
            final ItemStack diamonds = new ItemStack(Items.DIAMOND,4);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    placeChest(h,this,ctx,gems);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems),"Player chest missing before reload");
                        var copy = new GrowthLedger((c,l) -> {});
                        copy.read(ledger.save(),rig);
                        h.assertTrue(copy.tissue.damaged(SITE) && !copy.tissue.assimilated(SITE)
                                && playerChest(this,gems),"Ledger reload assimilated or emptied the player chest");
                        h.assertTrue(grid.isEmptyBlock(assimilatedAt)
                                && grid.setBlock(assimilatedAt,NEIGHBOR,DIRECT),"Cannot place assimilated chest");
                        var box = (ChestBlockEntity)grid.getBlockEntity(assimilatedAt);
                        h.assertTrue(box!=null,"Missing assimilated chest");
                        box.setItem(5,diamonds.copy());
                        ledger.tissue.assimilate(rig,NATIVE_AIR,NEIGHBOR);
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(ledger.tissue.owns(rig,NATIVE_AIR,NEIGHBOR)
                                && rig.growth.tissue.owns(rig,NATIVE_AIR,NEIGHBOR),
                                "Assimilated chest was not bound");
                        var saved = ledger.save();
                        ledger.read(saved,rig);
                        rig.growth.read(saved,rig);
                        h.assertTrue(playerChest(this,gems) && !ledger.tissue.assimilated(SITE)
                                && ledger.tissue.assimilated(NATIVE_AIR)
                                && grid.getBlockState(assimilatedAt).is(Blocks.CHEST)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity box
                                && ItemStack.matches(box.getItem(5),diamonds),
                                "Reload lost player or assimilated chest contents");
                        var hit = point(h,ctx,NATIVE_AIR);
                        h.assertTrue(!ledger.tissue.owns(rig,NATIVE_AIR,NEIGHBOR)
                                && !BlockEdits.destroy(ctx,hit,NEIGHBOR)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity kept
                                && ItemStack.matches(kept.getItem(5),diamonds)
                                && playerChest(this,gems) && drops(ctx,NATIVE_AIR).isEmpty(),
                                "Unbound reload harvest emptied a chest");
                    }
                    case 2 -> {
                        refresh(this);
                        h.assertTrue(rig.growth.tissue.owns(rig,NATIVE_AIR,NEIGHBOR)
                                && playerChest(this,gems)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity box
                                && ItemStack.matches(box.getItem(5),diamonds),
                                "Rebound reload lost chest contents or assimilation");
                        var hit = point(h,ctx,NATIVE_AIR);
                        lookAway(ctx,NATIVE_AIR);
                        h.assertTrue(!BlockEdits.destroy(ctx,hit,NEIGHBOR)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity kept
                                && ItemStack.matches(kept.getItem(5),diamonds)
                                && playerChest(this,gems) && drops(ctx,NATIVE_AIR).isEmpty(),
                                "Rejected assimilated harvest emptied a chest");
                        LogUtils.getLogger().info(
                                "FLEX_CONTAINER_SAFE reloadKeep=1 playerChest=6 assimilatedChest=4 assimilated=1 drops=0");
                        return true;
                    }
                    default -> h.fail("Unexpected reload step");
                }
                return false;
            }
        }.run(465);
    }

    private static void neighbor(GameTestHelper h,int index) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos assimilatedAt = origin.offset(NATIVE_AIR);
            final ItemStack gems = new ItemStack(Items.EMERALD,6);
            final ItemStack diamonds = new ItemStack(Items.DIAMOND,4);
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    fixture(h,this);
                    openWound(this);
                    return false;
                }
                if (frame==1) {
                    h.assertTrue(ready(this),"Registered wound was not ready");
                    placeChest(h,this,ctx,gems);
                    return false;
                }
                switch (age++) {
                    case 0 -> {
                        refresh(this);
                        h.assertTrue(playerChest(this,gems),"Player chest missing before neighbor harvest");
                        h.assertTrue(grid.isEmptyBlock(assimilatedAt)
                                && grid.setBlock(assimilatedAt,NEIGHBOR,DIRECT),"Cannot place assimilated chest");
                        var box = (ChestBlockEntity)grid.getBlockEntity(assimilatedAt);
                        h.assertTrue(box!=null,"Missing assimilated chest");
                        box.setItem(5,diamonds.copy());
                        ledger.tissue.assimilate(rig,NATIVE_AIR,NEIGHBOR);
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 1 -> {
                        h.assertTrue(rig.growth.tissue.owns(rig,NATIVE_AIR,NEIGHBOR) && playerChest(this,gems),
                                "Neighbor fixture lost assimilation or player chest");
                        player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                        var hit = point(h,ctx,NATIVE_AIR);
                        h.assertTrue(!BlockEdits.destroy(ctx,hit,NEIGHBOR)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity kept
                                && ItemStack.matches(kept.getItem(5),diamonds)
                                && playerChest(this,gems) && drops(ctx,NATIVE_AIR).isEmpty(),
                                "Adjacent assimilated harvest emptied a chest");
                    }
                    case 2 -> {
                        refresh(this);
                        h.assertTrue(grid.getBlockState(assimilatedAt).is(Blocks.CHEST)
                                && grid.getBlockEntity(assimilatedAt) instanceof ChestBlockEntity box
                                && ItemStack.matches(box.getItem(5),diamonds)
                                && playerChest(this,gems) && !ledger.tissue.assimilated(SITE)
                                && emptySouth(this) && drops(ctx,NATIVE_AIR).isEmpty(),
                                "Assimilated harvest emptied the neighboring player chest");
                        LogUtils.getLogger().info(
                                "FLEX_CONTAINER_SAFE playerChest=6 neighborChest=4 neighborHarvest=blocked assimilatedKept=1");
                        return true;
                    }
                    default -> h.fail("Unexpected neighbor step");
                }
                return false;
            }
        }.run(465);
    }

    public static final class CancelBreak {
        final BlockPos at;
        boolean fired;
        CancelBreak(BlockPos at) { this.at = at; }
        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPos().equals(at)) {
                fired = true;
                event.setCanceled(true);
            }
        }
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

    private static void placeChest(GameTestHelper h,StormIntakeTests.Test test,VolumeAccess ctx,ItemStack gems) {
        var stack = new ItemStack(Items.CHEST);
        test.player.setItemInHand(InteractionHand.MAIN_HAND,stack);
        var hit = placeAgainst(h,ctx,WEST,SITE);
        h.assertTrue(BlockEdits.place(ctx,hit,InteractionHand.MAIN_HAND)
                && test.grid.getBlockState(test.origin.offset(SITE)).is(Blocks.CHEST) && stack.getCount()==1
                && !test.ledger.tissue.assimilated(SITE),"Player chest was assimilated or not placed");
        var box = (ChestBlockEntity)test.grid.getBlockEntity(test.origin.offset(SITE));
        h.assertTrue(box!=null,"Missing player chest");
        box.setItem(5,gems.copy());
        test.rig.growth.protect(SITE);
        test.ledger.read(test.rig.growth.save(),test.rig);
    }

    private static boolean playerChest(StormIntakeTests.Test test,ItemStack gems) {
        var at = test.origin.offset(SITE);
        return test.grid.getBlockState(at).is(Blocks.CHEST)
                && test.grid.getBlockEntity(at) instanceof ChestBlockEntity box
                && ItemStack.matches(box.getItem(5),gems)
                && !test.ledger.tissue.assimilated(SITE) && test.ledger.tissue.damaged(SITE);
    }

    private static boolean emptyAir(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(NATIVE_AIR))
                && test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
    }

    private static boolean emptySouth(StormIntakeTests.Test test) {
        return test.grid.isEmptyBlock(test.origin.offset(SOUTH_AIR));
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

    private static void lookAway(VolumeAccess ctx) { lookAway(ctx,SITE); }

    private static void lookAway(VolumeAccess ctx,BlockPos local) {
        var c = ctx.center(local);
        PlayerFixture.look(ctx.player(),c.add(0,0,-3),c.add(8,0,0));
    }

    private static List<ItemEntity> drops(VolumeAccess ctx,BlockPos local) {
        var center = ctx.center(local);
        return ctx.world().getEntitiesOfClass(ItemEntity.class,new AABB(center,center).inflate(2));
    }
}
