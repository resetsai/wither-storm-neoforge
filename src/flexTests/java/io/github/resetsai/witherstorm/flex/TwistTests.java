package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TwistTests {
    private static PoseSample chain(int yaw, int pitch, int twist, int n) {
        var drive = new DriveShape(yaw,pitch,0,0,twist);
        var frames = new ArrayList<Quaterniondc>();
        var q = new Quaterniond();
        for (int i = 0; i < n; i++) frames.add(new Quaterniond(q.mul(drive.relative(i,n))));
        return new PoseSample(new Vec3(2044.5,176.5,83),frames,1);
    }

    // SurfaceMotion needs a Y component of at least .7 on both triangles of the walking surface.
    private static double floor(Lattice map, int end) {
        double min = 1;
        for (int x = 2; x < end; x++) for (int z = 2; z < 4; z++) {
            var a = map.project(x,1,z);
            var b = map.project(x+1,1,z).subtract(a);
            var c = map.project(x+1,1,z+1).subtract(a);
            var d = map.project(x,1,z+1).subtract(a);
            min = Math.min(min,Math.min(c.cross(b).normalize().y,d.cross(c).normalize().y));
        }
        return min;
    }

    @GameTest(template = "joint")
    public static void twistLimits(GameTestHelper h) {
        double low = 1, reserve = 1, unsafe = 1;
        for (int n : new int[]{5,9}) for (int yaw : new int[]{-32,0,32}) for (int pitch : new int[]{-12,0,12})
            for (int twist : new int[]{-36,36}) {
                var sample = chain(yaw,pitch,twist,n);
                var plain = chain(yaw,pitch,0,n);
                for (int i = 0; i < n; i++) {
                    var before = plain.controls().get(i).transform(new Vector3d(1,0,0));
                    var after = sample.controls().get(i).transform(new Vector3d(1,0,0));
                    h.assertTrue(before.distance(after) < 1e-8,"Roll altered the target tangent");
                }
                var map = Lattice.workshop(sample,true);
                h.assertTrue(map.safe() && map.minDet() > 0 && Math.abs(sample.twist()-twist) < 1e-8,
                        "Unsafe twist endpoint");
                low = Math.min(low,floor(map,44));
                reserve = Math.min(reserve,floor(map,48));
                var steeper = Lattice.workshop(chain(yaw,pitch,twist > 0 ? 41 : -41,n),true);
                unsafe = Math.min(unsafe,floor(steeper,48));
            }
        h.assertTrue(low > .78 && reserve > .74 && unsafe < .7,"Walking margin changed");
        h.assertTrue(!Lattice.workshop(chain(0,0,180,9),true).safe(),"Over-budget inversion accepted");
        LogUtils.getLogger().info("FLEX_TWIST_LIMITS roll=36 yaw=32 pitch=12 minNormal={} reserve={} at41={}",
                low,reserve,unsafe);
        h.succeed();
    }

    private static void denied(GameTestHelper h, FlexRig rig, String action, int n) {
        try {
            rig.setTarget(action,n);
        } catch (IllegalStateException expected) { return; }
        h.fail("Unexpected drive command "+action+" "+n);
    }

    @GameTest(template = "joint",timeoutTicks = 300)
    public static void twistArmOnly(GameTestHelper h) {
        new RigFixture(h,106) {
            @Override boolean sample() {
                denied(h,rig,"twist",1);
                h.assertTrue(rig.controlCount() == 3 && rig.pose().straight(),"Short rig changed");
                return true;
            }
        }.run(250);
    }

    // An upright 0.6 x 1.8 player should fit between the two inclined walls at every cross-section.
    private static void clearance(GameTestHelper h, FlexRig rig) {
        var map = rig.projected().map;
        var motion = new SurfaceMotion(rig.projected());
        for (int x = 2; x <= 43; x++) {
            double tilt = rig.pose().sample((x+.5)/44).transform(new Vector3d(0,0,1)).y;
            var p = map.project(x+.5,1,3-1.2*tilt);
            var box = new AABB(p.x-.3,p.y,p.z-.3,p.x+.3,p.y+1.8,p.z+.3);
            var support = motion.support(box,.01,.58);
            h.assertTrue(support != null && support.cell().getY() == 0
                    && !motion.intersects(box.move(0,support.point().y-p.y,0).deflate(.001)),
                    "Blocked walk at "+x+" tilt "+tilt+" "+support);
        }
    }

    @GameTest(template = "joint",timeoutTicks = 1020)
    public static void twistInFlight(GameTestHelper h) {
        new RigFixture(h,105,true) {
            final BlockPos bearing = new BlockPos(43,0,2);
            final BlockPos tail = origin.offset(bearing);
            final BlockPos chestPos = origin.offset(8,1,4);
            final Vec3 goal = Vec3.atLowerCornerOf(anchor.offset(5,2,-3));
            int tick;
            Lattice prior;
            BlockState left, right;
            Vec3 frozen;
            Container chest;
            double positive, negative, residual;

            @Override boolean sample() {
                int t = ++tick;
                var pose = rig.pose();
                var map = rig.projected().map;
                h.assertTrue(map.safe() && map.minDet() > 0 && (prior == null ||
                        prior.withinStep(map,.2200001) && prior.safeTo(map)), "Unsafe motion at "+t);
                prior = map;
                boolean stopped = t > 380 && t <= 400;
                h.assertTrue(stopped ? "承重断开".equals(rig.obstacle()) : rig.obstacle() == null,
                        "Unexpected stop at "+t+" "+rig.status());
                if (pose.stretch() > 1.000001) {
                    // A real, settling solver has sub-degree noise. The existing straightness test
                    // bounds every control relative to the root, while the commanded roll must be zero.
                    residual = Math.max(residual,Math.abs(pose.twist()));
                    h.assertTrue(pose.straight() && rig.save(new CompoundTag(),world.registryAccess()).getDouble("Roll") == 0,
                            "Rolling while stretched at "+t+" "+rig.status()+" roll="+pose.twist());
                }
                if (t == 1) {
                    var old = rig.save(new CompoundTag(),world.registryAccess());
                    var read = FlexRig.read(old,world.registryAccess());
                    h.assertTrue(!old.contains("Twist") && !old.contains("Roll")
                            && !read.save(new CompoundTag(),world.registryAccess()).contains("Twist"),"Legacy pose changed");
                    denied(h,rig,"twist",-37);
                    denied(h,rig,"twist",180);
                    rig.setTarget("wave",8);
                    denied(h,rig,"twist",12);
                    rig.setTarget("sway",8);
                    denied(h,rig,"twist",12);
                    rig.setTarget("pitch",13);
                    rig.setTarget("sway",0);
                    denied(h,rig,"twist",12);
                    rig.setTarget("extend",8);
                }
                if (t == 50) {
                    h.assertTrue(pose.stretch() > 1.07,"Missing pre-stretch");
                    rig.setTarget("twist",36);
                    denied(h,rig,"wave",6);
                    denied(h,rig,"sway",2);
                    denied(h,rig,"bend",-33);
                    denied(h,rig,"pitch",13);
                }
                if (t == 94) rig.travel(new BlockPos(5,2,-3));
                if (t == 130) {
                    var tag = rig.save(new CompoundTag(),world.registryAccess());
                    h.assertTrue(tag.getInt("Twist") == 36 && pose.twist() > 5 && pose.twist() < 30
                            && rig.base().distanceTo(goal) > 1,"Missing mid-flight state "+rig.status());
                    var broken = tag.copy();
                    broken.putDouble("Roll",Double.NaN);
                    try {
                        FlexRig.read(broken,world.registryAccess());
                        h.fail("Malformed twist accepted");
                    } catch (IllegalArgumentException expected) { }
                    rig.release();
                    rig = FlexRig.read(tag,world.registryAccess());
                    h.assertTrue(rig.goal().equals(goal),"Lost travel goal");
                }
                if (t == 230) {
                    h.assertTrue(Math.abs(pose.twist()-36) < 1 && rig.controlCount() == 5 && rig.base().distanceTo(goal) < 1,
                            "Missing positive roll or travel "+rig.status());
                    rig.setTarget("bend",32);
                    rig.setTarget("pitch",12);
                    var lever = origin.offset(3,1,1);
                    grid.setBlockAndUpdate(lever,grid.getBlockState(lever).setValue(LeverBlock.POWERED,true));
                    chest = (Container) grid.getBlockEntity(chestPos);
                    ((Container) grid.getBlockEntity(origin.offset(3,1,4))).setItem(0,new ItemStack(Items.DIAMOND,2));
                }
                if (t == 350) {
                    positive = pose.twist();
                    h.assertTrue(rig.base().equals(goal) && Math.abs(positive-36) < 1 && Math.abs(pose.yaw()-32) < 1
                            && floor(map,44) > .76,"Missing combined bend "+rig.status());
                    var near = map.project(3,2,4).subtract(map.project(3,1,4));
                    var far = map.project(8,2,4).subtract(map.project(8,1,4));
                    h.assertTrue(far.z-near.z > .04 && grid.getBlockEntity(chestPos) == chest
                            && chest.countItem(Items.DIAMOND) == 2 && grid.getBlockState(origin.offset(8,1,1))
                            .getValue(RedstoneLampBlock.LIT),"Machine changed or stayed rigid");
                    clearance(h,rig);
                    rig.setTarget("twist",-36);
                }
                if (t == 380) {
                    frozen = map.project(44,1,4);
                    left = grid.getBlockState(tail);
                    right = grid.getBlockState(tail.south());
                    grid.removeBlock(tail,false);
                    grid.removeBlock(tail.south(),false);
                }
                if (stopped) {
                    h.assertTrue(rig.controlCount() == 0 && rig.projected().cells.getBlockState(bearing).isAir()
                            && map.project(44,1,4).distanceTo(frozen) < 1e-7,"Tail breach ignored");
                    if (t == 390) {
                        rig.sleep();
                        h.assertTrue(!rig.ownsResources(),"Motor lease leaked");
                        rig.resume();
                    }
                    if (t == 400) {
                        grid.setBlockAndUpdate(tail,left);
                        grid.setBlockAndUpdate(tail.south(),right);
                    }
                }
                if (t == 600) {
                    negative = pose.twist();
                    h.assertTrue(Math.abs(negative+36) < 1 && rig.controlCount() == 5 && floor(map,44) > .76
                            && ((Container) grid.getBlockEntity(chestPos)).countItem(Items.DIAMOND) == 2,
                            "Negative roll or machine recovery failed "+rig.status());
                    clearance(h,rig);
                    rig.setTarget("extend",4);
                }
                if (t <= 600) return false;
                boolean returned = pose.straight() && Math.abs(pose.stretch()-1.04) < 1e-6 && rig.controlCount() == 3;
                if (t < 900 && !returned) return false;
                h.assertTrue(returned,"Failed to unroll before stretching "+rig.status());
                LogUtils.getLogger().info("FLEX_TWIST ticks={} positive={} negative={} residual={} reload=true breach=true chest=2",
                        tick,positive,negative,residual);
                return true;
            }
        }.run(960);
    }
}
