package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class HeadMotionTests {
    private enum Case { CLEAR, OCCLUDED, HURT }

    @GameTest(template="joint",timeoutTicks=1250,batch="motion_head")
    public static void clearShot(GameTestHelper h) { trial(h,Case.CLEAR); }
    @GameTest(template="joint",timeoutTicks=1250,batch="motion_head")
    public static void solidCover(GameTestHelper h) { trial(h,Case.OCCLUDED); }
    @GameTest(template="joint",timeoutTicks=1250,batch="motion_head")
    public static void interruptBeam(GameTestHelper h) { trial(h,Case.HURT); }

    private static double bound(HeadMotion.Pose a,HeadMotion.Pose b) {
        return 9*Math.toRadians(Math.abs(a.yaw()-b.yaw())+Math.abs(a.pitch()-b.pitch())+Math.abs(a.roll()-b.roll())
                +Math.max(Math.abs(a.upper()-b.upper()),Math.abs(a.lower()-b.lower())));
    }

    private static void trial(GameTestHelper h,Case test) {
        new RigFixture(h,230+test.ordinal(),true) {
            final MotionTests.Trial trial=new MotionTests.Trial();
            final HeadMotion controller=new HeadMotion();
            final BlockPos target=anchor.offset(41,12,-5),cover=anchor.offset(20,12,-1);
            boolean installed,shield,reacted;
            int age,shots,first,contact,active,aligned;
            double radius,energy;
            Vec3 previous;

            // First real solid in the measured bore, independently of command angles.
            boolean clear(Vec3 eye,HeadMotion.Pose p) {
                double y=Math.toRadians(p.yaw()),b=Math.toRadians(p.pitch());
                var forward=new Vec3(Math.cos(y)*Math.cos(b),Math.sin(b),-Math.sin(y)*Math.cos(b));
                var end=eye.add(forward.scale(44));
                double best=Double.POSITIVE_INFINITY;
                BlockPos result=null;
                for (var shape : world.getBlockCollisions(null,new AABB(eye,end).inflate(.01))) {
                    var hit=shape.clip(eye,end,BlockPos.ZERO);
                    if (hit==null) continue;
                    double distance=hit.getLocation().distanceToSqr(eye);
                    if (distance<best) {
                        best=distance;
                        result=BlockPos.containing(hit.getLocation().add(forward.scale(.0001)));
                    }
                }
                return target.equals(result);
            }

            @Override boolean sample() {
                // A reference marker above the real assembly, following its measured origin.
                var eye=rig.pose().start().add(0,11.5,0);
                if (!installed) {
                    h.assertTrue(world.isEmptyBlock(target) && world.setBlockAndUpdate(target,Blocks.STONE.defaultBlockState()),
                            "target occupied");
                    installed=true;
                    if (test==Case.OCCLUDED) {
                        h.assertTrue(world.isEmptyBlock(cover) && world.setBlockAndUpdate(cover,Blocks.STONE.defaultBlockState()),
                                "cover occupied");
                        shield=true;
                    }
                    previous=eye;
                    rig.begin(trial);
                    trial.motionGoal=Motion.seat(22,5);
                    trial.motion=new Motion(trial.motionGoal,0,true,Motion.Cadence.REACH);
                    return false;
                }
                h.assertTrue(rig.obstacle()==null && rig.projected().map.safe(),"blocked arm "+rig.obstacle());
                var before=controller.pose();
                var delta=Vec3.atCenterOf(target).subtract(eye);
                double yaw=Math.toDegrees(Math.atan2(-delta.z,delta.x));
                double pitch=Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance()));
                var goal=trial.motionGoal;
                var expected=rig.base().add(goal.x(),goal.y()+.5,goal.z()+3);
                var fork=rig.projected().map.project(42.5,1.125,2.125);
                boolean sight=trial.motionStep.tryGrip() && fork.distanceTo(expected)<.09 && clear(eye,before);
                if (sight) aligned++;
                var stage=trial.motionStep.stage();
                age++;
                if (stage==Motion.Stage.CONTACT && contact==0) contact=age;
                boolean hurt=test==Case.HURT && first!=0 && age==first+3;
                boolean hit=test==Case.CLEAR && first!=0 && age==first+3 && sight;
                var out=controller.step(age,stage,yaw,pitch,sight,false,hurt,hit);
                double step=previous.distanceTo(eye)+bound(before,out);
                radius=Math.max(radius,step);
                h.assertTrue(step<.22,"radius budget "+step);
                previous=eye;
                if (out.fire()) { first=age; shots++; }
                if (out.power()>0) {
                    h.assertTrue(sight && clear(eye,out) && out.phase()==HeadMotion.Phase.FIRE,"bad bore");
                    active++;
                    energy+=out.power();
                }
                var duplicate=controller.step(age,stage,yaw,pitch,sight,out.power()>0,false,false);
                // Replayed active ticks are also marked blocked, and must not emit a second token.
                h.assertTrue(!duplicate.fire() && duplicate.power()==0,"blocked replay");
                reacted|=out.phase()==switch (test) {
                    case CLEAR -> HeadMotion.Phase.HIT;
                    case OCCLUDED -> HeadMotion.Phase.MISS;
                    case HURT -> HeadMotion.Phase.HURT;
                };
                if (trial.motion.stage()!=Motion.Stage.DONE) return false;
                LogUtils.getLogger().info("HEAD_PHYSICAL mode={} contact={} aligned={} fire={} shots={} active={} "
                        +"energy={} reaction={} radius9={}",test,contact,aligned,first,shots,active,energy,reacted,radius);
                int expectedTicks=switch (test) { case CLEAR -> 20; case OCCLUDED -> 0; case HURT -> 3; };
                h.assertTrue(reacted && active==expectedTicks && shots==(shield?0:1)
                        && out.phase()==HeadMotion.Phase.REST,"bad shot "+test+" "+active);
                return true;
            }

            @Override void cleanup() {
                if (installed && world.getBlockState(target).is(Blocks.STONE)) world.removeBlock(target,false);
                if (shield && world.getBlockState(cover).is(Blocks.STONE)) world.removeBlock(cover,false);
            }
        }.run(1200);
    }
}
