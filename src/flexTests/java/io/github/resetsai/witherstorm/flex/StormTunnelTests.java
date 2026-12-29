package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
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
import net.minecraft.world.phys.AABB;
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

    private static String occupyReason(ServerLevel w,BlockPos cell) {
        if (!w.isInWorldBounds(cell) || !w.getWorldBorder().isWithinBounds(cell)) return "out of bounds "+cell;
        if (w.getChunkSource().getChunkNow(cell.getX()>>4,cell.getZ()>>4)==null) return "unloaded "+cell;
        if (!w.isPositionEntityTicking(cell)) return "not ticking "+cell;
        var spaces=SubLevelContainer.getContainer(w);
        if (spaces.inBounds(cell)) return "in sublevel "+cell+" plot="+spaces.getPlot(new ChunkPos(cell));
        if (!w.isEmptyBlock(cell)) return "block "+cell+" "+w.getBlockState(cell);
        if (!TendrilTrace.loaded(w,cell)) return "unready "+cell;
        return null;
    }

    private static String rayDetail(ServerLevel w,SubLevel rigid,Vec3 from,Vec3 path,StormRay ray) {
        var hit=from.add(path.scale(Math.max(0,ray.length())));
        var cell=ray.block()!=null?ray.block():BlockPos.containing(hit);
        var plot=rigid.getPlot();
        return "ray="+ray+" from="+from+" hit="+hit+" cell="+cell+" state="+w.getBlockState(cell)
                +" loaded="+TendrilTrace.loaded(w,cell)+" ticking="+w.isPositionEntityTicking(cell)
                +" inSublevel="+SubLevelContainer.getContainer(w).inBounds(cell)
                +" plotCenter="+plot.getCenterBlock()+" pose="+rigid.logicalPose()
                +" dim="+w.dimension().location()+" seed="+w.getSeed()
                +" corridor="+corridorDetail(w,from,path,16)
                +" plot="+plotDetail(w,rigid);
    }

    private static int[] queryChunks() {
        var box=queryBox();
        return new int[] {
            ((int)Math.floor(box.minX))>>4, ((int)Math.floor(box.maxX-1e-6))>>4,
            ((int)Math.floor(box.minZ))>>4, ((int)Math.floor(box.maxZ-1e-6))>>4
        };
    }

    private static boolean plotOverlaps(SubLevel body,AABB region) {
        var bounds=body.getPlot().getBoundingBox();
        var local=new BoundingBox3d(region).transformInverse(body.logicalPose());
        return !(local.minX>=bounds.maxX()+1 || local.maxX<=bounds.minX()
                || local.minY>=bounds.maxY()+1 || local.maxY<=bounds.minY()
                || local.minZ>=bounds.maxZ()+1 || local.maxZ<=bounds.minZ());
    }

    private static String leftoverReason(ServerLevel w) {
        var spaces=SubLevelContainer.getContainer(w);
        var box=queryBox();
        var found=new ArrayList<String>();
        for (var body:spaces.getAllSubLevels()) {
            if (plotOverlaps(body,box))
                found.add("sublevel "+body.getUniqueId()+" pose="+body.logicalPose()
                        +" box="+body.getPlot().getBoundingBox());
        }
        var min=BlockPos.containing(box.minX,box.minY,box.minZ);
        var max=BlockPos.containing(box.maxX-1e-6,box.maxY-1e-6,box.maxZ-1e-6);
        int blocks=0;
        for (var cell:BlockPos.betweenClosed(min,max)) {
            if (spaces.inBounds(cell)) continue;
            if (w.getChunkSource().getChunkNow(cell.getX()>>4,cell.getZ()>>4)==null) {
                found.add("unloaded leftover scan "+cell);
                break;
            }
            if (!w.isEmptyBlock(cell)) {
                found.add("block "+cell+" "+w.getBlockState(cell));
                if (++blocks>=8) break;
            }
        }
        return found.isEmpty()?null:found.toString();
    }

    private static String siteDetail(ServerLevel w) {
        var spaces=SubLevelContainer.getContainer(w);
        var range=queryChunks();
        var chunks=new StringBuilder();
        for (int x=range[0];x<=range[1];x++) for (int z=range[2];z<=range[3];z++) {
            var chunk=w.getChunkSource().getChunkNow(x,z);
            var sample=new BlockPos((x<<4)+8,AT.getY(),(z<<4)+8);
            chunks.append(' ').append(x).append(',').append(z)
                    .append(chunk==null?"/unloaded":w.isPositionEntityTicking(sample)?"/ticking":"/cold");
        }
        var leftovers=new ArrayList<String>();
        var box=queryBox();
        for (var body:spaces.getAllSubLevels()) {
            if (!plotOverlaps(body,box)) continue;
            leftovers.add(body.getUniqueId()+" pose="+body.logicalPose()+" box="+body.getPlot().getBoundingBox()
                    +" chunks="+body.getPlot().getLoadedChunks().size());
        }
        return "dim="+w.dimension().location()+" seed="+w.getSeed()+" at="+AT
                +" ticking="+w.isPositionEntityTicking(AT)+" loaded="+TendrilTrace.loaded(w,AT)
                +" inSublevel="+spaces.inBounds(AT)+" empty="+w.isEmptyBlock(AT)
                +" sublevels="+spaces.getLoadedCount()+" origin="+spaces.getOrigin()
                +" chunks="+chunks+" leftovers="+leftovers+" leftoverReason="+leftoverReason(w);
    }

    private static String corridorDetail(ServerLevel w,Vec3 from,Vec3 path,double reach) {
        var found=new ArrayList<String>();
        for (double t=0;t<=reach && found.size()<8;t+=0.5) {
            var cell=BlockPos.containing(from.add(path.scale(t)));
            var reason=occupyReason(w,cell);
            if (reason!=null) found.add(reason);
        }
        return found.isEmpty()?"clear":found.toString();
    }

    private static AABB queryBox() {
        // Ring, ±8 ray corridor, cube radius 8, and the short post-impulse drift.
        return new AABB(AT.getX()-R-2,AT.getY()-R-2,AT.getZ()-10,
                AT.getX()+R+10,AT.getY()+R+3,AT.getZ()+11);
    }

    private static boolean chunkTicking(ServerLevel w,int cx,int cz) {
        if (w.getChunkSource().getChunkNow(cx,cz)==null) return false;
        return w.isPositionEntityTicking(new BlockPos((cx<<4)+8,AT.getY(),(cz<<4)+8));
    }

    private static boolean siteReady(ServerLevel w) {
        var range=queryChunks();
        for (int x=range[0];x<=range[1];x++) for (int z=range[2];z<=range[3];z++) if (!chunkTicking(w,x,z)) return false;
        return TendrilTrace.loaded(w,AT);
    }

    private static int missingHolders(ServerLevel w,SubLevel rigid) {
        var spaces=SubLevelContainer.getContainer(w);
        int missing=0;
        for (var holder:rigid.getPlot().getLoadedChunks()) {
            var chunk=holder.getChunk();
            if (chunk==null || spaces.getChunkHolder(chunk.getPos())==null) missing++;
        }
        return missing;
    }

    private static boolean plotReady(ServerLevel w,SubLevel rigid,BlockPos center) {
        var plot=rigid.getPlot();
        var holder=SubLevelContainer.getContainer(w).getChunkHolder(new ChunkPos(center));
        if (holder==null || holder.getChunk()==null || !holder.getChunk().getPos().equals(new ChunkPos(center))) return false;
        if (plot.getLoadedChunks().isEmpty() || missingHolders(w,rigid)!=0) return false;
        return holder.getChunk().getBlockState(center).isAir();
    }

    private static String plotDetail(ServerLevel w,SubLevel rigid) {
        var plot=rigid.getPlot();
        return "loaded="+plot.getLoadedChunks().size()+" missingHolders="+missingHolders(w,rigid)
                +" box="+plot.getBoundingBox()+" pose="+rigid.logicalPose();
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
        LogUtils.getLogger().info("STORM_TUNNEL_PROBE {}",plotDetail(w,rigid)+" "+siteDetail(w));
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
        var offFrom=a.add(side.scale(R-.8));
        var off=StormRay.cast(w,offFrom,path,16);
        if (off.stopped() || off.block()!=null)
            LogUtils.getLogger().error("STORM_TUNNEL_OFFAXIS {}",rayDetail(w,rigid,offFrom,path,off));
        h.assertTrue(!off.stopped() && off.block()==null,"Off-axis clearance rejected");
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

    @GameTest(template="joint",batch="stormTunnel",timeoutTicks=280)
    public static void openTunnel(GameTestHelper h) {
        var w=h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer,"GameTest only");
        var forced=new ArrayList<ChunkPos>();
        var range=queryChunks();
        for (int x=range[0];x<=range[1];x++) for (int z=range[2];z<=range[3];z++) {
            var p=new ChunkPos(x,z);
            if (w.setChunkForced(p.x,p.z,true)) forced.add(p);
        }
        Runnable release=()->{ for (var c:forced) w.setChunkForced(c.x,c.z,false); };
        var cells=new ArrayList<BlockPos>();
        var bodyRef=new ServerSubLevel[1];
        Runnable close=()->{
            if (bodyRef[0]!=null) {
                SubLevelContainer.getContainer(w).removeSubLevel(bodyRef[0],SubLevelRemovalReason.REMOVED);
                bodyRef[0]=null;
            }
        };
        Runnable scrub=()->{
            close.run();
            for (var b:cells) if (w.getBlockState(b).is(Blocks.STONE)) w.removeBlock(b,false);
            release.run();
        };
        int[] waited={0};
        Runnable[] assemble=new Runnable[1];
        Runnable[] readyPlot=new Runnable[1];
        assemble[0]=()->{
            waited[0]++;
            if (!siteReady(w)) {
                if (waited[0]>=200) {
                    LogUtils.getLogger().error("STORM_TUNNEL_UNREADY {}",siteDetail(w));
                    scrub.run();
                    h.fail("Tunnel site not ticking");
                    return;
                }
                h.runAfterDelay(1,()->assemble[0].run());
                return;
            }
            boolean handed=false;
            try {
                LogUtils.getLogger().info("STORM_TUNNEL_SITE wait={} {}",waited[0],siteDetail(w));
                var leftover=leftoverReason(w);
                if (leftover!=null) LogUtils.getLogger().error("STORM_TUNNEL_LEFTOVER {}",leftover);
                h.assertTrue(leftover==null,"Leftover tunnel site");
                for (int x=-R;x<=R;x++) for (int y=-R;y<=R;y++) {
                    if (Math.max(Math.abs(x),Math.abs(y))!=R) continue;
                    for (int z=-2;z<=2;z++) {
                        var cell=AT.offset(x,y,z);
                        var reason=occupyReason(w,cell);
                        if (reason!=null) LogUtils.getLogger().error("STORM_TUNNEL_OCCUPIED {}",reason);
                        h.assertTrue(reason==null,"Occupied tunnel");
                        cells.add(cell);
                    }
                }
                for (var b:cells) w.setBlockAndUpdate(b,Blocks.STONE.defaultBlockState());
                var anchor=AT.below(R);
                bodyRef[0]=SubLevelAssemblyHelper.assembleBlocks(w,anchor,cells,BoundingBox3i.from(cells));
                var assembled=bodyRef[0].getPlot().getCenterBlock().above(R);
                h.assertTrue(bodyRef[0].logicalPose().transformPosition(Vec3.atCenterOf(assembled)).distanceTo(Vec3.atCenterOf(AT))<.01,
                        "Unexpected tunnel center");
                waited[0]=0;
                handed=true;
                readyPlot[0].run();
            } finally {
                if (!handed) scrub.run();
            }
        };
        readyPlot[0]=()->{
            waited[0]++;
            var body=bodyRef[0];
            var center=body.getPlot().getCenterBlock().above(R);
            if (!plotReady(w,body,center) || !siteReady(w)) {
                if (waited[0]>=40) {
                    LogUtils.getLogger().error("STORM_TUNNEL_PLOT {}",plotDetail(w,body)+" "+siteDetail(w));
                    scrub.run();
                    h.fail("Tunnel plot not ready");
                    return;
                }
                h.runAfterDelay(1,()->readyPlot[0].run());
                return;
            }
            boolean scheduled=false;
            try {
                LogUtils.getLogger().info("STORM_TUNNEL_READY wait={} {}",waited[0],plotDetail(w,body));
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
                    } finally { scrub.run(); }
                    h.succeed();
                });
                scheduled=true;
            } finally {
                if (!scheduled) scrub.run();
            }
        };
        h.runAfterDelay(1,assemble[0]);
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
