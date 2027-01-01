package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.ArrayList;
import java.util.UUID;
import java.util.List;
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

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormBarrierTests {
    private static final BlockPos SITE=new BlockPos(62184,242,136);
    private static final Vec3 AXIS=new Vec3(0,0,1);
    private static boolean beam(ServerLevel level,Vec3 p) {
        var hit=StormRay.cast(level,p.add(0,0,-14),AXIS,28);
        return hit.stopped() || hit.block()!=null;
    }
    private static StormShotSweep.Contact box(ServerLevel level,Vec3 p) {
        return StormShotSweep.scan(level,p.add(0,0,-12),AXIS.scale(16),8,SITE);
    }

    private static boolean draft(ServerLevel level,Vec3 p) {
        var hit=StormBeam.cast(level,p.add(0,0,-14),AXIS,28,StormAssets.load().join().rest(),1,1,new StormWindow());
        return hit.stopped() || hit.block()!=null;
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void attachedCover(GameTestHelper h) {
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var base=material.window(StormPatch.halo(StormSupport.GRID));
        var left=new BlockPos(2,-578,990);
        var right=left.east(4);
        var grid=StormFixtures.read(base,new long[]{StormFixtures.encode(left,Blocks.STONE.defaultBlockState()),
                StormFixtures.encode(right,Blocks.GLASS.defaultBlockState())});
        h.assertTrue(grid!=null && grid.parts.size()==2,"Invalid added wall");
        var origin=new BlockPos(80,720,160);
        var id=UUID.randomUUID();
        var stage=new StormPacket(id,0,origin,1,StormPacket.Mode.BIND,0,StormScore.idle(),StormScore.idle());
        var jaw=new StormSupport.Source(world,world,stage,rig.rest(),null);
        jaw.accepted=new StormSupport(id,0,1,origin,rig.rest(),grid);
        var set=new StormWorkset(jaw);
        var p=Vec3.atCenterOf(left.offset(origin));
        var a=p.add(0,0,-8);
        var b=p.add(0,0,8);
        var first=set.obstacle(null,a,b,0);
        h.assertTrue(Math.abs(first-7.5/16)<1e-5,"Beam crossed an accepted wall");
        h.assertTrue(set.obstacle(null,a.add(2,0,0),b.add(2,0,0),0)>1
                && set.obstacle(null,a.add(4,0,0),b.add(4,0,0),0)<1,"Filled air between two fixtures");
        h.assertTrue(set.obstacle(null,a.add(-8,0,0),b.add(-8,0,0),8)==0
                && set.obstacle(null,a.add(-9,0,0),b.add(-9,0,0),8)>1,"Cube width ignored");
        var next=rig.frame(StormScore.sample(2371,StormScore.idle()));
        var moving=new StormSupport(id,1,1,origin,next,grid);
        var centre=moving.corner(left,0).lerp(moving.corner(left,7),.5);
        var c=centre.add(0,0,-8);
        var d=centre.add(0,0,8);
        h.assertTrue(centre.distanceTo(p)>12 && set.obstacle(next,c,d,0)<1
                && set.obstacle(next,a,b,0)>1,"Did not use the active firing pose");
        jaw.accepted=moving;
        h.assertTrue(set.obstacle(null,c,d,0)<1,"Dropped the accepted obstacle");
        jaw.accepted=new StormSupport(id,2,2,origin,next,StormFixtures.read(base,new long[0]));
        h.assertTrue(set.obstacle(null,c,d,0)>1,"Removed wall lingered");
        LogUtils.getLogger().info("STORM_COVER jaw={} first={} gap=clear removed=clear",centre.distanceTo(p),first);
        h.succeed();
    }

    private static void lane(GameTestHelper h,ServerLevel w,Vec3 at) {
        h.assertTrue(draft(w,at) && beam(w,at) && box(w,at)==StormShotSweep.UNKNOWN,"Crossed a moving wall");
        h.assertTrue(!draft(w,at.add(2,0,0)) && !beam(w,at.add(2,0,0)) && box(w,at.add(7.8,0,0))==StormShotSweep.UNKNOWN,
                "Cube edge missed despite a clear central ray");
        h.assertTrue(box(w,at.add(10,0,0))==StormShotSweep.CLEAR,"Unrelated wall stopped the cube");
        var near=at.add(-1,0,-2.5);
        var across=new Vec3(3,0,3);
        var direct=StormBarrier.first(w,null,near,near.add(across),0);
        var crossing=StormRay.cast(w,near,across.normalize(),across.length());
        var toward=StormRay.cast(w,near.add(-.9,0,0),across.normalize(),across.length());
        h.assertTrue(direct>1 && !crossing.stopped() && crossing.block()==null
                && Math.abs(crossing.length()-across.length())<1e-7,"Empty corner blocked a passing ray");
        h.assertTrue(toward.stopped() && toward.block()==null && toward.length()>0
                && toward.length()<across.length(),"Shifted ray crossed a solid corner");
        h.assertTrue(TendrilTrace.first(w,new TendrilCut.Sweep(near,near.add(across)))==TendrilTrace.BLOCKED,
                "Narrowing the sight test changed the material debit rule");
        LogUtils.getLogger().info("STORM_COVER_GLANCE length={} toward={}",crossing.length(),toward.length());
        var far=at.add(-4,.1,-15);
        var diagonal=new Vec3(20,0,20);
        var ray=StormRay.cast(w,far,diagonal.normalize(),diagonal.length());
        h.assertTrue(!ray.stopped() && ray.block()==null,"Unrelated wall stopped the beam");
    }

    private static boolean laneReady(ServerLevel world,ChunkPos home) {
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) {
            var p=new BlockPos(((home.x+dx)<<4)+8,SITE.getY(),((home.z+dz)<<4)+8);
            if (!TendrilTrace.loaded(world,p)) return false;
        }
        return true;
    }

    @GameTest(template="joint",batch="stormBarrier",timeoutTicks=200)
    public static void movingCover(GameTestHelper h) {
        var world=h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"GT only");
        var forced=new ArrayList<ChunkPos>();
        var released=new boolean[]{false};
        var home=new ChunkPos(SITE);
        var ahead=SITE.north(3);
        var removeBody=new Runnable[]{null};
        var placedSite=new boolean[]{false};
        var placedAhead=new boolean[]{false};
        Runnable release=()->{
            if (released[0]) return;
            released[0]=true;
            try {
                try {
                    if (removeBody[0]!=null) {
                        var remove=removeBody[0];
                        removeBody[0]=null;
                        remove.run();
                    }
                } finally {
                    if (placedSite[0] && world.getBlockState(SITE).is(Blocks.STONE)) world.removeBlock(SITE,false);
                    placedSite[0]=false;
                    if (placedAhead[0] && world.getBlockState(ahead).is(Blocks.GRANITE)) world.removeBlock(ahead,false);
                    placedAhead[0]=false;
                }
            } finally {
                for (var c:forced) world.setChunkForced(c.x,c.z,false);
                forced.clear();
            }
        };
        try {
            for (int x=-2;x<=2;x++) for (int z=-2;z<=1;z++) {
                var pos=new ChunkPos(home.x+x,home.z+z);
                if (world.setChunkForced(pos.x,pos.z,true)) forced.add(pos);
            }
            for (int dx=-2;dx<=2;dx++) for (int dz=-2;dz<=2;dz++) world.getChunk(home.x+dx,home.z+dz);
        } catch (RuntimeException | Error e) {
            release.run();
            throw e;
        }
        var started=new boolean[]{false};
        var elapsed=new int[]{0};
        h.onEachTick(()->{
            if (released[0]) return;
            elapsed[0]++;
            if (!started[0]) {
                if (!laneReady(world,home)) {
                    if (elapsed[0]>=180) {
                        started[0]=true;
                        release.run();
                        h.fail("Unready lane");
                    }
                    return;
                }
                started[0]=true;
                var at=Vec3.atCenterOf(SITE);
                boolean pending=false;
                try {
                    h.assertTrue(world.isEmptyBlock(SITE) && world.isEmptyBlock(ahead) && !beam(world,at) && box(world,at)==StormShotSweep.CLEAR,
                            "Not empty");
                    placedSite[0]=true;
                    world.setBlockAndUpdate(SITE,Blocks.STONE.defaultBlockState());
                    var cells=new ArrayList<>(List.of(SITE));
                    var rigid=SubLevelAssemblyHelper.assembleBlocks(world,SITE,cells,BoundingBox3i.from(cells));
                    placedSite[0]=false;
                    removeBody[0]=()->SubLevelContainer.getContainer(world).removeSubLevel(rigid,SubLevelRemovalReason.REMOVED);
                    var original=rigid.getPlot().getCenterBlock();
                    lane(h,world,at);
                    placedAhead[0]=true;
                    world.setBlockAndUpdate(ahead,Blocks.GRANITE.defaultBlockState());
                    var first=box(world,at);
                    h.assertTrue(first.hit() instanceof net.minecraft.world.phys.BlockHitResult hit
                            && hit.getBlockPos().equals(ahead),"Later obstruction displaced the first hit");
                    world.setBlockAndUpdate(ahead,Blocks.AIR.defaultBlockState());
                    placedAhead[0]=false;
                    RigidBodyHandle.of(rigid).addLinearAndAngularVelocity(new Vector3d(12,1,0),new Vector3d(0,.4,0));
                    h.runAfterDelay(8,()->{
                        try {
                            var moved=rigid.logicalPose().transformPosition(Vec3.atCenterOf(original));
                            h.assertTrue(moved.distanceTo(at)>2 && !beam(world,at),"Wall did not leave its lane");
                            lane(h,world,moved);
                            LogUtils.getLogger().info("STORM_COVER delta={} initial=blocked moved=blocked vacated=clear",
                                    moved.distanceTo(at));
                        } finally { release.run(); }
                        h.succeed();
                    });
                    pending=true;
                } finally { if (!pending) release.run(); }
                return;
            }
            if (elapsed[0]>=198) {
                release.run();
                h.fail("Timed out waiting for movingCover");
            }
        });
    }
}
