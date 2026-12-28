package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class GrowthTests {
    private static List<BlockPos> slice(BlockPos origin, int index) {
        return BlockPos.betweenClosedStream(origin.east(index), origin.offset(index, 3, 3))
                .map(BlockPos::immutable).toList();
    }

    @GameTest(template = "joint")
    public static void growWhileMoving(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(4, 15, 8));
        var blocks = new ArrayList<BlockPos>();
        for (int i = 0; i < 18; i++) blocks.addAll(slice(root, i));
        for (var pos : blocks) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        var body = MotionTests.assemble(level, root, blocks);
        var origin = body.getPlot().getCenterBlock();
        var start = body.logicalPose().transformPosition(Vec3.atCenterOf(origin));
        var handle = RigidBodyHandle.of(body);
        h.assertTrue(handle != null && handle.isValid(), "No physical body");
        handle.addLinearAndAngularVelocity(new Vector3d(1, 0, 0), new Vector3d(0, 0.1, 0));
        double mass = body.getMassTracker().getMass();
        h.assertTrue(mass > 0, "Empty initial body");
        for (int i = 18; i < 27; i++) {
            var next = slice(origin, i);
            h.runAfterDelay(2 + (i - 18) * 2, () -> {
                for (var pos : next) {
                    h.assertTrue(level.isEmptyBlock(pos), "Growth target occupied");
                    h.assertTrue(level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState()), "Growth failed");
                }
            });
        }
        h.runAfterDelay(22, () -> {
            double ratio = body.getMassTracker().getMass() / mass;
            double distance = body.logicalPose().transformPosition(Vec3.atCenterOf(origin)).distanceTo(start);
            h.assertTrue(distance > 1, "Stationary growth");
            h.assertTrue(Math.abs(ratio - 1.5) < 0.001, "Unexpected mass ratio: " + ratio);
            for (int i = 0; i < 27; i++) {
                for (var pos : slice(origin, i)) {
                    h.assertTrue(level.getBlockState(pos).is(Blocks.STONE), "Missing block " + pos);
                }
            }
            LogUtils.getLogger().info("GROWTH_OK 288 -> 432, mass ratio={}, displacement={}", ratio, distance);
            MotionTests.release(body);
            h.succeed();
        });
    }
}
