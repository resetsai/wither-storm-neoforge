package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormBite;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormClampTests {
    private static final StormScore.Cue IDLE=StormScore.idle();

    private static void rejected(GameTestHelper h,Runnable attempt) {
        try {
            attempt.run();
            h.fail("Accepted contradictory pressure information");
        } catch (IllegalArgumentException expected) {}
    }

    @GameTest(template="joint")
    public static void clampPoseWire(GameTestHelper h) {
        var id=UUID.randomUUID();
        var model=StormAssets.load().join();
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            int bytes=0;
            for (int head=-1;head<3;head++) {
                var motion=head<0?null:new StormPacket.Pressure(head,1,.13317412075124857);
                var packet=new StormPacket(id,69,BlockPos.ZERO,1,StormPacket.Mode.LIVE,5,IDLE,IDLE,
                        null,StormPaths.EMPTY,null,motion);
                buffer.clear();
                StormPacket.CODEC.encode(buffer,packet);
                if (head<0) bytes=buffer.readableBytes();
                else h.assertTrue(buffer.readableBytes()==bytes+17,"Bite interval contains non-pose data");
                var remote=StormPacket.CODEC.decode(buffer);
                h.assertTrue(!buffer.isReadable() && remote.liveUpdates()==(head>=0)
                        && java.util.Objects.equals(remote.pressure(),motion),"Lost a pressure sample");
                if (head<0) continue;
                double contact=motion.after();
                var mid=remote.render(model,0,.5);
                var held=remote.render(model,120,0);
                h.assertTrue(mid.action().head(head).gape()==1+(contact-1)*.5
                        && held.action().head(head).gape()==contact
                        && remote.sample(0).head(head).gape()==1
                        && held.rotation().angle()<1.e-7 && held.offset().length()<1.e-7,
                        "A missed update extrapolated beyond the accepted stop");
                var rest=model.rest();
                for (var arm:model.arms()) {
                    int g=arm.group(),tip=arm.last();
                    h.assertTrue(rest.station(g,tip).distance(held.station(g,tip))<1.e-6,
                            "Unrelated arm moved during the fixed bite");
                }
                rejected(h,()->new StormPacket(id,69,BlockPos.ZERO,2,StormPacket.Mode.LIVE,5,IDLE,IDLE,
                        null,StormPaths.EMPTY,null,motion));
                rejected(h,()->new StormPacket(id,69,BlockPos.ZERO,1,StormPacket.Mode.BIND,5,IDLE,IDLE,
                        null,StormPaths.EMPTY,null,motion));
                rejected(h,()->new StormPacket(id,69,BlockPos.ZERO,1,StormPacket.Mode.LIVE,5,IDLE,IDLE,
                        null,StormPaths.EMPTY,new StormPacket.Light(1,10,true),motion));
            }
        } finally { buffer.release(); }
        rejected(h,()->new StormPacket.Pressure(1,Double.NaN,.5));
        rejected(h,()->new StormPacket.Pressure(1,.5,Double.POSITIVE_INFINITY));
        rejected(h,()->new StormPacket.Pressure(3,0,.2));
        rejected(h,()->new StormPacket.Pressure(0,-.01,.2));
        rejected(h,()->new StormPacket.Pressure(2,.01,1.01));
        h.succeed();
    }

    @GameTest(template="joint")
    public static void clampApproachAndResistance(GameTestHelper h) {
        var center=StormClamp.columns(new BlockPos(-25,-477,1008),new BlockPos(-25,-573,989));
        var left=StormClamp.columns(new BlockPos(-277,-279,929),new BlockPos(-281,-290,928));
        h.assertTrue(center.size()==2 && center.contains(new ChunkPos(-2,63)) && center.contains(new ChunkPos(-2,61))
                && left.size()==1 && left.contains(new ChunkPos(-18,58)),"Loaded intervening or duplicate tooth columns");
        double last=0;
        for (int i=0;i<=240;i++) {
            double x=StormClamp.smooth(i/240.);
            h.assertTrue(x>=last && x<=1,"Non-monotone approach");
            last=x;
        }
        h.assertTrue(StormClamp.smooth(-1)==0 && StormClamp.smooth(2)==1 && StormClamp.smooth(.5)==.5
                && StormClamp.strokes(2,2,150)==1 && StormClamp.strokes(1.5,6,150)==2
                && StormClamp.strokes(1.5,6,80)==1 && StormClamp.strokes(50,1200,0)==0
                && StormClamp.strokes(-1,0,0)==0 && StormClamp.strokes(2,1,Double.NaN)==0
                && StormClamp.strokes(1,1,Double.POSITIVE_INFINITY)==0,"Invalid bite limits");
        var bite=new StormBite(StormAssets.load().join(),1);
        rejected(h,()->bite.close(-25,-501,1008,0));
        rejected(h,()->bite.close(-25,-501,1008,33));
        rejected(h,()->bite.close(Integer.MIN_VALUE,0,0,24));
        h.assertTrue(bite.close(-25,-501,1008,24).kind()==StormBite.Kind.PINCH
                && bite.close(-25,-501,1008,23).kind()==StormBite.Kind.BRUSH
                && bite.close(93,-500,996,12).kind()==StormBite.Kind.BRUSH
                && bite.close(-25,-478,1008,1).kind()==StormBite.Kind.CLEAR,
                "Loss of the far tooth or contact with the dark floor granted a pinch");
        h.succeed();
    }

    /** Exercise the transaction with a real world and the normal break event.
     * The operator session and availability of the opposing teeth are injected.
     * The separate client replay exercises those two gates in body_v1. */
    private static final class Column extends StormIntakeTests.Test {
        private final UUID id=UUID.randomUUID();
        private final StormRig model=StormAssets.load().join();
        private final StormWork work=new StormWork(id,(level,key)->key.equals(player.getUUID())?player:null);
        private final StormBite.Stop stop=new StormBite(model,1).close(-25,-501,1008,24);
        private final boolean late,insert;
        private boolean intact=true;
        private int events;

        Column(GameTestHelper h,int index,boolean late,boolean insert) {
            super(h,index);
            this.late=late;
            this.insert=insert;
        }

        @Override boolean sample() {
            if (source==null) {
                var cell=anchor.offset(14,32,24);
                if (!world.isPositionEntityTicking(cell)) return false;
                source=cell;
                var center=Vec3.atCenterOf(cell);
                PlayerFixture.look(player,center.add(-8,0,0),center);
                for (int i=0;i<24;i++) world.setBlockAndUpdate(source.above(i),Blocks.OAK_LOG.defaultBlockState());
            }
            return step(access(player),frame++);
        }

        @Override boolean step(VolumeAccess ctx,int frame) {
            long tick=world.getGameTime();
            var anchor=source.offset(25,501,-1008);
            var pressure=new StormPacket.Pressure(1,frame==0?1:stop.gape(),stop.gape());
            work.tick(world,new StormPacket(id,tick,anchor,1,StormPacket.Mode.LIVE,tick-frame,
                    IDLE,IDLE,null,StormPaths.EMPTY,null,pressure),model);
            h.assertTrue(work.outsideMouth(world,source,24),"Open prism intersects the accepted model");
            if (frame==0) {
                h.assertTrue(!work.pinch(player,1,source,24,stop,()->true),"Debited during approach");
                return false;
            }
            h.assertTrue(!work.pinch(player,0,source,24,stop,()->true)
                    && !work.pinch(player,1,source.west(),24,stop,()->true),"Reused a different tooth or post");
            var field=insert?new StormClampField(world,id,anchor,source,24):null;
            var gate=new Gate(this);
            NeoForge.EVENT_BUS.register(gate);
            boolean paid;
            try { paid=work.pinch(player,1,source,24,stop,()->intact && (!insert || field.unchanged(world))); }
            finally { NeoForge.EVENT_BUS.unregister(gate); }
            if (insert) h.assertTrue(world.getBlockState(source.offset(2,-2,0)).is(Blocks.STONE_SLAB)
                    && !field.unchanged(world),"Lost late obstacle");
            var supply=work.hand(true).supply();
            h.assertTrue(events==1 && paid!=late && world.isEmptyBlock(source)==paid
                    && world.getBlockState(source.above()).is(Blocks.OAK_LOG)
                    && new TendrilCut(id).pending(world)==null,"Bite changed adjacent blocks or left escrow");
            if (paid) world.setBlockAndUpdate(source,Blocks.OAK_LOG.defaultBlockState());
            h.assertTrue(!work.pinch(player,1,source,24,stop,()->true) && world.getBlockState(source).is(Blocks.OAK_LOG)
                    && supply.credited()==(late?0:1),"Late callback or replay spent another block");
            var disk=new StageSupply(id);
            disk.load(world);
            h.assertTrue(disk.credited()==supply.credited() && disk.units().equals(supply.units()),"Reload changed bite credit");
            return true;
        }

        @Override void cleanup() {
            work.reset();
            if (insert && source!=null) world.removeBlock(source.offset(2,-2,0),false);
            if (source!=null) for (int i=0;i<24;i++) world.removeBlock(source.above(i),false);
        }
    }

    public static final class Gate {
        private final Column test;
        Gate(Column test) { this.test=test; }

        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPlayer()!=test.player) return;
            test.events++;
            test.h.assertTrue(test.work.busy() && !test.work.current(test.world.getGameTime()),
                    "Reentrant work allowed while settling");
            if (test.insert) test.world.setBlock(test.source.offset(2,-2,0),Blocks.STONE_SLAB.defaultBlockState(),18);
            else if (test.late) test.intact=false;
        }
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void clampOneCredit(GameTestHelper h) { new Column(h,470,false,false).run(470); }

    @GameTest(template="joint",timeoutTicks=520)
    public static void clampLostOpposition(GameTestHelper h) { new Column(h,471,true,false).run(470); }

    @GameTest(template="joint",timeoutTicks=520)
    public static void clampLateSlab(GameTestHelper h) { new Column(h,472,true,true).run(470); }
}
