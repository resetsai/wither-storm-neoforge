package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Ring Phase 1: dual-source entry, conservation, A+B+C repair, N_max eviction, no hand grab. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingLifecycleTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);

    private abstract static class Test extends Fixture {
        Test(GameTestHelper helper,int i) { super(helper,i); }
    }

    /** Reuses the stage supply fixture helpers without widening StageSupplyTests. */
    abstract static class Fixture extends StormIntakeTests.Test {
        Vec3 point;
        UUID stage=rig.id();
        Fixture(GameTestHelper helper,int i) { super(helper,i); }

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
            return cut(source,Blocks.GRANITE);
        }

        TendrilCut.Receipt cut(BlockPos at,net.minecraft.world.level.block.Block block) {
            var owner=new TendrilCut(stage,(w,id) -> player);
            h.assertTrue(owner.pending(world)==null,"Unacknowledged debit");
            world.setBlockAndUpdate(at,block.defaultBlockState());
            var center=Vec3.atCenterOf(at);
            owner.start(player,3,at,at);
            var paid=owner.tick(world,3,List.of(new TendrilCut.Sweep(center.add(0,0,-3),center)));
            h.assertTrue(paid.size()==1 && world.isEmptyBlock(at),"Debit failed");
            owner.stop();
            return paid.getFirst();
        }

        StageSupply reopen() {
            var next=new StageSupply(stage);
            next.load(world);
            return next;
        }

        BlockCargo debrisCargo() {
            world.setBlockAndUpdate(source.south(),Blocks.GRANITE.defaultBlockState());
            var cargo=BlockCargo.capture(world,source.south());
            world.removeBlock(source.south(),false);
            return cargo;
        }

        void wound(BlockPos local) {
            var target=origin.offset(local);
            grid.removeBlock(target,false);
            rig.growth.protect(local);
            ledger.read(rig.growth.save(),rig);
        }

        void faceWound(VolumeAccess ctx,BlockPos local) {
            var center=ctx.center(local);
            PlayerFixture.look(player,center.add(0,0,-3),center);
        }

        void readyWound(VolumeAccess ctx,BlockPos local) {
            faceWound(ctx,local);
            h.assertTrue(ledger.tissue.damaged(local) && grid.isEmptyBlock(origin.offset(local))
                    && ledger.front(rig,local).reason()==WoundFront.Reason.READY,
                    "Registered wound was not ready");
        }

        RingWoundSink sink(VolumeAccess ctx) {
            return new RingWoundSink() {
                @Override public int readyWounds() {
                    int n=0;
                    for (var p : ledger.tissue.wounds())
                        if (ledger.front(rig,p).reason()==WoundFront.Reason.READY) n++;
                    return n;
                }
                @Override public Vec3 woundAnchor() { return ctx.center(SITE); }
                @Override public boolean repair(BlockCargo cargo,Vec3 from) {
                    return ledger.healFromCargo(ctx,cargo.state());
                }
            };
        }

        void conserved(StageSupply owner) {
            h.assertTrue(owner.credited()==owner.units().size()
                    +(owner.carrying(player.getUUID())==null?0:1)
                    +owner.stored()+owner.placed()+owner.repaired()+owner.falling(),
                    "Five-state conservation broken");
        }

        @Override void cleanup() {
            if (source!=null) {
                world.removeBlock(source,false);
                world.removeBlock(source.south(),false);
                world.removeBlock(source.north(2),false);
            }
            grid.removeBlock(origin.offset(SITE),false);
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringAttractedEntry(GameTestHelper h) {
        new Test(h,590) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50) && owner.credited()==1
                        && owner.units().size()==1 && owner.origin(row.id())==StageSupply.Origin.ATTRACTED
                        && owner.stored()==0 && world.isEmptyBlock(source),"Attracted block missed the ring");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING attracted=1 debris=0 ring=1 stored=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringDebrisEntry(GameTestHelper h) {
        new Test(h,591) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                var id=UUID.randomUUID();
                h.assertTrue(owner.receiveDebris(world,id,source,debrisCargo(),point,50)
                        && owner.origin(id)==StageSupply.Origin.DEBRIS && owner.units().size()==1
                        && owner.stored()==0 && !owner.receiveDebris(world,id,source,debrisCargo(),point,50),
                        "Debris missed the ring or duplicated");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING attracted=0 debris=1 ring=1 stored=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringFiveStateConservation(GameTestHelper h) {
        new Test(h,592) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                var debris=UUID.randomUUID();
                h.assertTrue(owner.receive(world,row,point,50)
                        && owner.receiveDebris(world,debris,source.south(),debrisCargo(),point,50)
                        && owner.credited()==2 && owner.units().size()==2 && owner.stored()==0
                        && owner.repaired()==0 && owner.falling()==0 && owner.placed()==0
                        && owner.carrying(player.getUUID())==null,"Dual-source credit lost");
                conserved(owner);
                var again=reopen();
                h.assertTrue(again.origin(row.id())==StageSupply.Origin.ATTRACTED
                        && again.origin(debris)==StageSupply.Origin.DEBRIS && again.units().size()==2,
                        "Reload mixed sources");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING attracted=1 debris=1 ring=2 falling=0 body=0 reserve=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringBeamDirectRepair(GameTestHelper h) {
        new Test(h,593) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    wound(SITE);
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing attracted credit");
                    return false;
                }
                readyWound(ctx,SITE);
                if (owner.repaired()==0) {
                    owner.tick(world,point,50,new RingControl(true,false,sink(ctx)));
                    if (owner.repaired()==0) {
                        h.assertTrue(owner.units().size()==1
                                && owner.phase(owner.units().getFirst().id())==StageSupply.Phase.REPAIRING
                                && RingDisk.phase(owner.units().getFirst().look())==RingDisk.PHASE_REPAIRING,
                                "Repair dispatch skipped the visible repairing state");
                        return false;
                    }
                }
                var target=origin.offset(SITE);
                h.assertTrue(owner.repaired()==1 && owner.units().isEmpty() && owner.stored()==0
                        && grid.getBlockState(target).is(Blocks.GRANITE) && ledger.tissue.assimilated(SITE)
                        && !ledger.tissue.damaged(SITE),"Beam-direct repair skipped WoundFront");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING beamDirect=1 repaired=1 ring=0 reserve=0 assimilated=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringPullbackRepair(GameTestHelper h) {
        new Test(h,594) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    var row=cut();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing attracted credit");
                    owner.tick(world,point,50,RingControl.IDLE);
                    h.assertTrue(owner.units().size()==1 && owner.repaired()==0,"Unattended ring repaired");
                    return false;
                }
                if (t==1) {
                    wound(SITE);
                    return false;
                }
                readyWound(ctx,SITE);
                if (owner.repaired()==0) {
                    owner.tick(world,point,50,new RingControl(true,true,sink(ctx)));
                    if (owner.repaired()==0) return false;
                }
                h.assertTrue(owner.repaired()==1 && owner.units().isEmpty()
                        && grid.getBlockState(origin.offset(SITE)).is(Blocks.GRANITE),
                        "Busy beam did not pull the ring block back");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING pullback=1 beamBusy=1 repaired=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringDebrisPriorityRescue(GameTestHelper h) {
        new Test(h,595) {
            StageSupply owner;
            UUID attracted;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    wound(SITE);
                    var row=cut();
                    attracted=row.id();
                    owner=reopen();
                    var debris=UUID.randomUUID();
                    h.assertTrue(owner.receive(world,row,point,50)
                            && owner.receiveDebris(world,debris,source.south(),debrisCargo(),point,50),
                            "Missing dual-source credit");
                    return false;
                }
                readyWound(ctx,SITE);
                if (owner.repaired()==0) {
                    owner.tick(world,point,50,new RingControl(true,false,sink(ctx)));
                    if (owner.repaired()==0) {
                        h.assertTrue(owner.units().size()==2
                                && owner.units().stream().anyMatch(unit -> owner.phase(unit.id())==StageSupply.Phase.REPAIRING
                                && owner.origin(unit.id())==StageSupply.Origin.DEBRIS),
                                "Debris rescue skipped repairing");
                        return false;
                    }
                }
                h.assertTrue(owner.repaired()==1 && owner.units().size()==1
                        && owner.units().getFirst().id().equals(attracted)
                        && owner.origin(attracted)==StageSupply.Origin.ATTRACTED
                        && grid.getBlockState(origin.offset(SITE)).is(Blocks.GRANITE),
                        "Fresh debris was not rescued first");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING debrisRescue=1 attractedLeft=1 repaired=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringUnattendedLeavesWound(GameTestHelper h) {
        new Test(h,596) {
            @Override boolean step(VolumeAccess ctx,int t) {
                wound(SITE);
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing attracted credit");
                owner.tick(world,point,50,RingControl.IDLE);
                h.assertTrue(owner.repaired()==0 && owner.units().size()==1 && owner.stored()==0
                        && grid.isEmptyBlock(origin.offset(SITE)) && ledger.tissue.damaged(SITE),
                        "Unattended storm self-healed");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING unattended=1 wound=open ring=1 repaired=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringReserveNeverRepairs(GameTestHelper h) {
        new Test(h,597) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    owner.limit(1);
                    var first=cut();
                    h.assertTrue(owner.receive(world,first,point,50),"First credit");
                    owner.tick(world,point,50);
                    var secondAt=source.north(2);
                    var second=cut(secondAt,Blocks.GRANITE);
                    h.assertTrue(owner.receive(world,second,point,50) && owner.units().size()==2,"Second credit");
                    return false;
                }
                if (!ledger.tissue.damaged(SITE)) {
                    owner.tick(world,point,50);
                    if (t<StageSupply.SHRINK+2) return false;
                    h.assertTrue(owner.stored()==1 && owner.units().size()==1,"Overflow did not enter reserve");
                    wound(SITE);
                    return false;
                }
                readyWound(ctx,SITE);
                if (owner.repaired()==0) {
                    owner.tick(world,point,50,new RingControl(true,false,sink(ctx)));
                    if (owner.repaired()==0) return false;
                }
                h.assertTrue(owner.stored()==1 && owner.repaired()==1 && owner.units().isEmpty()
                        && grid.getBlockState(origin.offset(SITE)).is(Blocks.GRANITE),
                        "Reserve repaired the body or leftover ring failed");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING reserve=1 repairedFromRing=1 reserveSpent=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringNMaxOldestAttractedFirst(GameTestHelper h) {
        new Test(h,598) {
            StageSupply owner;
            UUID oldest,debris;
            int waited;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    owner.limit(2);
                    var first=cut();
                    oldest=first.id();
                    h.assertTrue(owner.receive(world,first,point,50),"Oldest credit");
                    return false;
                }
                if (t==1) {
                    owner.tick(world,point,50);
                    debris=UUID.randomUUID();
                    h.assertTrue(owner.receiveDebris(world,debris,source.south(),debrisCargo(),point,50),
                            "Debris credit");
                    owner.tick(world,point,50);
                    var newest=cut(source.north(2),Blocks.GRANITE);
                    h.assertTrue(owner.receive(world,newest,point,50) && owner.units().size()==3
                            && owner.phase(oldest)==StageSupply.Phase.EVICTING
                            && owner.phase(debris)==StageSupply.Phase.ORBIT
                            && owner.units().stream().filter(unit -> owner.phase(unit.id())==StageSupply.Phase.EVICTING).count()==1
                            && owner.units().stream().filter(unit -> owner.phase(unit.id())==StageSupply.Phase.ORBIT).count()==2,
                            "Oldest attracted block was not selected first");
                    return false;
                }
                owner.tick(world,point,50);
                if (++waited<StageSupply.SHRINK) return false;
                h.assertTrue(owner.stored()==1 && owner.units().size()==2
                        && owner.origin(debris)==StageSupply.Origin.DEBRIS
                        && owner.units().stream().noneMatch(unit -> unit.id().equals(oldest)),
                        "Debris was stored before the oldest attracted block");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING nMax=2 evicted=oldestAttracted debris=kept stored=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=750)
    public static void ringNoTimedEviction(GameTestHelper h) {
        new Test(h,599) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    return false;
                }
                owner.tick(world,point,50);
                if (t<500) {
                    h.assertTrue(owner.stored()==0 && owner.units().size()==1,"Timed eviction returned");
                    return false;
                }
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING ticks=500 stored=0 ring=1");
                return true;
            }
        }.run(680);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringHandGrabDisabled(GameTestHelper h) {
        new Test(h,600) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                aim();
                h.assertTrue(!owner.intercept(player,row.id(),hit -> true) && owner.units().size()==1
                        && owner.carrying(player.getUUID())==null && !intake.intercept(ctx,row.id()),
                        "Bare-hand grab still succeeded");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING grab=blocked ring=1 hands=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringGlassBlocksRepair(GameTestHelper h) {
        new Test(h,601) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                var target=origin.offset(SITE);
                if (t==0) {
                    wound(SITE);
                    return false;
                }
                if (t==1) {
                    readyWound(ctx,SITE);
                    grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                    ledger.protect(SITE);
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    return false;
                }
                faceWound(ctx,SITE);
                h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS,"Glass liner missing");
                owner.tick(world,point,50,new RingControl(true,false,sink(ctx)));
                h.assertTrue(owner.repaired()==0 && owner.units().size()==1 && grid.getBlockState(target).is(Blocks.GLASS)
                        && owner.stored()==0,"Glass consumed ring material");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING glass=blocked ring=1 repaired=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringLargeWoundBidirectional(GameTestHelper h) {
        new Test(h,602) {
            StageSupply owner;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var wounds=readySites();
                    h.assertTrue(wounds.size()>=4,"Need four ready wounds");
                    for (int i=0;i<4;i++) wound(wounds.get(i));
                    ledger.read(rig.growth.save(),rig);
                    owner=reopen();
                    var first=cut();
                    h.assertTrue(owner.receive(world,first,point,50),"First credit");
                    owner.tick(world,point,50);
                    var second=cut(source.north(2),Blocks.GRANITE);
                    h.assertTrue(owner.receive(world,second,point,50),"Second credit");
                    return false;
                }
                var sink=sink(ctx);
                faceWound(ctx,SITE);
                if (owner.repaired()==0)
                    h.assertTrue(sink.readyWounds()>=4,"Large wound count missing");
                else
                    h.assertTrue(sink.readyWounds()+owner.repaired()>=4,
                            "Large wound lost a ready site without a repair credit");
                owner.tick(world,point,50,new RingControl(true,true,sink));
                if (owner.repaired()==0) {
                    h.assertTrue(owner.units().stream().anyMatch(unit -> owner.phase(unit.id())==StageSupply.Phase.REPAIRING),
                            "Large wound skipped repairing");
                    return false;
                }
                if (owner.repaired()==1) {
                    h.assertTrue(owner.units().size()==1 && owner.stored()==0 && sink.readyWounds()>=3,
                            "Large wound skipped the first ring pull or filled twice before a new snapshot");
                    conserved(owner);
                    return false;
                }
                h.assertTrue(owner.repaired()==2 && owner.units().isEmpty() && owner.stored()==0,
                        "Large wound did not pull two ring blocks");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING largeWound=4 repaired=2 ring=0 sameTick=blocked");
                return true;
            }

            List<BlockPos> readySites() {
                var found=new ArrayList<BlockPos>();
                found.add(SITE);
                for (var face : Direction.values()) {
                    var p=SITE.relative(face);
                    if (rig.growth.tissue.registered(p) && !found.contains(p)) found.add(p);
                }
                return found;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringReloadKeepsSources(GameTestHelper h) {
        new Test(h,603) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                var debris=UUID.randomUUID();
                h.assertTrue(owner.receive(world,row,point,50)
                        && owner.receiveDebris(world,debris,source.south(),debrisCargo(),point,50),
                        "Missing dual-source credit");
                owner.tick(world,point,50);
                var again=reopen();
                h.assertTrue(again.credited()==2 && again.units().size()==2
                        && again.origin(row.id())==StageSupply.Origin.ATTRACTED
                        && again.origin(debris)==StageSupply.Origin.DEBRIS
                        && again.stored()==0 && again.repaired()==0,"Reload dropped a ring source");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING reload=ok attracted=1 debris=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringDebrisLimitStoresReserve(GameTestHelper h) {
        new Test(h,604) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                owner.flightCap(1);
                var first=UUID.randomUUID();
                var second=UUID.randomUUID();
                h.assertTrue(owner.receiveDebris(world,first,source,debrisCargo(),point,50)
                        && owner.units().size()==1 && owner.stored()==0,"First debris missed the ring");
                h.assertTrue(owner.receiveDebris(world,second,source.south(),debrisCargo(),point,50)
                        && owner.credited()==2 && owner.units().size()==1 && owner.stored()==1
                        && owner.origin(first)==StageSupply.Origin.DEBRIS,
                        "Hard ring cap dropped debris instead of storing it");
                conserved(owner);
                var again=reopen();
                h.assertTrue(again.credited()==2 && again.units().size()==1 && again.stored()==1,
                        "Reload lost capped debris");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING flightCap=1 debris=2 ring=1 stored=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringObsidianDebrisEvicts(GameTestHelper h) {
        new Test(h,605) {
            StageSupply owner;
            int waited;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    owner.limit(1);
                    var first=UUID.randomUUID();
                    h.assertTrue(owner.receiveDebris(world,first,source,
                            BlockCargo.debris(Blocks.OBSIDIAN.defaultBlockState()),point,50),
                            "Obsidian debris missed the ring");
                    owner.tick(world,point,50);
                    var second=UUID.randomUUID();
                    h.assertTrue(owner.receiveDebris(world,second,source.south(),
                            BlockCargo.debris(Blocks.OBSIDIAN.defaultBlockState()),point,50)
                            && owner.units().size()==2
                            && owner.phase(first)==StageSupply.Phase.EVICTING
                            && owner.phase(second)==StageSupply.Phase.ORBIT,
                            "Obsidian overflow marked the wrong victims");
                    return false;
                }
                owner.tick(world,point,50);
                if (++waited<StageSupply.SHRINK) return false;
                var record=new StageSupplyFile(world,stage).open();
                var reserve=StormReserve.read(record.getCompound("Reserve"),stage);
                h.assertTrue(owner.stored()==1 && owner.units().size()==1
                        && reserve.count(Blocks.OBSIDIAN.defaultBlockState())==1
                        && owner.origin(owner.units().getFirst().id())==StageSupply.Origin.DEBRIS,
                        "Authored debris failed to enter reserve");
                conserved(owner);
                var again=reopen();
                h.assertTrue(again.stored()==1 && again.units().size()==1,"Reload lost obsidian reserve");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING debris=obsidian stored=1 ring=1 failed=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringRepairRollbackKeepsOwner(GameTestHelper h) {
        new Test(h,606) {
            StageSupply owner;
            GrowthLedger failing;
            boolean repairing;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    wound(SITE);
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing attracted credit");
                    failing=new GrowthLedger((access,book) -> {
                        throw new IllegalStateException("checkpoint refused");
                    });
                    failing.read(ledger.save(),rig);
                    return false;
                }
                readyWound(ctx,SITE);
                var sink=new RingWoundSink() {
                    @Override public int readyWounds() {
                        int n=0;
                        for (var p : failing.tissue.wounds())
                            if (failing.front(rig,p).reason()==WoundFront.Reason.READY) n++;
                        return n;
                    }
                    @Override public Vec3 woundAnchor() { return ctx.center(SITE); }
                    @Override public boolean repair(BlockCargo cargo,Vec3 from) {
                        return failing.healFromCargo(ctx,cargo.state());
                    }
                };
                if (!repairing) {
                    owner.tick(world,point,50,new RingControl(true,false,sink));
                    h.assertTrue(owner.phase(owner.units().getFirst().id())==StageSupply.Phase.REPAIRING
                            && owner.repaired()==0,"Failed repair never entered repairing");
                    repairing=true;
                    return false;
                }
                deny(() -> owner.tick(world,point,50,new RingControl(true,false,sink)));
                var again=reopen();
                h.assertTrue(again.phase(again.units().getFirst().id())==StageSupply.Phase.ORBIT,
                        "Rollback left the flight repairing");
                h.assertTrue(again.repaired()==0 && again.units().size()==1 && again.stored()==0
                        && grid.isEmptyBlock(origin.offset(SITE)) && failing.tissue.damaged(SITE)
                        && !failing.tissue.assimilated(SITE),
                        "Failed repair left the block in both the wound and the ring");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING repairRollback=1 ring=1 wound=open repaired=0");
                return true;
            }
        }.run(420);
    }
}
