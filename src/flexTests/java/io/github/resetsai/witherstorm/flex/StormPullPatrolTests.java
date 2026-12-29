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
    public static void automaticHeadKeepsBothReachableEdges(GameTestHelper test) {
        var rig=StormAssets.load().join();
        var focus=new Vector3d(194.5,-475.5,1300.5);
        var middle=new Vector3d(172.5,-474.5,1306.5);
        var east=new Vector3d(216.5,-474.5,1293.5);
        test.assertTrue(middle.distance(focus)<24 && east.distance(focus)<24
                && StormDischarge.plan(rig,1,middle,1102,811)!=null
                && StormDischarge.plan(rig,2,east,1102,811)!=null,"Missing edge targets in the same watch sphere");
        for (var mode:StormPatrol.Mode.values()) {
            int expected=mode==StormPatrol.Mode.PULL?0:6;
            test.assertTrue(StormPatrol.reachable(rig,focus,24,mode)==expected,"One side stole the other side's sector");
            test.assertTrue(StormPatrol.reachable(rig,new Vector3d(0,0,-2400),96,mode)==0,"Looking behind");
        }
        Vector3d[] byEye={new Vector3d(-371.5,-306.5,1100.5),new Vector3d(26.5,-472.5,1185.5),
                new Vector3d(358.5,-360.5,1117.5)};
        for (int h=0;h<3;h++) for (var mode:StormPatrol.Mode.values())
            test.assertTrue(StormPatrol.reachable(rig,byEye[h],20,mode)==1<<h,"Wrong early rejection on head "+h);
        test.succeed();
    }

    @GameTest(template="joint")
    public static void cursorRotatesAcrossEveryAvailableHead(GameTestHelper test) {
        for (int start=0;start<3;start++) {
            test.assertTrue(StormPatrol.nextHead(start,0)==-1,"Empty cone still queried");
            for (int mask=1;mask<8;mask++) {
                int cursor=start,seen=0;
                for (int i=0;i<Integer.bitCount(mask);i++) {
                    int next=StormPatrol.nextHead(cursor,mask);
                    test.assertTrue(next>=0 && next<3 && ((seen|~mask)&1<<next)==0,"Starving an eligible head");
                    if ((mask&1<<cursor)!=0) test.assertTrue(next==cursor,"Skip over a valid head");
                    seen|=1<<next;
                    cursor=(next+1)%3;
                }
                test.assertTrue(seen==mask,"Missing head");
            }
        }
        test.succeed();
    }

    @GameTest(template="joint")
    public static void allThreeHeadsCanSwitchWithoutChangingGrant(GameTestHelper test) {
        var rig=StormAssets.load().join();
        Vector3d[] overlap={new Vector3d(-371.5,-306.5,1100.5),new Vector3d(26.5,-472.5,1185.5),
                new Vector3d(358.5,-360.5,1117.5)};
        Vector3d[] distant={new Vector3d(-358.5,-334.5,1082.5),new Vector3d(26.5,-572.5,1155.5),
                new Vector3d(350.5,-379.5,1098.5)};
        for (int k=0;k<8;k++) {
            long t=744+61*k,seed=2*t+k;
            var idle=new StormScore.Cue(StormScore.Beat.IDLE,t-32,1,0,0,-1,t-32);
            var f=rig.frame(StormScore.sample(t,idle));
            for (int h=0;h<3;h++) {
                var p=overlap[h];
                var pull=StormHunt.choose(f,h,p,t,seed,true,true,false);
                var shot=StormHunt.choose(f,h,p,t,seed,true,true,true);
                test.assertTrue(pull!=null && !pull.discharge() && pull.lead()==h && pull.start()==t
                        && pull.equals(StormHunt.choose(f,h,p,t,seed,true,false,true)),"Near grant escalated");
                test.assertTrue(shot!=null && shot.discharge() && shot.lead()==h && shot.start()==t
                        && shot.equals(StormHunt.choose(f,h,p,t,seed,false,true,false)),"Shot path skipped or reassigned");
                var release=rig.frame(StormScore.interrupt(t+72,idle,shot));
                test.assertTrue(StormDischarge.aligned(release,shot,p) && StormDischarge.outlet(release,h),
                        "Nominated head cannot release through its actual mouth");
                var far=StormHunt.choose(f,h,distant[h],t,seed,true,true,false);
                test.assertTrue(far!=null && far.discharge() && far.lead()==h
                        && StormHunt.choose(f,h,distant[h],t,seed,true,false,false)==null
                        && StormHunt.choose(f,h,p,t,seed,false,false,true)==null,"Unarmed path acquired a weapon");
                test.assertTrue(StormHunt.choose(f,h,new Vector3d(0,0,2500),t,seed,true,true,true)==null,
                        "Unreachable target was acquired");
            }
            var close=StormHunt.choose(f,1,new Vector3d(-17.5,-469.5,1140.5),t,seed,true,true,true);
            test.assertTrue(close!=null && !close.discharge(),"Urgency lost the only available close action");
        }
        test.succeed();
    }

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
