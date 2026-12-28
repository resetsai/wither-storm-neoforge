package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TravelTests {
    @GameTest(template = "grid")
    public static void travelBounds(GameTestHelper h) {
        var anchor = new BlockPos(-400,130,320);
        var plan = new TravelPlan(anchor);
        plan.read(new CompoundTag());
        var start = Vec3.atLowerCornerOf(anchor);
        h.assertTrue(plan.base().equals(start) && plan.goal().equals(start),"Legacy base moved");
        plan.travel(new BlockPos(32,0,0),null);
        for (int i = 0; i < 50; i++) plan.accept(plan.preview(start));
        h.assertTrue(plan.base().distanceTo(start) > .10 && plan.base().distanceTo(start) <= .20,
                "Unbounded motor lead");
        plan.travel(new BlockPos(-1,0,0),null);
        h.assertTrue(plan.preview(start).x < plan.base().x,"Blocked retreat");
        for (var delta : new BlockPos[]{BlockPos.ZERO,new BlockPos(32,0,1),new BlockPos(-33,0,0)}) {
            boolean rejected = false;
            try { plan.travel(delta,null); } catch (IllegalStateException expected) { rejected = true; }
            h.assertTrue(rejected,"Invalid travel accepted "+delta);
        }
        var tag = new CompoundTag();
        plan.save(tag);
        var read = new TravelPlan(BlockPos.of(tag.getLong("Anchor")));
        read.read(tag);
        h.assertTrue(plan.base().equals(read.base()) && plan.goal().equals(read.goal()),"Fractional travel lost");
        for (var value : new double[]{Double.NaN, Double.POSITIVE_INFINITY, 5240}) {
            var broken = tag.copy();
            broken.getCompound("Travel").putDouble("GoalY",value);
            boolean denied = false;
            try { read.read(broken); } catch (IllegalArgumentException expected) { denied = true; }
            h.assertTrue(denied,"Malformed travel accepted");
        }
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 780)
    public static void movingWorkshop(GameTestHelper h) {
        new RigFixture(h,101,true) {
            final BlockPos end = anchor.offset(16,3,4);
            final BlockPos obstacle = end.offset(-3,1,2);
            int tick, arrived, held, halted;
            Container chest;
            Lattice last;
            Vec3 stopped;
            double peak;
            @Override boolean sample() {
                int t = ++tick;
                var pose = rig.pose();
                var map = rig.projected().map;
                if (last != null) {
                    h.assertTrue(last.withinStep(map,.2200001),"Unsafe motion after restore or obstacle at "+t);
                    peak = Math.max(peak,last.project(44,0,3).distanceTo(map.project(44,0,3)));
                }
                last = map;
                var box = origin.offset(8,1,4);
                if (t == 1) {
                    chest = (Container) grid.getBlockEntity(box);
                    chest.setItem(0,new ItemStack(Items.DIAMOND,5));
                    rig.setTarget("bend",55);
                    rig.travel(end.subtract(anchor));
                }
                h.assertTrue(rig.origin().equals(origin) && grid.getBlockEntity(box) == chest
                        && chest.countItem(Items.DIAMOND) == 5 && map.safe(),"Moved, duplicated or lost inventory");
                if (t == 96) {
                    h.assertTrue(rig.base().x > anchor.getX()+3 && rig.base().x < end.getX()-3,"No partial travel");
                    var before = rig.base();
                    var tag = rig.save(new CompoundTag(), world.registryAccess());
                    rig.release();
                    rig = FlexRig.read(tag,world.registryAccess());
                    h.assertTrue(rig.base().equals(before) && rig.goal().equals(Vec3.atLowerCornerOf(end)),
                            "Route changed on reload");
                }
                if (arrived == 0 && t >= 210 && rig.base().equals(rig.goal())
                        && pose.start().distanceTo(Vec3.atLowerCornerOf(end).add(0,.5,3)) < .03) {
                    arrived = t;
                    h.assertTrue(rig.anchor().equals(end) && pose.start().distanceTo(Vec3.atLowerCornerOf(end).add(0,.5,3)) < .03
                            && Math.abs(pose.yaw()-55) < 1,"Three-axis travel or bend failed "+rig.status());
                    h.assertTrue(world.isEmptyBlock(obstacle),"Obstacle fixture occupied");
                    world.setBlockAndUpdate(obstacle,Blocks.OBSIDIAN.defaultBlockState());
                    rig.travel(new BlockPos(-6,0,0));
                }
                h.assertTrue(arrived != 0 || t < 470,"No arrival "+rig.status());
                if (arrived == 0) return false;
                int elapsed = t - arrived;
                if (elapsed > 0 && elapsed < 140 && rig.obstacle() != null) {
                    h.assertTrue(rig.obstacle().startsWith("地形"),"Wrong sweep rejection "+rig.status());
                    if (held++ == 0) stopped = rig.base();
                    h.assertTrue(stopped.equals(rig.base()) && pose.start().x >= end.getX()-2.05,
                            "Position advanced through terrain");
                }
                if (elapsed == 140) {
                    h.assertTrue(held > 45 && world.getBlockState(obstacle).is(Blocks.OBSIDIAN),"Obstacle ignored");
                    rig.travel(new BlockPos(6,0,0));
                }
                if (elapsed == 178) {
                    halted = t;
                    h.assertTrue(rig.base().x > stopped.x+1 && rig.obstacle() == null,"Retreat failed "+rig.status());
                    rig.halt();
                    stopped = rig.base();
                    world.removeBlock(obstacle,false);
                }
                if (halted == 0 || t < halted + 40) return false;
                h.assertTrue(rig.base().equals(stopped) && rig.goal().equals(stopped)
                        && pose.start().distanceTo(stopped.add(0,.5,3)) < .03,"Halt did not settle");
                LogUtils.getLogger().info("FLEX_TRAVEL delta=16,3,4 yaw={} reload=true arrived={} held={} halt={} peak={} chest=5",
                        pose.yaw(),arrived,held,stopped,peak);
                return true;
            }

            @Override void cleanup() {
                if (world.getBlockState(obstacle).is(Blocks.OBSIDIAN)) world.removeBlock(obstacle,false);
            }
        }.run(730);
    }
}
