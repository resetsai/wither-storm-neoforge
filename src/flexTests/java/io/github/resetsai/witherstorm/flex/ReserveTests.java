package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ReserveTests {
    private static void refuses(GameTestHelper h,Runnable change) {
        try { change.run(); } catch (IllegalStateException expected) { return; }
        h.fail("Invalid storage accepted");
    }

    private static int encoded(CompoundTag data) {
        try {
            var bytes=new ByteArrayOutputStream();
            NbtIo.writeCompressed(data,bytes);
            return bytes.size();
        } catch (IOException e) { throw new AssertionError(e); }
    }

    @GameTest(template="joint")
    public static void reservePalette(GameTestHelper h) {
        var bank=new StormReserve();
        var stone=Blocks.STONE.defaultBlockState();
        var x=Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.X);
        var y=x.setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y);
        var z=x.setValue(RotatedPillarBlock.AXIS,Direction.Axis.Z);
        long begin=System.nanoTime();
        for (int i=0;i<1_000_000;i++) bank.add(stone,1);
        long elapsed=System.nanoTime()-begin;
        bank.add(x,4);
        bank.add(y,5);
        bank.add(z,6);
        var saved=bank.save();
        int weight=encoded(saved);
        var restored=StormReserve.read(saved,null);
        h.assertTrue(restored.size()==1_000_015 && restored.variants()==4 && restored.count(stone)==1_000_000
                && restored.count(x)==4 && restored.count(y)==5 && restored.count(z)==6 && weight<512,
                "Plain palette grew per block or merged states");
        refuses(h,() -> restored.add(Blocks.CHEST.defaultBlockState(),1));
        refuses(h,() -> restored.add(stone,0));
        refuses(h,() -> restored.add(stone,-1));
        var overflow=new StormReserve();
        overflow.add(stone,Long.MAX_VALUE);
        refuses(h,() -> overflow.add(z,1));
        h.assertTrue(overflow.size()==Long.MAX_VALUE && overflow.variants()==1,"Counter wrapped");
        var bad=saved.copy();
        bad.putLong("Count",0);
        refuses(h,() -> StormReserve.read(bad,null));
        var states=saved.getList("Bulk",Tag.TAG_COMPOUND);
        states.add(states.getCompound(0).copy());
        refuses(h,() -> StormReserve.read(saved,null));
        LogUtils.getLogger().info("RESERVE_PALETTE units={} variants={} gzip={} oneMillionNs={} overflow=blocked",
                bank.size(),bank.variants(),weight,elapsed);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=540)
    public static void reserveArchive(GameTestHelper h) {
        new StormIntakeTests.Test(h,306) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                var id=rig.id();
                var root=StormReserve.directory(world,id);
                var bank=new StormReserve();
                var expected=new ArrayList<CompoundTag>();
                var state=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.EAST);
                world.setBlockAndUpdate(source,state);
                var box=(ChestBlockEntity)world.getBlockEntity(source);
                for (int i=0;i<129;i++) {
                    var item=new ItemStack(Items.DIAMOND,1+i%60);
                    item.set(DataComponents.CUSTOM_NAME,Component.literal("格 "+i));
                    box.setItem(7,item);
                    var cargo=BlockCargo.capture(world,source);
                    expected.add(cargo.save());
                    if (i==64) {
                        var before=bank.save();
                        try {
                            Files.createDirectories(root);
                            Files.createFile(root.resolve("blocked"));
                        } catch (IOException ex) { throw new AssertionError(ex); }
                        deny(() -> bank.add(cargo,id,root.resolve("blocked")));
                        h.assertTrue(before.equals(bank.save()),"Failed seal changed ownership");
                    }
                    bank.add(cargo,id,root);
                }
                var header=bank.save();
                var fresh=StormReserve.read(header,id);
                h.assertTrue(fresh.sealed()==2 && fresh.size()==129 && fresh.packed()==129
                        && header.getList("Tail",Tag.TAG_COMPOUND).size()==1,"Tail not bounded");
                for (int i:new int[]{0,1,63,64,65,112,127,128}) {
                    var cargo=fresh.inspect(id,root,i);
                    h.assertTrue(cargo.state()==state && expected.get(i).equals(cargo.save()),"NBT changed for "+i);
                }
                var leaking=header.getList("Tail",Tag.TAG_COMPOUND).getCompound(0);
                leaking.getCompound("Entity").remove("Items");
                h.assertTrue(fresh.inspect(id,root,128).save().equals(expected.get(128)),"Mutable NBT leaked");
                deny(() -> StormReserve.read(bank.save(),UUID.randomUUID()));
                deny(() -> fresh.inspect(id,root.resolve("missing"),0));
                deny(() -> fresh.inspect(id,root,129));
                var broken=bank.save();
                var pages=broken.getList("Pages",Tag.TAG_COMPOUND);
                pages.getCompound(1).putUUID("Id",pages.getCompound(0).getUUID("Id"));
                deny(() -> StormReserve.read(broken,id));
                BlockCargo.capture(world,source).remove(world,source);
                LogUtils.getLogger().info("RESERVE_ARCHIVE units=129 exact=0,1,63,64,65,112,127,128 sealed={} tail=1 gzipHeader={} wrongOwner=blocked missing=blocked failedWrite=unchanged",
                        fresh.sealed(),encoded(bank.save()));
                return true;
            }
        }.run(475);
    }
    @GameTest(template="joint",timeoutTicks=550)
    public static void swallowMovingContainer(GameTestHelper h) {
        new StormIntakeTests.Test(h,448) {
            CompoundTag expected;
            int baseline;
            @Override boolean step(VolumeAccess ctx,int frame) {
                var bank=ledger.stock();
                if (frame==0) {
                    var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.WEST);
                    world.setBlockAndUpdate(source,chest);
                    var box=(ChestBlockEntity)world.getBlockEntity(source);
                    var material=new ItemStack(Items.DIAMOND,17);
                    material.set(DataComponents.CUSTOM_NAME,Component.literal("进入风暴"));
                    box.setItem(26,material);
                    expected=BlockCargo.capture(world,source).save();
                    baseline=rig.projected().cells.occupied().size();
                    rig.setTarget("bend",8);
                    intake.start(ctx,source,source,true);
                    h.assertTrue(ledger.save().getBoolean("ToStock") && world.isEmptyBlock(source)
                            && bank.size()==0,"No debit or premature credit");
                    deny(() -> ledger.recover(ctx));
                    return false;
                }
                intake.tick(rig,world,grid);
                if (bank.size()==0) {
                    h.assertTrue(frame<110,"In transit too long "+intake.status());
                    return false;
                }
                var header=ledger.save();
                h.assertTrue(!header.contains("ToStock") && !header.contains("Cargo")
                        && header.getString("Stage").equals("STORED") && header.getLongArray("Grown").length==0
                        && world.isEmptyBlock(source) && rig.projected().cells.occupied().size()==baseline
                        && bank.size()==1 && bank.packed()==1 && displays().isEmpty(),"Two material owners");
                var again=new GrowthLedger((c,l) -> {});
                again.read(header,rig);
                again.recover(ctx);
                deny(() -> again.refund(ctx));
                h.assertTrue(again.stock().size()==1 && again.stock().inspect(rig.id(),
                        StormReserve.directory(world,rig.id()),0).save().equals(expected),"Archive replay altered payload");
                LogUtils.getLogger().info("RESERVE_FLIGHT moving=true ticks={} orientation=WEST slot26=17 stage=STORED exact=true shellDelta=0 replay=0",frame);
                return true;
            }
        }.run(470);
    }

    @GameTest(template="joint",timeoutTicks=550)
    public static void swallowAbort(GameTestHelper h) {
        new StormIntakeTests.Test(h,308) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                intake.start(ctx,source,source,true);
                intake.stop();
                admin=false;
                deny(() -> ledger.recover(ctx));
                admin=true;
                ledger.refund(ctx);
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && ledger.stock().size()==0
                        && !ledger.save().contains("ToStock"),"Refund also in archive");
                intake.start(ctx,source,source,true);
                intake.stop();
                var again=new GrowthLedger((c,l) -> {});
                again.read(ledger.save(),rig);
                again.recover(ctx);
                again.recover(ctx);
                h.assertTrue(again.stock().size()==1 && again.stock().count(Blocks.GRANITE.defaultBlockState())==1
                        && world.isEmptyBlock(source) && displays().isEmpty(),"Reload dropped, placed or duplicated material");
                LogUtils.getLogger().info("RESERVE_RECOVERY HELD=blockedAfterRevocation refund=once load=STORED recovered=1 replay=0");
                return true;
            }
        }.run(470);
    }

    @GameTest(batch="auditBatch2",template="joint")
    public static void reserveInspectRejectsNullRigContract(GameTestHelper h) {
        var reserve=new StormReserve();
        boolean threwContract=false;
        try {
            reserve.inspect(null,h.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT),0);
        } catch (IllegalStateException expected) {
            threwContract=true;
        }
        h.assertTrue(threwContract,"StormReserve.inspect(null, ...) must throw IllegalStateException, not NPE");
        LogUtils.getLogger().info("AUDIT_BATCH2_RESERVE_NULL_RIG_OK");
        h.succeed();
    }
}
