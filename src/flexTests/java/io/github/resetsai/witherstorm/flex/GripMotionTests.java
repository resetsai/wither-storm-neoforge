package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class GripMotionTests {
    @GameTest(template = "joint", timeoutTicks = 460)
    public static void gripLift(GameTestHelper h) {
        new RigFixture(h, 45, true) {
            ItemEntity drop;
            Vec3 start, last;
            int samples;
            double peak;

            private void seed() {
                var scene = rig.projected();
                var point = scene.map.project(42.5, 1, 3.875);
                var contact = new GripSeat(new BlockPos(42, 0, 3), new BlockPos(42, 1, 4), .5);
                drop = new ItemEntity(world, point.x, point.y, point.z, new ItemStack(Items.EMERALD, 5), 0, 0, 0);
                var correction = contact.displacement(scene, drop.getBoundingBox());
                h.assertTrue(correction != null, "failed to seat test item");
                start = last = point.add(correction);
                drop.setPos(start);
                h.assertTrue(world.addFreshEntity(drop), "item insertion failed");
                rig.grip.take(rig, world);
            }

            @Override boolean sample() {
                if (++samples == 1) {
                    seed();
                    rig.setTarget("pitch", 12);
                    return false;
                }
                h.assertTrue(rig.grip.holding(), "lost item at tick " + samples + " " + rig.grip.status() + " " + rig.obstacle());
                h.assertTrue(world.getEntity(drop.getUUID()) == drop && drop.getItem().getCount() == 5
                        && !drop.isNoGravity(), "lost identity, quantity or gravity");
                var v = drop.position().subtract(last);
                last = drop.position();
                peak = Math.max(peak, rig.grip.load());
                double lift = last.y - start.y;
                h.assertTrue(samples < 100, "never achieved lift");
                if (lift < .7 || v.y < .025) return false;
                rig.grip.release();
                h.assertTrue(!rig.grip.holding() && v.distanceTo(drop.getDeltaMovement()) < 1e-7, "wrong release velocity");
                LogUtils.getLogger().info("FLEX_GRIP_LIFT ticks={} rise={} velocity={} peakLoad={} count=5", samples, lift, v, peak);
                // Re-clamp this same item without advancing time, then exercise the lifecycle release.
                rig.grip.take(rig, world);
                var saved = rig.save(new CompoundTag(), world.registryAccess());
                rig.sleep();
                var restored = FlexRig.read(saved, world.registryAccess());
                h.assertTrue(!rig.grip.holding() && !restored.grip.holding() && restored.arm()
                        && !drop.isNoGravity() && drop.getItem().getCount() == 5,
                        "sleep retained constraint or lost item");
                return true;
            }

            @Override void cleanup() {
                if (drop != null) drop.discard();
            }
        }.run(440);
    }
}
