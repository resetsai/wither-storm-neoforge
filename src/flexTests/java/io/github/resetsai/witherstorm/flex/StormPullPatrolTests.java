package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormDischarge;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormPullPatrolTests {
    @GameTest(template="joint")
    public static void closeTargetIsNotAShot(GameTestHelper test) {
        var rig=StormAssets.load().join();
        // Eye-relative test from the 1:1 live client at (80,660,160).
        var target=new Vector3d(-17.5,-469.5,1140.5);
        for (int k=0;k<8;k++) {
            long t=744+61*k,seed=2*t+k;
            var idle=new StormScore.Cue(StormScore.Beat.IDLE,t-32,1,0,0,-1,t-32);
            var f=rig.frame(StormScore.sample(t,idle));
            test.assertTrue(StormDischarge.plan(rig,1,target,t,seed)==null,"Close target became a mouth shot");
            var cue=StormDraft.plan(f,1,target,t,seed);
            test.assertTrue(cue!=null && !cue.discharge() && cue.beat()==StormScore.Beat.PULL
                    && cue.lead()==1 && cue.start()==t,"Eye had no independent close plan");
            for (int i=72;i<=118;i++) {
                var aligned=rig.frame(StormScore.interrupt(t+i,idle,StormAim.track(rig,t+i,cue,target)));
                test.assertTrue(StormAim.measure(aligned,1,target).miss()<1.e-7,"Charge missed the chosen point");
            }
            test.assertTrue(StormDraft.plan(f,1,new Vector3d(target).add(0,0,200),t,seed)==null
                    && StormDraft.plan(f,1,new Vector3d(target).sub(0,0,90),t,seed)==null,
                    "Close plan accepted a remote or buried target");
        }
        test.succeed();
    }

    @GameTest(template="joint")
    public static void offsetFocusCannotExpandPermit(GameTestHelper test) {
        var center=new Vec3(70.5,190.5,1300.5);
        var focus=center.add(-8,0,0);
        var zone=new StormDraft.Zone(center,12);
        test.assertTrue(zone.covers(center,focus) && zone.covers(focus,focus)
                && zone.covers(center.add(-12,0,0),focus),"Permit erased its interior");
        test.assertTrue(!zone.covers(focus.add(-5,0,0),focus)
                && !zone.covers(center.add(0,12,.01),focus)
                && !zone.covers(new Vec3(Double.NaN,0,0),focus),"Force grant slid with the target");
        var wide=new StormDraft.Zone(center,24);
        test.assertTrue(wide.covers(center.add(16,0,0),focus)
                && !wide.covers(center.add(16.01,0,0),focus),"The fixed 24-block draft limit moved");
        test.succeed();
    }
}
