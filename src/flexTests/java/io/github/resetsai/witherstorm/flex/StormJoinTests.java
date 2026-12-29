package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormJoinTests {
    private static StormFixtures read(StormEdits edits,BlockPos p) {
        return StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(p))),new long[0],p);
    }

    private static ContactGrid<StormChart> grid(StormSupport source) {
        var cells=StormFloor.material(source);
        return new ContactGrid<>(cells,new StormChart(source,cells));
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void stopOnRisingNeighbour(GameTestHelper h) {
        hold(h,true);
        hold(h,false);
        h.succeed();
    }

    private static void hold(GameTestHelper h,boolean underRoof) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.getMinecraft(h.getLevel());
        var a=read(edits,new BlockPos(-945,-334,239));
        var foot=new BlockPos(-942,-334,236); // beyond -949 + 6
        var first=rig.frame(StormScore.sample(2487,StormScore.idle()));
        var sample=new StormSupport(id,2487,1,BlockPos.ZERO,first,a);
        var start=sample.corner(foot,2).lerp(sample.corner(foot,7),.5);
        // The joint fixture has a real barrier ceiling at local height 22.
        // Keep both hulls in the same loaded columns, moving just the start Y.
        var origin=h.absolutePos(new BlockPos(6,underRoof?16:2,3)).subtract(BlockPos.containing(start));
        var before=grid(new StormSupport(id,2487,1,origin,first,a));
        var box=AABB.ofSize(start.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
        var surface=new SurfaceMotion(before);
        var floor=surface.support(box,.25,.25);
        h.assertTrue(floor!=null && floor.cell().equals(foot),"Missing outer start");
        box=box.move(0,floor.point().y-box.minY,0);
        var material=surface.supportAtCentre(box,.18,.025);
        h.assertTrue(material!=null,"Missing underfoot centre");
        double y=box.minY,worst=0;
        for (int t=2488;t<=2495;t++) {
            var next=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),a);
            var after=new ContactGrid<>(before.cells,new StormChart(next,before.cells));
            var step=new StormPassage(before,after).move(p,box);
            if (underRoof && t==2490) {
                var shift=after.map.project(material.local()).subtract(before.map.project(material.local()));
                var end=box.move(shift);
                var ceiling=BlockPos.containing(end.getCenter().x,end.maxY-1e-5,end.getCenter().z);
                h.assertTrue(step==null && h.getLevel().isPositionEntityTicking(ceiling)
                        && h.getLevel().getBlockState(ceiling).is(net.minecraft.world.level.block.Blocks.BARRIER)
                        && h.getLevel().noCollision(p,box) && !h.getLevel().noCollision(p,end),
                        "Did not veto the actual ceiling");
                LogUtils.getLogger().info("PATCH_STOP_VETO t={} ceiling=barrier startClear=true endClear=false",t);
                return;
            }
            h.assertTrue(step!=null && step.y>0,"Lost rising contact at "+t);
            box=box.move(step);
            var target=new SurfaceMotion(after);
            var hit=target.support(box,1e-5,1e-5);
            var center=target.supportAtCentre(box,.18,.025);
            h.assertTrue(hit!=null && hit.cell().equals(foot) && center!=null
                    && !target.intersects(box.deflate(1e-5)),"Displaced after stopping at "+t);
            worst=Math.max(worst,material.local().distanceTo(center.local()));
            before=after;
        }
        LogUtils.getLogger().info("PATCH_STOP cell={} steps=8 rise={} drift={}",foot,box.minY-y,worst);
        h.assertTrue(box.minY-y>10 && worst<.001,"Left the material underfoot");
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void twoAcceptedSources(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var arm=new BlockPos(-949,-334,245);
        var other=arm.east(4);
        var foot=arm.east(3);
        var a=read(edits,arm);
        var b=read(edits,other);
        var start=rig.frame(StormScore.sample(2443,StormScore.idle()));
        var stop=rig.frame(StormScore.sample(2444,StormScore.idle()));
        var id=UUID.randomUUID();
        var preview=new StormSupport(id,2443,7,BlockPos.ZERO,start,a);
        var center=preview.corner(foot,2).lerp(preview.corner(foot,7),.5);
        var origin=h.absolutePos(new BlockPos(10,8,10)).subtract(BlockPos.containing(center));
        var first=grid(new StormSupport(id,2443,7,origin,start,a));
        var old=new StormSupport(id,2444,7,origin,stop,a);
        var incoming=new StormSupport(id,2444,9,origin,stop,b);
        // The production passage refuses distinct material objects even if
        // identical. Share only the verified old grid, not the arriving one.
        var last=new ContactGrid<>(first.cells,new StormChart(old,first.cells));
        h.assertTrue(!new StormPassage(first,grid(incoming)).safe(),"Inferred a mixed-grid motion");
        h.assertTrue(StormJoin.paired(old,incoming),"Shared source refused");
        var box=AABB.ofSize(center.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
        var hit=new SurfaceMotion(first).support(box,.25,.25);
        h.assertTrue(hit!=null && hit.cell().equals(foot),"Foot outside supported material");
        box=box.move(0,hit.point().y-box.minY,0);
        var delta=new StormPassage(first,last).move(player,box);
        var raw=SurfaceMotion.carry(first,last,box);
        LogUtils.getLogger().info("PATCH_DIRECT raw={} delta={} cell={} sweep={} ready={} tick={} terrain={} end={}",
                raw,delta,hit.cell(),SweepGuard.hits(first,last,box.deflate(1e-5),raw,12),
                h.getLevel().hasChunkAt(BlockPos.containing(box.getCenter())),
                h.getLevel().isPositionEntityTicking(BlockPos.containing(box.getCenter())),
                h.getLevel().noCollision(player,box.move(raw)),new SurfaceMotion(last).support(box.move(raw),1e-5,1e-5));
        h.assertTrue(delta!=null && delta.length()>.02,"Missing motion");
        var end=box.move(delta);
        var landing=new StormJoin.Landing();
        h.assertTrue(landing.test(old,last,incoming,end),"Lost verified endpoint");
        h.assertTrue(!landing.test(old,last,incoming,end.move(0,.01,0)),"Air carry");
        h.assertTrue(!landing.test(old,last,incoming,end.move(0,-.01,0)),"Through floor");
        var prior=new StormSupport(id,2443,7,origin,start,a);
        var older=new StormSupport(id,2442,7,origin,
                rig.frame(StormScore.sample(2442,StormScore.idle())),a);
        var waiting=new StormJoin.Pending(java.util.List.of(prior,old),incoming);
        h.assertTrue(waiting.available(older,incoming) && waiting.available(prior,incoming),
                "Lost confirmed contiguous sequence");
        h.assertTrue(!new StormJoin.Pending(java.util.List.of(old),incoming).available(older,incoming),
                "Accepted missing preceding endpoint");
        h.assertTrue(!waiting.available(prior,old) && !waiting.available(old,incoming),
                "Replayed same endpoint twice");
        var remote=read(edits,arm.east(7));
        h.assertTrue(!StormJoin.paired(old,new StormSupport(id,2444,9,origin,stop,remote)),
                "Accepted an overlong switch");
        h.assertTrue(!landing.test(old,null,incoming,end),"Missing endpoints");
        h.assertTrue(!StormJoin.paired(old,old),"Switched to self");
        h.assertTrue(edits.dig(foot.getX(),foot.getY(),foot.getZ()).changed(),"Missing source");
        var wound=read(edits,other);
        for (var changed:java.util.List.of(
                new StormSupport(id,2444,9,origin,stop,wound),
                new StormSupport(UUID.randomUUID(),2444,9,origin,stop,b),
                new StormSupport(id,2443,9,origin,stop,b),
                new StormSupport(id,2444,9,origin,stop,b,7,StormPacket.Mode.LIVE),
                new StormSupport(id,2444,9,origin.east(),stop,b),
                new StormSupport(id,2444,9,origin,start,b),
                new StormSupport(id,2444,9,origin,stop,b,0,StormPacket.Mode.DEMO)))
            h.assertTrue(!StormJoin.paired(old,changed) && !landing.test(old,last,changed,end),
                    "Accepted a different pose or material");
        LogUtils.getLogger().info("PATCH_HANDOFF samePose=2444 contact={} delta={} stale=blocked",foot,delta);
        h.succeed();
    }
}
