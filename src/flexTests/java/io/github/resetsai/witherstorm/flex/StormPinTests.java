package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormPinTests {
    private static StormFixtures snapshot(StormEdits edits,BlockPos site) {
        return StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(site))),new long[0],site);
    }

    @GameTest(template="joint",timeoutTicks=600)
    public static void sameCornersAtEveryPose(GameTestHelper h) {
        var rig=StormAssets.load().join();
        verify(h,rig,new BlockPos(-949,-334,241),new BlockPos(-949,-334,245));
        verify(h,rig,null,new BlockPos(2,-579,993));
        h.succeed();
    }

    private static void verify(GameTestHelper h,StormRig rig,BlockPos site,BlockPos dig) {
        var edits=new StormEdits(rig.design().volume());
        var material=snapshot(edits,site);
        var id=UUID.randomUUID();
        var origin=new BlockPos(28000000,480,-26000000);
        StormChart previous=null;
        CellGrid cells=null;
        int checks=0;
        for (int t:new int[]{2395,2396,2443,2490}) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),material);
            if (cells==null) cells=StormFloor.material(sample);
            var next=new StormChart(sample,cells,previous);
            if (previous!=null) h.assertTrue(next.sharesPins(previous),"Repeated a material bind");
            for (var cell:cells.occupied()) {
                var p=cell.pos();
                for (int mask=0;mask<8;mask++) {
                    var direct=sample.corner(p,mask);
                    var point=next.project(p.getX()+(mask&1),p.getY()+(mask>>1&1),p.getZ()+(mask>>2));
                    h.assertTrue(direct.equals(point),"Reused a position or a different owner");
                    checks++;
                }
            }
            previous=next;
        }
        h.assertTrue(edits.dig(dig.getX(),dig.getY(),dig.getZ()).changed(),"Missing real material");
        var cut=new StormSupport(id,2491,2,origin,rig.frame(StormScore.sample(2491,StormScore.idle())),
                snapshot(edits,site));
        var changed=StormFloor.material(cut);
        var hole=new StormChart(cut,changed,previous);
        h.assertTrue(!hole.sharesPins(previous) && changed.getBlockState(dig).isAir(),"Reused a dug corner");
        var blend=previous.between(previous,.5);
        h.assertTrue(!blend.sharesPins(previous),"Interpolation retained weights");
        LogUtils.getLogger().info("PATCH_PINS site={} checks={} exact=true wound=invalidated",site,checks);
        if (Boolean.getBoolean("witherstorm.measurePins"))
            measure(rig,material,id,origin,cells,previous,dig);
    }

    // A/B in the same JVM. No performance threshold in the game-test gate.
    private static void measure(StormRig rig,StormFixtures material,UUID id,BlockPos origin,CellGrid cells,
                                StormChart first,BlockPos dig) {
        long[][] timings={new long[80],new long[80]};
        double checksum=0;
        for (int i=-20;i<80;i++) {
            int t=2415+i;
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),material);
            for (int leg=0;leg<2;leg++) {
                int active=(i&1)^leg;
                long start=System.nanoTime();
                var chart=new StormChart(sample,cells,active==0?null:first);
                long ns=System.nanoTime()-start;
                if (i>=0) timings[active][i]=ns;
                checksum+=chart.project(dig.getX(),dig.getY()+1,dig.getZ()).y;
            }
        }
        for (var r:timings) Arrays.sort(r);
        LogUtils.getLogger().info("PATCH_PIN_COST site={} n=80 coldNs={}/{} warmNs={}/{} checksum={}",
                material.site,timings[0][39],timings[0][75],timings[1][39],timings[1][75],checksum);
    }
}
