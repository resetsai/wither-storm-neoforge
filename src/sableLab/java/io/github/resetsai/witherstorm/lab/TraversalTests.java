package io.github.resetsai.witherstorm.lab;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import java.util.ArrayList;
import java.util.EnumSet;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class TraversalTests {
    // A disconnected ServerPlayer did not receive normal client-driven platform movement.
    // These server-ticked animals probe collision and climbing only. Player movement needs a client.
    private static final int WARMUP = 10;
    private static final int STAND = 50;
    private static final int FINISH = 120;

    // Change only the input to vanilla travel. No injected velocity, jumping or position correction.
    private static final class Input {
        boolean forward;
        int calls, forwardCalls;

        Vec3 movement(LivingEntity e) {
            calls++;
            if (forward) forwardCalls++;
            e.setYRot(-90);
            e.setSpeed(0.1f);
            return forward ? new Vec3(0, 0, 1) : Vec3.ZERO;
        }
    }

    private static Pig mob(ServerLevel level, Input input) {
        var pig = new Pig(EntityType.PIG, level) {
            @Override protected void registerGoals() {}
            @Override public void travel(Vec3 ignored) {
                super.travel(input.movement(this));
            }
        };
        pig.setPersistenceRequired();
        return pig;
    }

    private static final class Probe {
        final String label;
        final Input input = new Input();
        final Pig actor;
        final Vec3 initial;
        int grounded, wall, climbing, missingFrames;
        double maxRise, walk, standError, carried;

        Probe(GameTestHelper h, BlockPos root, String course) {
            label = course + "_pig";
            var level = h.getLevel();
            actor = mob(level, input);
            initial = Vec3.atBottomCenterOf(root.offset(0, 1, -1));
            actor.setPos(initial.add(0, 0.06, 0));
            actor.setOldPosAndRot();
            h.assertTrue(level.addFreshEntity(actor), "Could not spawn probe");
        }

        void step(int tick, Vec3 offset) {
            // Observe the previous simulation interval before setting the next input.
            if (tick > STAND && input.forwardCalls != tick - STAND) missingFrames++;
            input.forward = tick >= STAND;
            Vec3 delta = actor.position().subtract(initial);
            Vec3 local = delta.subtract(offset);
            if (tick <= STAND) {
                if (tick > WARMUP && actor.onGround()) grounded++;
                standError = Math.max(standError, local.length());
                carried = delta.z;
            } else {
                if (actor.horizontalCollision) wall++;
                if (actor.onClimbable()) climbing++;
                walk = Math.max(walk, local.x);
                maxRise = Math.max(maxRise, local.y);
            }
            if (tick == 10 || tick == STAND || tick == 80 || tick == 96 || tick == FINISH) {
                LogUtils.getLogger().info("TRAVERSAL {} tick={} travel={} forward={} world={} platformDelta={} relativeDelta={} grounded={} standError={} carriedZ={} walk={} wallTicks={} ladderTicks={} maxRise={}",
                    label, tick, input.calls, input.forwardCalls, actor.position(), offset, local, grounded, standError, carried, walk, wall, climbing, maxRise);
            }
        }

        void verify(GameTestHelper h) {
            h.assertTrue(input.calls >= FINISH - WARMUP, label + " missing movement ticks: " + input.calls);
            h.assertTrue(missingFrames == 0 && input.forwardCalls == FINISH - STAND,
                label + " expected one forward input per tick, got " + input.forwardCalls);
            h.assertTrue(grounded >= STAND - WARMUP - 2 && standError < 0.35, label + " did not stay on deck: " + standError);
            h.assertTrue(walk > 5 && walk < 7, label + " did not walk to the wall: " + walk);
            h.assertTrue(wall > 0 && climbing >= 10 && maxRise > 2.5, label + " failed ladder: " + maxRise);
        }
    }

    private static ArrayList<BlockPos> course(ServerLevel level, BlockPos root) {
        var positions = new ArrayList<BlockPos>();
        for (int z = -2; z <= 2; z++) {
            for (int x = -1; x <= 7; x++) positions.add(root.offset(x, 0, z));
            for (int y = 1; y <= 10; y++) positions.add(root.offset(7, y, z));
        }
        for (var pos : positions) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        return positions;
    }

    private static void ladders(ServerLevel level, BlockPos root) {
        var state = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST);
        for (int z = -2; z <= 2; z++) {
            for (int y = 1; y <= 10; y++) level.setBlockAndUpdate(root.offset(6, y, z), state);
        }
    }

    private static Vector3d center(BlockPos pos) {
        return new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    @GameTest(template = "motion", timeoutTicks = 245)
    public static void walkAndClimb(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof net.minecraft.gametest.framework.GameTestServer, "Dedicated GameTest only");
        var loaded = new ArrayList<ChunkPos>();
        for (int x = 11; x <= 13; x++) for (int z = 2; z <= 3; z++) {
            if (level.setChunkForced(x, z, true)) loaded.add(new ChunkPos(x, z));
        }
        var root = new BlockPos(200, 100, 40);
        var control = root.south(16);
        var fixedBlocks = course(level, control);
        ladders(level, control);
        var body = MotionTests.assemble(level, root, course(level, root));
        var plot = body.getPlot().getCenterBlock();
        ladders(level, plot);
        var pipeline = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
        var rail = pipeline.addConstraint(null, body, new GenericConstraintConfiguration(
            center(root), center(plot), new Quaterniond(), new Quaterniond(),
            EnumSet.of(LINEAR_X, LINEAR_Y, ANGULAR_X, ANGULAR_Y, ANGULAR_Z)));
        rail.setLimit(LINEAR_Z, 0, 3);
        rail.setMotor(LINEAR_Z, 0, 2500, 100, false, 0);
        h.assertTrue(level.isEmptyBlock(root) && level.getBlockState(plot.offset(6, 1, 0)).is(Blocks.LADDER),
            "Moving course did not assemble");
        var fixedMob = new Probe(h, control, "static");
        var movingMob = new Probe(h, root, "sable");
        for (int i = 1; i <= FINISH; i++) {
            int tick = i;
            h.runAfterDelay(80 + tick, () -> {
                // Translate the whole deck perpendicular to the walking direction, first idle, then walking.
                double target = 1.5 * Math.clamp((tick - WARMUP) / 30.0, 0, 1)
                    + Math.clamp((tick - STAND) / 60.0, 0, 1);
                if (tick == WARMUP + 1) pipeline.wakeUp(body);
                rail.setMotor(LINEAR_Z, target, 2500, 100, false, 0);
                Vec3 offset = body.logicalPose().transformPosition(Vec3.atCenterOf(plot)).subtract(Vec3.atCenterOf(root));
                fixedMob.step(tick, Vec3.ZERO);
                movingMob.step(tick, offset);
                if (tick != FINISH) return;

                fixedMob.actor.discard();
                movingMob.actor.discard();
                rail.remove();
                MotionTests.release(body);
                for (int z = -2; z <= 2; z++) for (int y = 1; y <= 10; y++) {
                    level.removeBlock(control.offset(6, y, z), false);
                }
                for (var pos : fixedBlocks) level.removeBlock(pos, false);
                for (var chunk : loaded) level.setChunkForced(chunk.x, chunk.z, false);
                fixedMob.verify(h);
                h.assertTrue(offset.z > 2, "Platform did not translate: " + offset);
                movingMob.verify(h);
                h.assertTrue(movingMob.carried > 1.3, "Did not follow the moving deck while idle");
                h.assertTrue(Math.abs(movingMob.walk - fixedMob.walk) < 0.25
                    && Math.abs(movingMob.maxRise - fixedMob.maxRise) < 0.35,
                    "Movement diverged from the fixed control");
                h.succeed();
            });
        }
    }
}
