package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.ArrayList;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Server-side feasibility probe, NOT a player interaction handler or renderer. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class GridProbeTests {
    private static final BlockPos SITE = new BlockPos(1002, 114, 40);
    // The logical line crosses both a chunk edge at x=4 and a second joint at x=8.
    private static final BlockPos ORIGIN = new BlockPos(1804, 206, 38);
    private static final BlockPos LEVER = ORIGIN.offset(8, 1, 0);
    private static final BlockPos LAMP = ORIGIN.offset(3, 1, 0);
    private static final BlockPos CHEST = ORIGIN.offset(8, 1, 2);

    private static void ticket(ServerLevel level, BlockPos pos, ArrayList<Runnable> cleanup) {
        var chunk = new ChunkPos(pos);
        if (level.setChunkForced(chunk.x, chunk.z, true))
            cleanup.add(() -> level.setChunkForced(chunk.x, chunk.z, false));
    }

    private static void install(ServerLevel grid) {
        for (int x = 0; x < 12; x++) for (int z = 0; z < 4; z++)
            grid.setBlockAndUpdate(ORIGIN.offset(x, 0, z), Blocks.STONE.defaultBlockState());
        grid.setBlockAndUpdate(LEVER, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
        grid.setBlockAndUpdate(LAMP, Blocks.REDSTONE_LAMP.defaultBlockState());
        for (int x = 4; x < 8; x++) grid.setBlockAndUpdate(ORIGIN.offset(x, 1, 0),
                Blocks.REPEATER.defaultBlockState().setValue(RepeaterBlock.FACING, Direction.EAST));
        grid.setBlockAndUpdate(CHEST, Blocks.CHEST.defaultBlockState());
        for (int x = 1; x <= 5; x++) grid.setBlockAndUpdate(CHEST.west(x),
                Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
    }

    private static HopperBlockEntity hopper(ServerLevel grid, int i) {
        return (HopperBlockEntity) grid.getBlockEntity(CHEST.west(i));
    }

    // One rigid read-only transform per four columns. No world blocks created at the box positions.
    private static Vec3 center(int i) {
        return Vec3.atLowerCornerOf(ORIGIN).add(2 + 4*i, .5, 2);
    }

    private static Vec3 project(BoxPhysicsObject[] bodies, BlockPos p) {
        int i = (p.getX() - ORIGIN.getX()) / 4;
        return bodies[i].getPose().transformPosition(Vec3.atCenterOf(p).subtract(center(i)));
    }

    private static BlockHitResult pick(ServerLevel grid, BoxPhysicsObject[] bodies, Vec3 eye, Vec3 end) {
        double best = Double.POSITIVE_INFINITY;
        BlockHitResult closest = null;
        for (int i = 0; i < bodies.length; i++) {
            var pose = bodies[i].getPose();
            var from = pose.transformPositionInverse(eye).add(center(i));
            var to = pose.transformPositionInverse(end).add(center(i));
            for (var p : BlockPos.betweenClosed(ORIGIN.east(4*i), ORIGIN.offset(4*i + 3, 1, 3))) {
                var cell = p.immutable();
                var hit = grid.getBlockState(cell).getShape(grid, cell).clip(from, to, cell);
                if (hit == null) continue;
                double d = eye.distanceToSqr(pose.transformPosition(hit.getLocation().subtract(center(i))));
                if (d < best) {
                    closest = hit;
                    best = d;
                }
            }
        }
        return closest;
    }

    private static Pig restingPig(ServerLevel level) {
        return new Pig(EntityType.PIG, level) {
            @Override protected void registerGoals() {}
            @Override public void travel(Vec3 input) { super.travel(Vec3.ZERO); }
        };
    }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void separateMotionAndLogic(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        // GameTestServer bakes a flat preset using an empty LevelStem registry in 1.21.1.
        // Use the test End for a second ServerLevel. The separate integrated run checks our void dimension.
        var logic = world.getServer().getLevel(Level.END);
        h.assertTrue(logic != null && logic != world, "Missing second test dimension");
        var cleanup = new ArrayList<Runnable>();
        ticket(world, SITE, cleanup);
        ticket(world, SITE.east(12), cleanup);
        var grids = new ServerLevel[]{world, logic};
        var chests = new ChestBlockEntity[2];
        for (int k = 0; k < grids.length; k++) {
            var grid = grids[k];
            ticket(grid, LAMP, cleanup);
            ticket(grid, LEVER, cleanup);
            for (var p : BlockPos.betweenClosed(ORIGIN, ORIGIN.offset(11, 1, 3)))
                h.assertTrue(grid.isEmptyBlock(p), "Grid fixture occupied in " + grid.dimension().location());
            install(grid);
            chests[k] = (ChestBlockEntity) grid.getBlockEntity(CHEST);
            cleanup.add(() -> {
                // Removing a full container drops its contents even in a reusable GameTest save.
                for (int j = 0; j <= 5; j++) {
                    if (grid.getBlockEntity(CHEST.west(j)) instanceof Container storage)
                        storage.clearContent();
                }
                for (int y = 1; y >= 0; y--) for (var p : BlockPos.betweenClosed(
                        ORIGIN.above(y), ORIGIN.offset(11, y, 3))) grid.removeBlock(p.immutable(), false);
            });
        }
        var system = SubLevelContainer.getContainer(world).physicsSystem();
        var physics = system.getPipeline();
        var boxes = new BoxPhysicsObject[3];
        var hinges = new GenericConstraintHandle[2];
        var home = new Vector3d(SITE.getX() + 2, SITE.getY() + .5, SITE.getZ());
        for (int i = 0; i < boxes.length; i++) {
            var pose = new Pose3d();
            pose.position().set(home).add(4*i, 0, 0);
            var box = boxes[i] = new BoxPhysicsObject(pose, new Vector3d(2, .5, 2), 32);
            system.addObject(box);
            cleanup.add(() -> { if (!box.isRemoved()) system.removeObject(box); });
        }
        var anchor = physics.addConstraint(null, boxes[0],
                new FixedConstraintConfiguration(home, new Vector3d(), new Quaterniond()));
        cleanup.add(() -> { if (anchor.isValid()) anchor.remove(); });
        for (int i = 0; i < hinges.length; i++) {
            var joint = hinges[i] = physics.addConstraint(boxes[i], boxes[i+1],
                    new GenericConstraintConfiguration(new Vector3d(2, 0, 0), new Vector3d(-2, 0, 0),
                            new Quaterniond(), new Quaterniond(), EnumSet.allOf(ConstraintJointAxis.class)));
            joint.setContactsEnabled(false);
            cleanup.add(() -> { if (joint.isValid()) joint.remove(); });
        }
        var observer = MotionTests.player(world);
        var control = SITE.offset(2, 0, 5);
        h.assertTrue(world.isEmptyBlock(control), "Control fixture occupied");
        world.setBlockAndUpdate(control, Blocks.STONE.defaultBlockState());
        cleanup.add(() -> world.removeBlock(control, false));
        var onBox = restingPig(world);
        var onStone = restingPig(world);
        cleanup.add(() -> { if (!onBox.isRemoved()) onBox.discard(); });
        cleanup.add(() -> { if (!onStone.isRemoved()) onStone.discard(); });
        class Trial {
            double minYaw, maxYaw, peakGap;
            int samples, steps;
            Vec3 initialChest;

            void tick(int tick) {
                double target = 15 * Math.sin(2*Math.PI * Math.clamp((tick - 20)/140.0, 0, 1));
                for (int i = 0; i < hinges.length; i++) {
                    var joint = hinges[i];
                    h.assertTrue(joint.isValid() && anchor.isValid(), "Lost constraint");
                    joint.setFrame1(new Vector3d(2, 0, 0), new Quaterniond().rotationY(Math.toRadians(target)));
                    boxes[i+1].wakeUp();
                }
                for (var box : boxes) {
                    h.assertTrue(!box.isRemoved(), "Proxy removed");
                    box.updatePose();
                }
                for (int i = 0; i < hinges.length; i++) {
                    var a = boxes[i].getPose().transformPosition(new Vec3(2, 0, 0));
                    var b = boxes[i+1].getPose().transformPosition(new Vec3(-2, 0, 0));
                    peakGap = Math.max(peakGap, a.distanceTo(b));
                }
                var last = boxes[2].getPose();
                var axis = last.transformPosition(new Vec3(1, 0, 0)).subtract(last.transformPosition(Vec3.ZERO));
                double yaw = Math.toDegrees(Math.atan2(-axis.z, axis.x));
                minYaw = Math.min(minYaw, yaw);
                maxYaw = Math.max(maxYaw, yaw);
                if (tick == 10) {
                    for (var pig : new Pig[]{onBox, onStone}) {
                        pig.setPos(home.x + .5, SITE.getY() + 1.12, home.z + (pig == onBox ? .5 : 5.5));
                        pig.setOldPosAndRot();
                        h.assertTrue(world.addFreshEntity(pig), "No support probe");
                    }
                }
                if (tick == 21) {
                    double boxY = onBox.getY() - (SITE.getY() + 1);
                    double stoneY = onStone.getY() - (SITE.getY() + 1);
                    LogUtils.getLogger().info("GRID_SUPPORT boxDy={} stoneDy={} boxGrounded={} stoneGrounded={}",
                            boxY, stoneY, onBox.onGround(), onStone.onGround());
                    h.assertTrue(onStone.onGround() && Math.abs(stoneY) < .02, "Control did not land");
                    h.assertTrue(onBox.tickCount >= 7 && onStone.tickCount >= 7, "Insufficient support samples");
                    h.assertTrue(!onBox.onGround() && boxY < -2, "Box now supports the probe, review adapter assumptions");
                    onBox.discard();
                    onStone.discard();
                }
                if (tick == 19) initialChest = project(boxes, CHEST);
                for (int k = 0; k < grids.length; k++) {
                    var grid = grids[k];
                    int items = k + 2;
                    var chest = chests[k];
                    h.assertTrue(grid.getBlockEntity(CHEST) == chest, "Lost chest");
                    if (tick == 20) hopper(grid, 5).setItem(0, new ItemStack(Items.DIAMOND, items));
                    if (tick >= 20) {
                        int total = chest.countItem(Items.DIAMOND);
                        for (int i = 1; i <= 5; i++) total += hopper(grid, i).countItem(Items.DIAMOND);
                        h.assertTrue(total == items, "Inventory changed at " + tick + "/" + k + ": " + total + " vs " + items);
                    }
                    // Alternate inputs between the remote same-level control and the other dimension.
                    int on = k == 0 ? 32 : 82, off = on + 36;
                    if (tick == on || tick == off) {
                        var aim = project(boxes, LEVER);
                        var hit = pick(grid, boxes, aim.add(0, 3, 0), aim.add(0, -1, 0));
                        h.assertTrue(hit != null && hit.getBlockPos().equals(LEVER) && hit.getDirection() == Direction.UP,
                                "Projection missed lever " + hit);
                        // Test stimulus only. Not a real packet, not player permission or reach validation.
                        ((LeverBlock) Blocks.LEVER).pull(grid.getBlockState(LEVER), grid, hit.getBlockPos(), null);
                    }
                    if (tick == 24 || tick == 53 || tick == 102 || tick == 146) {
                        int arrived = chest.countItem(Items.DIAMOND);
                        boolean lit = grid.getBlockState(LAMP).getValue(RedstoneLampBlock.LIT);
                        LogUtils.getLogger().info("GRID_PROBE tick={} dim={} yaw={} lit={} received={}/{} ticking={}",
                                tick, grid.dimension().location(), yaw, lit, arrived, items, grid.isPositionEntityTicking(CHEST));
                        h.assertTrue(lit == (tick > on && tick < off), "Signal mismatch " + tick + "/" + k);
                        if (tick == 146) h.assertTrue(arrived == items, "Transfer stalled " + k);
                    }
                }

                if (tick >= 20 && tick <= 160) {
                    var aim = project(boxes, CHEST);
                    var eye = aim.add(0, 3, 0);
                    var end = aim.add(0, -1, 0);
                    var hit = pick(logic, boxes, eye, end);
                    h.assertTrue(hit != null && hit.getBlockPos().equals(CHEST) && hit.getDirection() == Direction.UP,
                            "Projection missed chest at " + tick);
                    samples++;
                    if (tick == 56 || tick == 126) {
                        observer.setPos(eye.add(0, -observer.getEyeHeight(), 0));
                        var nativeHit = world.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                                ClipContext.Fluid.NONE, observer));
                        var stale = pick(logic, boxes, initialChest.add(0, 3, 0), initialChest.add(0, -1, 0));
                        boolean staleMatch = stale != null && stale.getBlockPos().equals(CHEST);
                        boolean valid = chests[1].stillValid(observer);
                        boolean same = chests[0].stillValid(observer);
                        LogUtils.getLogger().info("GRID_PROBE tick={} nativeHit={} customHit={} otherDimValid={} sameDimValid={} staleMatch={} travel={}",
                                tick, nativeHit.getType(), hit.getBlockPos(), valid, same, staleMatch, aim.distanceTo(initialChest));
                        h.assertTrue(nativeHit.getType() == HitResult.Type.MISS && !valid && !same && !staleMatch
                                && aim.distanceTo(initialChest) > 1,
                                "Missing control separation");
                    }
                }
                if (tick == 180) {
                    LogUtils.getLogger().info("GRID_RESULT samples={} peakPivotError={} minYaw={} maxYaw={} finalYaw={}",
                            samples, peakGap, minYaw, maxYaw, yaw);
                    h.assertTrue(samples == 141 && minYaw < -28 && maxYaw > 28 && peakGap < .05 && Math.abs(yaw) < 1,
                            "Incorrect box sweep");
                }
            }
        }
        var trial = new Trial();
        for (int i = 1; i <= 280; i++) {
            int elapsed = i;
            h.runAfterDelay(elapsed, () -> {
                if (trial.steps >= 180) return;
                try {
                    if (trial.steps == 0) {
                        boolean ready = world.isPositionEntityTicking(SITE);
                        for (var grid : grids) ready &= grid.isPositionEntityTicking(LAMP) && grid.isPositionEntityTicking(CHEST);
                        if (!ready && elapsed < 100) return;
                        h.assertTrue(ready, "Grid did not start ticking");
                        LogUtils.getLogger().info("GRID_READY elapsed={}", elapsed);
                    }
                    trial.tick(++trial.steps);
                } catch (RuntimeException e) {
                    cleanup.reversed().forEach(Runnable::run);
                    throw e;
                }
                if (trial.steps == 180) {
                    cleanup.reversed().forEach(Runnable::run);
                    h.succeed();
                }
            });
        }
    }
}
