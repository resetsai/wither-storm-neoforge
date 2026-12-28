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
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.EnumSet;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class SeamTests {
    private static final int LENGTH = 7;

    private static ServerSubLevel deck(ServerLevel level, BlockPos root, boolean tongue) {
        var positions = new ArrayList<BlockPos>();
        for (int x = 0; x < LENGTH; x++) {
            for (int z = -2; z <= 2; z++) positions.add(root.offset(x, 0, z));
        }
        // Physical extension of the upstream deck; no extra invisible collision.
        if (tongue) {
            for (int x = LENGTH; x < LENGTH + 2; x++)
                for (int z = -1; z <= 1; z++) positions.add(root.offset(x, 0, z));
        }
        for (BlockPos pos : positions) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        return MotionTests.assemble(level, root, positions);
    }

    private static Vector3d pivot(BlockPos pos, int x) {
        return new Vector3d(pos.getX() + x, pos.getY() + .5, pos.getZ() + .5);
    }

    private static Vec3 top(ServerSubLevel body, int x) {
        var block = body.getPlot().getCenterBlock();
        return body.logicalPose().transformPosition(Vec3.atCenterOf(block).add(x - .5, .5, 0));
    }

    private record Case(String name, double gap, double turn, boolean tongue, boolean moving, double outside) {
        Case(String name, double gap, double turn, boolean tongue) {
            this(name, gap, turn, tongue, false, 0);
        }
    }

    private static final class Lane {
        final Case spec;
        final ServerSubLevel left, right;
        final Runnable cleanup;
        final Villager p;
        final GenericConstraintHandle joint;
        final ServerLevel level;
        double gap, yaw, startY, maxDrop, maxRise, progress, footError, edgeDX, outsideOffset, edgeYaw = -1;
        int air, landed;
        boolean fell, spawned, beganSupported;
        boolean walking;
        float heading = -90;
        int movementTicks;

        Lane(ServerLevel level, BlockPos origin, Case spec) {
            this.spec = spec;
            this.level = level;
            var pipeline = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
            left = deck(level, origin, spec.tongue);
            right = deck(level, origin.east(LENGTH + (int)Math.round(spec.gap)), false);
            var fixed = pipeline.addConstraint(null, left, new FixedConstraintConfiguration(
                    pivot(origin, 0), pivot(left.getPlot().getCenterBlock(), 0), new Quaterniond()));
            joint = pipeline.addConstraint(left, right, new GenericConstraintConfiguration(
                    pivot(left.getPlot().getCenterBlock(), LENGTH), pivot(right.getPlot().getCenterBlock(), 0),
                    new Quaterniond(), new Quaterniond(), EnumSet.of(LINEAR_Y, LINEAR_Z, ANGULAR_X, ANGULAR_Z)));
            joint.setContactsEnabled(false);
            joint.setLimit(LINEAR_X, 0, 2);
            joint.setLimit(ANGULAR_Y, -.4, .4);
            joint.setMotor(LINEAR_X, spec.gap, 2500, 100, false, 0);
            joint.setMotor(ANGULAR_Y, Math.toRadians(spec.moving ? 0 : spec.turn), 2500, 100, false, 0);
            p = new Villager(EntityType.VILLAGER, level) {
                @Override protected void registerGoals() {}
                @Override protected void customServerAiStep() {}
                @Override public void travel(Vec3 ignored) {
                    movementTicks++;
                    setYRot(heading);
                    setSpeed(.1f);
                    super.travel(walking ? new Vec3(0, 0, 1) : Vec3.ZERO);
                }
            };
            p.setBaby(false);
            p.setInvulnerable(true);
            p.setPersistenceRequired();
            cleanup = () -> {
                p.discard();
                joint.remove();
                fixed.remove();
                MotionTests.release(right);
                MotionTests.release(left);
            };
        }

        // Drive only the walking input of a live adult mob. The server ticks
        // gravity and resolves collision; no direct move() or positional correction.
        void sample(int step, double outsideSign) {
            Vec3 edge = top(left, LENGTH);
            Vec3 next = top(right, 0);
            Vec3 forward = top(right, LENGTH).subtract(next).normalize();
            gap = edge.distanceTo(next);
            yaw = Math.toDegrees(Math.atan2(Math.abs(forward.z), forward.x));
            if (spec.moving && step <= 20) {
                double t = step / 20.0;
                joint.setMotor(ANGULAR_Y, Math.toRadians(spec.turn) * t*t*(3-2*t), 15000, 6000, false, 0);
                // Changing the motor target alone did not wake a settled rigid body.
                SubLevelContainer.getContainer(level).physicsSystem().getPipeline().wakeUp(right);
            }
            if (step == 0) {
                startY = edge.y;
                p.setPos(edge.add(-3, .04, spec.outside * outsideSign));
                p.setOldPosAndRot();
                spawned = level.addFreshEntity(p);
                return;
            }
            if (fell) return;
            if (!p.onGround()) air++;
            maxDrop = Math.max(maxDrop, startY - p.getY());
            maxRise = Math.max(maxRise, p.getY() - startY);
            footError = p.getY() - next.y;
            progress = p.position().subtract(next).dot(forward);
            edgeDX = p.getX() - edge.x;
            if (step == 5) beganSupported = p.onGround() && Math.abs(startY - p.getY()) < .1;
            if (edgeDX >= 0 && edgeYaw < 0) {
                edgeYaw = yaw;
                outsideOffset = (p.getZ() - edge.z) * outsideSign;
            }
            fell = maxDrop >= 1;
            landed = progress >= 2 && p.onGround() && Math.abs(footError) < .1 ? landed + 1 : 0;
            if (fell || step == 5 || step == 22 || step == 30 || step == 40)
                LogUtils.getLogger().info("SEAM_TRACE {} step={} fromEdge={} feet={} ground={} downstream={} turn={} age={}",
                        spec.name, step, edgeDX, footError, p.onGround(), progress, yaw, p.tickCount);
            walking = step >= 5 && progress < 2.5 && !fell;
            if (p.getX() > next.x + .7)
                heading = (float)Math.toDegrees(Math.atan2(-forward.x, forward.z));
        }

        boolean crossed() {
            return landed >= 6 && maxDrop <= .6;
        }

        void report() {
            LogUtils.getLogger().info("SEAM {} measuredGap={} yaw={} progress={} maxDrop={} maxRise={} air={} landed={} finalDY={} atEdgeYaw={} outside={} ticks={} width={} result={}",
                    spec.name, gap, yaw, progress, maxDrop, maxRise, air, landed, footError, edgeYaw, outsideOffset, p.tickCount, p.getBbWidth(),
                    crossed() ? "CROSSED" : fell ? "FELL" : "NOT_CROSSED");
        }
    }

    @GameTest(template = "joint", timeoutTicks = 225)
    public static void walkingAcrossJoints(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var chunks = new ArrayList<ChunkPos>();
        for (int x = 18; x <= 19; x++) for (int z = 1; z <= 6; z++)
            if (level.setChunkForced(x, z, true)) chunks.add(new ChunkPos(x, z));
        var cases = new Case[] {
            new Case("flush", 0, 0, false),
            new Case("small", .25, 0, false),
            new Case("wide", 1.8, 0, false),
            new Case("flush_turn", 0, 18, false),
            new Case("wide_turn", 1.8, 18, false),
            new Case("wide_turn_tongue", 1.8, 18, true),
            new Case("flush_turn_outer", 0, 18, false, false, 1.4),
            new Case("flush_moving", 0, 18, false, true, 0),
            new Case("wide_moving", 1.8, 18, false, true, 0),
            new Case("flush_moving_outer", 0, 18, false, true, 1.4)
        };
        var lanes = new ArrayList<Lane>();
        for (int i = 0; i < cases.length; i++)
            lanes.add(new Lane(level, new BlockPos(290, 100, 20 + i * 9), cases[i]));

        for (int step = 0; step <= 60; step++) {
            int n = step;
            h.runAfterDelay(120 + step, () -> {
                var turned = lanes.get(3).right;
                double outside = -Math.signum(top(turned, LENGTH).z - top(turned, 0).z);
                lanes.forEach(l -> l.sample(n, outside));
            });
        }
        h.runAfterDelay(182, () -> {
            for (var lane : lanes) lane.report();
            for (var lane : lanes) lane.cleanup.run();
            for (var chunk : chunks) level.setChunkForced(chunk.x, chunk.z, false);
            // Validate measurement conditions independently of the experimental outcomes.
            for (var lane : lanes) {
                h.assertTrue(lane.spawned && lane.beganSupported && lane.movementTicks >= 55,
                        "Mob did not start grounded and tick: " + lane.spec.name);
                h.assertTrue(Math.abs(lane.gap - lane.spec.gap) < .1 && Math.abs(lane.yaw - lane.spec.turn) < 1,
                        "Seam fixture missed target: " + lane.spec.name);
                h.assertTrue(lane.edgeYaw >= 0 && Math.abs(lane.outsideOffset - lane.spec.outside) < .1,
                        "Walker missed the intended line: " + lane.spec.name);
                if (lane.spec.moving)
                    h.assertTrue(lane.edgeYaw > 5 && lane.edgeYaw < lane.yaw - 1,
                            "No measurable turn at the seam: " + lane.spec.name);
            }
            // Preserve the measured successes and the negative controls across future revisions.
            for (var lane : lanes) {
                if (lane.spec.gap <= .25 || lane.spec.tongue)
                    h.assertTrue(lane.crossed(), "Lost support: " + lane.spec.name);
                else
                    h.assertTrue(lane.fell, "Expected open gap: " + lane.spec.name);
            }
            var wide = lanes.get(2);
            h.assertTrue(wide.fell && wide.edgeDX > 0 && wide.edgeDX < 1.8,
                    "Wide baseline should drop within open gap");
            h.succeed();
        });
    }
}
