package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class CrossSignalTests {
    private static final int WIDTH = 5;
    private static final int ITEMS = 3;

    private static ServerSubLevel deck(ServerLevel level, BlockPos root) {
        var blocks = new ArrayList<BlockPos>();
        for (int x = 0; x < WIDTH; x++) for (int z = 0; z < 5; z++) {
            var pos = root.offset(x, 0, z);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            blocks.add(pos);
        }
        return MotionTests.assemble(level, root, blocks);
    }

    private static Vector3d pivot(BlockPos base, int x) {
        return new Vector3d(base.getX() + x, base.getY() + 0.5, base.getZ() + 2.5);
    }

    // One circuit and one independent transfer lane per pair. All devices are
    // installed after assembly, so no powered state or transferred stack can survive from setup.
    private record Pair(String name, BlockPos source, BlockPos lamp) {
        BlockPos hopper() { return source.south(4); }
        BlockPos chest() { return lamp.south(4); }

        void install(ServerLevel level) {
            level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
            level.setBlockAndUpdate(chest(), Blocks.CHEST.defaultBlockState());
            level.setBlockAndUpdate(hopper(), Blocks.HOPPER.defaultBlockState()
                    .setValue(HopperBlock.FACING, Direction.EAST));
        }

        void start(ServerLevel level) {
            level.setBlockAndUpdate(source, Blocks.REDSTONE_BLOCK.defaultBlockState());
            ((HopperBlockEntity) level.getBlockEntity(hopper())).setItem(0, new ItemStack(Items.DIAMOND, ITEMS));
        }

        Observation inspect(ServerLevel level, int tick) {
            var supply = (HopperBlockEntity) level.getBlockEntity(hopper());
            var target = (ChestBlockEntity) level.getBlockEntity(chest());
            var observation = new Observation(
                    level.getBlockState(source.east()).is(Blocks.REDSTONE_LAMP),
                    level.getBlockState(lamp.west()).is(Blocks.REDSTONE_BLOCK),
                    level.getBlockEntity(hopper().east()) == target,
                    level.getBestNeighborSignal(lamp),
                    level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT),
                    level.getBlockState(hopper()).getValue(HopperBlock.ENABLED),
                    supply.countItem(Items.DIAMOND), target.countItem(Items.DIAMOND));
            LogUtils.getLogger().info("CROSS_SIGNAL tick={} pair={} source={} lamp={} {}", tick, name, source, lamp, observation);
            return observation;
        }
    }

    private record Observation(boolean seesLamp, boolean seesPower, boolean seesChest,
                               int signal, boolean lit, boolean enabled, int remaining, int delivered) {}

    private static double seamError(ServerSubLevel left, ServerSubLevel right, Pair pair) {
        Vec3 expected = left.logicalPose().transformPosition(Vec3.atCenterOf(pair.source.east()));
        Vec3 actual = right.logicalPose().transformPosition(Vec3.atCenterOf(pair.lamp));
        return expected.distanceTo(actual);
    }

    @GameTest(template = "joint", timeoutTicks = 100)
    public static void lockedJointNeighbours(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var tickets = new ArrayList<ChunkPos>();
        for (int x = 30; x <= 31; x++) for (int z = 3; z <= 4; z++) {
            if (level.setChunkForced(x, z, true)) tickets.add(new ChunkPos(x, z));
        }
        var root = new BlockPos(491, 110, 56);
        var left = deck(level, root);
        var right = deck(level, root.east(WIDTH));
        var a = left.getPlot().getCenterBlock();
        var b = right.getPlot().getCenterBlock();
        var physics = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
        var anchor = physics.addConstraint(null, left, new FixedConstraintConfiguration(
                pivot(root, 0), pivot(a, 0), new Quaterniond()));
        var joint = physics.addConstraint(left, right, new FixedConstraintConfiguration(
                pivot(a, WIDTH), pivot(b, 0), new Quaterniond()));
        joint.setContactsEnabled(false);

        var cross = new Pair("joint", a.east(WIDTH - 1).above(), b.above());
        var pairs = List.of(new Pair("left", a.above(), a.east().above()),
                new Pair("right", b.east(3).above(), b.east(4).above()), cross);
        var on = new ArrayList<Observation>();
        var off = new ArrayList<Observation>();
        for (var pair : pairs) pair.install(level);
        h.runAfterDelay(8, () -> {
            for (var pair : pairs) {
                var before = pair.inspect(level, 8);
                h.assertTrue(!before.lit && before.signal == 0 && before.remaining + before.delivered == 0,
                        "Nonempty or powered initial fixture: " + pair.name);
            }
            for (var pair : pairs) pair.start(level);
        });
        double[] maxError = {0};
        for (int tick : new int[]{10, 24, 48, 62}) {
            h.runAfterDelay(tick, () -> {
                double lightError = seamError(left, right, cross);
                double transferError = seamError(left, right, new Pair("transfer", cross.hopper(), cross.chest()));
                maxError[0] = Math.max(maxError[0], Math.max(lightError, transferError));
                LogUtils.getLogger().info("CROSS_SIGNAL tick={} jointValid={} lightError={} transferError={}",
                        tick, joint.isValid(), lightError, transferError);
                for (var pair : pairs) {
                    var sample = pair.inspect(level, tick);
                    if (tick == 48) on.add(sample);
                    if (tick == 62) off.add(sample);
                }
                if (tick == 48) for (var pair : pairs) level.removeBlock(pair.source, false);
                if (tick != 62) return;

                boolean locked = anchor.isValid() && joint.isValid();
                joint.remove();
                anchor.remove();
                MotionTests.release(right);
                MotionTests.release(left);
                for (var chunk : tickets) level.setChunkForced(chunk.x, chunk.z, false);
                h.assertTrue(locked && maxError[0] < 0.02, "Decks lost alignment: " + maxError[0]);
                h.assertTrue(!cross.source.east().equals(cross.lamp), "Test requires distinct plot addresses");
                for (int i = 0; i < pairs.size(); i++) {
                    var powered = on.get(i);
                    var finalState = off.get(i);
                    var name = pairs.get(i).name;
                    h.assertTrue(powered.enabled && finalState.enabled, "Hopper locked: " + name);
                    h.assertTrue(powered.remaining + powered.delivered == ITEMS &&
                            finalState.remaining + finalState.delivered == ITEMS, "Item count changed: " + name);
                    h.assertTrue(!finalState.lit && finalState.signal == 0, "Lamp did not turn off: " + name);
                    if (pairs.get(i) == cross) {
                        h.assertTrue(!powered.seesLamp && !powered.seesPower && !powered.seesChest,
                                "Joint unexpectedly connected vanilla neighbour queries");
                        h.assertTrue(!powered.lit && powered.signal == 0, "Unexpected redstone bridge");
                        h.assertTrue(finalState.delivered == 0, "Unexpected hopper bridge");
                    } else {
                        h.assertTrue(powered.seesLamp && powered.seesPower && powered.seesChest,
                                "Same-plot neighbour lookup failed: " + name);
                        h.assertTrue(powered.lit && powered.signal == 15, "Same-plot redstone failed: " + name);
                        h.assertTrue(powered.delivered == ITEMS, "Same-plot hopper failed: " + name);
                    }
                }
                h.succeed();
            });
        }
    }
}
