package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormContactTests {
    private static StormFrame idle(StormRig model,int tick) {
        return model.frame(StormScore.sample(tick,StormScore.idle()));
    }

    private static Vec3 diagonal(StormFrame frame,BlockPos p,Vec3 origin,int scale) {
        int x=p.getX(),y=p.getY(),z=p.getZ();
        var a=frame.project(frame.rig().corner(x,y,z),new Vector3d(x,y,z));
        var b=frame.project(frame.rig().corner(x+1,y+1,z+1),new Vector3d(x+1,y+1,z+1));
        var m=a.add(b).mul(.5/scale);
        return origin.add(m.x,m.y,m.z);
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void stableRealMaterial(GameTestHelper h) {
        var model=StormAssets.load().join();
        var volume=model.design().volume();
        var reference=new Vec3(21.3,-1.7,-250.125);
        var before=idle(model,157);
        var after=idle(model,158);
        var next=idle(model,159);
        int materials=0,segments=0;
        for (var arm:model.arms()) for (int scale:new int[]{1,4,32,128}) {
            int g=arm.group();
            // The full-size giants can be thousands of blocks above or below the hub.
            // Center this geometry fixture on the material under test, within the trace bounds.
            var origin=reference.subtract(StormContact.tip(after,Vec3.ZERO,scale,g));
            var center=StormContact.tip(after,origin,scale,g);
            var contact=new StormContact(before,origin,scale,g,new AABB(BlockPos.containing(center)));
            var first=contact.paths(before,after);
            var second=contact.paths(after,next);
            var sources=contact.sources();
            var held=contact.paths(before,before);
            h.assertTrue(held.size()==sources.size() && held.stream().allMatch(lane->lane.size()==1
                    && lane.getFirst().from().equals(lane.getFirst().to())),"Invalid held pose "+g+"/"+scale);
            h.assertTrue(!first.isEmpty() && first.size()==sources.size() && second.size()==sources.size()
                    && new HashSet<>(sources).size()==sources.size(),"Missing or duplicate material "+g);
            h.assertTrue(contact.grip(after).equals(center) && first.getFirst().getLast().to().equals(center),
                    "Grip not on captured tip");
            int count=0;
            for (int i=0;i<first.size();i++) {
                BlockPos p=sources.get(i);
                h.assertTrue(volume.groupAt(p.getX(),p.getY(),p.getZ())==g
                        && volume.stateAt(p.getX(),p.getY(),p.getZ())>0,"Air or foreign address");
                var start=diagonal(before,p,origin,scale);
                var end=diagonal(after,p,origin,scale);
                var lane=first.get(i);
                Vec3 previous=lane.getFirst().from();
                h.assertTrue(previous.distanceToSqr(start)<1.e-14,"Wrong bind at start");
                for (var segment:lane) {
                    h.assertTrue(TendrilTrace.valid(segment) && previous.equals(segment.from()),"Invalid path");
                    previous=segment.to();
                    count++;
                }
                h.assertTrue(previous.distanceToSqr(end)<1.e-14
                        && previous.equals(second.get(i).getFirst().from()),"Jumped material lane");
            }
            h.assertTrue(count<=64,"Unbounded segment count");
            materials+=sources.size();
            segments+=count;
        }
        // An authorized box around a mid-arm marker must also acquire material there.
        var origin=reference;
        var markers=volume.groups().get(2).path();
        var marker=markers.get(markers.size()/2);
        var middle=diagonal(before,new BlockPos(marker.x(),marker.y(),marker.z()),origin,32);
        var box=new AABB(BlockPos.containing(middle)).inflate(.5);
        var middleContact=new StormContact(before,origin,32,2,box);
        h.assertTrue(!box.contains(middleContact.grip(before))
                && middleContact.paths(before,after).stream().anyMatch(lane->box.contains(lane.getFirst().from())),
                "Ignored real mid-arm material");
        var c=new StormContact(before,origin,1,2,BlockPos.ZERO,BlockPos.ZERO);
        h.assertTrue(c.paths(before,idle(model,332)).isEmpty(),"Over-budget teleport");
        h.assertTrue(c.paths(before,idle(new StormRig(model.design()),158)).isEmpty(),"Switched model");
        for (int group:new int[]{0,1,10,15,21}) {
            try {
                StormContact.tip(before,origin,1,group);
                h.fail("Invalid arm accepted");
            } catch (IllegalArgumentException expected) {}
        }
        LogUtils.getLogger().info("STORM_CONTACT_GEOMETRY groups=13 scales=1,4,32,128 materials={} segments={}",
                materials,segments);
        h.succeed();
    }

    private abstract static class Test extends StormIntakeTests.Test {
        final TendrilCut cut=new TendrilCut(rig.id(),(w,id)->player);
        Vec3 center;
        Test(GameTestHelper h,int index) { super(h,index); }
        @Override boolean sample() {
            if (source==null) {
                var p=anchor.offset(11,10,1);
                if (!world.isPositionEntityTicking(p.east(8)) || !world.isPositionEntityTicking(p.north(9))) return false;
                source=p;
                center=Vec3.atCenterOf(p);
                PlayerFixture.look(player,center.add(-12,3,0),center);
            }
            return step(access(player),frame++);
        }
        TendrilCut.Sweep line(double start,double end) {
            return new TendrilCut.Sweep(center.add(0,0,start),center.add(0,0,end));
        }
        @Override void cleanup() {
            cut.stop();
            if (source==null) return;
            for (int d=-8;d<=4;d++) world.removeBlock(source.south(d),false);
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void fastTipCrossing(GameTestHelper h) {
        new Test(h,451) {
            @Override boolean step(VolumeAccess access,int t) {
                var model=StormAssets.load().join();
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                for (int offset=0;offset<440;offset++) {
                    int i=(270+offset)%440;
                    var a=idle(model,i);
                    var b=idle(model,i+1);
                    var x=StormContact.tip(a,Vec3.ZERO,3,2);
                    var y=StormContact.tip(b,Vec3.ZERO,3,2);
                    double d=x.distanceTo(y);
                    if (d<7 || d>15 || Math.abs(y.y)>140) continue;
                    var mid=x.lerp(y,.74);
                    var origin=Vec3.atLowerCornerOf(source.subtract(BlockPos.containing(mid)));
                    if (center.distanceToSqr(mid.add(origin))>.16 || !world.isInWorldBounds(BlockPos.containing(origin)))
                        continue;
                    var contact=new StormContact(a,origin,3,2,source,source);
                    var paths=contact.paths(a,b);
                    h.assertTrue(!paths.isEmpty(),"Empty high-speed path");
                    var lead=paths.getFirst();
                    if (lead.size()<2 || TendrilTrace.first(world,lead.getFirst())!=null) continue;
                    h.assertTrue(!new AABB(source).contains(x.add(origin))
                            && !new AABB(source).contains(y.add(origin)),"Expected mid-tick hit");
                    cut.start(player,2,source,source);
                    var paid=cut.tickPaths(world,2,paths);
                    h.assertTrue(paid.size()==1 && paid.getFirst().source().equals(source)
                            && paid.getFirst().cargo().state().is(Blocks.GRANITE)
                            && world.isEmptyBlock(source) && cut.ack(world,paid.getFirst().id()),"Swept tip missed");
                    LogUtils.getLogger().info("STORM_CONTACT_HIT tick={} distance={} pieces={} source={}",
                            i,d,lead.size(),source.toShortString());
                    return true;
                }
                h.fail("Missing legal high-speed pose");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void noSubdivisionBypass(GameTestHelper h) {
        new Test(h,452) {
            @Override boolean step(VolumeAccess access,int t) {
                var lane=List.of(line(-8,-3),line(-3,3));
                var prefix=source.north(6);
                if (t==0) {
                    world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                    cut.start(player,8,source,source);
                    h.assertTrue(cut.tickPaths(world,8,List.of(List.of(line(-8,-7),line(-7,-6)))).isEmpty()
                            && cut.active(8),"No-hit tracks expired");
                } else if (t==1) {
                    h.assertTrue(cut.tickPaths(world,8,List.of(List.of(line(-5,0)))).isEmpty()
                            && !cut.active(8),"Jump across ticks");
                } else if (t==2) {
                    cut.start(player,8,source,source);
                    h.assertTrue(cut.tickPaths(world,8,List.of(List.of(line(-8,-4),line(-3,0)))).isEmpty()
                            && !cut.active(8),"Jump within tick");
                } else if (t==3) {
                    cut.start(player,8,source,source);
                    h.assertTrue(cut.tickPaths(world,8,List.of(Collections.nCopies(65,line(-4,-4)))).isEmpty()
                            && !cut.active(8),"Per-tick budget exceeded");
                } else if (t==4) {
                    cut.start(player,8,source,source);
                    world.setBlockAndUpdate(prefix,Blocks.STONE.defaultBlockState());
                    h.assertTrue(cut.tickPaths(world,8,List.of(lane)).isEmpty() && !cut.active(8)
                            && world.getBlockState(prefix).is(Blocks.STONE),"Skipped first obstruction");
                    world.removeBlock(prefix,false);
                } else if (t==5) {
                    cut.start(player,8,source,source);
                    var hook=new Object() {
                        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
                            if (event.getPlayer()==player && event.getPos().equals(source))
                                world.setBlockAndUpdate(prefix,Blocks.DIRT.defaultBlockState());
                        }
                    };
                    NeoForge.EVENT_BUS.register(hook);
                    try {
                        h.assertTrue(cut.tickPaths(world,8,List.of(lane)).isEmpty() && !cut.active(8)
                                && world.getBlockState(prefix).is(Blocks.DIRT),"Stale event prefix");
                    } finally {
                        NeoForge.EVENT_BUS.unregister(hook);
                        world.removeBlock(prefix,false);
                    }
                } else if (t==6) {
                    cut.start(player,8,source,source);
                    h.assertTrue(cut.tickPaths(world,8,List.of(List.of(line(-8,-6)))).isEmpty()
                            && cut.active(8),"Staging failed");
                } else {
                    world.setBlockAndUpdate(source.south(2),Blocks.DIRT.defaultBlockState());
                    var paid=cut.tickPaths(world,8,List.of(List.of(line(-6,-4),line(-4,1),line(1,3))));
                    h.assertTrue(paid.size()==1 && paid.getFirst().source().equals(source)
                            && world.getBlockState(source.south(2)).is(Blocks.DIRT) && !cut.active(8)
                            && cut.ack(world,paid.getFirst().id()),"Swept through second wall");
                    return true;
                }
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && cut.pending(world)==null,
                        "Unauthorized debit");
                return false;
            }
        }.run(420);
    }
}
