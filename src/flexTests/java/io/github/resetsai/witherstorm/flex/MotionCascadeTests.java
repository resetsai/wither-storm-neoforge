package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MotionCascadeTests {
    private enum Case { DIRECT, FIXED, MOVING, HOLD, HIT, WALL }

    @GameTest(template="joint",timeoutTicks=1300)
    public static void directCue(GameTestHelper h) { action(h,Case.DIRECT); }
    @GameTest(template="joint",timeoutTicks=1300)
    public static void fixedCue(GameTestHelper h) { action(h,Case.FIXED); }
    @GameTest(template="joint",timeoutTicks=1300)
    public static void movingCue(GameTestHelper h) { action(h,Case.MOVING); }
    @GameTest(template="joint",timeoutTicks=1300)
    public static void gripCue(GameTestHelper h) { action(h,Case.HOLD); }
    @GameTest(template="joint",timeoutTicks=1300)
    public static void hitCue(GameTestHelper h) { action(h,Case.HIT); }
    @GameTest(template="joint",timeoutTicks=1300)
    public static void wallCue(GameTestHelper h) { action(h,Case.WALL); }

    private static double yaw(PoseSample pose,double u) {
        var axis=pose.sample(u).transform(new Vector3d(1,0,0));
        return Math.toDegrees(Math.atan2(-axis.z,axis.x));
    }

    private static int delay(double[] shoulder,double[] wrist) {
        double best=Double.POSITIVE_INFINITY;
        int lag=-1;
        for (int d=0;d<=30;d++) {
            double e=0;
            for (int t=36;t<=140;t++) e+=Math.pow(shoulder[t]-wrist[t+d],2);
            if (e<best) { best=e; lag=d; }
        }
        return lag;
    }

    private static void action(GameTestHelper h,Case mode) {
        new RigFixture(h,182+mode.ordinal(),true) {
            final MotionTests.Trial trial=new MotionTests.Trial();
            final double[] near=new double[180],far=new double[180];
            final boolean cargo=mode==Case.HOLD || mode==Case.HIT;
            final BlockPos wall=anchor.offset(42,-2,-2);
            int t=-1,ready,held,released,hit,retreat,settled,blocked,added,preTick,peakTick;
            double pre,speed,approach,overshoot,rise,start;
            MotionRider rider;
            Lattice previous;
            Motion.Command accepted;
            Vec3 last,home;
            ItemEntity drop;

            @Override boolean sample() {
                var scene=rig.projected();
                var tip=scene.map.project(42.5,.5,3);
                if (t<0) {
                    var cue=mode==Case.DIRECT ? new Motion.Cadence(14,36,0,24) : Motion.Cadence.REACH;
                    rig.begin(trial);
                    trial.motionGoal=goal(0);
                    trial.motion=new Motion(trial.motionGoal,0,true,cue);
                    rider=new MotionRider(scene);
                    previous=scene.map;
                    accepted=trial.motion.accepted();
                    home=last=tip;
                    if (mode==Case.WALL) for (int i=0;i<11;i++) {
                        h.assertTrue(world.isEmptyBlock(wall.above(i))
                                && world.setBlockAndUpdate(wall.above(i),Blocks.STONE.defaultBlockState()),"wall occupied");
                        added++;
                    }
                    t=0;
                    return false;
                }
                rider.advance(scene);
                h.assertTrue(previous.safeTo(scene.map) && previous.withinStep(scene.map,.22),"unsafe pose");
                if (rig.obstacle()!=null) {
                    h.assertTrue(mode==Case.WALL && rig.obstacle().startsWith("地形") && scene.map==previous
                            && accepted==trial.motion.accepted(),"advanced blocked "+rig.obstacle());
                    if (++blocked==24) removeWall();
                    return false;
                }
                previous=scene.map;
                accepted=trial.motion.accepted();
                t++;
                var step=trial.motionStep;
                var v=tip.distanceTo(last);
                last=tip;
                if (t<180) {
                    var q=rig.pose();
                    near[t]=yaw(q,.25)-q.yaw()*.25;
                    far[t]=q.yaw()*.75-yaw(q,.75);
                }
                if (ready==0 && retreat==0) {
                    if (tip.z-home.z>pre) { pre=tip.z-home.z; preTick=t; }
                    if (v>speed) { speed=v; peakTick=t; }
                    if (step.tryGrip()) {
                        ready=t;
                        approach=v;
                        if (cargo) latch(scene);
                    }
                }
                if (drop!=null && released==0) {
                    h.assertTrue(rig.grip.holding() && rig.grip.cargo().id().equals(drop.getUUID()),"lost grip");
                    rise=Math.max(rise,drop.getY()-start);
                    if (mode==Case.HIT && t==held+35) {
                        h.assertTrue(trial.motion.recoil() && !trial.motion.recoil(),"repeat hit");
                        hit=t;
                    }
                    if (step.release()) {
                        rig.grip.release();
                        released=t;
                        h.assertTrue(drop.isAlive() && drop.getItem().getCount()==2 && !drop.isNoGravity(),"bad cargo");
                    }
                }
                if (step.stage()==Motion.Stage.RETURN && retreat==0) retreat=t;
                if (retreat!=0) overshoot=Math.max(overshoot,tip.z-home.z);
                trial.motionGoal=goal(t);
                if (trial.motion.stage()!=Motion.Stage.DONE || ++settled<30) return false;
                int lag=delay(near,far);
                LogUtils.getLogger().info("MOTION_CASCADE mode={} lag={} pre={} preTick={} speed={} peakTick={} "
                        +"approach={} ready={} release={} retreat={} overshoot={} finish={} drift={} carry={} "
                        +"blocked={} rise={} finalYaw={}",mode,lag,pre,preTick,speed,peakTick,approach,ready,released,
                        retreat,overshoot,t-29,rider.drift,rider.speed,blocked,rise,rig.pose().yaw());
                h.assertTrue(pre>.85 && overshoot>.40 && preTick<peakTick && peakTick<ready && ready<retreat
                        && approach<.012 && Math.abs(rig.pose().yaw())<.2,"cue timing "+mode+" "+ready);
                h.assertTrue(rider.drift<.04 && rider.speed<.22,"rider slipped");
                if (mode==Case.DIRECT) h.assertTrue(lag<=3,"direct delay");
                if (mode==Case.FIXED) h.assertTrue(lag>=7 && lag<=18,"wrong wave travel "+lag);
                if (mode==Case.HOLD) h.assertTrue(released==held+97 && rise>.5,"hold timing "+rise);
                if (mode==Case.HIT) h.assertTrue(hit>0 && released==hit+1 && retreat>released,"late recoil");
                if (mode==Case.WALL) h.assertTrue(blocked==24,"wall ignored");
                return true;
            }

            Motion.Target goal(int tick) {
                if (mode!=Case.MOVING) return Motion.seat(22,5);
                double arc=.022*Math.min(tick,170);
                return Motion.seat(12+3*Math.sin(arc),4+2*Math.cos(arc));
            }

            // This test checks reaction and release timing. The vertical drop is a separate test.
            void latch(ProjectedGrid scene) {
                var fork=new GripSeat(new BlockPos(42,0,2),new BlockPos(42,1,1),.5);
                var center=scene.map.project(42.5,1.125,2.125);
                var delta=fork.displacement(scene,AABB.ofSize(center,.25,.25,.25));
                h.assertTrue(delta!=null && delta.length()<.1,"slot blocked");
                var pt=center.add(delta);
                drop=new ItemEntity(world,pt.x,pt.y-.125,pt.z,new ItemStack(Items.COPPER_INGOT,2),0,0,0);
                h.assertTrue(world.addFreshEntity(drop),"drop rejected");
                h.assertTrue(rig.grip.take(world,scene,rig.connectivity(),drop.getUUID()),"wrong target");
                held=t;
                start=drop.getY();
            }

            void removeWall() {
                for (int i=0;i<added;i++) if (world.getBlockState(wall.above(i)).is(Blocks.STONE))
                    world.removeBlock(wall.above(i),false);
                added=0;
            }
            @Override void cleanup() {
                removeWall();
                rig.grip.clear();
                if (drop!=null && drop.isAlive()) drop.discard();
            }
        }.run(1250);
    }
}
