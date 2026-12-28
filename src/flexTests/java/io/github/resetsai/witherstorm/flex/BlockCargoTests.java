package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BlockCargoTests {
    private static final BlockPos SITE = new BlockPos(19,1,0);
    private static final class Interrupted extends RuntimeException {}

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void cargoConservation(GameTestHelper h) {
        new StormIntakeTests.Test(h,159) {
            BlockCargo original;
            final BlockPos target = origin.offset(SITE);
            final BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.EAST);
            final BlockState barrel = Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING,Direction.UP);
            final ItemStack gems = new ItemStack(Items.DIAMOND,7);
            final ItemStack tool = new ItemStack(Items.IRON_PICKAXE);
            final Component name = Component.literal("潮汐储备");

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    var note = new CompoundTag();
                    note.putInt("sample",97);
                    gems.set(DataComponents.CUSTOM_NAME,Component.literal("试样"));
                    gems.set(DataComponents.CUSTOM_DATA,CustomData.of(note));
                    tool.setDamageValue(81);
                    refuseInvalid(ctx);
                    axis(ctx);
                    return false;
                }
                if (frame==1) {
                    refund(ctx);
                    return false;
                }
                if (frame==2) {
                    for (String stage : new String[]{"PREPARED","INSTALLING","REFUNDING"}) crash(ctx,stage);
                    return false;
                }
                if (frame==3) {
                    original = supply(chest);
                    rig.setTarget("bend",4);
                    intake.start(ctx,source,source);
                    h.assertTrue(ledger.save().getCompound("Cargo").equals(original.save())
                            && world.isEmptyBlock(source) && grid.isEmptyBlock(target),"Invalid chest escrow");
                    deny(() -> ledger.recover(ctx));
                    return false;
                }
                intake.tick(rig,world,grid);
                if (grid.isEmptyBlock(target)) {
                    h.assertTrue(frame<100,"Chest flight stopped " + intake.status());
                    return false;
                }
                if (rig.projected().cells.getBlockState(SITE)!=chest) return false;
                h.assertTrue(original.matches(grid,target) && !ledger.save().contains("Cargo")
                        && ledger.save().getString("Stage").equals("DONE") && world.isEmptyBlock(source)
                        && displays().isEmpty(),"Ledger retained inventory or lost chest");
                var image = grid.getChunkSource().chunkMap.read(new ChunkPos(target)).join().orElseThrow();
                original.verifyStored(image,target);
                var records = image.getList("block_entities",Tag.TAG_COMPOUND);
                for (int i=0;i<records.size();i++) {
                    var tag = records.getCompound(i);
                    if (tag.getInt("x")==target.getX() && tag.getInt("y")==target.getY() && tag.getInt("z")==target.getZ())
                        tag.remove("Items");
                }
                deny(() -> original.verifyStored(image,target));
                var silk = original.silk(grid.registryAccess());
                h.assertTrue(silk.is(Items.CHEST) && !silk.has(DataComponents.BLOCK_ENTITY_DATA)
                        && name.equals(silk.get(DataComponents.CUSTOM_NAME))
                        && ItemStack.matches(gems,silk.get(DataComponents.CONTAINER).getStackInSlot(4))
                        && ItemStack.matches(tool,silk.get(DataComponents.CONTAINER).getStackInSlot(26)),
                        "Silk lost container components");
                original.remove(grid,target);
                deny(() -> original.remove(grid,target));
                ledger.recover(ctx);
                h.assertTrue(grid.isEmptyBlock(target) && world.isEmptyBlock(source)
                        && grid.getEntitiesOfClass(ItemEntity.class,new AABB(target).inflate(2)).isEmpty(),
                        "Drop, duplicate or replay after break");
                var hit = new BlockHitResult(Vec3.atCenterOf(source),Direction.UP,source,false);
                var placement = new BlockPlaceContext(player,InteractionHand.MAIN_HAND,silk,hit);
                h.assertTrue(((BlockItem)silk.getItem()).place(placement).consumesAction(),"Vanilla chest placement failed");
                var box = (RandomizableContainerBlockEntity)world.getBlockEntity(source);
                h.assertTrue(world.getBlockState(source)==chest && box!=null && name.equals(box.getCustomName())
                        && ItemStack.matches(gems,box.getItem(4)) && ItemStack.matches(tool,box.getItem(26)),
                        "Vanilla item lost state or components");
                BlockCargo.capture(world,source).remove(world,source);
                h.assertTrue(displays().isEmpty(),"Ordinary removal scattered contents");
                LogUtils.getLogger().info("FLEX_CARGO_TEST movingChest=EAST name=ok slots=4,26 diamond=7 damage=81 disk=ok alteredDisk=refused silk=placed ordinaryDrops=0 replay=0");
                return true;
            }

            BlockCargo supply(BlockState state) {
                world.setBlockAndUpdate(source,state);
                var box = (RandomizableContainerBlockEntity)world.getBlockEntity(source);
                var tag = box.saveWithFullMetadata(world.registryAccess());
                tag.putString("CustomName",Component.Serializer.toJson(name,world.registryAccess()));
                box.loadWithComponents(tag,world.registryAccess());
                box.setItem(4,gems.copy());
                box.setItem(26,tool.copy());
                return BlockCargo.capture(world,source);
            }

            void refuseInvalid(VolumeAccess ctx) {
                var old = ledger.save();
                world.setBlockAndUpdate(source,Blocks.FURNACE.defaultBlockState());
                deny(() -> intake.start(ctx,source,source));
                world.setBlock(source,chest.setValue(ChestBlock.TYPE,ChestType.LEFT),Block.UPDATE_KNOWN_SHAPE);
                deny(() -> intake.start(ctx,source,source));
                world.setBlockAndUpdate(source,chest);
                var box = (RandomizableContainerBlockEntity)world.getBlockEntity(source);
                box.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON,11);
                deny(() -> intake.start(ctx,source,source));
                h.assertTrue(box.getLootTable()!=null,"Generated deferred loot");
                box.setLootTable(null);
                world.setBlockAndUpdate(source,barrel.setValue(BarrelBlock.OPEN,true));
                deny(() -> intake.start(ctx,source,source));
                world.removeBlock(source,false);
                var side = source.west();
                world.setBlockAndUpdate(side,chest);
                var active = (RandomizableContainerBlockEntity)world.getBlockEntity(side);
                active.startOpen(player);
                deny(() -> BlockCargo.capture(world,side));
                active.stopOpen(player);
                world.removeBlock(side,false);
                h.assertTrue(old.equals(ledger.save()) && displays().isEmpty(),"Refusal changed receipt");
                LogUtils.getLogger().info("FLEX_CARGO_TEST furnace,doubleChest,lootTable,openBarrel,activeChest=refused debits=0");
            }

            void axis(VolumeAccess ctx) {
                var log = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.X);
                world.setBlockAndUpdate(source,log);
                var expected = BlockCargo.capture(world,source);
                intake.start(ctx,source,source);
                intake.stop();
                h.assertTrue(ledger.save().getCompound("Cargo").equals(expected.save()),"Lost axis in HELD");
                ledger.refund(ctx);
                h.assertTrue(world.getBlockState(source)==log && !ledger.save().contains("Cargo"),"Axis lost on refund");
                expected.remove(world,source);
            }

            void refund(VolumeAccess ctx) {
                var cargo = supply(barrel);
                var box = (RandomizableContainerBlockEntity)world.getBlockEntity(source);
                box.getItem(4).shrink(1);
                deny(() -> cargo.remove(world,source));
                box.setItem(4,gems.copy());
                intake.start(ctx,source,source);
                intake.stop();
                h.assertTrue(box.isEmpty() && displays().isEmpty(),"Old inventory or preview survived");
                var copy = ledger.save();
                var corrupt = copy.copy();
                corrupt.getCompound("Cargo").getCompound("Entity").putString("id","minecraft:furnace");
                deny(() -> BlockCargo.read(corrupt.getCompound("Cargo")));
                var restored = new GrowthLedger((c,l) -> {});
                restored.read(copy);
                var veto = new GrowthTests.PlaceVeto(player,source,false);
                NeoForge.EVENT_BUS.register(veto);
                try { deny(() -> restored.refund(ctx)); }
                finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(veto.calls==1 && copy.equals(restored.save()) && world.isEmptyBlock(source)
                        && displays().isEmpty(),"Veto duplicated or lost inventory");
                restored.refund(ctx);
                deny(() -> restored.refund(ctx));
                restored.recover(ctx);
                h.assertTrue(!restored.save().contains("Cargo") && cargo.matches(world,source),"Barrel refund lost data");
                cargo.verifyStored(world.getChunkSource().chunkMap.read(new ChunkPos(source)).join().orElseThrow(),source);
                cargo.remove(world,source);
                // Simulate process replacement. The old in-memory test journal is no longer authoritative.
                ledger.read(restored.save());
                LogUtils.getLogger().info("FLEX_CARGO_TEST logAxis=X barrel=UP itemMutation=refused veto=rolledBack heldReload=refunded disk=ok drops=0");
            }

            void crash(VolumeAccess ctx,String fault) {
                var cargo = supply(chest);
                var before = new GrowthLedger((c,log) -> {
                    if (log.save().getString("Stage").equals(fault)) throw new Interrupted();
                });
                try {
                    var ticket = before.beginFlight(ctx,source,p -> {});
                    if (fault.equals("REFUNDING")) {
                        before.release(ticket);
                        before.refund(ctx);
                    } else before.arrive(ctx,ticket,() -> {});
                    h.fail("Missing fault " + fault);
                } catch (Interrupted expected) {}
                var restored = new GrowthLedger((c,l) -> {});
                restored.read(before.save());
                if (fault.equals("PREPARED")) {
                    var box = (RandomizableContainerBlockEntity)world.getBlockEntity(source);
                    box.getItem(4).shrink(1);
                    deny(() -> restored.recover(ctx));
                    box.setItem(4,gems.copy());
                    restored.recover(ctx);
                    h.assertTrue(restored.save().getString("Stage").equals("CANCELED"),"PREPARED replay");
                    cargo.remove(world,source);
                } else {
                    deny(() -> restored.recover(ctx));
                    deny(() -> restored.refund(ctx));
                    h.assertTrue(world.isEmptyBlock(source) && grid.isEmptyBlock(target),"Replayed uncertain write");
                    boolean install = fault.equals("INSTALLING");
                    var level = install ? grid : world;
                    var at = install ? target : source;
                    cargo.place(level,at); // Simulate the other crash boundary, write happened before acknowledgement.
                    var box = (RandomizableContainerBlockEntity)level.getBlockEntity(at);
                    box.getItem(4).shrink(1);
                    deny(() -> restored.recover(ctx));
                    box.setItem(4,gems.copy());
                    restored.recover(ctx);
                    h.assertTrue(restored.save().getString("Stage").equals(install ? "DONE" : "REFUNDED"),"Missing receipt");
                    cargo.remove(level,at);
                    restored.recover(ctx);
                }
                h.assertTrue(!restored.save().contains("Cargo") && world.isEmptyBlock(source)
                        && grid.isEmptyBlock(target) && displays().isEmpty(),"Terminal inventory or duplicate");
                LogUtils.getLogger().info("FLEX_CARGO_TEST crash={} changedInventory=refused terminal={} replay=0",fault,restored.save().getString("Stage"));
            }

            @Override void cleanup() {
                if (source!=null && world.getBlockEntity(source) instanceof RandomizableContainerBlockEntity box) {
                    box.setLootTable(null);
                    box.clearContent();
                }
                super.cleanup();
            }
        }.run(570);
    }
}
