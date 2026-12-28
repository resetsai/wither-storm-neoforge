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

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MotionTests {
    /** Baseline commands and manual test targets belong only to the fixture. */
    static final class Trial implements ArmAction {
        Motion motion;
        Motion.Target motionGoal;
        double motionLift;
        Motion.Step motionStep;
        DriveShape motionReference;

        @Override public DriveShape propose(FlexRig rig,net.minecraft.server.level.ServerLevel world,ProjectedGrid scene) {
            if (motionReference != null) return motionReference;
            motionStep = motion.propose(motionGoal,motionLift,rig.grip.holding(),ArmAction.measured(rig,scene));
            return ArmAction.drive(motionStep.command());
        }

        @Override public void resolve(boolean accepted) {
            if (motion != null) motion.resolve(accepted);
        }
    }

    private static Vec3 worldPoint(Vec3 base,Motion.Target target) {
        return base.add(target.x(),.5+target.y(),3+target.z());
    }

    @GameTest(template="joint",timeoutTicks=1250)
    public static void motionHold(GameTestHelper h) {
        new RigFixture(h,171,true) {
            final Trial trial = new Trial();
            ItemEntity drop;
            int age,wait,latched,released,finished,freeFall;
            double error,force,rise,high,peak,jerk;
            Lattice previous;
            Vec3 last,velocity=Vec3.ZERO,accel=Vec3.ZERO;

            @Override boolean sample() {
                if (++age==1) {
                    rig.begin(trial);
                    trial.motionGoal = Motion.seat(22,5);
                    trial.motion = new Motion(trial.motionGoal,0);
                    return false;
                }
                var surface = rig.projected();
                var map = surface.map;
                var step = trial.motionStep;
                h.assertTrue(rig.obstacle()==null && rig.controlCount()==9,"bad physical state "+age+" "+rig.obstacle());
                var center = map.project(42.5,.5,3);
                if (previous!=null) {
                    h.assertTrue(previous.safeTo(map) && previous.withinStep(map,.22),"unsafe step");
                    var v = center.subtract(last);
                    var a = v.subtract(velocity);
                    peak = Math.max(peak,v.length());
                    if (age>30) jerk = Math.max(jerk,a.subtract(accel).length());
                    velocity = v;
                    accel = a;
                }
                previous = map;
                last = center;
                if (step.tryGrip() && drop==null && ++wait>15) {
                    // A test-only vertical drop aimed at the measured fork. No correction after spawning.
                    // Expose the fixture to the movement hook only during synchronous vanilla ticks.
                    var expected = worldPoint(rig.base(),trial.motionGoal);
                    var seat = new GripSeat(new BlockPos(42,0,2),new BlockPos(42,1,1),.5);
                    var delta = seat.displacement(surface,AABB.ofSize(expected,.25,.25,.25));
                    h.assertTrue(delta!=null && delta.length()<.09,"target miss "+delta);
                    error = delta.length();
                    var chute = expected.add(delta);
                    drop = new ItemEntity(world,chute.x,chute.y-.125+.70,chute.z+.0005,
                            new ItemStack(Items.DIAMOND,2),0,0,0);
                    h.assertTrue(world.addFreshEntity(drop),"drop rejected");
                    h.assertTrue(FlexRig.find(world)==null,"unexpected registered rig");
                    h.assertTrue(!rig.grip.take(world,surface,rig.connectivity()),"caught at range");
                    try {
                        world.getDataStorage().set("witherstorm_flex",rig);
                        while (freeFall<10 && !rig.grip.holding()) {
                            drop.tick();
                            freeFall++;
                            if (freeFall==1 || freeFall==6)
                                LogUtils.getLogger().info("MOTION_TOSS step={} displacement={} grounded={}",freeFall,
                                        seat.displacement(surface,drop.getBoundingBox()),drop.onGround());
                            rig.grip.take(world,surface,rig.connectivity());
                        }
                    } finally {
                        world.getDataStorage().set("witherstorm_flex",null);
                    }
                    var residual = seat.displacement(surface,drop.getBoundingBox());
                    h.assertTrue(freeFall>=4 && rig.grip.holding(),"toss missed fork "+residual+" "+drop.onGround());
                    latched = age;
                    rise = drop.getY();
                }
                if (latched!=0 && released==0) {
                    h.assertTrue(rig.grip.holding() && rig.grip.cargo().id().equals(drop.getUUID()),"lost grip "+rig.grip.status());
                    force = Math.max(force,rig.grip.load());
                    high = Math.max(high,drop.getY()-rise);
                    if (step.release()) {
                        rig.grip.release();
                        released = age;
                        h.assertTrue(drop.isAlive() && drop.getItem().getCount()==2 && !drop.isNoGravity(),"bad cargo");
                    }
                }
                if (trial.motion.stage()!=Motion.Stage.DONE || ++finished<32) return false;
                h.assertTrue(latched>0 && released>latched+90 && high>.45 && !rig.grip.holding()
                        && Math.abs(rig.pose().yaw())<.2,"reach failed "+trial.motion.accepted()+" "+latched+"/"+released+" delta="+high);
                LogUtils.getLogger().info("MOTION_HOLD ticks={} freeFall={} grip={} release={} error={} lift={} force={} "
                        +"speed={} jerk={} finalYaw={}",age,freeFall,latched,released,error,high,force,peak,jerk,rig.pose().yaw());
                return true;
            }

            @Override void cleanup() {
                rig.grip.clear();
                if (drop!=null && drop.isAlive()) drop.discard();
            }
        }.run(1190);
    }

    @GameTest(template="joint",timeoutTicks=1400)
    public static void motionGround(GameTestHelper h) {
        new RigFixture(h,172,true) {
            final Trial trial = new Trial();
            final BlockPos sill = anchor.offset(42,-1,-2);
            boolean placed;
            int added;
            int age,clear,stopped;
            double rise,margin=99;
            Lattice old;
            Motion.Command accepted;

            @Override boolean sample() {
                age++;
                if (age==1) {
                    rig.begin(trial);
                    h.assertTrue(world.isEmptyBlock(sill) && world.setBlockAndUpdate(sill,Blocks.STONE.defaultBlockState()),
                            "test terrain occupied");
                    placed = true;
                    trial.motionGoal = Motion.seat(26,-.75);
                    trial.motion = new Motion(trial.motionGoal,0);
                }
                var scene = rig.projected();
                if (old!=null) h.assertTrue(old.safeTo(scene.map) && old.withinStep(scene.map,.22),"bad terrain motion");
                if (age<270) {
                    h.assertTrue(rig.obstacle()==null,"failed to anticipate low sill "+age+" "+rig.obstacle()+" "+trial.motionLift+" "+trial.motion.accepted());
                    trial.motionLift = MotionGround.lift(world,scene,worldPoint(rig.base(),trial.motionGoal));
                    rise = Math.max(rise,trial.motionLift);
                    for (var part : scene.parts) {
                        var b = part.bounds();
                        if (b.maxZ>sill.getZ() && b.minZ<sill.getZ()+1 && b.maxX>sill.getX() && b.minX<sill.getX()+1) {
                            clear++;
                            margin = Math.min(margin,b.minY-sill.getY()-1);
                        }
                    }
                } else if (age==270) {
                    h.assertTrue(rise>.5 && clear>0 && margin>.01 && trial.motionLift==0 && rig.pose().yaw()>24,
                            "no clearance proof "+rise+" "+clear+" "+margin+" "+trial.motionLift+" "+rig.pose().yaw());
                    // Remove the sill. Only the tall wall can trigger this sweep.
                    world.removeBlock(sill,false);
                    for (int i=1;i<=8;i++) {
                        h.assertTrue(world.isEmptyBlock(sill.above(i)),"test wall occupied");
                        world.setBlockAndUpdate(sill.above(i),Blocks.STONE.defaultBlockState());
                        added = i;
                    }
                    trial.motionGoal = Motion.seat(-14,0);
                } else if (rig.obstacle()!=null) {
                    h.assertTrue(rig.obstacle().startsWith("地形") && old==scene.map
                            && trial.motion.accepted()==accepted,"blocked frame advanced "+rig.obstacle());
                    if (++stopped==20) removeWall();
                }
                if (age>=270) trial.motionLift = MotionGround.lift(world,scene,worldPoint(rig.base(),trial.motionGoal));
                old = scene.map;
                accepted = trial.motion.accepted();
                if (age<495) return false;
                h.assertTrue(stopped==20 && rig.obstacle()==null && rig.pose().yaw() < -10,"wall recovery "+stopped+" "+rig.pose().yaw());
                LogUtils.getLogger().info("MOTION_GROUND lift={} crossings={} minimumGap={} stopped={} yaw={}",
                        rise,clear,margin,stopped,rig.pose().yaw());
                return true;
            }
            void removeWall() {
                for (int i=0;i<=added;i++) if (world.getBlockState(sill.above(i)).is(Blocks.STONE))
                    world.removeBlock(sill.above(i),false);
                placed = false;
            }
            @Override void cleanup() { if (placed) removeWall(); }
        }.run(1350);
    }

    @GameTest(template="joint",timeoutTicks=1100)
    public static void motionBaseline(GameTestHelper h) {
        reversal(h,173,"clamp");
    }

    @GameTest(template="joint",timeoutTicks=1100)
    public static void motionFiltered(GameTestHelper h) {
        reversal(h,174,"filtered");
    }

    @GameTest(template="joint",timeoutTicks=1100)
    public static void motionMatched(GameTestHelper h) {
        reversal(h,175,"matched");
    }

    private static void reversal(GameTestHelper h,int index,String mode) {
        new RigFixture(h,index,true) {
            final Trial trial = new Trial();
            Vec3 last,velocity=Vec3.ZERO,accel=Vec3.ZERO;
            int age;
            double top,peak,jerk,energy,yaw,pitch,warmJerk,warmEnergy;

            @Override boolean sample() {
                var point=rig.projected().map.project(42.5,.5,3);
                h.assertTrue(rig.obstacle()==null,"blocked "+rig.obstacle());
                if (age>0) {
                    var v=point.subtract(last);
                    var a=v.subtract(velocity);
                    var j=a.subtract(accel);
                    top=Math.max(top,v.length());
                    peak=Math.max(peak,a.length());
                    jerk=Math.max(jerk,j.length());
                    energy+=j.lengthSqr();
                    if (age>40) {
                        warmJerk=Math.max(warmJerk,j.length());
                        warmEnergy+=j.lengthSqr();
                    }
                    velocity=v;
                    accel=a;
                }
                last=point;
                if (++age>360) {
                    LogUtils.getLogger().info("MOTION_PHYSICAL mode={} peakVelocity={} peakAccel={} peakJerk={} energy={} "
                            +"warmJerk={} warmEnergy={} yaw={}",mode,top,peak,jerk,energy,warmJerk,warmEnergy,rig.pose().yaw());
                    h.assertTrue(Math.abs(rig.pose().yaw()-18)<.5 && top<=.221,"target lost");
                    if (mode.equals("filtered"))
                        h.assertTrue(peak<.05 && jerk<.04 && energy<.02,"excessive impulse");
                    return true;
                }
                if (age==1 && !mode.equals("clamp")) rig.begin(trial);
                if (age==1 || age==60 || age==136 || mode.equals("matched")) {
                    int y=age<60 ? 27 : age<136 ? -21 : 18;
                    int p=age<60 ? 8 : age<136 ? -7 : 5;
                    if (mode.equals("matched")) {
                        yaw+=Math.clamp(y-yaw,-.25,.25);
                        pitch+=Math.clamp(p-pitch,-.16,.16);
                        trial.motionReference=new DriveShape(yaw,pitch,0,0);
                    } else if (mode.equals("filtered")) {
                        trial.motionGoal=Motion.seat(y,p);
                        if (trial.motion==null) trial.motion=new Motion(trial.motionGoal,0);
                    } else {
                        rig.setTarget("bend",y);
                        rig.setTarget("pitch",p);
                    }
                }
                return false;
            }
        }.run(1030);
    }
}
