package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StageSupplyTests {
    private abstract static class Test extends StormIntakeTests.Test {
        Vec3 point;
        UUID stage=rig.id();
        Test(GameTestHelper helper,int i) { super(helper,i); }

        @Override boolean sample() {
            if (source==null) {
                var block=anchor.offset(11,10,1);
                if (!world.isPositionEntityTicking(block.east(4)) || !world.isPositionEntityTicking(block.north(8)))
                    return false;
                source=block;
                point=Vec3.atCenterOf(block);
                aim();
            }
            return step(access(player),frame++);
        }

        void aim() { PlayerFixture.look(player,point.add(0,0,-4),point); }

        TendrilCut.Receipt cut() {
            var owner=new TendrilCut(stage,(w,id) -> player);
            h.assertTrue(owner.pending(world)==null,"Unacknowledged debit");
            world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
            owner.start(player,3,source,source);
            var paid=owner.tick(world,3,List.of(new TendrilCut.Sweep(point.add(0,0,-3),point)));
            h.assertTrue(paid.size()==1 && world.isEmptyBlock(source),"Debit failed");
            owner.stop();
            return paid.getFirst();
        }

        StageSupply reopen() {
            var next=new StageSupply(stage);
            next.load(world);
            return next;
        }

        // Recreate the exact outbox image left by an interrupted ack, never a second credit.
        void replay(TendrilCut.Receipt row) {
            var journal=new TendrilJournal(world,stage);
            journal.prepare(row);
            journal.commit(row);
        }

        BlockHitResult face() {
            world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
            aim();
            var hit=world.clip(new ClipContext(player.getEyePosition(),point,ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE,player));
            h.assertTrue(hit.getBlockPos().equals(source) && hit.getDirection()==Direction.NORTH,"Support face");
            return hit;
        }

        void noLoot() {
            h.assertTrue(world.getEntitiesOfClass(ItemEntity.class,new AABB(source).inflate(9)).isEmpty(),"Duplicate loot");
        }

        @Override void cleanup() {
            if (source!=null) for (int i=0;i<4;i++) world.removeBlock(source.north(i),false);
        }
    }

    private static final class Veto {
        final Test test;
        final boolean swap;
        int calls;
        Veto(Test test,boolean swap) { this.test=test; this.swap=swap; }
        @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent event) {
            if (event.getEntity()!=test.player || !event.getPos().equals(test.source.north())) return;
            calls++;
            var hand=test.reopen().carrying(test.player.getUUID());
            test.h.assertTrue(hand!=null && event.getPos().equals(hand.intent()),"Intent absent during callback");
            if (swap) test.world.setBlockAndUpdate(event.getPos(),Blocks.DIRT.defaultBlockState());
            event.setCanceled(true);
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageHandDelivery(GameTestHelper h) {
        new Test(h,430) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var receipt=cut();
                var id=receipt.id();
                var owner=reopen();
                var origin=point.add(3000,1200,0);
                h.assertTrue(owner.receive(world,receipt,origin,3000) && owner.credited()==1
                        && owner.units().size()==1 && owner.stored()==0 && owner.placed()==0,"Ingress");
                h.assertTrue(!owner.receive(world,receipt,origin,3000) && new TendrilCut(stage).pending(world)==null,
                        "Reaccepted stale debit");
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND_SWORD));
                h.assertTrue(!owner.intercept(player,id,hit -> true),"Sword captured a block");
                player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                world.setBlockAndUpdate(source.north(2),Blocks.GLASS.defaultBlockState());
                h.assertTrue(owner.pick(player)==null && !owner.intercept(player,id,hit -> true),"Saw through glass");
                world.removeBlock(source.north(2),false);
                h.assertTrue(!owner.intercept(player,UUID.randomUUID(),hit -> true)
                        && !owner.intercept(player,id,hit -> false),"Unverified pickup");
                h.assertTrue(!owner.intercept(player,id,hit -> {
                    PlayerFixture.look(player,point.add(0,0,-8),point);
                    return true;
                }),"Reach changed during callback");
                aim();
                h.assertTrue(owner.pick(player)!=null && owner.intercept(player,id,hit -> hit.distance()<=3.51)
                        && !owner.intercept(player,id,hit -> true),"Single pickup");
                var carried=reopen();
                var parcel=carried.carrying(player.getUUID());
                h.assertTrue(parcel!=null && parcel.id().equals(id) && parcel.cargo().state().is(Blocks.GRANITE)
                        && parcel.source().equals(source) && carried.units().isEmpty(),"Hand lost on re-open");
                var hit=face();
                h.assertTrue(!carried.place(player,id,hit,p -> false),"Projection veto bypass");
                var veto=new Veto(this,false);
                NeoForge.EVENT_BUS.register(veto);
                try { h.assertTrue(!carried.place(player,id,hit,p -> true),"Vetoed delivery"); }
                finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(veto.calls==1 && world.isEmptyBlock(source.north())
                        && reopen().carrying(player.getUUID()).intent()==null,"Intent not rolled back");
                h.assertTrue(carried.place(player,id,hit,p -> p.equals(source.north()))
                        && !carried.place(player,id,hit,p -> true) && CargoPlacement.confirmed(player,source.north(),parcel.cargo()),
                        "Delivered other than once");
                replay(receipt);
                var done=reopen();
                h.assertTrue(done.recover(world,origin,3000) && !done.recover(world,origin,3000)
                        && done.credited()==1 && done.placed()==1 && done.carrying(player.getUUID())==null
                        && done.units().isEmpty() && done.stored()==0,"Spent id paid twice");
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY hand=1 sword=blocked glass=blocked reach=blocked veto=rollback confirmed=1 replay=0 loot=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=750)
    public static void stageSwallowAfterOrbit(GameTestHelper h) {
        new Test(h,431) {
            StageSupply owner;
            TendrilCut.Receipt row;
            int enter;
            @Override boolean step(VolumeAccess ctx,int t) {
                var center=point.add(12,0,0);
                if (t==0) {
                    row=cut();
                    owner=reopen();
                    h.assertTrue(owner.recover(world,center,12),"Pending recovery");
                    enter=FlowPath.ingress(owner.units().getFirst(),center,12);
                    return false;
                }
                owner.tick(world,center,12);
                owner.tick(world,center,12);
                h.assertTrue(owner.time()==t,"Two calls advanced two frames");
                if (t==100) owner=reopen();
                if (t<enter+StageSupply.CIRCULATE) {
                    h.assertTrue(owner.stored()==0 && owner.units().size()==1,"Premature swallow");
                    return false;
                }
                replay(row);
                var end=reopen();
                h.assertTrue(end.recover(world,center,12) && end.stored()==1 && end.credited()==1
                        && end.units().isEmpty() && !end.intercept(player,row.id(),hit -> true),"Stored twice");
                var record=new StageSupplyFile(world,stage).open();
                var reserve=StormReserve.read(record.getCompound("Reserve"),stage);
                h.assertTrue(reserve.count(Blocks.GRANITE.defaultBlockState())==1,"Lost real block state");
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY ingress={} orbit={} tick={} stored=1 granite=1 replay=0 loot=0",
                        enter,StageSupply.CIRCULATE,t);
                return true;
            }
        }.run(680);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageFarAnchor(GameTestHelper h) {
        new Test(h,432) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                // Fixtures share an east-west row. East 3,000 from #432 lies
                // in the forced columns of #463. Probe a genuinely cold column.
                var anchor=point.add(0,2200,3000);
                var cold=BlockPos.containing(anchor);
                var owner=reopen();
                h.assertTrue(!world.hasChunkAt(cold),"Cold control");
                var wrong=new TendrilCut.Receipt(row.id(),9,row.operator(),row.source(),row.cargo());
                h.assertTrue(!owner.receive(world,wrong,anchor,3000)
                        && !owner.receive(world,row,point.add(8193,0,0),12),"Wrong receipt or range");
                deny(() -> owner.receive(world,row,anchor,4097));
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                deny(() -> owner.receive(world,row,anchor,3000));
                world.removeBlock(source,false);
                h.assertTrue(owner.receive(world,row,anchor,3000),"Large ring");
                var packets=new ArrayList<FlowPacket>();
                var out=new FlowBroadcast((p,packet) -> packets.add(packet));
                out.publish(world,stage,anchor,3000,owner.time(),owner.units(),List.of(player));
                var unit=owner.units().getFirst();
                int enter=FlowPath.ingress(unit,anchor,3000);
                var at=FlowPath.sample(unit,anchor,3000,enter);
                double distance=at.center().subtract(anchor).horizontalDistance();
                h.assertTrue(packets.size()==1 && packets.getFirst().added().equals(owner.units())
                        && distance>2994 && distance<4086 && at.size()==1 && enter>400
                        && !world.hasChunkAt(cold),"Large flight clipped, duplicated or force loaded");
                out.reset();
                h.assertTrue(packets.size()==2 && packets.getLast().center()==null,"Stale view");
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY radius=3000 dy=2200 ingress={} orbitRadius={} unit=1 coldAfter=false baseline=1 hide=1",enter,distance);
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageUncertainPlacement(GameTestHelper h) {
        new Test(h,433) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50) && owner.intercept(player,row.id(),hit -> true),"Missing hand");
                var support=face();
                var swap=new Veto(this,true);
                NeoForge.EVENT_BUS.register(swap);
                try { deny(() -> owner.place(player,row.id(),support,p -> true)); }
                finally { NeoForge.EVENT_BUS.unregister(swap); }
                var suspended=reopen();
                h.assertTrue(swap.calls==1 && source.north().equals(suspended.carrying(player.getUUID()).intent())
                        && suspended.placed()==0 && world.getBlockState(source.north()).is(Blocks.DIRT),"Ambiguity unlocked");
                world.removeBlock(source.north(),false);
                deny(() -> suspended.place(player,row.id(),support,p -> true));
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY replacedDuringPlace=true intent=locked retry=false loot=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageStaleWriter(GameTestHelper h) {
        new Test(h,434) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.recover(world,point,50),"Missing credit");
                var stale=reopen();
                stale.tick(world,point,50);
                h.assertTrue(owner.intercept(player,row.id(),hit -> true),"First hand failed");
                deny(() -> stale.intercept(player,row.id(),hit -> true));
                h.assertTrue(reopen().carrying(player.getUUID())!=null && stale.carrying(player.getUUID())==null,
                        "Stale writer overwrote owner");
                replay(row);
                // Only this fixture's own immutable test stage is damaged.
                var head=world.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                        .resolve("witherstorm_stage_supply").resolve(stage.toString()).resolve("current.nbt");
                try {
                    byte[] data=Files.readAllBytes(head);
                    data[20]^=1;
                    Files.write(head,data);
                } catch (IOException e) { throw new IllegalStateException(e); }
                deny(this::reopen);
                deny(() -> owner.recover(world,point,50));
                h.assertTrue(new TendrilJournal(world,stage).pending().id().equals(row.id()),"Acknowledged corrupted state");
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY staleWriter=blocked corrupt=blocked ack=false");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageReceiptPages(GameTestHelper h) {
        new Test(h,435) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var file=new StageSupplyFile(world,stage);
                var ids=new StageSupplyIds(stage);
                h.assertTrue(file.open()==null,"Stale data");
                for (int i=0;i<StageSupplyIds.PAGE;i++) ids.add(file,new UUID(0,i));
                file.commit(ids.save());
                ids.add(file,new UUID(1,0));
                var after=ids.save();
                file.commit(after);
                var read=new StageSupplyIds(stage);
                var other=new StageSupplyFile(world,stage);
                read.load(other,other.open());
                h.assertTrue(read.size()==StageSupplyIds.PAGE+1 && read.contains(new UUID(1,0))
                        && read.contains(new UUID(0,0)) && after.equals(read.save()),"Lost sealed credits");
                deny(() -> read.add(other,new UUID(0,0)));
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY syntheticIds={} sealed=1 replay=blocked",read.size());
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageNearestOnly(GameTestHelper h) {
        new Test(h,437) {
            StageSupply owner;
            UUID first;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var r=cut();
                    first=r.id();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,r,point,50),"First ingress");
                    return false;
                }
                owner.tick(world,point,50);
                var next=source.north(2);
                var near=Vec3.atCenterOf(next);
                world.setBlockAndUpdate(next,Blocks.CLAY.defaultBlockState());
                var control=new TendrilCut(stage,(w,id) -> player);
                control.start(player,5,next,next);
                var r=control.tick(world,5,List.of(new TendrilCut.Sweep(near.add(0,0,-2),near))).getFirst();
                control.stop();
                h.assertTrue(owner.receive(world,r,point,50) && owner.pick(player).id().equals(r.id())
                        && !owner.intercept(player,first,hit -> true),"Picked through a closer unit");
                h.assertTrue(owner.intercept(player,r.id(),hit -> true)
                        && !owner.intercept(player,first,hit -> true),"Multiple simultaneous hands");
                var again=reopen();
                h.assertTrue(again.credited()==2 && again.units().size()==1
                        && again.units().getFirst().id().equals(first)
                        && again.carrying(player.getUUID()).cargo().state().is(Blocks.CLAY),"Ownership split");
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY nearest=clay back=granite hands=1 flying=1 credits=2");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageColdDebit(GameTestHelper h) {
        new Test(h,438) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var cold=source.south(3000);
                h.assertTrue(!world.hasChunkAt(cold),"Cold control");
                // Fault injection only. This fabricated receipt must never be treated as paid.
                var row=new TendrilCut.Receipt(UUID.randomUUID(),2,player.getUUID(),cold,BlockCargo.legacy(Blocks.STONE));
                replay(row);
                var owner=reopen();
                h.assertTrue(!owner.receive(world,row,point,3000) && !owner.recover(world,point,3000)
                        && owner.credited()==0 && owner.units().isEmpty() && !world.hasChunkAt(cold)
                        && new TendrilJournal(world,stage).pending().id().equals(row.id()),"Forced or credited a cold cell");
                h.assertTrue(new TendrilJournal(world,stage).ack(row.id()),"Failed to retire fixture receipt");
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY coldDebit=paused credits=0 loadedAfter=false");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageSupplyRestart(GameTestHelper h) {
        new Test(h,436) {
            @Override boolean step(VolumeAccess ctx,int t) {
                String phase=System.getProperty("witherstorm.supply.phase","local");
                h.assertTrue(List.of("write","read","local").contains(phase),"Unexpected restart phase");
                if (!phase.equals("local")) stage=UUID.fromString(System.getProperty("witherstorm.supply.rig"));
                UUID debit;
                if (!phase.equals("read")) {
                    var row=cut();
                    debit=row.id();
                    var owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    replay(row);
                } else debit=UUID.fromString(System.getProperty("witherstorm.supply.debit"));
                var recovered=reopen();
                var unit=recovered.units().getFirst();
                h.assertTrue(recovered.credited()==1 && unit.id().equals(debit)
                        && unit.source().equals(point) && world.isEmptyBlock(source)
                        && new TendrilJournal(world,stage).pending().id().equals(debit),"Restart mismatch");
                boolean pay=!phase.equals("write");
                if (pay) {
                    h.assertTrue(recovered.recover(world,point,50) && !recovered.recover(world,point,50)
                            && recovered.credited()==1 && recovered.units().size()==1
                            && recovered.intercept(player,debit,hit -> true)
                            && recovered.place(player,debit,face(),p -> true),"Restart failed");
                    h.assertTrue(reopen().placed()==1 && world.getBlockState(source.north()).is(Blocks.GRANITE)
                            && new TendrilJournal(world,stage).pending()==null,"Restart overpaid");
                }
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY_RESTART phase={} id={} credits=1 ack={} placed={} loot=0",
                        phase,debit,pay,recovered.placed());
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void stageApertureCredits(GameTestHelper h) {
        new Test(h,439) {
            final StageSupply owner=new StageSupply(stage);
            @Override boolean step(VolumeAccess ctx,int t) {
                var control=new TendrilCut(stage,(w,id) -> player);
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                int head=t%3;
                int[] checks={0};
                control.aperture(player,head,source,() -> ++checks[0]==1 || t>=3);
                var sweep=new TendrilCut.Sweep(point.add(0,0,-3),point);
                var rows=control.tick(world,10+head*2,List.of(sweep));
                control.stop();
                h.assertTrue(checks[0]==2,"Aperture not rechecked");
                if (t<3) {
                    h.assertTrue(rows.isEmpty() && !world.isEmptyBlock(source) && control.pending(world)==null,
                            "Interrupted line of sight paid");
                    return false;
                }
                owner.tick(world,point,50);
                h.assertTrue(rows.size()==1 && rows.getFirst().group()==10+head*2 && world.isEmptyBlock(source)
                        && owner.receive(world,rows.getFirst(),point,50) && control.pending(world)==null,
                        "Aperture debit not paid");
                if (t<5) return false;
                var restored=reopen();
                h.assertTrue(restored.units().size()==3 && restored.credited()==3,"Missing aperture credits");
                noLoot();
                LogUtils.getLogger().info("FLEX_STAGE_SUPPLY aperture=10,12,14 veto=3 accepted=3 credits=3 loot=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",batch="auditBatch1",timeoutTicks=500)
    public static void stageAcceptPreCommitRollbackConservesDelta(GameTestHelper h) {
        new Test(h,440) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                var origin=point.add(3000,1200,0);
                var first=cut();
                h.assertTrue(owner.receive(world,first,origin,3000) && owner.credited()==1
                        && owner.units().size()==1,"First receipt failed");
                owner.setRingCapacity(1);

                var second=cut();
                var head=world.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                        .resolve("witherstorm_stage_supply").resolve(stage.toString()).resolve("current.nbt");
                byte[] backup;
                try {
                    backup=Files.readAllBytes(head);
                    byte[] corrupted=backup.clone();
                    corrupted[corrupted.length-1]^=0x5A;
                    Files.write(head,corrupted);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }

                boolean threwPreCommit=false;
                try {
                    owner.receive(world,second,origin,3000);
                } catch (StageSupplyFile.PreCommitException ex) {
                    threwPreCommit=true;
                } finally {
                    try { Files.write(head,backup); } catch (IOException e) { throw new IllegalStateException(e); }
                }

                h.assertTrue(threwPreCommit,"Expected PreCommitException on tampered current.nbt");
                h.assertTrue(!owner.isFailed(),"accept() left supply permanently failed after PreCommitException");
                h.assertTrue(owner.credited()==1 && owner.units().size()==1
                        && owner.units().getFirst().id().equals(first.id())
                        && FlowPath.visualPhase(owner.units().getFirst().visual())==FlowPath.PHASE_ORBIT,
                        "accept() did not roll back ids, flights, and evicted prior on PreCommitException");
                h.assertTrue(new TendrilJournal(world,stage).pending()!=null
                        && new TendrilJournal(world,stage).pending().id().equals(second.id()),
                        "Pending receipt should remain unacknowledged after pre-commit rollback");

                // Retry after restoring disk state: must succeed with delta == 0.
                h.assertTrue(owner.receive(world,second,origin,3000) && !owner.isFailed()
                        && owner.credited()==2 && owner.units().size()==2
                        && new TendrilJournal(world,stage).pending()==null,
                        "Retry after PreCommitException rollback failed");
                var restored=reopen();
                h.assertTrue(restored.credited()==2 && restored.units().size()==2
                        && restored.stored()==0 && restored.placed()==0,"Delta conservation violated after reload");
                // Also verify StageSupplyIds rollback across a 4096-ID page seal boundary without format change.
                var idStage=UUID.randomUUID();
                var idFile=new StageSupplyFile(world,idStage);
                var ids=new StageSupplyIds(idStage);
                for (int i=0;i<StageSupplyIds.PAGE;i++) ids.add(idFile,UUID.randomUUID());
                var beforeSealTag=ids.save();
                idFile.commit(beforeSealTag);
                var sealMark=ids.checkpoint();
                var spillId=UUID.randomUUID();
                ids.add(idFile,spillId);
                h.assertTrue(ids.size()==StageSupplyIds.PAGE+1 && ids.contains(spillId),"Page seal add failed");
                ids.rollback(idFile,sealMark,spillId);
                h.assertTrue(ids.size()==StageSupplyIds.PAGE && !ids.contains(spillId)
                        && ids.save().equals(beforeSealTag),"StageSupplyIds page-seal rollback mismatch");
                var idFolder=world.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                        .resolve("witherstorm_stage_supply").resolve(idStage.toString());
                try (var stream=Files.list(idFolder)) {
                    long orphanPages=stream.filter(f -> f.getFileName().toString().endsWith(".ids")).count();
                    h.assertTrue(orphanPages==0,"Orphan .ids page leaked after rollback: "+orphanPages);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                ids.add(idFile,spillId);
                var reloadedIds=new StageSupplyIds(idStage);
                reloadedIds.load(idFile,ids.save());
                h.assertTrue(reloadedIds.size()==StageSupplyIds.PAGE+1 && reloadedIds.contains(spillId),
                        "StageSupplyIds reload after rollback+retry mismatch");

                noLoot();
                LogUtils.getLogger().info("AUDIT_BATCH1_STAGE_ACCEPT_ROLLBACK_OK credits=2 ids=4097");
                return true;
            }
        }.run(420);
    }
}
