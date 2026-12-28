package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TwinPacketTests {
    private static final GridLayout TWIN = GridLayout.TWIN;
    private static final Vec3 PIVOT = new Vec3(1,2,3);
    private static final UUID ID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    private static byte[] encode(GameTestHelper h,FramePacket frame) {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            FramePacket.CODEC.encode(b,frame);
            byte[] data = new byte[b.readableBytes()];
            b.readBytes(data);
            return data;
        } finally { b.release(); }
    }

    private static FramePacket decode(GameTestHelper h,byte[] bytes) {
        var b = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var frame = FramePacket.CODEC.decode(b);
            h.assertTrue(!b.isReadable(),"Unread payload");
            return frame;
        } finally { b.release(); }
    }

    private static FramePacket sent(GameTestHelper h,FramePacket frame) {
        return decode(h,encode(h,frame));
    }

    private static void pick(GameTestHelper h,ProjectedGrid scene,int x,boolean missing) {
        var hit = scene.pick(scene.map.project(x+.5,1.8,3.5),scene.map.project(x+.5,-.4,3.5));
        h.assertTrue(missing ? hit==null : hit!=null && hit.pos().equals(new BlockPos(x,0,3))
                && hit.face()==Direction.UP,"Incorrect pick at "+x+" "+hit);
    }

    @GameTest(template = "joint",timeoutTicks = 750)
    public static void twinLiveVolume(GameTestHelper h) {
        var server = h.getLevel().getServer();
        h.assertTrue(server instanceof GameTestServer,"Isolated GameTest only");
        var level = server.getLevel(Level.END);
        // Negative X, across both X and Z chunk edges, including previously unused left-arm columns.
        var origin = new BlockPos(-24162,176,77);
        var lease = new GridLease(level,UUID.randomUUID(),origin,TWIN);
        var placed = new ArrayList<BlockPos>();
        class Site {
            boolean done;
            void put(BlockPos local,Block block) {
                var at = origin.offset(local);
                h.assertTrue(level.isEmptyBlock(at),"Site occupied at "+at);
                placed.add(at);
                h.assertTrue(level.setBlockAndUpdate(at,block.defaultBlockState()),"Failed placement");
            }
            void check(int tick) {
                if (done || !lease.ready() && tick<650) return;
                done = true;
                try {
                    h.assertTrue(lease.ready() && lease.size()==12,"Lease not ready or wrong bounds "+lease.size());
                    var cells = CellGrid.capture(level,origin,null,TWIN);
                    h.assertTrue(cells.occupied().isEmpty(),"Site not empty");
                    for (int x=-32;x<44;x++) put(new BlockPos(x,0,3),Blocks.STONE);
                    for (int x : new int[]{-1,5,11}) {
                        put(new BlockPos(x+1,1,2),Blocks.REDSTONE_LAMP);
                        put(new BlockPos(x,1,2),Blocks.REDSTONE_BLOCK);
                    }
                    put(TWIN.min(),Blocks.GOLD_BLOCK);
                    put(TWIN.max(),Blocks.DIAMOND_BLOCK);
                    checkVolume(h,level,origin,cells);
                } finally {
                    for (var at : placed) level.setBlock(at,Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
                    lease.close();
                }
                h.succeed();
            }
        }
        var site = new Site();
        for (int i=1;i<=650;i++) {
            int n = i;
            h.runAfterDelay(n,() -> site.check(n));
        }
    }

    private static void checkVolume(GameTestHelper h,ServerLevel level,BlockPos origin,CellGrid empty) {
        var material = CellGrid.capture(level,origin,empty,TWIN);
        h.assertTrue(material!=empty && CellGrid.capture(level,origin,material,TWIN)==material
                && material.current(level,origin) && !empty.current(level,origin),"Live scan or identity");
        var bends = TwinPose.target(PIVOT,12,4,-18,-3);
        var pose = new TwinPose(new PoseSample(PIVOT,bends.left().controls(),1.04),
                new PoseSample(PIVOT,bends.right().controls(),1.08));
        var reference = pose.checked().map;
        var full = sent(h,FramePacket.between(ID,1,-1,1,TWIN,pose.chart(),pose.left().stretch(),null,null,material));
        var view = Replica.next(level,full,null);
        var cells = view.grid.cells;
        h.assertTrue(full.layout()==TWIN && cells.matches(TWIN) && full.changes().length==168
                && TWIN.min().equals(TwinPose.MIN) && TWIN.max().equals(TwinPose.MAX) && TWIN.size()==5544
                && cells.index(TWIN.min())==0 && cells.index(TWIN.max())==5543,"Layout, corners or count");
        for (int i=0;i<TWIN.size();i++) {
            var p = cells.position(i);
            h.assertTrue(cells.index(p)==i && cells.getBlockState(p)==material.state(i),"Address "+p);
        }
        for (int x : new int[]{-32,-1,0,5,6,11,12,43}) {
            pick(h,view.grid,x,false);
            var point = new Vec3(x+.25,2.4,3.6);
            h.assertTrue(view.grid.map.project(point).distanceTo(reference.project(point))<1e-8,"Pose mismatch at "+x);
        }
        for (int x : new int[]{0,6,12}) {
            var p = new BlockPos(x,1,2);
            h.assertTrue(cells.getBlockState(p).getValue(RedstoneLampBlock.LIT)
                    && cells.getBlockState(p.west()).is(Blocks.REDSTONE_BLOCK),"Broken seam at "+x);
        }
        var edit = new BlockPos(-28,0,3);
        h.assertTrue(level.removeBlock(origin.offset(edit),false),"Failed removal");
        var changed = CellGrid.capture(level,origin,material,TWIN);
        var delta = sent(h,FramePacket.between(ID,2,1,2,TWIN,pose.chart(),1.04,null,material,changed));
        var after = Replica.next(level,delta,view);
        h.assertTrue(delta.changes().length==2 && delta.changes()[0]==cells.index(edit)
                && cells.getBlockState(edit).is(Blocks.STONE) && after.grid.cells.getBlockState(edit).isAir()
                && changed.current(level,origin) && !material.current(level,origin),"Delta was not local");
        pick(h,after.grid,-28,true);
        pick(h,after.grid,-27,false);
        pick(h,after.grid,43,false);
        LogUtils.getLogger().info("TWIN_CELLS size={} changes={} fullBytes={} deltaBytes={} seams=-1/0,5/6,11/12",
                TWIN.size(),delta.changes().length/2,encode(h,full).length,encode(h,delta).length);
    }

    @GameTest(template = "joint")
    public static void assimilatedShell(GameTestHelper h) {
        var chest = Blocks.CHEST.defaultBlockState();
        var pos = new BlockPos(-8,1,1);
        var plain = CellGrid.of(TWIN.min(),TWIN.max(),p -> p.equals(pos) || p.equals(pos.south())
                ? chest : Blocks.AIR.defaultBlockState());
        var mask = java.util.Set.of(pos);
        var coated = plain.cover(mask);
        var full = sent(h,FramePacket.between(ID,1,-1,1,TWIN,flat(9),1,null,null,coated));
        var first = full.apply(null);
        h.assertTrue(first.coated(pos) && first.getBlockState(pos)==chest &&
                first.surface().getBlockState(pos).is(ShellBlocks.STORM.get())
                && first.surface().getBlockState(pos.south())==chest && first.cover(mask)==first,"Lost identity");
        var old = new ProjectedGrid(plain,full.map());
        var next = new ProjectedGrid(first,old.map);
        var start = old.map.project(-7.98,2.4,1.5);
        var end = old.map.project(-7.98,.8,1.5);
        var hit = next.pick(start,end);
        h.assertTrue(old.pick(start,end)==null && hit!=null && hit.pos().equals(pos)
                && hit.face()==Direction.UP && Math.abs(hit.local().y-2)<1e-6,"Gap in the shell "+hit);
        var delta = sent(h,FramePacket.between(ID,2,1,2,TWIN,flat(9),1,null,first,plain));
        var exposed = delta.apply(first);
        h.assertTrue(delta.changes().length==2 && !exposed.coated(pos) && exposed.surface()==exposed
                && exposed.getBlockState(pos)==chest && first.coated(pos),"Mask removal must not edit inventory or old views");
        var reveal = sent(h,FramePacket.between(ID,3,2,3,TWIN,flat(9),1,null,exposed,coated));
        h.assertTrue(reveal.changes().length==2 && reveal.apply(exposed).coated(pos),"Mask-only delta lost");
        for (var invalid : List.of(Blocks.AIR,Blocks.MOVING_PISTON,Blocks.GLASS)) {
            malformed(h,encode(h,new FramePacket(ID,4,-1,1,TWIN,flat(9),1,null,
                    new int[]{first.index(pos),(1<<29)|Block.getId(invalid.defaultBlockState())},List.of())));
        }
        h.succeed();
    }

    private static PoseSample flat(int n) {
        return new PoseSample(PIVOT,java.util.Collections.nCopies(n,new Quaterniond()),1);
    }

    /** Fixed flex7 bytes independent of the current writer. v300, base 15 -> 16, local index 200 becomes air. */
    @GameTest(template = "joint")
    public static void legacyFrameBytes(GameTestHelper h) {
        var prefix = "00112233445566778899aabbccddeeffac02";
        var unit = "3ff0000000000000";
        var rotation = "00".repeat(24)+unit;
        var hex = HexFormat.of();
        h.assertTrue(Arrays.equals(encode(h,FramePacket.hide(ID,300)),hex.parseHex(prefix+"00")),"Hide changed");
        for (int count : new int[]{-3,3,5,9}) {
            boolean arm = count>0;
            int n = Math.abs(count);
            var expected = hex.parseHex(prefix+"011010"+(arm ? "01" : "00")+unit
                    +"40000000000000004008000000000000"+"0"+n+rotation.repeat(n)+unit+"0001c8010000");
            var frame = new FramePacket(ID,300,15,16,arm,flat(n),null,new int[]{200,0},List.of());
            h.assertTrue(Arrays.equals(encode(h,frame),expected),"Wire change "+count);
            var decoded = decode(h,expected);
            h.assertTrue(decoded.layout()==GridLayout.of(arm) && decoded.pose().equals(frame.pose())
                    && Arrays.equals(decoded.changes(),frame.changes()),"Read change "+count);
            LogUtils.getLogger().info("TWIN_LEGACY layout={} n={} bytes={} exact=true",decoded.layout(),n,expected.length);
        }
        h.assertTrue(CellGrid.SIZE==1056 && CellGrid.size(true)==3234,"Legacy shape grew");
        h.succeed();
    }

    private static void malformed(GameTestHelper h,byte[] bytes) {
        try {
            decode(h,bytes);
            h.fail("Malformed chart accepted");
        } catch (DecoderException expected) { }
    }

    @GameTest(template = "joint")
    public static void invalidTwinFrame(GameTestHelper h) {
        var chart = flat(9);
        var at = new BlockPos(-28,1,2);
        var part = new PistonSample(at,Blocks.STONE.defaultBlockState(),Direction.EAST,true,false,.5f);
        var cells = CellGrid.of(TWIN.min(),TWIN.max(),p -> Blocks.AIR.defaultBlockState());
        var frame = new FramePacket(ID,1,-1,1,TWIN,chart,1,null,
                new int[]{cells.index(at),Block.getId(Blocks.MOVING_PISTON.defaultBlockState())},List.of(part));
        h.assertTrue(sent(h,frame).apply(null).motion.equals(List.of(part)),"Negative X lost piston state");
        // Header for the fixture above has single-byte versions. Only the twin marker permits two scales.
        byte[] raw = encode(h,frame);
        h.assertTrue(raw[20]==1 && (raw[45]&255)==0x89,"Missing twin discriminator");
        for (int offset : new int[]{20,45,46+32*9,46+32*9+8}) {
            var bad = raw.clone();
            bad[offset] = 0;
            malformed(h,bad);
        }
        var outside = new PistonSample(TWIN.min().west(),part.moved(),part.direction(),true,false,.5f);
        malformed(h,encode(h,new FramePacket(ID,1,-1,1,TWIN,chart,1,null,frame.changes(),List.of(outside))));
        malformed(h,encode(h,new FramePacket(ID,1,-1,1,TWIN,chart,1,null,new int[]{TWIN.size(),0},List.of())));
        malformed(h,encode(h,new FramePacket(ID,1,-1,1,TWIN,chart,1,null,new int[]{4,0,4,0},List.of())));
        h.assertTrue(!TWIN.accepts(flat(5),1) && !TWIN.accepts(chart,Double.NaN) && !TWIN.accepts(chart,1.121)
                && !GridLayout.ROOM.accepts(chart,1) && !GridLayout.ARM.accepts(chart,1.01),"Invalid chart");
        try {
            frame = new FramePacket(ID,2,1,1,TWIN,chart,1,null,new int[0],List.of());
            frame.apply(CellGrid.of(Workshop.MIN,Workshop.ARM_MAX,p -> Blocks.AIR.defaultBlockState()));
            h.fail("Wrong layout accepted for delta");
        } catch (IllegalArgumentException expected) { }
        LogUtils.getLogger().info("TWIN_INVALID header/count/stretch/piston/index/baseline rejected");
        h.succeed();
    }

    private static FramePacket update(GameTestHelper h,CellGrid cells,long version,long base,long revision,double left) {
        return sent(h,new FramePacket(ID,version,base,revision,TWIN,flat(9),left,null,
                base<0 ? new int[]{cells.index(new BlockPos(6,0,3)),Block.getId(Blocks.STONE.defaultBlockState())}
                        : new int[0],List.of()));
    }

    @GameTest(template = "joint")
    public static void twinReplica(GameTestHelper h) {
        var world = h.getLevel();
        var cells = CellGrid.of(TWIN.min(),TWIN.max(),p -> Blocks.AIR.defaultBlockState());
        var first = Replica.next(world,update(h,cells,1,-1,1,1),null);
        var now = first;
        for (int i=1;i<=11;i++) {
            var frame = update(h,cells,i+1,1,1,1+.001*i);
            now = Replica.next(world,frame,now);
            h.assertTrue(now.grid.cells==first.grid.cells && frame.changes().length==0
                    && now.follows(first)==(i<=RideHistory.MAX_BATCH),"Left-only motion miscounted at "+i);
        }
        h.assertTrue(now.grid.map.project(44,0,3).equals(first.grid.map.project(44,0,3))
                && now.grid.map.project(-32,0,3).distanceTo(first.grid.map.project(-32,0,3))>.4,"Left stretch leaked");
        // Adjacent views in the same chart keep the existing rider window, including a frozen suffix.
        var frozen = now;
        for (int i=1;i<=25;i++) now = Replica.next(world,update(h,cells,12+i,1,1,1.011),now);
        h.assertTrue(now.follows(frozen) && now.grid.cells==first.grid.cells,"Frozen suffix lost");
        h.assertTrue(Replica.next(world,update(h,cells,32,-1,1,1),now)==now,"Older frame accepted");
        var gap = Replica.next(world,update(h,cells,39,2,3,1),now);
        h.assertTrue(gap==null && Replica.next(world,update(h,cells,40,3,3,1),gap)==null,"Stale delta");
        var restored = Replica.next(world,update(h,cells,41,-1,3,1),gap);
        h.assertTrue(restored!=null && restored.grid.cells.getBlockState(new BlockPos(6,0,3)).is(Blocks.STONE)
                && !restored.follows(now),"Missing baseline recovery");
        var arm = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX,p -> Blocks.AIR.defaultBlockState());
        var replacement = sent(h,FramePacket.between(ID,42,3,3,GridLayout.ARM,flat(9),1,null,cells,arm));
        var after = Replica.next(world,replacement,restored);
        h.assertTrue(replacement.baseRevision()==-1 && after.grid.cells.matches(GridLayout.ARM)
                && after.previous==after.grid && !after.follows(restored)
                && Replica.next(world,update(h,cells,43,3,3,1),after)==null,"Mixed layout baseline");
        h.assertTrue(Replica.next(world,FramePacket.hide(ID,41),after)==after
                && Replica.next(world,FramePacket.hide(ID,43),after)==null,"Versioned hide failed");
        LogUtils.getLogger().info("TWIN_REPLICA left=11 frozen=25 gap=hidden baseline=restored layout=reset");
        h.succeed();
    }
}
