package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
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
public final class StormRideTests {
    private static StormFixtures cells(StormRig rig) {
        return StormFixtures.read(new StormEdits(rig.design().volume()).window(StormPatch.halo(StormSupport.GRID)),new long[0]);
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void repeatedPoseSlopeDescent(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=cells(rig);
        var id=UUID.randomUUID();
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var mark=new BlockPos(2,-579,993);
        // The idle score can change. Select a genuine downhill walk on an
        // accepted pose, without tuning to previous world coordinates.
        for (int tick:new int[]{4563,4439,4502,4449,3220,3900,137,721,2019,4150}) {
            var frame=rig.frame(StormScore.sample(tick,StormScore.idle()));
            var sample=new StormSupport(id,tick,1,BlockPos.ZERO,frame,material);
            var center=sample.corner(mark,2).lerp(sample.corner(mark,7),.5);
            var origin=h.absolutePos(new BlockPos(10,8,10)).subtract(BlockPos.containing(center));
            var server=new StormFloor.History(h.getLevel());
            for (int i=-1;i<=3;i++) server.accept(new StormSupport(id,tick+i,1,origin,
                    rig.frame(StormScore.sample(tick+i,StormScore.idle())),material));
            var pose=new SurfaceMotion(server.recent.getFirst());
            var box=AABB.ofSize(center.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
            var floor=pose.support(box,.5,.5);
            if (floor==null) continue;
            box=box.move(0,floor.point().y-box.minY,0);
            for (int i=0;i<48;i++) {
                double d=.18+.115*(i/16);
                double a=(i%16)*Math.PI/8;
                var delta=pose.collide(box,new Vec3(d*Math.sin(a),-.0784,d*Math.cos(a)),.08,true);
                if (delta.y>=-.035 || delta.y<=-.07839 || delta.horizontalDistanceSqr()<.01) continue;
                if (!FlexBodies.crossed(player,box,delta,server.grid,server.recent,server.rides,tick+3)) continue;
                if (pose.support(box.move(delta),.00001,.00001)==null) continue;
                LogUtils.getLogger().info("SLOPE_REPEAT tick={} box={} walk={} direct={}",tick,box,delta,pose.collide(box,delta,.6,true));
                h.assertTrue(server.matches(player,box,delta),"Rejected valid descent on the same accepted pose");
                h.assertTrue(!server.matches(player,box,delta.add(0,-.01,0)),"Through surface");
                h.assertTrue(!server.matches(player,box.move(0,.01,0),delta),"Floating start");
                h.assertTrue(!server.matches(player,box,new Vec3(0,0,10.01)),"Over speed");
                h.assertTrue(!server.matches(player,box,new Vec3(0,-.4,0)),"Vertical intrusion");
                h.succeed();
                return;
            }
        }
        h.fail("Didn't find a genuine rejected slope descent");
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void acceptedFramesOnly(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=cells(rig);
        var id=UUID.randomUUID();
        var origin=new BlockPos(80,720,160);
        var all=new java.util.ArrayList<StormSupport>();
        for (int tick=4500;tick<=4511;tick++) all.add(new StormSupport(id,tick,1,origin,
                rig.frame(StormScore.sample(tick,StormScore.idle())),material));
        var got=new java.util.ArrayList<StormSupport>();
        var first=all.getFirst();
        var last=all.get(10);
        h.assertTrue(StormSupport.chain(all,first,last,got::add)
                && got.equals(all.subList(1,10)),"Dropped accepted intermediate poses");
        got.clear();
        h.assertTrue(!StormSupport.chain(all,first,all.getLast(),got::add),"Outside batch limit");
        for(int i=1;i<=10;i++) {
            var reached=StormSupport.advance(all,first,all.get(i));
            var expected=all.get(i>3 && i<=6 ? 3 : i);
            h.assertTrue(reached==expected,"Client used an unsupported intermediate frame");
        }
        var m=all.get(4);
        var t=m.tick();
        var f=m.frame();
        for (var changed:java.util.List.of(
                new StormSupport(UUID.randomUUID(),t,1,origin,f,material),
                new StormSupport(id,t,1,origin.east(),f,material),
                new StormSupport(id,t,2,origin,f,material),
                new StormSupport(id,t,1,origin,f,cells(rig)),
                new StormSupport(id,t,1,origin,f,material,1,m.mode()),
                new StormSupport(id,t,1,origin,f,material,0,StormPacket.Mode.DEMO),
                all.get(3),all.get(5))) {
            all.set(4,changed);
            h.assertTrue(!StormSupport.chain(all,first,last,got::add),"Crossed a source discontinuity");
        }
        all.remove(4);
        h.assertTrue(StormSupport.advance(all,first,all.get(5))==all.get(5),"Inferred missing frame");
        h.assertTrue(!StormSupport.chain(all,first,last,got::add) && got.isEmpty(),"A missing sample cannot permit partial replay");
        h.succeed();
    }
}
