package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Workshop tests exercise a live chunk receipt, including rollback after the actual region write. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueRepairReceiptTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);

    @GameTest(template="joint",timeoutTicks=500)
    public static void stockRepairChunkRefused(GameTestHelper h) { check(h,680,Failure.CHUNK); }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stockRepairCheckpointRefused(GameTestHelper h) { check(h,681,Failure.STOCK); }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringRepairDiskRollback(GameTestHelper h) { check(h,682,Failure.RING); }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stockRepairLatePermission(GameTestHelper h) { check(h,683,Failure.PERMISSION); }

    @GameTest(template="joint",timeoutTicks=560)
    public static void swallowPastRepairedPanel(GameTestHelper h) {
        new StormIntakeTests.Test(h,684) {
            boolean filled;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    grid.removeBlock(origin.offset(SITE),false);
                    rig.growth.protect(SITE);
                    ledger.read(rig.growth.save(),rig);
                    world.setBlockAndUpdate(source.above(),Blocks.ANDESITE.defaultBlockState());
                    look();
                } else if (frame==1) {
                    intake.start(ctx,source,source.above(),true);
                } else {
                    intake.tick(rig,world,grid);
                    if (ledger.tissue.assimilated(SITE) && !filled) {
                        h.assertTrue(grid.getBlockState(origin.offset(SITE)).is(Blocks.GRANITE)
                                && world.isEmptyBlock(source) && ledger.stock().size()==0,
                                "First payment did not fill the panel wound");
                        rig.growth.read(ledger.save(),rig);
                        filled=true;
                    }
                    h.assertTrue(!intake.status().contains("暂停") && frame<180,
                            "Repaired panel blocked second ingress: "+intake.status());
                    if (filled && ledger.stock().size()==1) {
                        h.assertTrue(world.isEmptyBlock(source.above()) && displays().isEmpty()
                                && ledger.stock().count(Blocks.ANDESITE.defaultBlockState())==1
                                && grid.getBlockState(origin.offset(SITE)).is(Blocks.GRANITE)
                                && ledger.tissue.assimilated(SITE) && !ledger.tissue.damaged(SITE),
                                "Second payment was lost or overwrote the first one");
                        LogUtils.getLogger().info("FLEX_REPAIR_RECEIPT column=2 repaired=1 stock=1");
                        return true;
                    }
                }
                return false;
            }
        }.run(515);
    }

    private enum Failure { CHUNK, STOCK, RING, PERMISSION }

    public static final class Refuse {
        final StormIntakeTests.Test test;
        final Failure fault;
        int calls;

        Refuse(StormIntakeTests.Test test,Failure fault) {
            this.test=test;
            this.fault=fault;
        }

        @SubscribeEvent public void onSave(ChunkDataEvent.Save event) {
            if (fault!=Failure.CHUNK || calls!=0 || event.getLevel()!=test.grid
                    || !event.getChunk().getPos().equals(new ChunkPos(test.origin.offset(SITE)))) return;
            calls++;
            event.getData().remove("xPos");
        }

        @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent event) {
            if (fault!=Failure.PERMISSION || event.getEntity()!=test.player
                    || !event.getPos().equals(test.origin.offset(SITE))) return;
            if (calls++==0) test.admin=false;
            else test.player.setGameMode(GameType.SURVIVAL);
        }
    }

    private static void check(GameTestHelper h,int index,Failure fault) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            CompoundTag saved;
            boolean refused;

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    grid.removeBlock(target,false);
                    rig.growth.protect(SITE);
                    look();
                    return false;
                }
                var book = new GrowthLedger((access,log) -> {
                    saved=log.save();
                    if (!refused && (fault==Failure.STOCK || fault==Failure.RING)) {
                        refused=true;
                        throw new IllegalStateException("test refused the receipt");
                    }
                });
                book.read(rig.growth.save(),rig);
                boolean ring=fault==Failure.RING;
                var material=Blocks.CALCITE.defaultBlockState();
                if (!ring) book.stock().add(material,1);
                var original=book.save();
                saved=original.copy();
                h.assertTrue(book.front(rig,SITE).reason()==WoundFront.Reason.READY
                        && grid.isEmptyBlock(target),"Wound was not ready");
                var listener=new Refuse(this,fault);
                NeoForge.EVENT_BUS.register(listener);
                try {
                    if (fault==Failure.PERMISSION) {
                        h.assertTrue(!book.healFromStock(ctx) && !admin && listener.calls==1
                                && grid.isEmptyBlock(target) && book.save().equals(original),
                                "Placement event revoked admin but still spent stock");
                        admin=true;
                        h.assertTrue(!book.healFromStock(ctx) && !player.isCreative() && listener.calls==2
                                && grid.isEmptyBlock(target) && book.save().equals(original),
                                "Placement event revoked creative but still spent stock");
                        player.setGameMode(GameType.CREATIVE);
                    } else {
                        deny(() -> {
                            if (ring) book.healFromCargo(ctx,material);
                            else book.healFromStock(ctx);
                        });
                        h.assertTrue(fault==Failure.CHUNK ? listener.calls==1 : refused,
                                "Failure did not reach the requested receipt");
                    }
                } finally {
                    NeoForge.EVENT_BUS.unregister(listener);
                }
                h.assertTrue(grid.isEmptyBlock(target) && book.save().equals(original),
                        "Rejected repair changed the live cell or local ledger");
                if (fault!=Failure.PERMISSION) {
                    var image=grid.getChunkSource().chunkMap.read(new ChunkPos(target)).join().orElseThrow();
                    GrowthChunk.verify(image,target,Blocks.AIR.defaultBlockState());
                    h.assertTrue(saved.equals(original),"Rejected repair left the wrong saved receipt");
                }
                h.assertTrue((ring ? book.healFromCargo(ctx,material) : book.healFromStock(ctx))
                        && book.stock().size()==0 && grid.getBlockState(target)==material
                        && book.tissue.assimilated(SITE) && !book.tissue.damaged(SITE)
                        && !book.healFromStock(ctx),"Retry did not commit exactly once");
                GrowthChunk.verify(grid.getChunkSource().chunkMap.read(new ChunkPos(target)).join().orElseThrow(),
                        target,material);
                LogUtils.getLogger().info("FLEX_REPAIR_RECEIPT fault={} retry=1 stock=0 disk=verified",fault);
                return true;
            }
        }.run(465);
    }
}
