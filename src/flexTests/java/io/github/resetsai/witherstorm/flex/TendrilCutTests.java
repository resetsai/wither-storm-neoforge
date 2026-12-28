package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TendrilCutTests {
    private abstract static class Test extends StormIntakeTests.Test {
        // GameTest creates a real ServerPlayer and game mode without joining the player list.
        ServerPlayer online = player;
        TendrilCut session(UUID id) { return new TendrilCut(id,(w,key) -> online); }
        final TendrilCut control = session(rig.id());
        Vec3 center;
        Test(GameTestHelper helper,int i) { super(helper,i); }

        @Override boolean sample() {
            if (source==null) {
                var block = anchor.offset(11,10,1);
                if (!world.isPositionEntityTicking(block.east(4)) || !world.isPositionEntityTicking(block.north(8)))
                    return false;
                source = block;
                center = Vec3.atCenterOf(block);
                PlayerFixture.look(player,center.add(-12,3,0),center);
            }
            return step(access(player),frame++);
        }

        TendrilCut.Sweep sweep(double from,double to) {
            return new TendrilCut.Sweep(center.add(0,0,from),center.add(0,0,to));
        }

        void denied(int group,TendrilCut.Sweep... points) {
            h.assertTrue(control.tick(world,group,List.of(points)).isEmpty(),"Unexpected debit "+frame);
        }

        void noDrops() {
            h.assertTrue(world.getEntitiesOfClass(ItemEntity.class,new AABB(source).inflate(9)).isEmpty(),"Duplicate loot");
        }

        void clear() {
            for (var p : BlockPos.betweenClosed(source.offset(-2,-1,-4),source.offset(4,1,3))) {
                if (world.getBlockEntity(p) instanceof Container c) c.clearContent();
                world.setBlockAndUpdate(p.immutable(),Blocks.AIR.defaultBlockState());
            }
        }

        @Override void cleanup() {
            control.stop();
            if (source!=null) clear();
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void receiptsAcrossControllers(GameTestHelper h) {
        new Test(h,400) {
            final HashSet<UUID> ledger = new HashSet<>();
            UUID first;
            @Override boolean step(VolumeAccess ctx,int t) {
                var east = source.east();
                var other = new TendrilCut.Sweep(center.add(1,0,-2),center.add(1,0,0));
                if (t==0) {
                    world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                    world.setBlockAndUpdate(east,Blocks.DIRT.defaultBlockState());
                    h.assertTrue((source.getX()>>4)!=(east.getX()>>4) && !player.canInteractWithBlock(source,0),"Fixture");
                    denied(2,sweep(-3,0));
                    control.start(player,2,source,east);
                    control.start(player,16,east,east);
                    denied(3,sweep(-3,0));
                    denied(2,sweep(-5,-2));
                    h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE),"Uncontacted terrain damaged");
                }
                if (t==1) {
                    var hit = sweep(-2,1.5);
                    var batch = control.tick(world,2,List.of(hit));
                    h.assertTrue(batch.size()==1,"Exact swept intersection missed");
                    var r = batch.getFirst();
                    first = r.id();
                    h.assertTrue(r.source().equals(source) && r.group()==2 && r.operator().equals(player.getUUID())
                            && r.cargo().state().is(Blocks.GRANITE) && world.isEmptyBlock(source)
                            && ledger.add(first),"Receipt did not match actual source");
                    denied(2,hit);
                    denied(16,other);
                    deny(() -> control.start(player,9,east,east));
                    h.assertTrue(world.getBlockState(east).is(Blocks.DIRT),"More than one shared debit");
                    control.stop();
                }
                if (t==2) {
                    var reopened = session(rig.id());
                    world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                    deny(() -> reopened.pending(world));
                    world.removeBlock(source,false);
                    var held = reopened.pending(world);
                    h.assertTrue(!reopened.active(2) && held!=null && held.id().equals(first)
                            && held.cargo().state().is(Blocks.GRANITE) && !ledger.add(held.id())
                            && !reopened.ack(world,UUID.randomUUID()),"Recovery or receipt identity");
                    h.assertTrue(new TendrilCut(UUID.randomUUID()).pending(world)==null,"Cross-owner journal");
                    h.assertTrue(reopened.ack(world,first) && !control.ack(world,first)
                            && control.pending(world)==null,"Ack replay or stale cache");
                    reopened.start(player,16,east,east);
                    var next = reopened.tick(world,16,List.of(other)).getFirst();
                    h.assertTrue(world.isEmptyBlock(east) && next.source().equals(east) && next.group()==16
                            && next.cargo().state().is(Blocks.DIRT) && ledger.add(next.id())
                            && !reopened.ack(world,first) && reopened.ack(world,next.id()),"Second receipt lost");
                    reopened.stop();
                }
                noDrops();
                if (t<3) return false;
                h.assertTrue(ledger.size()==2 && world.isEmptyBlock(source) && world.isEmptyBlock(east),"Conservation");
                LogUtils.getLogger().info("FLEX_TENDRIL_TEST debits=2 granite=1 dirt=1 unique=2 acrossChunks=true readBack=true duplicateAck=false loot=0");
                return true;
            }
        }.run(420);
    }

    public static final class Veto {
        private final Test test;
        int mode, calls;
        Veto(Test test) { this.test = test; }

        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPlayer()!=test.player) return;
            calls++;
            switch (mode) {
                case 0 -> event.setCanceled(true);
                case 1 -> test.world.setBlockAndUpdate(test.source,Blocks.GRANITE.defaultBlockState());
                case 2 -> test.world.setBlockAndUpdate(test.source.north(2),Blocks.GLASS.defaultBlockState());
                case 3 -> test.control.stop();
                case 4 -> test.admin = false;
                case 5 -> test.disconnected = true;
                case 6 -> test.player.setGameMode(GameType.SURVIVAL);
                case 7 -> test.online = PlayerFixture.connect(test.world,test.player.getGameProfile());
                default -> throw new AssertionError("Unexpected event");
            }
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilVetoes(GameTestHelper h) {
        new Test(h,401) {
            final Veto veto = new Veto(this);
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t>7) {
                    h.assertTrue(veto.calls==8,"Missing break checks");
                    LogUtils.getLogger().info("FLEX_TENDRIL_TEST veto=cancel,state,wall,stop,permission,disconnect,mode,sessionSwap events={} debits=0",veto.calls);
                    return true;
                }
                control.stop();
                admin = true;
                disconnected = false;
                player.setGameMode(GameType.CREATIVE);
                world.removeBlock(source.north(2),false);
                world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                control.start(player,3,source,source);
                veto.mode = t;
                NeoForge.EVENT_BUS.register(veto);
                try { denied(3,sweep(-3,0)); }
                finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(world.getBlockState(source).is(t==1 ? Blocks.GRANITE : Blocks.STONE)
                        && control.pending(world)==null && !control.active(3),"Break callback side effect");
                noDrops();
                return false;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilWallsAndMachines(GameTestHelper h) {
        new Test(h,402) {
            @Override boolean step(VolumeAccess ctx,int t) {
                clear();
                control.stop();
                world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                var hit = sweep(-3,0);
                switch (t) {
                    case 0 -> world.setBlockAndUpdate(source.north(2),Blocks.GLASS.defaultBlockState());
                    case 1 -> world.setBlockAndUpdate(source.north(2),Blocks.STONE.defaultBlockState());
                    case 2 -> world.setBlockAndUpdate(source,Blocks.GLASS.defaultBlockState());
                    case 3 -> world.setBlockAndUpdate(source.east(),Blocks.FURNACE.defaultBlockState());
                    case 4 -> world.setBlockAndUpdate(source,Blocks.DEEPSLATE.defaultBlockState()
                            .setValue(RotatedPillarBlock.AXIS,Direction.Axis.X));
                    case 5 -> {
                        world.setBlockAndUpdate(source,Blocks.CHEST.defaultBlockState());
                        ((Container)world.getBlockEntity(source)).setItem(0,new ItemStack(Items.DIAMOND,7));
                    }
                    case 6 -> world.setBlockAndUpdate(source.east(),Blocks.WATER.defaultBlockState());
                    case 7 -> hit = sweep(-6.01,0);
                    case 8 -> hit = sweep(Double.NaN,0);
                    case 9 -> hit = sweep(0,1);
                    case 10 -> hit = new TendrilCut.Sweep(center.add(-2,0,-2),center);
                    case 11 -> hit = new TendrilCut.Sweep(center.add(-.5,0,-2),center.add(-.5,0,0));
                    case 12 -> hit = sweep(-1,-.500001);
                    case 13 -> player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND_SWORD));
                    default -> {
                        LogUtils.getLogger().info("FLEX_TENDRIL_TEST protected=glass,outside,device,axis,chest7,water,overspeed,nan,inside,corner,tangent,short,sword debits=0");
                        return true;
                    }
                }
                var expected = world.getBlockState(source);
                control.start(player,5,source,source);
                denied(5,hit);
                h.assertTrue(world.getBlockState(source)==expected && control.pending(world)==null,"Guard "+t);
                if (t<2) h.assertTrue(!world.isEmptyBlock(source.north(2)),"Removed outside authorization");
                if (t==5) h.assertTrue(((Container)world.getBlockEntity(source)).getItem(0).getCount()==7,"Chest changed");
                noDrops();
                return false;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilAuthority(GameTestHelper h) {
        new Test(h,403) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var hit = sweep(-2,0);
                if (t==0) {
                    world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                    deny(() -> new TendrilCut(rig.id()).start(player,3,source,source));
                    var cold = source.east(16384);
                    var coldCenter = Vec3.atCenterOf(cold);
                    h.assertTrue(!world.hasChunkAt(cold),"Cold control already loaded");
                    PlayerFixture.look(player,coldCenter.add(-8,0,0),coldCenter);
                    deny(() -> control.start(player,3,cold,cold));
                    deny(() -> control.start(player,3,source,source));
                    PlayerFixture.look(player,center.add(-8,0,0),center);
                    control.start(player,3,source,source);
                    denied(3,new TendrilCut.Sweep(coldCenter.add(0,0,-1),coldCenter));
                    h.assertTrue(!world.hasChunkAt(cold) && !control.active(3),"Cold trace loaded or retained");
                    deny(() -> control.start(player,12,source,source));
                    deny(() -> control.start(player,3,source,source.east(33)));
                    deny(() -> control.start(player,3,source,source,2401));
                    admin = false;
                    deny(() -> control.start(player,3,source,source));
                    admin = true;
                    control.start(player,3,source,source,1);
                    deny(() -> control.start(player,3,source,source));
                    denied(3,sweep(-3,-2));
                }
                if (t==1) {
                    denied(3,hit);
                    h.assertTrue(!control.active(3),"Expired permit");
                    control.start(player,3,source,source);
                    denied(3,sweep(-4,-3));
                }
                if (t==2) {
                    denied(3,hit);
                    h.assertTrue(!control.active(3),"Jump between consecutive poses");
                    control.start(player,3,source,source);
                }
                if (t==3) denied(3,sweep(-4,-2));
                if (t==5) {
                    denied(3,hit);
                    h.assertTrue(!control.active(3),"Tick gap");
                    world.setBlockAndUpdate(source.north(2),Blocks.GLASS.defaultBlockState());
                    control.start(player,3,source,source);
                    denied(3,sweep(-3,-1),sweep(-4,-3));
                    h.assertTrue(control.active(3),"Independent lane should survive");
                }
                if (t==6) {
                    denied(3,sweep(-1,0),sweep(-3,-3));
                    h.assertTrue(world.getBlockState(source).is(Blocks.STONE) && control.pending(world)==null,"Tunneled across ticks");
                    noDrops();
                    LogUtils.getLogger().info("FLEX_TENDRIL_TEST coldAfter=false remotePermit=false expired=true gap=true continuity=true independentLane=true debits=0");
                    return true;
                }
                return false;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilRigidOcclusion(GameTestHelper h) {
        new Test(h,405) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var wall = source.north(2);
                world.setBlockAndUpdate(source,Blocks.CLAY.defaultBlockState());
                world.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                var positions = new ArrayList<>(List.of(wall));
                var rigid = SubLevelAssemblyHelper.assembleBlocks(world,wall,positions,BoundingBox3i.from(positions));
                try {
                    h.assertTrue(world.isEmptyBlock(wall),"Rigid assembly failed");
                    control.start(player,7,source,source);
                    denied(7,sweep(-3,0));
                    h.assertTrue(world.getBlockState(source).is(Blocks.CLAY) && control.pending(world)==null,
                            "Pierced a newly assembled body");
                } finally {
                    SubLevelContainer.getContainer(world).removeSubLevel(rigid,SubLevelRemovalReason.REMOVED);
                }
                control.stop();
                control.start(player,7,source,source);
                var receipts = control.tick(world,7,List.of(sweep(-3,0)));
                h.assertTrue(receipts.size()==1 && receipts.getFirst().cargo().state().is(Blocks.CLAY)
                        && control.ack(world,receipts.getFirst().id()),"Unblocked control failed");
                noDrops();
                LogUtils.getLogger().info("FLEX_TENDRIL_TEST rigidFresh=blocked samePathClear=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilIntentDoesNotPay(GameTestHelper h) {
        new Test(h,404) {
            @Override boolean step(VolumeAccess ctx,int t) {
                world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                var record = new TendrilCut.Receipt(UUID.randomUUID(),2,player.getUUID(),source,BlockCargo.capture(world,source));
                var journal = new TendrilJournal(world,rig.id());
                journal.prepare(record);
                var reopened = session(rig.id());
                deny(() -> reopened.pending(world));
                deny(() -> reopened.start(player,2,source,source));
                h.assertTrue(world.getBlockState(source).is(Blocks.STONE),"Intent replayed its debit");
                record.cargo().remove(world,source);
                GrowthChunk.confirm(world,source,Blocks.AIR.defaultBlockState());
                var interrupted = session(rig.id());
                deny(() -> interrupted.pending(world));
                deny(() -> interrupted.ack(world,record.id()));
                deny(() -> interrupted.start(player,2,source,source));
                noDrops();
                h.assertTrue(world.isEmptyBlock(source),"Intent reconstructed arbitrary cargo");
                // Finish only this simulated transaction, from the original holder.
                journal.commit(record);
                h.assertTrue(interrupted.pending(world).id().equals(record.id()) && interrupted.ack(world,record.id()),
                        "Verified commit unavailable");
                LogUtils.getLogger().info("FLEX_TENDRIL_TEST phase=intent liveSourcePaused=true missingSourcePaused=true orphanCredit=0 ackAfterCommit=1");
                return true;
            }
        }.run(420);
    }

    // With no properties the receiver is a fresh controller in this JVM. In an isolated test
    // world "write" leaves one unpaid receipt for a second GameTestServer invocation.
    @GameTest(template="joint",timeoutTicks=500)
    public static void tendrilRestartBoundary(GameTestHelper h) {
        new Test(h,406) {
            @Override boolean step(VolumeAccess ctx,int t) {
                String phase = System.getProperty("witherstorm.tendril.phase","local");
                h.assertTrue(List.of("write","read","local").contains(phase),"Unexpected restart phase");
                UUID id = phase.equals("local") ? rig.id() : UUID.fromString(System.getProperty("witherstorm.tendril.rig"));
                UUID debit;
                if (!phase.equals("read")) {
                    var first = session(id);
                    h.assertTrue(first.pending(world)==null,"Stale outbox");
                    world.setBlockAndUpdate(source,Blocks.TUFF.defaultBlockState());
                    for (var side : Direction.values()) {
                        var from = center.add(Vec3.atLowerCornerOf(side.getNormal()).scale(3));
                        var face = TendrilTrace.first(world,new TendrilCut.Sweep(from,center));
                        h.assertTrue(face!=null && face.face()==side && face.pos().equals(source),"Six faces "+side);
                    }
                    var sweep = new TendrilCut.Sweep(center.add(-.3,3.8,.1),center.add(.05,-.1,.09));
                    first.start(player,20,source,source);
                    var rows = first.tick(world,20,List.of(sweep,sweep));
                    h.assertTrue(rows.size()==1 && world.isEmptyBlock(source),"Overlapping probes did not debit once");
                    debit = rows.getFirst().id();
                    first.stop();
                } else debit = UUID.fromString(System.getProperty("witherstorm.tendril.debit"));
                var receiver = new TendrilCut(id);
                var r = receiver.pending(world);
                h.assertTrue(!receiver.active(20) && world.isEmptyBlock(source) && r!=null && r.id().equals(debit)
                        && r.group()==20 && r.source().equals(source) && r.cargo().state().is(Blocks.TUFF),"Lost debit");
                boolean pay = !phase.equals("write");
                if (pay) h.assertTrue(receiver.ack(world,debit) && receiver.pending(world)==null
                        && !receiver.ack(world,debit),"Outbox acknowledged more than once");
                noDrops();
                LogUtils.getLogger().info("FLEX_TENDRIL_RESTART phase={} id={} tuff=1 air=true authority=false ack={} loot=0",phase,debit,pay);
                return true;
            }
        }.run(420);
    }
}
