package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Incremental Phase C GameTests: N_max eviction, dual-bucket StormReserve, ADR 003 glass debounce, ADR 012 knockdown. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingFlowLifecycleTests {
    private abstract static class RingTest extends StormIntakeTests.Test {
        Vec3 point;
        UUID stage=rig.id();
        RingTest(GameTestHelper helper,int i) { super(helper,i); }

        @Override boolean sample() {
            if (source==null) {
                var block=anchor.offset(11,10,1);
                if (!world.isPositionEntityTicking(block.east(4)) || !world.isPositionEntityTicking(block.north(8)))
                    return false;
                source=block;
                point=Vec3.atCenterOf(block);
                PlayerFixture.look(player,point.add(0,0,-4),point);
            }
            return step(access(player),frame++);
        }

        TendrilCut.Receipt cutBlock(BlockPos pos,BlockState state) {
            var p=Vec3.atCenterOf(pos);
            PlayerFixture.look(player,p.add(0,0,-4),p);
            var owner=new TendrilCut(stage,(w,id) -> player);
            h.assertTrue(owner.pending(world)==null,"Unacknowledged debit");
            world.setBlockAndUpdate(pos,state);
            owner.start(player,3,pos,pos);
            var paid=owner.tick(world,3,List.of(new TendrilCut.Sweep(p.add(0,0,-3),p)));
            h.assertTrue(paid.size()==1 && world.isEmptyBlock(pos),"Debit failed at "+pos);
            owner.stop();
            return paid.getFirst();
        }

        StageSupply reopen() {
            var next=new StageSupply(stage);
            next.load(world);
            return next;
        }

        @Override void cleanup() {
            if (source!=null) for (int i=0;i<6;i++) world.removeBlock(source.east(i),false);
        }
    }

    @GameTest(template="joint",timeoutTicks=600)
    public static void overcapDualBucketConservation(GameTestHelper h) {
        new RingTest(h,470) {
            StageSupply owner;
            UUID id1,id2;
            Vec3 center;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    owner.setRingCapacity(2);
                    center=point.add(24,0,0);
                    var r1=cutBlock(source,Blocks.GRASS_BLOCK.defaultBlockState());
                    id1=r1.id();
                    h.assertTrue(owner.receive(world,r1,center,50),"Receive r1");
                    var r2=cutBlock(source.east(1),Blocks.STONE.defaultBlockState());
                    id2=r2.id();
                    h.assertTrue(owner.receive(world,r2,center,50),"Receive r2");
                    // Tag r2 as combat DEBRIS_EJECT so oldest ORBIT (r1) is evicted first when r3 arrives.
                    h.assertTrue(owner.transitionPhase(id2,FlowPath.PHASE_DEBRIS_EJECT),"Tag debris");
                    var r3=cutBlock(source.east(2),Blocks.DEEPSLATE.defaultBlockState());
                    h.assertTrue(owner.receive(world,r3,center,50),"Receive r3");
                    return false;
                }
                owner.tick(world,center,50);
                if (t==1) {
                    var u1=owner.units().stream().filter(u -> u.id().equals(id1)).findFirst().orElseThrow();
                    var u2=owner.units().stream().filter(u -> u.id().equals(id2)).findFirst().orElseThrow();
                    h.assertTrue(FlowPath.visualPhase(u1.visual())==FlowPath.PHASE_OVERCAP_SHRED,
                            "Oldest ORBIT unit not marked OVERCAP_SHRED");
                    h.assertTrue(FlowPath.visualPhase(u2.visual())==FlowPath.PHASE_DEBRIS_EJECT,
                            "DEBRIS_EJECT was evicted ahead of ORBIT");
                    h.assertTrue(FlowPath.visualPalette(u1.visual())==FlowPath.PALETTE_GRASS,
                            "Grass palette not auto-tagged");
                    return false;
                }
                if (t<1+StageSupply.OVERCAP_SHRED_TICKS) return false;
                // After OVERCAP_SHRED_TICKS, r1 has sunk cleanly into StormReserve (NATURAL_SURPLUS), delta == 0.
                var reopened=reopen();
                h.assertTrue(reopened.ringCapacity()==2 && reopened.credited()==3
                        && reopened.units().size()==2 && reopened.stored()==1 && reopened.storedNatural()==1
                        && reopened.storedDebris()==0,"Overcap shred sink conservation mismatch");
                var reserve=new StormReserve();
                reserve.add(Blocks.GRASS_BLOCK.defaultBlockState(),1);
                reserve.addDebris(ShellBlocks.STORM.get().defaultBlockState(),2);
                var roundTrip=StormReserve.read(reserve.save(),null);
                h.assertTrue(roundTrip.size()==3 && roundTrip.naturalCount()==1 && roundTrip.debrisCount()==2
                        && roundTrip.debrisCount(ShellBlocks.STORM.get().defaultBlockState())==2,
                        "Dual-bucket StormReserve NBT round-trip failed");
                LogUtils.getLogger().info("RING_V3_PHASE_C_EVICT cap=2 shredTicks={} storedNatural=1 dualBucket=1+2 delta=0",
                        StageSupply.OVERCAP_SHRED_TICKS);
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void knockdownVelocityAndProtection(GameTestHelper h) {
        new RingTest(h,471) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                owner.setRingCapacity(StageSupply.DEFAULT_N_MAX);
                var center=point.add(20,0,0);
                var r1=cutBlock(source,Blocks.STONE.defaultBlockState());
                h.assertTrue(owner.receive(world,r1,center,50),"Receive r1");
                owner.tick(world,center,50);
                var unit=owner.units().getFirst();
                var expectedPos=FlowPath.position(unit,center,50,owner.time());
                var expectedVel=expectedPos.subtract(FlowPath.position(unit,center,50,Math.max(0,owner.time()-1)));

                // Knock down with 80-tick (4s) anti-re-suction protection (inside 60-100t ADR 012 band).
                var res=owner.knockdown(world,r1.id(),80);
                h.assertTrue(res!=null && res.id().equals(r1.id()),"Knockdown returned null");
                h.assertTrue(res.tangentialVelocity().distanceTo(expectedVel)<1e-8,"Tangential velocity mismatch");
                h.assertTrue(!res.isStormBlock() && res.state().is(Blocks.STONE),"Block identity mismatch");
                h.assertTrue(owner.units().isEmpty() && owner.placed()==1 && owner.credited()==1 && owner.stored()==0,
                        "Conservation violated after knockdown");
                var dropPos=BlockPos.containing(res.position());
                h.assertTrue(owner.isProtectedFromSuction(dropPos) && res.protectUntilTick()==owner.time()+80,
                        "Missing 3-5s anti-re-suction protection");

                // Reopen verifies delta == 0 persisted cleanly.
                var reopened=reopen();
                h.assertTrue(reopened.credited()==1 && reopened.placed()==1 && reopened.units().isEmpty(),
                        "Knockdown persistence failed");
                LogUtils.getLogger().info("RING_V3_PHASE_C_KNOCKDOWN velMatch=ok protectTicks=80 delta=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=400)
    public static void glassDebounceAndThroatRouting(GameTestHelper h) {
        // Verify ADR 003 WoundFront.linedBlocked() & 0.5-block standoff + TissueRepair.Route contracts.
        var glassFront=new WoundFront(java.util.Optional.empty(),WoundFront.Reason.GLASS);
        var glassFaceFront=new WoundFront(java.util.Optional.empty(),WoundFront.Reason.GLASS_FACE);
        var readyFront=new WoundFront(java.util.Optional.of(net.minecraft.core.Direction.NORTH),WoundFront.Reason.READY);
        h.assertTrue(glassFront.linedBlocked() && glassFaceFront.linedBlocked() && !readyFront.linedBlocked(),
                "WoundFront.linedBlocked classification mismatch");
        h.assertTrue(WoundFront.GLASS_DEFLECT_STANDOFF==0.5,"Glass standoff must be 0.5 blocks");
        var blockedSet=new HashSet<BlockPos>();
        var nonNatural=TissueRepair.routeThroat(null,null,Blocks.GLASS.defaultBlockState(),Vec3.ZERO,blockedSet);
        h.assertTrue(nonNatural.route()==TissueRepair.Route.ORBIT_INJECTION && nonNatural.target()==null,
                "Non-natural block must route to ORBIT_INJECTION");
        LogUtils.getLogger().info("RING_V3_PHASE_C_THROAT glassDebounce=ok standoff=0.5 nonNatural=orbit");
        h.succeed();
    }
}
