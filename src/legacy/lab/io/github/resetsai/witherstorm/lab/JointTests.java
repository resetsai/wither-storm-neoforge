package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.TendrilMesh;
import net.minecraft.world.phys.Vec3;
import java.util.BitSet;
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
    private final double offset;
    private final boolean physicalSkin;

    private JointTests(boolean material) {
        physicalSkin = material;
        offset = material ? 0.5 : 2;
    }

    public JointTests() { this(false); }

    private Vector3d midpoint(BlockPos origin, double along) {
        return new Vector3d(origin.getX() + along, origin.getY() + offset, origin.getZ() + offset);
    }

    private Vector3d face(ServerSubLevel body, double along) {
        return body.logicalPose().transformPosition(midpoint(body.getPlot().getCenterBlock(), along));
    }

    private Vector3d forward(ServerSubLevel body) {
        return face(body, 3).sub(face(body, 0)).normalize();
    }

    // Span the five real gaps with a single shared cross-section at each midpoint.
    // Probe the mesh directly from the Sable solver poses, not the motor targets.
    private void checkSkin(GameTestHelper h, ServerSubLevel[] bodies, int tick, MaterialRig material) {
        int length = material == null ? 18 : material.model.length();
        Vec3[] spine = new Vec3[length + 1];
        for (int i = 0; i < bodies.length; i++) {
            int steps = i == bodies.length - 1 ? length - 3 * i : 3;
            for (int j = 0; j <= steps; j++) {
                var point = face(bodies[i], j);
                var center = new Vec3(point.x, point.y, point.z);
                int ring = 3 * i + j;
                spine[ring] = spine[ring] == null ? center : spine[ring].lerp(center, 0.5);
            }
        }
        var mesh = material == null ? new TendrilMesh(spine, tick, new BitSet()) : material.model.meshOn(spine);
        TendrilTests.closed(h, mesh);
        for (int i = 3; i <= 15; i += 3) {
            Vec3 across = new Vec3(0, 5, 0);
            Vec3 seam = spine[i];
            var hit = mesh.hit(seam.add(across), seam.subtract(across));
            h.assertTrue(hit != null, "Exposed joint " + i + " at tick " + tick);
        }
    }

    @GameTest(template = "joint", timeoutTicks = 240)
    public static void bendAndExtend(GameTestHelper h) {
        new JointTests(false).runRig(h);
    }

    @GameTest(template = "joint", timeoutTicks = 240)
    public static void materialWhileBending(GameTestHelper h) {
        new JointTests(true).runRig(h);
    }

    private void runRig(GameTestHelper h) {
        var level = h.getLevel();
        var pipeline = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
        h.assertTrue(level.getServer() instanceof net.minecraft.gametest.framework.GameTestServer, "Dedicated GameTest only");
        // GameTest defaults to random world coordinates up to +/-15 million.
        // Use a reproducible near-origin fixture and release only the tickets added here.
        var root = new BlockPos(physicalSkin ? 104 : 40, 100, 40);
        int firstChunk = root.getX() >> 4;
        var loaded = new ArrayList<ChunkPos>();
        for (int x = firstChunk; x <= firstChunk + 2; x++) {
            for (int z = 1; z <= 3; z++) {
                if (level.setChunkForced(x, z, true)) loaded.add(new ChunkPos(x, z));
            }
        }
        var material = physicalSkin ? new MaterialRig(h, root) : null;
        var bodies = new ServerSubLevel[6];
        var joints = new GenericConstraintHandle[5];
        for (int i = 0; i < bodies.length; i++) {
            var origin = root.east(3 * i);
            ArrayList<BlockPos> positions;
            if (material == null) {
                positions = new ArrayList<>();
                for (int x=0; x<3; x++) for (int y=0; y<4; y++) for (int z=0; z<4; z++)
                    positions.add(origin.offset(x, y, z));
            } else {
                positions = material.seed(origin, i);
            }
            for (var pos : positions) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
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
        if (material != null) material.animate(bodies);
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
                checkSkin(h, bodies, tick, material);
                // This length includes the five open gaps. No blocks are added by the motors.
                int baseLength = material == null ? 18 : material.model.length();
                double length = baseLength;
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
                LogUtils.getLogger().info("{} tick={} length={} turn={} maxError={} drift={}",
                        physicalSkin ? "SKIN" : "JOINT", tick, length, turn, maxError, drift);
                if (tick != 200) return;

                for (var joint : joints) joint.remove();
                anchor.remove();
                if (material != null) material.model.discard();
                for (var body : bodies) MotionTests.release(body);
                for (var chunk : loaded) level.setChunkForced(chunk.x, chunk.z, false);
                h.assertTrue(drift < 0.1, "Anchor drift: " + drift);
                h.assertTrue(Math.abs(length - (baseLength + 9)) < 0.1, "Unexpected length: " + length);
                h.assertTrue(Math.abs(turn - 90) < 1 && maxError < 1, "Unexpected bend: " + turn);
                h.succeed();
            });
        }
    }
}
