package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import java.util.ArrayList;
import java.util.EnumSet;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class JointTests {
    private static Vector3d midpoint(BlockPos origin, double along) {
        return new Vector3d(origin.getX() + along, origin.getY() + 2, origin.getZ() + 2);
    }

    private static Vector3d face(ServerSubLevel body, double along) {
        return body.logicalPose().transformPosition(midpoint(body.getPlot().getCenterBlock(), along));
    }

    private static Vector3d forward(ServerSubLevel body) {
        return face(body, 3).sub(face(body, 0)).normalize();
    }

    @GameTest(template = "joint", timeoutTicks = 240)
    public static void bendAndExtend(GameTestHelper h) {
        var level = h.getLevel();
        var pipeline = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
        h.assertTrue(level.getServer() instanceof net.minecraft.gametest.framework.GameTestServer, "Dedicated GameTest only");
        // GameTest defaults to random world coordinates up to +/-15 million.
        // Use a reproducible near-origin fixture and release only the tickets added here.
        var root = new BlockPos(40, 100, 40);
        var loaded = new ArrayList<ChunkPos>();
        for (int x = 2; x <= 4; x++) {
            for (int z = 1; z <= 3; z++) {
                if (level.setChunkForced(x, z, true)) loaded.add(new ChunkPos(x, z));
            }
        }
        var bodies = new ServerSubLevel[6];
        var joints = new GenericConstraintHandle[5];
        for (int i = 0; i < bodies.length; i++) {
            var origin = root.east(3 * i);
            var positions = new ArrayList<BlockPos>();
            for (int x=0; x<3; x++) for (int y=0; y<4; y++) for (int z=0; z<4; z++) {
                var pos = origin.offset(x, y, z);
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                positions.add(pos);
            }
            bodies[i] = MotionTests.assemble(level, origin, positions);
        }
        var anchor = pipeline.addConstraint(null, bodies[0], new FixedConstraintConfiguration(
            midpoint(root, 0), midpoint(bodies[0].getPlot().getCenterBlock(), 0), new Quaterniond()));
        for (int i = 0; i < joints.length; i++) {
            var config = new GenericConstraintConfiguration(
                midpoint(bodies[i].getPlot().getCenterBlock(), 3),
                midpoint(bodies[i+1].getPlot().getCenterBlock(), 0),
                new Quaterniond(), new Quaterniond(), EnumSet.of(LINEAR_Y, LINEAR_Z, ANGULAR_X, ANGULAR_Z));
            var joint = pipeline.addConstraint(bodies[i], bodies[i+1], config);
            joints[i] = joint;
            // Adjacent segments touch at rest. The joint drives their separation.
            joint.setContactsEnabled(false);
            joint.setLimit(LINEAR_X, 0, 2);
            joint.setLimit(ANGULAR_Y, -0.4, 0.4);
            joint.setMotor(LINEAR_X, 1.8, 2500, 100, false, 0);
            joint.setMotor(ANGULAR_Y, 0, 2500, 100, false, 0);
        }
        // Extend first, then ease into a total bend of 5 x 18 degrees.
        for (int step = 1; step <= 50; step++) {
            double t = step / 50.0;
            double target = Math.toRadians(18) * t * t * (3 - 2 * t);
            h.runAfterDelay(30 + step, () -> {
                for (var joint : joints) joint.setMotor(ANGULAR_Y, target, 15000, 6000, false, 0);
            });
        }
        for (int tick : new int[]{10, 30, 60, 80, 100, 120, 150, 180, 200}) {
            h.runAfterDelay(tick, () -> {
                // This length includes the five open gaps. No blocks are added by the motors.
                double length = 18;
                double maxError = 0;
                for (int i = 0; i < joints.length; i++) {
                    var first = bodies[i];
                    var next = bodies[i + 1];
                    length += face(first, 3).distance(face(next, 0));
                    double bend = Math.toDegrees(forward(first).angle(forward(next)));
                    maxError = Math.max(maxError, Math.abs(18 - bend));
                }
                double turn = Math.toDegrees(forward(bodies[0]).angle(forward(bodies[5])));
                double drift = face(bodies[0], 0).distance(midpoint(root, 0));
                LogUtils.getLogger().info("JOINT tick={} length={} turn={} maxError={} drift={}",
                        tick, length, turn, maxError, drift);
                if (tick != 200) return;

                for (var joint : joints) joint.remove();
                anchor.remove();
                for (var body : bodies) MotionTests.release(body);
                for (var chunk : loaded) level.setChunkForced(chunk.x, chunk.z, false);
                h.assertTrue(drift < 0.1, "Anchor drift: " + drift);
                h.assertTrue(Math.abs(length - 27) < 0.1, "Unexpected length: " + length);
                h.assertTrue(Math.abs(turn - 90) < 1 && maxError < 1, "Unexpected bend: " + turn);
                h.succeed();
            });
        }
    }
}
