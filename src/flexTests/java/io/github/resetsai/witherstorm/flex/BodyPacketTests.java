package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyPacketTests {
    private static final GridLayout BODY=GridLayout.BODY;
    private static final UUID ID=UUID.fromString("1052a8e8-b36c-416c-a2c2-de2ef0f5a441");
    private static final BlockPos JAW=new BlockPos(-3,14,-7),BACK=new BlockPos(15,23,9);
    private static final BodyAngles OPEN=new BodyAngles(-17,12,6,12,27);
    private static final PoseSample REST=new PoseSample(new Vec3(-27,115,-64),Collections.nCopies(9,new Quaterniond()),1);

    private static byte[] encode(GameTestHelper h,FramePacket packet) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            FramePacket.CODEC.encode(b,packet);
            byte[] data=new byte[b.readableBytes()];
            b.readBytes(data);
            return data;
        } finally { b.release(); }
    }

    private static FramePacket decode(GameTestHelper h,byte[] bytes) {
        var b=new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var frame=FramePacket.CODEC.decode(b);
            h.assertTrue(!b.isReadable(),"unread frame data");
            return frame;
        } finally { b.release(); }
    }

    private static FramePacket sent(GameTestHelper h,FramePacket packet) {
        return decode(h,encode(h,packet));
    }

    private static void bad(GameTestHelper h,byte[] bytes) {
        try {
            decode(h,bytes);
            h.fail("malformed body frame accepted");
        } catch (DecoderException expected) { }
    }

    private static void invalid(GameTestHelper h,Runnable fn) {
        try {
            fn.run();
            h.fail("invalid body state accepted");
        } catch (IllegalArgumentException expected) { }
    }

    @GameTest(template="joint",batch="body_packet")
    public static void bodyAnglesRoundTrip(GameTestHelper h) {
        var full=REST.withAngles(OPEN);
        h.assertTrue(REST.angles().equals(BodyAngles.REST) && !REST.save().contains("BodyAngles")
                && PoseSample.read(REST.save()).equals(REST) && PoseSample.read(full.save()).equals(full),"angle NBT");
        var mid=REST.interpolate(full,.5);
        h.assertTrue(mid.angles().equals(new BodyAngles(-8.5,6,3,6,13.5))
                && full.interpolate(REST,.5).equals(mid) && REST.interpolate(full,1).equals(full),"angle interpolation");
        var tag=full.save();
        tag.getCompound("BodyAngles").remove("Upper");
        invalid(h,()->PoseSample.read(tag));
        tag.getCompound("BodyAngles").putDouble("Upper",Double.NaN);
        invalid(h,()->PoseSample.read(tag));
        invalid(h,()->new PoseSample(REST.start(),Collections.nCopies(5,new Quaterniond()),1,OPEN));
        invalid(h,()->new PoseSample(REST.start(),REST.controls(),1.1,OPEN));
        h.assertTrue(!GridLayout.TWIN.accepts(full,1) && !GridLayout.ARM.accepts(full,1)
                && BODY.accepts(full,1) && !BODY.accepts(REST,1.001)
                && !BODY.accepts(new PoseSample(REST.start(),REST.controls(),1.01),1),"layout alias");
        h.succeed();
    }

    @GameTest(template="joint",batch="body_packet")
    public static void bodyAddressLimits(GameTestHelper h) {
        var cells=CellGrid.of(BODY.min(),BODY.max(),p->Blocks.AIR.defaultBlockState());
        int count=0;
        for (int i=0;i<BODY.size();i++) {
            var p=cells.position(i);
            h.assertTrue(cells.index(p)==i && BODY.containsIndex(i)==BodyLattice.domain(p),"address "+i);
            if (BODY.containsIndex(i)) count++;
        }
        h.assertTrue(BODY.size()==37128 && count==8526 && cells.index(BACK)>32767
                && BODY.contains(JAW) && !BODY.contains(BODY.min()) && !BODY.contains(BODY.max()),"body bounds");
        var frame=new FramePacket(ID,1,-1,1,BODY,REST.withAngles(OPEN),1,null,new int[0],List.of());
        var bytes=encode(h,frame);
        h.assertTrue(bytes.length==385 && bytes[20]==1 && (bytes[45]&255)==0xc9
                && decode(h,bytes).pose().equals(frame.pose()),"body control header");
        for (int head : new int[]{20,45}) {
            var bad=bytes.clone();
            bad[head]=0;
            bad(h,bad);
        }
        int scale=46+32*9;
        for (int slot=0;slot<=5;slot++) {
            for (double value : new double[]{Double.NaN,Double.POSITIVE_INFINITY,100,-100}) {
                var invalid=bytes.clone();
                ByteBuffer.wrap(invalid).putDouble(scale+8*slot,value);
                bad(h,invalid);
            }
        }
        bad(h,Arrays.copyOf(bytes,bytes.length-1));
        var overflow=bytes.clone();
        ByteBuffer.wrap(overflow).putDouble(46,Double.MAX_VALUE);
        bad(h,overflow);
        for (int i : new int[]{-1,BODY.size(),0,cells.index(new BlockPos(4,17,-1)),
                cells.index(new BlockPos(3,8,2)),cells.index(new BlockPos(8,10,5))}) {
            var invalid=new FramePacket(ID,1,-1,1,BODY,REST,1,null,
                    new int[]{i,Block.getId(Blocks.STONE.defaultBlockState())},List.of());
            bad(h,encode(h,invalid));
            invalid(h,()->invalid.apply(null));
        }
        var outside=new BlockPos(6,16,-2);
        var piston=new PistonSample(outside,Blocks.STONE.defaultBlockState(),Direction.NORTH,true,false,.3f);
        bad(h,encode(h,new FramePacket(ID,1,-1,1,BODY,REST,1,null,new int[0],List.of(piston))));
        var invalid=CellGrid.of(BODY.min(),BODY.max(),p->(p.equals(outside)?Blocks.STONE:Blocks.AIR).defaultBlockState());
        invalid(h,()->FramePacket.between(ID,1,-1,1,BODY,REST,1,null,null,invalid));
        LogUtils.getLogger().info("BODY_PACKET cells={} domain={} address={} poseBytes={}",BODY.size(),count,cells.index(BACK),bytes.length);
        h.succeed();
    }

    @GameTest(template="joint",batch="body_packet")
    public static void bodyObserver(GameTestHelper h) {
        var world=h.getLevel();
        var cells=CellGrid.of(BODY.min(),BODY.max(),p->(p.equals(JAW)?Blocks.STONE:Blocks.AIR).defaultBlockState());
        var coated=cells.cover(Set.of(JAW));
        var first=sent(h,FramePacket.between(ID,1,-1,1,BODY,REST,1,null,null,coated));
        var a=Replica.next(world,first,null);
        h.assertTrue(a.grid.cells.coated(JAW) && a.grid.map instanceof BodyLattice,"no body baseline");
        var pose=REST.withAngles(new BodyAngles(.28,-.2,.1,.15,.35));
        var turn=sent(h,FramePacket.between(ID,2,1,1,BODY,pose,1,null,coated,coated));
        var b=Replica.next(world,turn,a);
        var point=Vec3.atCenterOf(JAW);
        var old=a.grid.map.project(point);
        var target=b.grid.map.project(point);
        var middle=b.renderMap(.5).project(point);
        h.assertTrue(turn.changes().length==0 && b.grid.cells==a.grid.cells && b.previous==a.grid && b.follows(a)
                && target.distanceTo(old)>.01 && middle.distanceTo(old.lerp(target,.5))<1e-8,"angle-only update");
        var reveal=sent(h,FramePacket.between(ID,3,1,2,BODY,pose,1,null,coated,cells));
        var c=Replica.next(world,reveal,b);
        h.assertTrue(reveal.changes().length==2 && !c.grid.cells.coated(JAW) && a.grid.cells.coated(JAW)
                && c.grid.cells.getBlockState(JAW).is(Blocks.STONE) && Replica.next(world,turn,c)==c,"mask or ordering");
        var baseline=sent(h,FramePacket.between(ID,4,-1,2,BODY,REST.withAngles(OPEN),1,null,null,cells));
        var d=Replica.next(world,baseline,c);
        h.assertTrue(d.previous==d.grid && !d.follows(c) && d.grid.cells==c.grid.cells,"interpolated reset");
        var twin=GridLayout.TWIN;
        var empty=CellGrid.of(twin.min(),twin.max(),p->Blocks.AIR.defaultBlockState());
        var replace=sent(h,FramePacket.between(ID,5,2,3,twin,REST,1,null,cells,empty));
        var e=Replica.next(world,replace,d);
        h.assertTrue(replace.baseRevision()==-1 && e.previous==e.grid && !e.follows(d)
                && !(e.grid.map instanceof BodyLattice),"mixed charts");
        var wrong=sent(h,FramePacket.between(ID,6,2,2,BODY,pose,1,null,cells,cells));
        h.assertTrue(Replica.next(world,wrong,e)==null && Replica.next(world,wrong,null)==null,"missing baseline");
        var restored=Replica.next(world,baseline,null);
        h.assertTrue(restored!=null && restored.grid.cells.matches(BODY)
                && Replica.next(world,FramePacket.hide(ID,3),restored)==restored
                && Replica.next(world,FramePacket.hide(ID,5),restored)==null,"observer teardown");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=760,batch="body_packet")
    public static void bodyLease(GameTestHelper h) {
        var server=h.getLevel().getServer();
        h.assertTrue(server instanceof GameTestServer,"GameTest only");
        var world=server.getLevel(Level.END);
        var origin=new BlockPos(-2044-96*298,176,-82);
        var lease=new GridLease(world,UUID.randomUUID(),origin,BODY);
        var placed=new ArrayList<BlockPos>();
        class Site {
            boolean done;
            void check(int tick) {
                if (done || !lease.ready() && tick<650) return;
                done=true;
                try {
                    h.assertTrue(lease.ready() && lease.size()==12,"wrong ticket range "+lease.size());
                    var blank=CellGrid.capture(world,origin,null,BODY);
                    h.assertTrue(blank.occupied().isEmpty(),"occupied site");
                    var marks=List.of(JAW,BACK,new BlockPos(4,13,1),new BlockPos(-36,-2,0),new BlockPos(47,8,5));
                    for (var p : marks) {
                        var at=origin.offset(p);
                        h.assertTrue(world.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState()),"placement");
                        placed.add(at);
                    }
                    var cells=CellGrid.capture(world,origin,blank,BODY);
                    var full=sent(h,FramePacket.between(ID,1,-1,1,BODY,REST.withAngles(OPEN),1,null,null,cells));
                    var view=full.apply(null);
                    h.assertTrue(full.changes().length==10 && CellGrid.capture(world,origin,cells,BODY)==cells,"capture");
                    for (var p : marks) h.assertTrue(view.getBlockState(p).is(Blocks.STONE),"missing address "+p);
                    world.removeBlock(origin.offset(JAW),false);
                    var changed=CellGrid.capture(world,origin,cells,BODY);
                    var diff=sent(h,FramePacket.between(ID,2,1,2,BODY,REST,1,null,cells,changed));
                    var after=diff.apply(view);
                    h.assertTrue(diff.changes().length==2 && after.getBlockState(JAW).isAir()
                            && after.getBlockState(BACK).is(Blocks.STONE),"stale cell");
                    LogUtils.getLogger().info("BODY_LEASE chunks={} cells={} full={} delta={}",lease.size(),
                            cells.occupied().size(),encode(h,full).length,encode(h,diff).length);
                } finally {
                    for (var pos : placed) world.setBlock(pos,Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
                    lease.close();
                }
                h.assertTrue(lease.size()==0,"ticket leak");
                h.succeed();
            }
        }
        var site=new Site();
        for (int t=1;t<=650;t++) {
            int age=t;
            h.runAfterDelay(t,()->site.check(age));
        }
    }
}
