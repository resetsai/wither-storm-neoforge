package io.github.resetsai.witherstorm.lab;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** A seven-stone articulated chain. The test only measures this small, force-loaded fixture. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class SingleCellTests {
    private static final int COUNT = 7;
    private static final double STEP = 90.0 / (COUNT - 1);
    private static final int HOLD_FROM = 120;
    private static final int END = 200;

    // x=0 and x=1 are the two hinge points on opposite faces of a unit cube.
    private static Vector3d point(BlockPos cell, double x) {
        return new Vector3d(cell.getX() + x, cell.getY() + .5, cell.getZ() + .5);
    }

    private static Vector3d world(ServerSubLevel body, double x) {
        return body.logicalPose().transformPosition(point(body.getPlot().getCenterBlock(), x));
    }

    @GameTest(template = "joint", timeoutTicks = 230)
    public static void oneStonePerBody(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var root = new BlockPos(620, 110, 40);
        var forced = new ArrayList<ChunkPos>();
        for (int x = 38; x <= 39; x++) for (int z = 1; z <= 2; z++) {
            if (level.setChunkForced(x, z, true)) forced.add(new ChunkPos(x, z));
        }
        var container = SubLevelContainer.getContainer(level);
        var physics = container.physicsSystem().getPipeline();
        var bodies = new ServerSubLevel[COUNT];
        var ids = new UUID[COUNT];
        var unique = new HashSet<UUID>();
        for (int i = 0; i < COUNT; i++) {
            BlockPos pos = root.east(i);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            var cells = new ArrayList<BlockPos>();
            cells.add(pos);
            var body = bodies[i] = MotionTests.assemble(level, pos, cells);
            ids[i] = body.getUniqueId();
            h.assertTrue(ids[i] != null && unique.add(ids[i]), "Duplicate cell UUID " + i);
            h.assertTrue(level.isEmptyBlock(pos) && world(body, .5).distance(point(pos, .5)) < .01,
                    "Incorrect single-cell assembly " + i);
        }

        var anchor = physics.addConstraint(null, bodies[0], new FixedConstraintConfiguration(
                point(root, 0), point(bodies[0].getPlot().getCenterBlock(), 0), new Quaterniond()));
        var joints = new GenericConstraintHandle[COUNT - 1];
        for (int i = 0; i < joints.length; i++) {
            var a = bodies[i];
            var b = bodies[i+1];
            var joint = joints[i] = physics.addConstraint(a, b, new GenericConstraintConfiguration(
                    point(a.getPlot().getCenterBlock(), 1), point(b.getPlot().getCenterBlock(), 0),
                    new Quaterniond(), new Quaterniond(),
                    EnumSet.of(LINEAR_X, LINEAR_Y, LINEAR_Z, ANGULAR_X, ANGULAR_Y, ANGULAR_Z)));
            // Rotating full cubes overlap at the inside corner. Only neighbouring contacts are disabled.
            joint.setContactsEnabled(false);
        }

        // Ideal endpoint for six positive yaw increments, computed independently of solver poses.
        var target = point(root, 0);
        for (int i = 0; i < COUNT; i++) {
            double theta = Math.toRadians(i * STEP);
            target.add(Math.cos(theta), 0, -Math.sin(theta));
        }
        var initialTip = point(root, COUNT);
        class Monitor {
            double peakGap, peakDrift, unitMass;
            double holdTurnError, holdJointError, holdTipError;
            int samples, held;

            void tick(int tick) {
                // A free yaw spring oscillated after reaching 90 degrees. Rotate the upstream
                // constraint frames instead. All axes stay locked relative to these frames.
                // The solver moves the stones. No body poses or velocities are overwritten.
                if (tick >= 20 && tick <= 90) {
                    double t = (tick - 20) / 70.0;
                    double angle = Math.toRadians(STEP) * t*t*t * (10 + t * (6*t - 15));
                    for (int i = 0; i < joints.length; i++) {
                        joints[i].setFrame1(point(bodies[i].getPlot().getCenterBlock(), 1),
                                new Quaterniond().rotationY(angle));
                        physics.wakeUp(bodies[i+1]);
                    }
                }
                double totalMass = 0, turn = 0, maxError = 0, previousYaw = 0;
                for (int i = 0; i < COUNT; i++) {
                    var b = bodies[i];
                    h.assertTrue(!b.isRemoved() && container.getSubLevel(ids[i]) == b && ids[i].equals(b.getUniqueId()),
                            "Cell identity lost at " + tick + "/" + i);
                    var handle = RigidBodyHandle.of(b);
                    h.assertTrue(handle != null && handle.isValid() && level.getBlockState(b.getPlot().getCenterBlock()).is(Blocks.STONE),
                            "Rigid body or stone lost at " + tick + "/" + i);
                    double mass = b.getMassTracker().getMass();
                    if (tick == 1 && i == 0) unitMass = mass;
                    h.assertTrue(Double.isFinite(mass) && mass > 0 && Math.abs(mass-unitMass) < 1E-6 * unitMass,
                            "Invalid or changed cell mass " + mass + " at " + tick + "/" + i);
                    totalMass += mass;
                    Vector3d start = world(b, 0);
                    Vector3d forward = world(b, 1).sub(start);
                    double yaw = Math.toDegrees(Math.atan2(-forward.z, forward.x));
                    if (i > 0) {
                        peakGap = Math.max(peakGap, start.distance(world(bodies[i-1], 1)));
                        double bend = Math.IEEEremainder(yaw - previousYaw, 360);
                        turn += bend;
                        maxError = Math.max(maxError, Math.abs(bend - STEP));
                    } else {
                        peakDrift = Math.max(peakDrift, start.distance(point(root, 0)));
                    }
                    previousYaw = yaw;
                }
                samples++;
                Vector3d tip = world(bodies[COUNT-1], 1);
                if (tick >= HOLD_FROM) {
                    held++;
                    holdTurnError = Math.max(holdTurnError, Math.abs(turn - 90));
                    holdJointError = Math.max(holdJointError, maxError);
                    holdTipError = Math.max(holdTipError, tip.distance(target));
                }
                if (tick == 1 || tick == 19 || tick % 40 == 0) {
                    LogUtils.getLogger().info("CELL_CHAIN tick={} uuids={} unitMass={} totalMass={} tip={} travel={} signedTurn={} maxAngleError={} peakJointGap={} peakAnchorDrift={} targetError={}",
                            tick, unique.size(), unitMass, totalMass, tip, tip.distance(initialTip), turn,
                            maxError, peakGap, peakDrift, tip.distance(target));
                }
                if (tick == 19) h.assertTrue(tip.distance(initialTip) < .1, "Straight chain drift " + tip);
                if (tick != END) return;
                LogUtils.getLogger().info("CELL_CHAIN locked frames: ticks={} held={} peakTurnError={} peakJointAngleError={} peakTipError={}",
                        samples, held, holdTurnError, holdJointError, holdTipError);
                h.assertTrue(samples == END && held == END - HOLD_FROM + 1, "Missing cell observations");
                h.assertTrue(peakGap < .1 && peakDrift < .1, "Constraint drift " + peakGap + "/" + peakDrift);
                h.assertTrue(holdTurnError < 2 && holdJointError < 1, "Hold angle drift " + holdTurnError + "/" + holdJointError);
                h.assertTrue(holdTipError < .2, "Chain endpoint drift during hold: " + holdTipError);
            }

            void release() {
                for (var joint : joints) joint.remove();
                anchor.remove();
                for (var b : bodies) if (!b.isRemoved()) MotionTests.release(b);
                for (var pos : forced) level.setChunkForced(pos.x, pos.z, false);
            }
        }
        var monitor = new Monitor();
        for (int i = 1; i <= END; i++) {
            int tick = i;
            h.runAfterDelay(tick, () -> {
                try {
                    monitor.tick(tick);
                } catch (RuntimeException failure) {
                    monitor.release();
                    throw failure;
                }
                if (tick == END) {
                    monitor.release();
                    h.succeed();
                }
            });
        }
    }
}
