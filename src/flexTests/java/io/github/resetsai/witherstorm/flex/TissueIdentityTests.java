package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueIdentityTests {
    private static final BlockPos SITE = new BlockPos(19,1,0), OTHER = SITE.east();
    private static final BlockState CHEST = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
    private static final int DIRECT = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private abstract static class Test extends StormIntakeTests.Test {
        final BlockPos at = origin.offset(SITE);
        final TissueBook book = rig.growth.tissue;
        final ItemStack gems = new ItemStack(Items.EMERALD,6);
        RandomizableContainerBlockEntity first;

        Test(GameTestHelper h,int index) { super(h,index); }

        void install(BlockState state) {
            h.assertTrue(grid.isEmptyBlock(at) && grid.setBlock(at,state,DIRECT),"Occupied site");
            first = (RandomizableContainerBlockEntity)grid.getBlockEntity(at);
            first.setItem(5,gems.copy());
            book.assimilate(rig,SITE,state);
        }

        ProjectedGrid.Hit point(VolumeAccess ctx,BlockPos local) {
            var c = ctx.center(local);
            PlayerFixture.look(player,c.add(0,0,-3),c);
            var hit = Aim.pick(player,rig.projected());
            h.assertTrue(hit!=null && hit.pos().equals(local),"Did not hit " + local);
            return hit;
        }

        void replace() {
            first.clearContent();
            grid.removeBlockEntity(at);
            var box = new ChestBlockEntity(at,CHEST);
            grid.setBlockEntity(box);
            box.setItem(5,gems.copy());
            h.assertTrue(box!=first && grid.getBlockEntity(at)==box && first.isRemoved(),"Replacement failed");
        }

        List<ItemEntity> drops(VolumeAccess ctx) {
            h.assertTrue(grid.getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(2)).isEmpty(),"Storage leak");
            var center = ctx.center(SITE);
            return world.getEntitiesOfClass(ItemEntity.class,new AABB(center,center).inflate(2));
        }
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void playerChestCannotClaimTissue(GameTestHelper h) {
        new Test(h,215) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) { install(CHEST); return false; }
                var stack = new ItemStack(Items.CHEST);
                player.setItemInHand(InteractionHand.MAIN_HAND,stack);
                var hit = point(ctx,OTHER.south());
                h.assertTrue(!BlockEdits.place(ctx,hit,InteractionHand.MAIN_HAND)
                        && grid.isEmptyBlock(ctx.address(OTHER)) && grid.getBlockState(at)==CHEST
                        && grid.getBlockEntity(at)==first && book.assimilated(SITE)
                        && ItemStack.matches(first.getItem(5),gems) && stack.getCount()==1,"Chest merge usurped tissue");
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER merge=denied playerStack=1 contents=6");
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void temporaryJoin(GameTestHelper h) {
        new Test(h,216) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                var other = ctx.address(OTHER);
                if (frame==0) { install(CHEST); return false; }
                if (frame==1) {
                    grid.setBlock(at,CHEST.setValue(ChestBlock.TYPE,ChestType.LEFT),DIRECT);
                    grid.setBlock(other,CHEST.setValue(ChestBlock.TYPE,ChestType.RIGHT),DIRECT);
                    return false;
                }
                if (frame==2) {
                    h.assertTrue(book.assimilated(SITE) && grid.getBlockEntity(at)==first,"Transient join erased identity");
                    for (var p : List.of(SITE,OTHER)) {
                        var hit = point(ctx,p);
                        var state = grid.getBlockState(ctx.address(p));
                        h.assertTrue(!FlexMenus.open(ctx,hit,state) && !BlockEdits.destroy(ctx,hit,state),
                                "Paired menu or break allowed from " + p);
                    }
                    h.assertTrue(drops(ctx).isEmpty() && ItemStack.matches(first.getItem(5),gems),"Pair changed contents");
                    grid.setBlock(other,Blocks.AIR.defaultBlockState(),DIRECT);
                    grid.setBlock(at,CHEST,DIRECT);
                    return false;
                }
                h.assertTrue(book.assimilated(SITE) && BlockEdits.destroy(ctx,point(ctx,SITE),CHEST),"Lost single chest");
                var items = drops(ctx);
                h.assertTrue(first.isEmpty() && items.size()==1 && items.getFirst().getItem().is(ShellBlocks.STORM.get().asItem())
                        && !items.getFirst().getItem().has(DataComponents.CONTAINER),"Unsafe ordinary drops");
                items.getFirst().discard();
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER externalJoin=blockedBoth split=ok ordinary=storm contents=0");
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void sameStateForeignChest(GameTestHelper h) { swap(h,217,Hook.NONE); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void sameDataBreakCallback(GameTestHelper h) { swap(h,218,Hook.BREAK); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void sameDataOutputCallback(GameTestHelper h) { swap(h,223,Hook.SPAWN); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void changedInventoryOnPermission(GameTestHelper h) { swap(h,224,Hook.PERMISSION); }

    private enum Hook { NONE, PERMISSION, BREAK, SPAWN }

    public static final class Swap {
        final Test test;
        final Hook hook;
        boolean fired;
        Swap(Test test,Hook hook) { this.test = test; this.hook = hook; }
        @SubscribeEvent public void onPermission(VolumeActionEvent event) {
            if (hook==Hook.PERMISSION && event.operation==VolumeActionEvent.Operation.BREAK && event.address.equals(test.at)) {
                fired = true;
                test.first.setItem(5,test.gems.copyWithCount(4));
            }
        }
        @SubscribeEvent public void onSpawn(EntityJoinLevelEvent event) {
            if (hook==Hook.SPAWN && event.getEntity() instanceof ItemEntity item && item.level()==test.world
                    && item.position().distanceToSqr(test.access(test.player).center(SITE))<4) {
                fired = true;
                test.replace();
            }
        }
        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (hook==Hook.BREAK && event.getPos().equals(test.at)) {
                fired = true;
                test.replace();
            }
        }
    }

    private static void swap(GameTestHelper h,int index,Hook hook) {
        new Test(h,index) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) { install(CHEST); return false; }
                if (frame==1) {
                    if (hook!=Hook.NONE) {
                        var event = new Swap(this,hook);
                        NeoForge.EVENT_BUS.register(event);
                        try { h.assertTrue(!BlockEdits.destroy(ctx,point(ctx,SITE),CHEST) && event.fired,"Foreign chest harvested"); }
                        finally { NeoForge.EVENT_BUS.unregister(event); }
                    } else replace();
                    return false;
                }
                if (hook==Hook.PERMISSION) {
                    h.assertTrue(book.assimilated(SITE) && grid.getBlockEntity(at)==first && drops(ctx).isEmpty()
                            && ItemStack.matches(first.getItem(5),gems.copyWithCount(4)),"Changed inventory harvested");
                    LogUtils.getLogger().info("FLEX_TISSUE_OWNER permissionMutation=denied currentContents=4 drops=0");
                    return true;
                }
                h.assertTrue(!book.assimilated(SITE) && book.damaged(SITE) && book.covered().isEmpty()
                        && rig.growth.front(rig,SITE).reason()==WoundFront.Reason.OCCUPIED
                        && grid.getBlockEntity(at) instanceof ChestBlockEntity box && ItemStack.matches(box.getItem(5),gems)
                        && drops(ctx).isEmpty(),"Unrelated replacement inherited ownership");
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER sameState=true sameData=true callback={} covered=false foreign=6 drops=0",hook);
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void chestRotation(GameTestHelper h) { rotate(h,219,true); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void barrelRotation(GameTestHelper h) { rotate(h,220,false); }

    private static void rotate(GameTestHelper h,int index,boolean chest) {
        new Test(h,index) {
            final BlockState initial = chest ? CHEST : Blocks.BARREL.defaultBlockState();
            final BlockState next = chest ? CHEST.setValue(ChestBlock.FACING,Direction.EAST)
                    : initial.setValue(BarrelBlock.FACING,Direction.UP);
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) { install(initial); return false; }
                if (frame==1) {
                    grid.setBlock(at,next,DIRECT);
                    first.setItem(5,gems.copyWithCount(2));
                    var data = first.saveWithFullMetadata(grid.registryAccess());
                    data.putString("CustomName",Component.Serializer.toJson(Component.literal("已改向"),grid.registryAccess()));
                    first.loadWithComponents(data,grid.registryAccess());
                    return false;
                }
                h.assertTrue(grid.getBlockEntity(at)==first && book.assimilated(SITE) && book.matches(SITE,next),
                        "Same container lost during rotation");
                if (frame==2) {
                    var copy = rig.growth.save();
                    rig.growth.read(copy,rig);
                    h.assertTrue(rig.growth.save().equals(copy),"Provenance round-trip mismatch");
                    return false;
                }
                var tool = new ItemStack(Items.DIAMOND_PICKAXE);
                tool.enchant(world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                        .getHolderOrThrow(Enchantments.SILK_TOUCH),1);
                player.setItemInHand(InteractionHand.MAIN_HAND,tool);
                h.assertTrue(BlockEdits.destroy(ctx,point(ctx,SITE),next),"Silk failed");
                var drops = drops(ctx);
                h.assertTrue(drops.size()==1 && first.isEmpty(),"Silk scattered items");
                var item = drops.getFirst().getItem();
                h.assertTrue(item.is(next.getBlock().asItem()) && item.getCount()==1
                        && item.get(DataComponents.BLOCK_STATE).apply(initial)==next
                        && Component.literal("已改向").equals(item.get(DataComponents.CUSTOM_NAME))
                        && ItemStack.matches(item.get(DataComponents.CONTAINER).getStackInSlot(5),gems.copyWithCount(2)),
                        "Silk did not preserve current facing, name and inventory");
                drops.getFirst().discard();
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER rotation={} silk=1 currentName=ok currentContents=2",chest?"EAST":"UP");
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void repairsRelayLoad(GameTestHelper h) {
        new RigFixture(h,221,true) {
            @Override boolean sample() {
                var tested = List.of(Blocks.STONE,Blocks.GRASS_BLOCK,Blocks.ROOTED_DIRT,Blocks.OAK_LOG,
                        Blocks.QUARTZ_PILLAR,Blocks.BASALT,Blocks.BONE_BLOCK);
                var at = origin.offset(SITE);
                var tissue = rig.growth.tissue;
                var failures = new ArrayList<Block>();
                tissue.register(rig,OTHER,Blocks.STONE.defaultBlockState());
                tissue.damage(OTHER);
                for (var block : tested) {
                    var state = block.defaultBlockState();
                    grid.setBlock(at,state,DIRECT);
                    tissue.assimilate(rig,SITE,state);
                    var cells = CellGrid.capture(grid,origin,rig.projected().cells,true);
                    var links = Connectivity.analyze(cells,true);
                    var front = WoundFront.inspect(cells,OTHER,tissue::registered,tissue::damaged,
                            p -> !p.equals(OTHER) && !p.equals(SITE),links::rooted);
                    if (!links.controlled(SITE) || front.source().orElse(null)!=Direction.WEST) failures.add(block);
                }
                h.assertTrue(failures.isEmpty(),"Unusable solid supports " + failures);
                for (var block : List.of(Blocks.CHEST,Blocks.BARREL,Blocks.GLASS)) {
                    grid.setBlock(at,block.defaultBlockState(),DIRECT);
                    var cells = CellGrid.capture(grid,origin,rig.projected().cells,true);
                    var links = Connectivity.analyze(cells,true);
                    var front = WoundFront.inspect(cells,OTHER,tissue::registered,tissue::damaged,
                            p -> !p.equals(OTHER) && !p.equals(SITE),links::rooted);
                    h.assertTrue(!links.controlled(SITE) && front.source().isEmpty(),"Device or glass transmitted a repair");
                }
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER solidSupports={} nextFace=west nonSupports=chest,barrel,glass",tested.size());
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void deliveredGrassStartsNextLayer(GameTestHelper h) {
        new StormIntakeTests.Test(h,222) {
            final BeamExcavation beam = new BeamExcavation();
            int received;

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    var book = rig.growth.tissue;
                    for (var p : List.of(SITE,OTHER)) {
                        book.register(rig,p,Blocks.STONE.defaultBlockState());
                        book.damage(p);
                    }
                    // Only SITE may relay the second repair. Reserve every other adjacent tissue.
                    for (var d : Direction.values()) {
                        var p = OTHER.relative(d);
                        if (!p.equals(SITE) && book.registered(p)) rig.growth.reserve(rig,p,p);
                    }
                    ledger.read(rig.growth.save(),rig);
                    world.setBlockAndUpdate(source,Blocks.GRASS_BLOCK.defaultBlockState());
                    world.setBlockAndUpdate(source.south(),Blocks.STONE.defaultBlockState());
                    beam.start(player,source,source.south());
                    return false;
                }
                h.assertTrue(frame<48,"Missing beam delivery " + beam.status());
                var mouth = Vec3.atCenterOf(source).add(0,0,-6);
                if (received==0) h.assertTrue(ledger.front(rig,OTHER).source().isEmpty(),"Premature repair");
                if (received==1) h.assertTrue(ledger.front(rig,OTHER).source().orElse(null)==Direction.WEST
                        && rig.connectivity().controlled(SITE),"Delivered grass did not support second wound");
                if (received==2) {
                    h.assertTrue(world.isEmptyBlock(source) && world.isEmptyBlock(source.south())
                            && grid.getBlockState(ctx.address(SITE)).is(Blocks.GRASS_BLOCK)
                            && grid.getBlockState(ctx.address(OTHER)).is(Blocks.STONE)
                            && rig.growth.tissue.assimilated(SITE) && rig.growth.tissue.assimilated(OTHER)
                            && rig.connectivity().controlled(OTHER),"Wrong two-layer result");
                    LogUtils.getLogger().info("FLEX_TISSUE_OWNER delivered=grass_block,stone chained=west rooted=2 consumed=2");
                    return true;
                }
                var hit = world.clip(new ClipContext(mouth,Vec3.atCenterOf(source.south()),ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.ANY,player));
                for (var item : beam.tick(world,mouth,hit)) {
                    var p = received==0 ? SITE : OTHER;
                    h.assertTrue(ledger.heal(ctx,item) && !item.isAlive() && ledger.tissue.assimilated(p),
                            "Delivery could not repair " + p);
                    received++;
                    rig.growth.read(ledger.save(),rig);
                }
                return false;
            }

            @Override void cleanup() {
                beam.stop();
                if (source!=null) world.removeBlock(source.south(),false);
                super.cleanup();
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void wetChestCannotEscapePolicy(GameTestHelper h) {
        new Test(h,229) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                var wet = CHEST.setValue(ChestBlock.WATERLOGGED,true);
                if (frame==0) { install(CHEST); return false; }
                if (frame==1) {
                    grid.setBlock(at,wet,DIRECT);
                    return false;
                }
                if (frame==2) {
                    h.assertTrue(book.assimilated(SITE) && !book.covered().contains(SITE)
                            && !BlockEdits.destroy(ctx,point(ctx,SITE),wet)
                            && grid.getBlockEntity(at)==first && ItemStack.matches(first.getItem(5),gems),
                            "Waterlogging exposed an ordinary break");
                    grid.setBlock(at,CHEST,DIRECT);
                    return false;
                }
                h.assertTrue(book.owns(rig,SITE,CHEST) && book.covered().contains(SITE)
                        && ItemStack.matches(first.getItem(5),gems) && drops(ctx).isEmpty(),"Drying lost owner or inventory");
                LogUtils.getLogger().info("FLEX_TISSUE_OWNER waterlogged=suspended dry=covered currentContents=6 drops=0");
                return true;
            }
        }.run(470);
    }
}
