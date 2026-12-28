package io.github.resetsai.witherstorm.lab;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.joml.Quaterniond;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class PortTests {
    // One digital channel. The output is a real floor lever. Vanilla drives the adjacent lamp.
    private record Wire(GenericConstraintHandle joint, BlockPos input, BlockPos output) {
        void poll(ServerLevel level) {
            var lever = level.getBlockState(output);
            if (!lever.is(Blocks.LEVER)) return;
            boolean powered = joint.isValid() && level.getBestNeighborSignal(input) > 0;
            if (lever.getValue(LeverBlock.POWERED) != powered)
                level.setBlockAndUpdate(output, lever.setValue(LeverBlock.POWERED, powered));
        }
    }

    // Explicit, one-way link between two chest ports. Resolve capabilities at use time.
    private record Port(GenericConstraintHandle joint, BlockPos from, BlockPos to) {
        boolean moveOne(ServerLevel level) {
            if (!joint.isValid()) return false;
            var src = level.getCapability(Capabilities.ItemHandler.BLOCK, from, Direction.EAST);
            var dst = level.getCapability(Capabilities.ItemHandler.BLOCK, to, Direction.WEST);
            if (src == null || dst == null) return false;
            var sample = src.extractItem(0, 1, true);
            if (sample.isEmpty() || !ItemHandlerHelper.insertItem(dst, sample, true).isEmpty()) return false;
            var taken = src.extractItem(0, 1, false);
            if (taken.isEmpty()) return false;
            var remainder = ItemHandlerHelper.insertItem(dst, taken, false);
            if (remainder.isEmpty()) return true;
            if (!src.insertItem(0, remainder, false).isEmpty()) throw new IllegalStateException("Chest rollback failed");
            return false;
        }
    }

    private static ServerSubLevel deck(ServerLevel level, BlockPos root) {
        var blocks = new ArrayList<BlockPos>();
        for (int x = 0; x < 4; x++) for (int z = -1; z <= 1; z++) {
            var pos = root.offset(x, 0, z);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            blocks.add(pos);
        }
        return MotionTests.assemble(level, root, blocks);
    }

    private static Vector3d pivot(BlockPos pos) {
        return new Vector3d(pos.getX(), pos.getY() + .5, pos.getZ() + .5);
    }

    private static double angle(ServerSubLevel body) {
        var base = Vec3.atCenterOf(body.getPlot().getCenterBlock());
        var pose = body.logicalPose();
        var axis = pose.transformPosition(base.add(3, 0, 0)).subtract(pose.transformPosition(base));
        return Math.toDegrees(Math.atan2(Math.abs(axis.z), axis.x));
    }

    @GameTest(template = "joint", timeoutTicks = 80)
    public static void hingedPorts(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var tickets = new ArrayList<ChunkPos>();
        for (int x = 53; x <= 54; x++) if (level.setChunkForced(x, 2, true)) tickets.add(new ChunkPos(x, 2));
        var root = new BlockPos(860, 110, 40);
        var left = deck(level, root);
        var right = deck(level, root.east(4));
        var a = left.getPlot().getCenterBlock();
        var b = right.getPlot().getCenterBlock();
        var physics = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
        var anchor = physics.addConstraint(null, left, new FixedConstraintConfiguration(
                pivot(root), pivot(a), new Quaterniond()));
        var joint = physics.addConstraint(left, right, new GenericConstraintConfiguration(
                pivot(a.east(4)), pivot(b), new Quaterniond(), new Quaterniond(),
                EnumSet.of(LINEAR_X, LINEAR_Y, LINEAR_Z, ANGULAR_X, ANGULAR_Z)));
        joint.setContactsEnabled(false);
        joint.setLimit(ANGULAR_Y, -.4, .4);
        var port = new Port(joint, a.east(3).above(), b.above());
        level.setBlockAndUpdate(port.from, Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(port.to, Blocks.CHEST.defaultBlockState());
        var src = (ChestBlockEntity) level.getBlockEntity(port.from);
        var dst = (ChestBlockEntity) level.getBlockEntity(port.to);
        src.setItem(0, new ItemStack(Items.DIAMOND, 5));
        dst.setItem(0, new ItemStack(Items.DIAMOND, 62));
        for (int i = 1; i < dst.getContainerSize(); i++) dst.setItem(i, new ItemStack(Items.STONE, 64));

        var wire = new Wire(joint, a.east(2).above().north(), b.east().above().north());
        var lever = Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR);
        var control = wire.input.west();
        var lamp = wire.output.east();
        level.setBlockAndUpdate(control, lever);
        level.setBlockAndUpdate(wire.input, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(wire.output, lever);
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());

        double[] yaw = new double[2];
        for (int i = 1; i <= 45; i++) {
            int tick = i;
            h.runAfterDelay(tick, () -> {
                if (tick <= 36) {
                    physics.wakeUp(right);
                    joint.setMotor(ANGULAR_Y, Math.toRadians(tick * .5), 15000, 3000, false, 0);
                }
                if (tick == 40) {
                    joint.remove();
                    dst.setItem(1, ItemStack.EMPTY); // Disconnected test must have spare capacity.
                }
                if (tick == 6 || tick == 18 || tick == 26)
                    level.setBlockAndUpdate(control, lever.setValue(LeverBlock.POWERED, tick != 18));
                wire.poll(level);
                if (tick == 4 || tick == 14 || tick == 24 || tick == 32 || tick == 45) {
                    int input = level.getBestNeighborSignal(wire.input);
                    int output = level.getBestNeighborSignal(lamp);
                    boolean lit = level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT);
                    boolean expect = tick == 14 || tick == 32;
                    LogUtils.getLogger().info("CROSS_WIRE tick={} input={} linked={} output={} lit={}",
                            tick, input, joint.isValid(), output, lit);
                    h.assertTrue(input == (expect || tick == 45 ? 15 : 0)
                            && output == (expect ? 15 : 0) && lit == expect, "Digital link at " + tick);
                }
                if (tick != 14 && tick != 32 && tick != 38 && tick != 45) return;
                double degrees = angle(right);
                boolean moved = port.moveOne(level);
                int out = src.countItem(Items.DIAMOND), in = dst.countItem(Items.DIAMOND);
                LogUtils.getLogger().info("CROSS_PORT tick={} yaw={} linked={} moved={} source={} target={} total={}",
                        tick, degrees, joint.isValid(), moved, out, in, out + in);
                if (tick == 14) yaw[0] = degrees;
                if (tick == 32) yaw[1] = degrees;
                if (tick == 45) {
                    var receiver = level.getCapability(Capabilities.ItemHandler.BLOCK, port.to, Direction.WEST);
                    boolean room = receiver != null && ItemHandlerHelper.insertItem(receiver, new ItemStack(Items.DIAMOND), true).isEmpty();
                    boolean disconnected = !joint.isValid();
                    anchor.remove();
                    MotionTests.release(right);
                    MotionTests.release(left);
                    for (var c : tickets) level.setChunkForced(c.x, c.z, false);
                    h.assertTrue(disconnected && room, "Invalid disconnected control");
                    h.assertTrue(yaw[0] > 1 && yaw[1] > yaw[0] + 2, "No measured bend during transfer");
                } else {
                    h.assertTrue(joint.isValid(), "Joint detached early");
                }
                h.assertTrue(moved == (tick == 14 || tick == 32), "Unexpected transfer at tick " + tick);
                h.assertTrue(out + in == 67 && out == (tick == 14 ? 4 : 3), "Inventory mismatch at tick " + tick);
                if (tick == 45) h.succeed();
            });
        }
    }
}
