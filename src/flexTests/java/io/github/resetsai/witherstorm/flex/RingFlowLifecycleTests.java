package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Arrow;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Incremental Phase C GameTests: N_max eviction, dual-bucket StormReserve, ADR 003 glass debounce, ADR 012 knockdown. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingFlowLifecycleTests {
    private static final BlockPos PANEL = new BlockPos(19,1,0).south();

    private abstract static class RingTest extends StormIntakeTests.Test {
        Vec3 point;
        UUID stage=rig.id();
        RingTest(GameTestHelper helper,int i) { super(helper,i); }

        @Override boolean sample() {
            if (source==null) {
                var block=anchor.offset(11,10,1);
                if (!world.isPositionEntityTicking(block.east(4)) || !world.isPositionEntityTicking(block.north(8)) || !world.isPositionEntityTicking(block.west(2)))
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

    private static final class SpawnVeto {
        final Vec3 near;
        int blocked;
        SpawnVeto(Vec3 near) { this.near=near; }

        @SubscribeEvent
        public void onJoin(EntityJoinLevelEvent event) {
            var e=event.getEntity();
            if ((e instanceof FallingBlockEntity || e instanceof ItemEntity)
                    && e.position().distanceToSqr(near)<16.0) {
                blocked++;
                event.setCanceled(true);
            }
        }
    }

    @GameTest(template="joint",timeoutTicks=600)
    public static void overcapDualBucketConservation(GameTestHelper h) {
        new RingTest(h,570) {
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
        new RingTest(h,571) {
            StageSupply owner;
            Vec3 center;
            BlockPos dropPos;
            long protectUntil=Long.MIN_VALUE;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    owner.setRingCapacity(StageSupply.DEFAULT_N_MAX);
                    center=point.add(20,0,0);
                    var r1=cutBlock(source,Blocks.STONE.defaultBlockState());
                    h.assertTrue(owner.receive(world,r1,center,50),"Receive r1");
                    owner.tick(world,center,50);
                    var unit=owner.units().getFirst();
                    var expectedPos=FlowPath.position(unit,center,50,owner.time());
                    var expectedVel=expectedPos.subtract(FlowPath.position(unit,center,50,Math.max(0,owner.time()-1)));

                    long gameNow=world.getGameTime();
                    var res=owner.knockdown(world,r1.id(),60);
                    h.assertTrue(res!=null && res.id().equals(r1.id()) && res.entitySpawned(),
                            "Knockdown returned null or did not spawn entity");
                    h.assertTrue(res.tangentialVelocity().distanceTo(expectedVel)<1e-8,"Tangential velocity mismatch");
                    h.assertTrue(!res.isStormBlock() && res.state().is(Blocks.STONE),"Block identity mismatch");
                    h.assertTrue(owner.units().isEmpty() && owner.placed()==1 && owner.credited()==1 && owner.stored()==0,
                            "Conservation violated after knockdown");
                    dropPos=BlockPos.containing(res.position());
                    h.assertTrue(owner.isProtectedFromSuction(dropPos) && res.protectUntilTick()==gameNow+60,
                            "Missing 3-5s gameTime anti-re-suction protection");

                    var spawned=world.getEntitiesOfClass(FallingBlockEntity.class,AABB.ofSize(res.position(),4,4,4));
                    h.assertTrue(!spawned.isEmpty()
                            && StageSupply.isEntityProtectedFromSuction(spawned.getFirst(),gameNow),
                            "Spawned FallingBlockEntity missing knockdown protection tag");

                    var reopened=reopen();
                    h.assertTrue(reopened.credited()==1 && reopened.placed()==1 && reopened.units().isEmpty(),
                            "Knockdown persistence failed");
                    protectUntil=res.protectUntilTick();
                    return false;
                }
                owner.tick(world,center,50);
                if (world.getGameTime()<=protectUntil) return false;
                // Protection must expire on gameTime even while flights remain empty.
                h.assertTrue(!owner.isProtectedFromSuction(dropPos),
                        "Knockdown protection failed to expire on empty ring");
                LogUtils.getLogger().info("RING_V3_PHASE_C_KNOCKDOWN velMatch=ok protectTicks=60 emptyExpiry=ok delta=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void knockdownColdChunkAndVetoedSpawnConserved(GameTestHelper h) {
        new RingTest(h,572) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                owner.setRingCapacity(StageSupply.DEFAULT_N_MAX);
                var center=point.add(20,0,0);
                var r1=cutBlock(source,Blocks.STONE.defaultBlockState());
                h.assertTrue(owner.receive(world,r1,center,50),"Receive r1");
                owner.tick(world,center,50);

                // 1. Vetoed EntityJoinLevelEvent must leave flight intact (zero block loss).
                var veto=new SpawnVeto(point);
                NeoForge.EVENT_BUS.register(veto);
                try {
                    var blocked=owner.knockdown(world,r1.id(),80);
                    h.assertTrue(blocked==null && veto.blocked>0 && owner.units().size()==1 && owner.placed()==0,
                            "Vetoed spawn consumed flight");
                } finally {
                    NeoForge.EVENT_BUS.unregister(veto);
                }

                // 2. Cold-chunk position must refuse knockdown without consuming the flight.
                var file=new StageSupplyFile(world,stage);
                var saved=file.open();
                h.assertTrue(saved!=null,"Missing StageSupply save");
                var cold=saved.copy();
                var farCenter=point.add(2000,0,0);
                cold.putLong("Clock",10_000L);
                var row=cold.getList("Flying",Tag.TAG_COMPOUND).getCompound(0);
                row.putDouble("X",farCenter.x);
                row.putDouble("Y",farCenter.y);
                row.putDouble("Z",farCenter.z);
                file.commit(cold);
                var coldOwner=reopen();
                coldOwner.tick(world,farCenter,50);
                var coldRes=coldOwner.knockdown(world,r1.id(),80);
                h.assertTrue(coldRes==null && coldOwner.units().size()==1 && coldOwner.placed()==0,
                        "Cold-chunk knockdown consumed flight");

                // Restore valid ticking save and confirm knockdown succeeds cleanly once unblocked.
                file.commit(saved);
                var restored=reopen();
                restored.tick(world,center,50);
                var ok=restored.knockdown(world,r1.id(),80);
                h.assertTrue(ok!=null && ok.entitySpawned() && restored.units().isEmpty() && restored.placed()==1,
                        "Knockdown failed after unblocking");
                LogUtils.getLogger().info("RING_V3_PHASE_C_CONSERVE vetoBlocked={} coldRefused=ok delta=0",veto.blocked);
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void saveValidationAndDebrisBucket(GameTestHelper h) {
        new RingTest(h,573) {
            StageSupply owner;
            UUID id1;
            Vec3 center;
            int shredStep=-1;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    owner=reopen();
                    // 1. ringCapacity == 0 must still tag real material palette (decoupled from ringCapacity > 0).
                    center=point.add(24,0,0);
                    var r1=cutBlock(source,Blocks.STONE.defaultBlockState());
                    id1=r1.id();
                    h.assertTrue(owner.ringCapacity()==0 && owner.receive(world,r1,center,50),"Receive r1");
                    var u1=owner.units().getFirst();
                    h.assertTrue(FlowPath.visualPalette(u1.visual())==FlowPath.PALETTE_STONE,
                            "Palette coupled to ringCapacity > 0");

                    // 2. Verify tampered Visual/ShredStart saves are rejected by StageSupply.read().
                    var file=new StageSupplyFile(world,stage);
                    var good=file.open();
                    h.assertTrue(good!=null,"Missing save");
                    assertRejected(file,good,row -> row.putShort("Visual",(short)0x8000),"invalid visual");
                    assertRejected(file,good,row -> row.putShort("Visual",
                            FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,FlowPath.PALETTE_STONE,0)),"shred without ShredStart");
                    assertRejected(file,good,row -> row.putLong("ShredStart",0L),"orbit with ShredStart");
                    assertRejected(file,good,row -> {
                        row.putShort("Visual",FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,FlowPath.PALETTE_STONE,0));
                        row.putLong("ShredStart",9999L);
                    },"future ShredStart");
                    file.commit(good);

                    // 3. Tag STONE as DEBRIS_EJECT then OVERCAP_SHRED: Debris provenance must land in storedDebris().
                    owner=reopen();
                    owner.setRingCapacity(4);
                    h.assertTrue(owner.transitionPhase(id1,FlowPath.PHASE_DEBRIS_EJECT),"Tag debris");
                    h.assertTrue(owner.transitionPhase(id1,FlowPath.PHASE_OVERCAP_SHRED),"Transition to shred");
                    shredStep=t;
                    return false;
                }
                owner.tick(world,center,50);
                if (t-shredStep<StageSupply.OVERCAP_SHRED_TICKS) return false;
                var reopened=reopen();
                h.assertTrue(reopened.units().isEmpty() && reopened.stored()==1 && reopened.storedDebris()==1
                        && reopened.storedNatural()==0,"Debris provenance lost after OVERCAP_SHRED");
                LogUtils.getLogger().info("RING_V3_PHASE_C_SAVE paletteDecoupled=ok tamperedRejected=4 debrisBucket=ok");
                return true;
            }

            private void assertRejected(StageSupplyFile file,CompoundTag base,
                    java.util.function.Consumer<CompoundTag> mutate,String label) {
                var bad=base.copy();
                mutate.accept(bad.getList("Flying",Tag.TAG_COMPOUND).getCompound(0));
                file.commit(bad);
                boolean failed=false;
                try { reopen(); }
                catch (IllegalStateException | IllegalArgumentException expected) { failed=true; }
                h.assertTrue(failed,"Tampered save not rejected: "+label);
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=450)
    public static void glassDebounceAndThroatRouting(GameTestHelper h) {
        new RigFixture(h,574,true) {
            int frame;
            final HashSet<BlockPos> blockedSet=new HashSet<>();
            @Override boolean sample() {
                var ledger=rig.growth;
                var at=origin.offset(PANEL);
                switch (frame++) {
                    case 0 -> {
                        var glassFront=new WoundFront(java.util.Optional.empty(),WoundFront.Reason.GLASS);
                        var glassFaceFront=new WoundFront(java.util.Optional.empty(),WoundFront.Reason.GLASS_FACE);
                        var readyFront=new WoundFront(java.util.Optional.of(net.minecraft.core.Direction.NORTH),WoundFront.Reason.READY);
                        h.assertTrue(glassFront.linedBlocked() && glassFaceFront.linedBlocked() && !readyFront.linedBlocked(),
                                "WoundFront.linedBlocked classification mismatch");
                        h.assertTrue(WoundFront.GLASS_DEFLECT_STANDOFF==0.5,"Glass standoff must be 0.5 blocks");
                        var nonNatural=TissueRepair.routeThroat(ledger,rig,Blocks.GLASS.defaultBlockState(),Vec3.ZERO,blockedSet);
                        h.assertTrue(nonNatural.route()==TissueRepair.Route.ORBIT_INJECTION && nonNatural.target()==null,
                                "Non-natural block must route to ORBIT_INJECTION");
                        grid.removeBlock(at,false);
                        return false;
                    }
                    case 1 -> {
                        var direct=TissueRepair.routeThroat(ledger,rig,Blocks.STONE.defaultBlockState(),Vec3.ZERO,blockedSet);
                        h.assertTrue(direct.route()==TissueRepair.Route.REPAIR_DIRECT && PANEL.equals(direct.target()),
                                "Ready wound not routed to REPAIR_DIRECT");
                        grid.setBlockAndUpdate(at,Blocks.GLASS.defaultBlockState());
                        ledger.protect(PANEL);
                        return false;
                    }
                    default -> {
                        var first=TissueRepair.routeThroat(ledger,rig,Blocks.STONE.defaultBlockState(),Vec3.ZERO,blockedSet);
                        h.assertTrue(first.route()==TissueRepair.Route.LINED_BLOCKED && PANEL.equals(first.target())
                                && first.standoff()==WoundFront.GLASS_DEFLECT_STANDOFF,
                                "Glass-lined wound did not emit LINED_BLOCKED on first check");
                        var second=TissueRepair.routeThroat(ledger,rig,Blocks.STONE.defaultBlockState(),Vec3.ZERO,blockedSet);
                        h.assertTrue(second.route()==TissueRepair.Route.ORBIT_INJECTION,
                                "Debounced glass-lined wound re-emitted LINED_BLOCKED");
                        var arrival=TissueRepair.verifyRepairArrival(ledger,rig,PANEL,blockedSet);
                        h.assertTrue(arrival==TissueRepair.Route.LINED_BLOCKED,
                                "Mid-flight glass sealing did not trigger LINED_BLOCKED rebound");
                        LogUtils.getLogger().info("RING_V3_PHASE_C_THROAT glassDebounce=ok standoff=0.5 liveLedger=ok");
                        return true;
                    }
                }
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void r1MeleeProjectileAndExplosionKnockdown(GameTestHelper h) {
        new RingTest(h,575) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                owner.setRingCapacity(StageSupply.DEFAULT_N_MAX);
                var center=point.add(20,0,0);
                var rMelee=cutBlock(source,Blocks.STONE.defaultBlockState());
                h.assertTrue(owner.receive(world,rMelee,center,50),"Receive melee");
                var rShred=cutBlock(source.east(2),Blocks.GRANITE.defaultBlockState());
                h.assertTrue(owner.receive(world,rShred,center,50),"Receive shred");
                var rArrow=cutBlock(source.north(2),Blocks.DEEPSLATE.defaultBlockState());
                h.assertTrue(owner.receive(world,rArrow,center,50),"Receive arrow");
                var rTrident=cutBlock(source.north(2).east(2),Blocks.TUFF.defaultBlockState());
                h.assertTrue(owner.receive(world,rTrident,center,50),"Receive trident");
                var rBlast1=cutBlock(source.north(4),Blocks.DIORITE.defaultBlockState());
                h.assertTrue(owner.receive(world,rBlast1,center,50),"Receive blast1");
                var rBlast2=cutBlock(source.north(4).east(2),Blocks.ANDESITE.defaultBlockState());
                h.assertTrue(owner.receive(world,rBlast2,center,50),"Receive blast2");
                h.assertTrue(owner.transitionPhase(rShred.id(),FlowPath.PHASE_OVERCAP_SHRED),"Mark shred");
                owner.tick(world,center,50);

                // 1. Survival player holding a sword can melee-knockdown a live ring unit; OVERCAP_SHRED is refused.
                player.setGameMode(GameType.SURVIVAL);
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND_SWORD));
                var meleeUnit=owner.units().stream().filter(u -> u.id().equals(rMelee.id())).findFirst().orElseThrow();
                var meleePos=FlowPath.position(meleeUnit,center,50,owner.time());
                PlayerFixture.look(player,meleePos.add(0,0,2.5),meleePos);
                var meleeRes=owner.tryMeleeKnockdown(player,rMelee.id(),80,(a,b) -> true);
                h.assertTrue(meleeRes!=null && meleeRes.entitySpawned() && owner.placed()==1,
                        "Survival sword melee knockdown failed");
                var shredUnit=owner.units().stream().filter(u -> u.id().equals(rShred.id())).findFirst().orElseThrow();
                var shredPos=FlowPath.position(shredUnit,center,50,owner.time());
                PlayerFixture.look(player,shredPos.add(0,0,2.5),shredPos);
                h.assertTrue(owner.tryMeleeKnockdown(player,rShred.id(),80,(a,b) -> true)==null,
                        "OVERCAP_SHRED unit must not be knocked down");

                // 2. Projectile sweep knocks down ring blocks; regular arrow discarded, ThrownTrident preserved.
                var arrowUnit=owner.units().stream().filter(u -> u.id().equals(rArrow.id())).findFirst().orElseThrow();
                var arrowPos=FlowPath.position(arrowUnit,center,50,owner.time());
                var arrow=new Arrow(EntityType.ARROW,world);
                arrow.setPos(arrowPos.x,arrowPos.y,arrowPos.z);
                arrow.xo=arrowPos.x; arrow.yo=arrowPos.y; arrow.zo=arrowPos.z-0.4;
                arrow.tickCount=1;
                arrow.setDeltaMovement(0,0,0.4);
                world.addFreshEntity(arrow);
                int arrowHits=owner.sweepProjectiles(world,80);
                h.assertTrue(arrowHits>=1 && arrow.isRemoved(),"Arrow sweep did not knock down or discard arrow");

                // 2a. Non-kinetic projectile (ThrownEnderpearl) must NOT be discarded or knock down ring blocks.
                var triUnit=owner.units().stream().filter(u -> u.id().equals(rTrident.id())).findFirst().orElseThrow();
                var triPos=FlowPath.position(triUnit,center,50,owner.time());
                var pearl=new ThrownEnderpearl(world,player);
                pearl.setPos(triPos.x,triPos.y,triPos.z);
                pearl.xo=triPos.x; pearl.yo=triPos.y; pearl.zo=triPos.z-0.4;
                pearl.tickCount=1;
                pearl.setDeltaMovement(0,0,0.4);
                world.addFreshEntity(pearl);
                h.assertTrue(owner.sweepProjectiles(world,80)==0 && !pearl.isRemoved(),
                        "Non-kinetic ThrownEnderpearl was swept or discarded");
                pearl.discard();

                // 2b. ThrownTrident with noPhysics (loyalty return) skipped; live trident hits once then respects cooldown.
                var trident=new ThrownTrident(world,player,new ItemStack(Items.TRIDENT));
                trident.setPos(triPos.x,triPos.y,triPos.z);
                trident.xo=triPos.x; trident.yo=triPos.y; trident.zo=triPos.z-0.4;
                trident.tickCount=1;
                trident.setDeltaMovement(0,0,0.4);
                trident.noPhysics=true;
                world.addFreshEntity(trident);
                h.assertTrue(owner.sweepProjectiles(world,80)==0,"Loyalty returning trident (noPhysics) was swept");
                trident.noPhysics=false;
                int triHits=owner.sweepProjectiles(world,80);
                h.assertTrue(triHits==1 && !trident.isRemoved()
                        && trident.getPersistentData().getLong(RingKnockdown.TRIDENT_HIT_TAG)>world.getGameTime(),
                        "Trident sweep failed, destroyed trident, or missed cooldown tag");
                h.assertTrue(owner.sweepProjectiles(world,80)==0,"Trident bypassed hit cooldown");
                trident.discard();

                // 2c. RingKnockdownPacket CODEC round-trip and Long.MAX_VALUE sequence rejection.
                var pkt=new RingKnockdownPacket(stage,42L,rBlast1.id());
                var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
                try {
                    RingKnockdownPacket.CODEC.encode(buf,pkt);
                    h.assertTrue(pkt.equals(RingKnockdownPacket.CODEC.decode(buf)) && !buf.isReadable(),
                            "RingKnockdownPacket CODEC round-trip mismatch");
                } finally { buf.release(); }
                StormStage.knockdownMelee(player,new RingKnockdownPacket(stage,Long.MAX_VALUE,rBlast1.id()));

                // 3. Explosion knockdown ignores NaN/null inputs and batches remaining non-shred units cleanly.
                var b1Unit=owner.units().stream().filter(u -> u.id().equals(rBlast1.id())).findFirst().orElseThrow();
                var b1Pos=FlowPath.position(b1Unit,center,50,owner.time());
                h.assertTrue(owner.knockdownExplosion(world,null,8.0,80).isEmpty()
                        && owner.knockdownExplosion(world,b1Pos,Double.NaN,80).isEmpty(),
                        "Invalid explosion inputs not rejected");
                var blastRes=owner.knockdownExplosion(world,b1Pos,16.0,80);
                h.assertTrue(blastRes.size()>=2,"Explosion batch missed nearby ring units");

                var reopened=reopen();
                h.assertTrue(reopened.credited()==6
                        && reopened.placed()+reopened.units().size()+reopened.stored()==6
                        && reopened.units().size()==1 && reopened.units().getFirst().id().equals(rShred.id()),
                        "R1 knockdown conservation mismatch");
                LogUtils.getLogger().info("RING_R1_KNOCKDOWN melee=ok shredRefused=ok arrow=discard trident=kept blast={} delta=0",
                        blastRes.size());
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void r1AntiReSuctionInStormDraft(GameTestHelper h) {
        new RingTest(h,576) {
            ItemEntity protectedItem;
            ItemEntity normalItem;
            BlockPos torchPos;
            boolean shatterVerified;
            long protectUntil=Long.MIN_VALUE;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var owner=reopen();
                    owner.setRingCapacity(StageSupply.DEFAULT_N_MAX);
                    var center=point.add(20,0,0);
                    var r1=cutBlock(source,Blocks.STONE.defaultBlockState());
                    h.assertTrue(owner.receive(world,r1,center,50),"Receive r1");
                    owner.tick(world,center,50);
                    long now=world.getGameTime();
                    var res=owner.knockdown(world,r1.id(),60);
                    h.assertTrue(res!=null && res.entitySpawned(),"Knockdown failed");
                    var spawned=world.getEntitiesOfClass(FallingBlockEntity.class,AABB.ofSize(res.position(),4,4,4));
                    h.assertTrue(!spawned.isEmpty(),"Missing spawned FallingBlockEntity");
                    var fb=spawned.getFirst();
                    h.assertTrue(StageSupply.isEntityProtectedFromSuction(fb,now),"Missing protection tag");
                    h.assertTrue(!StormDraft.candidate(world,stage,fb),
                            "StormDraft.candidate accepted protected knocked-down FallingBlockEntity");

                    // Verify expiry cleanly restores StormDraft eligibility using no-gravity ItemEntities.
                    protectedItem=new ItemEntity(world,point.x,point.y+2.5,point.z+2.5,new ItemStack(Items.STONE));
                    protectedItem.setNoGravity(true);
                    protectedItem.setNoPickUpDelay();
                    protectedItem.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG,now+20);
                    world.addFreshEntity(protectedItem);

                    normalItem=new ItemEntity(world,point.x+2.0,point.y+2.5,point.z+2.5,new ItemStack(Items.GRANITE));
                    normalItem.setNoGravity(true);
                    normalItem.setNoPickUpDelay();
                    world.addFreshEntity(normalItem);

                    h.assertTrue(!StormDraft.candidate(world,stage,protectedItem),
                            "StormDraft.candidate accepted protected ItemEntity");
                    h.assertTrue(StormDraft.candidate(world,stage,normalItem),
                            "StormDraft.candidate rejected normal unprotected ItemEntity");

                    // Spawn a protected FallingBlockEntity directly above a torch so it shatters into an ItemEntity.
                    torchPos=source.west(2);
                    world.setBlockAndUpdate(torchPos.below(),Blocks.STONE.defaultBlockState());
                    world.setBlockAndUpdate(torchPos,Blocks.TORCH.defaultBlockState());
                    var shatterFb=FallingBlockEntity.fall(world,torchPos.above(),Blocks.SAND.defaultBlockState());
                    shatterFb.dropItem=true;
                    shatterFb.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG,now+60);

                    protectUntil=now+20;
                    return false;
                }
                if (!shatterVerified && torchPos!=null) {
                    var drops=world.getEntitiesOfClass(ItemEntity.class,AABB.ofSize(Vec3.atCenterOf(torchPos),3,3,3),
                            it -> it.getItem().is(Items.SAND));
                    if (!drops.isEmpty()) {
                        var drop=drops.getFirst();
                        h.assertTrue(StageSupply.isEntityProtectedFromSuction(drop,world.getGameTime())
                                && !StormDraft.candidate(world,stage,drop),
                                "Shattered FallingBlockEntity did not propagate knockdown protection to ItemEntity");
                        drop.discard();
                        shatterVerified=true;
                    }
                }
                if (world.getGameTime()<=protectUntil) return false;
                h.assertTrue(shatterVerified,"FallingBlockEntity torch shatter was never observed");
                h.assertTrue(!StageSupply.isEntityProtectedFromSuction(protectedItem,world.getGameTime()),
                        "Protection tag did not expire");
                h.assertTrue(StormDraft.candidate(world,stage,protectedItem),
                        "StormDraft.candidate did not re-accept entity after protection expiry");
                LogUtils.getLogger().info("RING_R1_ANTI_RESUCTION fbBlocked=ok itemBlocked=ok normalAccepted=ok expiryRestored=ok");
                return true;
            }

            @Override void cleanup() {
                if (protectedItem!=null) protectedItem.discard();
                if (normalItem!=null) normalItem.discard();
                if (torchPos!=null) {
                    world.removeBlock(torchPos,false);
                    world.removeBlock(torchPos.below(),false);
                }
                super.cleanup();
            }
        }.run(420);
    }

    @GameTest(template="joint",batch="auditBatch2")
    public static void knockdownLandingMatchesBlockFamilyOnly(GameTestHelper h) {
        h.assertTrue(RingKnockdown.matchesLandedBlock(Blocks.RED_CONCRETE_POWDER,Blocks.RED_CONCRETE.defaultBlockState()),
                "Solidified matching concrete must be protected");
        h.assertTrue(RingKnockdown.matchesLandedBlock(Blocks.RED_CONCRETE_POWDER,Blocks.RED_CONCRETE_POWDER.defaultBlockState()),
                "Unchanged concrete powder must be protected");
        h.assertTrue(!RingKnockdown.matchesLandedBlock(Blocks.RED_CONCRETE_POWDER,Blocks.TORCH.defaultBlockState())
                && !RingKnockdown.matchesLandedBlock(Blocks.RED_CONCRETE_POWDER,Blocks.OAK_SLAB.defaultBlockState())
                && !RingKnockdown.matchesLandedBlock(Blocks.RED_CONCRETE_POWDER,Blocks.BLUE_CONCRETE.defaultBlockState()),
                "Shattered concrete powder must not protect unrelated blocks");
        h.assertTrue(RingKnockdown.matchesLandedBlock(Blocks.ANVIL,Blocks.CHIPPED_ANVIL.defaultBlockState())
                && RingKnockdown.matchesLandedBlock(Blocks.ANVIL,Blocks.DAMAGED_ANVIL.defaultBlockState()),
                "Damaged anvil variants must be protected");
        h.assertTrue(!RingKnockdown.matchesLandedBlock(Blocks.ANVIL,Blocks.TORCH.defaultBlockState())
                && !RingKnockdown.matchesLandedBlock(Blocks.ANVIL,Blocks.STONE_SLAB.defaultBlockState()),
                "Shattered anvil must not protect unrelated blocks");
        LogUtils.getLogger().info("AUDIT_BATCH2_KNOCKDOWN_FAMILY_OK");
        h.succeed();
    }
}
