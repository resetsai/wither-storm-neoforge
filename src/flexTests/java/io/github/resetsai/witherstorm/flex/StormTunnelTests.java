package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

/** A single rigid plot with a true opening. No test-only geometry or substitute pose. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormTunnelTests {
    private static final BlockPos AT=new BlockPos(64584,236,136);
    private static final int R=12;

    private static long sample(ServerLevel level,Vec3 a,Vec3 b,double radius) {
        var clock=ManagementFactory.getThreadMXBean();
        if (!clock.isCurrentThreadCpuTimeSupported() || !clock.isThreadCpuTimeEnabled()) return -1;
        long[] times=new long[31];
        int count=0;
        for (int i=-12;i<times.length;i++) {
            long start=clock.getCurrentThreadCpuTime();
            for (int j=0;j<8;j++) if (StormBarrier.first(level,null,a,b,radius)>1) count++;
            if (i>=0) times[i]=(clock.getCurrentThreadCpuTime()-start)/8;
        }
        if (count!=(12+times.length)*8) throw new AssertionError("Unstable central opening");
        Arrays.sort(times);
        return times[15];
    }

    private static void probe(GameTestHelper h,SubLevel rigid,BlockPos center) {
        var w=h.getLevel();
        var origin=Vec3.atCenterOf(center);
        var pose=rigid.logicalPose();
        var point=pose.transformPosition(origin);
        var path=pose.transformPosition(origin.add(0,0,1)).subtract(point).normalize();
        var side=pose.transformPosition(origin.add(1,0,0)).subtract(point).normalize();
        var a=point.add(path.scale(-8));
        var b=point.add(path.scale(8));
        var step=b.subtract(a);
        var plot=rigid.getPlot();
        var cp=new ChunkPos(center);
        var holders=plot.getLoadedChunks().size();
        var holder=SubLevelContainer.getContainer(w).getChunkHolder(cp);
        h.assertTrue(plot.contains(cp) && holder!=null && holder.getChunk().getPos().equals(cp)
                && holder.getChunk().getBlockState(center).isAir(),"Unverified tunnel column");
        var open=StormRay.cast(w,a,path,16);
        var free=StormShotSweep.scan(w,a,step,8,AT)==StormShotSweep.CLEAR;
        var stop=StormRay.cast(w,a.add(side.scale(R)),path,16);
        var edge=StormShotSweep.scan(w,a.add(side.scale(4)),step,8,AT);
        LogUtils.getLogger().info("STORM_TUNNEL at={} axis={} beam={} cube={} stop={} edge={} rayCpuNs={} cubeCpuNs={}",
                point,path,open,free,stop,edge==StormShotSweep.UNKNOWN,sample(w,a,b,0),sample(w,a,b,8));
        h.assertTrue(!open.stopped() && open.block()==null && free,"Hollow plot swallowed ray or cube");
        h.assertTrue(StormRay.cast(w,a.add(side.scale(R-.54)),path,16).stopped(),"Narrow slit passed");
        h.assertTrue(!StormRay.cast(w,a.add(side.scale(R-.8)),path,16).stopped(),"Off-axis clearance rejected");
        h.assertTrue(stop.stopped() && edge==StormShotSweep.UNKNOWN,"Rim missed");
        try {
            h.assertTrue(w.setBlockAndUpdate(center,Blocks.GLASS.defaultBlockState()),"Shutter insertion failed");
            h.assertTrue(StormRay.cast(w,a,path,16).stopped()
                    && StormShotSweep.scan(w,a,step,8,AT)==StormShotSweep.UNKNOWN,"Stale empty tunnel");
        } finally {
            if (w.getBlockState(center).is(Blocks.GLASS)) w.removeBlock(center,false);
        }
        h.assertTrue(!StormRay.cast(w,a,path,16).stopped()
                && StormShotSweep.scan(w,a,step,8,AT)==StormShotSweep.CLEAR,"Stale occupied tunnel");
        h.assertTrue(holders==plot.getLoadedChunks().size(),"Query allocated a plot chunk");
    }

    @GameTest(template="joint",batch="stormTunnel",timeoutTicks=180)
    public static void openTunnel(GameTestHelper h) {
        var w=h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer,"GameTest only");
        var forced=new ArrayList<ChunkPos>();
        var home=new ChunkPos(AT);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) {
            var p=new ChunkPos(home.x+x,home.z+z);
            if (w.setChunkForced(p.x,p.z,true)) forced.add(p);
        }
        Runnable release=()->{ for (var c:forced) w.setChunkForced(c.x,c.z,false); };
        h.runAfterDelay(30,()->{
            var cells=new ArrayList<BlockPos>();
            boolean pending=false;
            try {
                for (int x=-R;x<=R;x++) for (int y=-R;y<=R;y++) {
                    if (Math.max(Math.abs(x),Math.abs(y))!=R) continue;
                    for (int z=-2;z<=2;z++) {
                        var cell=AT.offset(x,y,z);
                        h.assertTrue(TendrilTrace.loaded(w,cell) && w.isEmptyBlock(cell),"Occupied tunnel");
                        cells.add(cell);
                    }
                }
                for (var b:cells) w.setBlockAndUpdate(b,Blocks.STONE.defaultBlockState());
                var anchor=AT.below(R);
                var body=SubLevelAssemblyHelper.assembleBlocks(w,anchor,cells,BoundingBox3i.from(cells));
                Runnable close=()->SubLevelContainer.getContainer(w).removeSubLevel(body,SubLevelRemovalReason.REMOVED);
                try {
                    var center=body.getPlot().getCenterBlock().above(R);
                    h.assertTrue(body.logicalPose().transformPosition(Vec3.atCenterOf(center)).distanceTo(Vec3.atCenterOf(AT))<.01,
                            "Unexpected tunnel center");
                    probe(h,body,center);
                    var initial=body.logicalPose().transformPosition(Vec3.atCenterOf(center.south(8)));
                    RigidBodyHandle.of(body).addLinearAndAngularVelocity(new Vector3d(11,1,0),new Vector3d(.19,.25,.34));
                    h.runAfterDelay(9,()->{
                        try {
                            var p=body.logicalPose().transformPosition(Vec3.atCenterOf(center));
                            var end=body.logicalPose().transformPosition(Vec3.atCenterOf(center.south(8)));
                            h.assertTrue(p.distanceTo(Vec3.atCenterOf(AT))>2 && end.subtract(p).distanceTo(
                                    initial.subtract(Vec3.atCenterOf(AT)))>.3,"Missing linear or angular motion");
                            probe(h,body,center);
                        } finally { close.run(); release.run(); }
                        h.succeed();
                    });
                    pending=true;
                } finally { if (!pending) close.run(); }
            } finally {
                if (!pending) {
                    for (var b:cells) if (w.getBlockState(b).is(Blocks.STONE)) w.removeBlock(b,false);
                    release.run();
                }
            }
        });
    }


    /** Two sections in a single plot, with one unresident column in between. */
    @GameTest(template="joint",batch="stormSparse",timeoutTicks=160)
    public static void sparseTunnel(GameTestHelper h) {
        var w=h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer,"GameTest only");
        var forced=new ArrayList<ChunkPos>();
        var mid=AT.east(512);
        var home=new ChunkPos(mid);
        for (int x=-3;x<=2;x++) for (int z=-2;z<=2;z++) {
            var p=new ChunkPos(home.x+x,home.z+z);
            if (w.setChunkForced(p.x,p.z,true)) forced.add(p);
        }
        var anchor=mid.west(32);
        h.runAfterDelay(30,()->{
            boolean placed=false;
            try {
                h.assertTrue(TendrilTrace.loaded(w,anchor),"Cold anchor");
                h.assertTrue(w.isEmptyBlock(anchor),"Occupied anchor");
                placed=w.setBlockAndUpdate(anchor,Blocks.STONE.defaultBlockState());
                h.assertTrue(placed,"No anchor");
                var cells=new ArrayList<BlockPos>();
                cells.add(anchor);
                var body=SubLevelAssemblyHelper.assembleBlocks(w,anchor,cells,BoundingBox3i.from(cells));
                var spaces=SubLevelContainer.getContainer(w);
                try {
                    var plot=body.getPlot();
                    var center=plot.getCenterBlock().east(32);
                    var cp=new ChunkPos(center);
                    var far=center.east(32);
                    h.assertTrue(plot.contains(new ChunkPos(far)) && spaces.getChunkHolder(new ChunkPos(far))==null,
                            "Extra column already in use");
                    var cell=plot.toLocal(new ChunkPos(far));
                    h.assertTrue(plot.toGlobal(cell).equals(new ChunkPos(far)),"Bad plot coordinates");
                    plot.newEmptyChunk(new ChunkPos(far));
                    var last=spaces.getChunkHolder(new ChunkPos(far));
                    h.assertTrue(last!=null && last.getChunk().getPos().equals(new ChunkPos(far)),"No distant chunk");
                    h.assertTrue(w.setBlockAndUpdate(far,Blocks.STONE.defaultBlockState()),"Missing distant section");
                    var b=plot.getBoundingBox();
                    int count=plot.getLoadedChunks().size();
                    var a=Vec3.atCenterOf(mid).add(0,-8,0);
                    var up=new Vec3(0,1,0);
                    LogUtils.getLogger().info("STORM_TUNNEL_SPARSE chunks={} missing={} center={} box={}..{}",count,
                            spaces.getChunkHolder(cp)==null,center,b.minX(),b.maxX());
                    h.assertTrue(plot.contains(cp) && spaces.getChunkHolder(cp)==null
                            && b.minX()<center.getX() && b.maxX()>center.getX(),"Expected an absent column");
                    h.assertTrue(StormRay.cast(w,a,up,16).stopped()
                            && StormShotSweep.scan(w,a,up.scale(16),8,mid)==StormShotSweep.UNKNOWN,"Unverified hole");
                    h.assertTrue(spaces.getChunkHolder(cp)==null && plot.getLoadedChunks().size()==count,
                            "Loaded a missing column");
                } finally { spaces.removeSubLevel(body,SubLevelRemovalReason.REMOVED); }
            } finally {
                if (placed && w.getBlockState(anchor).is(Blocks.STONE)) w.removeBlock(anchor,false);
                for (var c:forced) w.setChunkForced(c.x,c.z,false);
            }
            h.succeed();
        });
    }
}
