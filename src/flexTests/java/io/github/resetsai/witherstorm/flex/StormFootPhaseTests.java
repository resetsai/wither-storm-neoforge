package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormFootPhaseTests {
    @GameTest(template="joint",timeoutTicks=300)
    public static void matchTwoGroundReceipts(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var area=StormPatch.halo(StormSupport.area(site));
        var material=StormFixtures.read(edits.window(area),new long[0],site);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var idle=StormScore.idle();
        var live=StormPacket.Mode.LIVE;
        var packet=new StormPacket(id,2460,origin,1,live,5,idle,idle);
        var newest=new StormPacket(id,2474,origin,1,live,5,idle,idle);
        var a=new StormSupport(id,2470,38,origin,rig.frame(StormScore.sample(2470,idle)),material,5,live);
        var b=new StormSupport(id,2473,38,origin,rig.frame(StormScore.sample(2473,idle)),material,5,live);
        var latest=new StormSupport(id,2474,38,origin,rig.frame(StormScore.sample(2474,idle)),material,5,live);
        var from=a.corner(site,2);
        var to=b.corner(site,2);
        var left=new StormFootPhase.Step(31,from,a);
        var right=new StormFootPhase.Step(32,to,b);
        var mid=StormFootPhase.clock(left,right,latest,packet,newest,2460,32,from,to,.5);
        h.assertTrue(mid==2471.5,"Interpolated outside material ticks");
        var half=new StormSupport(id,2471,38,origin,rig.frame(StormScore.sample(mid,idle)),material,5,live);
        var expected=from.lerp(to,.5);
        var residual=half.corner(site,2).distanceTo(expected);
        var unrelated=new StormSupport(id,2474,38,origin,packet.render(rig,14,.5),material,5,live);
        var error=unrelated.corner(site,2).distanceTo(expected);
        h.assertTrue(error>2 && residual<.1,"Unexpected camera error");
        for(var rejected:java.util.List.of(
                new StormPacket(id,2460,origin,1,StormPacket.Mode.BIND,5,idle,idle),
                new StormPacket(id,2460,origin,1,live,6,idle,idle),
                new StormPacket(id,2460,origin,2,live,5,idle,idle),
                new StormPacket(id,2454,origin,1,live,5,idle,idle),
                new StormPacket(id,2460,origin,1,live,5,idle,idle,null,StormPaths.EMPTY,null,
                        new StormPacket.Pressure(1,.4,.4)),
                new StormPacket(UUID.randomUUID(),2460,origin,1,live,5,idle,idle),
                new StormPacket(id,2460,origin.above(),1,live,5,idle,idle),
                new StormPacket(id,2460,origin,1,live,5,idle,
                        new StormScore.Cue(StormScore.Beat.BITE,2435,1,0,0,-1,0)))) {
            h.assertTrue(Double.isNaN(StormFootPhase.clock(left,right,latest,rejected,newest,2460,32,
                    from,to,.5)),"Unrelated action or scene reused");
        }
        var changed=new StormSupport(id,2474,39,origin,latest.frame(),material,5,live);
        h.assertTrue(Double.isNaN(StormFootPhase.clock(left,right,changed,packet,newest,2460,32,
                from,to,.5)),"New material");
        h.assertTrue(Double.isNaN(StormFootPhase.clock(left,right,latest,packet,newest,2471,32,
                from,to,.5)),"Gap in receipts");
        h.assertTrue(Double.isNaN(StormFootPhase.clock(left,right,latest,packet,newest,2460,33,
                from,to,.5)),"Missing actor tick");
        h.assertTrue(Double.isNaN(StormFootPhase.clock(left,right,latest,packet,newest,2460,32,
                from,to.add(.01,0,0),.5)),"Other displacement");
        LogUtils.getLogger().info("STORM_VIEW_PAIR prior={} corrected={} tested=2470..2473",error,residual);
        h.succeed();
    }
}
