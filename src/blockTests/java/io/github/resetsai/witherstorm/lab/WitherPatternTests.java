package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Dedicated server interoperability test. No manual entity construction. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class WitherPatternTests {
    enum Case {
        WORLD, SINGLE, SPLIT, ALIGNED, BENT_STRICT, BENT_LOGICAL, LAST_RIGHT,
        OBSTRUCTED, OVERLAP, DETACHED, WRONG_SKULL, TOO_FAR;

        int yaw() {
            return switch (this) {
                case TOO_FAR -> 35;
                case BENT_STRICT, BENT_LOGICAL, LAST_RIGHT -> 18;
                default -> 0;
            };
        }
        boolean flexible() { return this == BENT_LOGICAL || this == LAST_RIGHT || this == TOO_FAR; }
        boolean adapted() { return this == ALIGNED || this == BENT_LOGICAL || this == LAST_RIGHT; }
    }

    private static Vector3d pivot(BlockPos base, int dx) {
        return new Vector3d(base.getX() + dx, base.getY() + .5, base.getZ() + .5);
    }

    private static ServerSubLevel deck(ServerLevel level, BlockPos root, int min, int max) {
        var cells = new ArrayList<BlockPos>();
        for (int x = min; x <= max; x++) for (int z = -1; z <= 1; z++) {
            var pos = root.offset(x, 0, z);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            cells.add(pos);
        }
        return MotionTests.assemble(level, root, cells);
    }

    private static class Trial {
        final Case mode;
        final ServerLevel level;
        final BlockPos root, a, b;
        ServerSubLevel left, right;
        PhysicsConstraintHandle anchor, joint;

        Trial(Case mode, ServerLevel level) {
            this.mode = mode;
            this.level = level;
            root = new BlockPos(728 + 8 * mode.ordinal(), 110, 40);
            var physics = SubLevelContainer.getContainer(level).physicsSystem().getPipeline();
            if (mode != Case.WORLD) {
                left = deck(level, root, -1, mode == Case.SINGLE ? 3 : 1);
                a = left.getPlot().getCenterBlock();
                anchor = physics.addConstraint(null, left, new FixedConstraintConfiguration(
                        pivot(root, 0), pivot(a, 0), new Quaterniond()));
            } else {
                a = root;
                level.setBlockAndUpdate(root.east(), Blocks.STONE.defaultBlockState());
            }
            if (mode == Case.WORLD || mode == Case.SINGLE) {
                b = null;
                return;
            }
            right = deck(level, root.east(2), 0, 1);
            b = right.getPlot().getCenterBlock();
            joint = physics.addConstraint(left, right, new FixedConstraintConfiguration(
                    pivot(a, 2), pivot(b, 0), new Quaterniond().rotationY(Math.toRadians(mode.yaw()))));
            joint.setContactsEnabled(false);
        }

        BlockPos at(int x, int y) {
            return x == 2 && b != null ? b.above(y) : a.offset(x, y, 0);
        }

        Vec3 world(BlockPos pos) {
            var center = Vec3.atCenterOf(pos);
            return left == null ? center : left.logicalPose().transformPosition(center);
        }

        void test(GameTestHelper h) {
            double gap = right == null ? 0 : world(a.offset(2, 3, 0)).distanceTo(
                    right.logicalPose().transformPosition(Vec3.atCenterOf(b.above(3))));
            double measuredYaw = 0;
            if (right != null) {
                var v = Vec3.atCenterOf(b);
                var axis = right.logicalPose().transformPosition(v.add(1, 0, 0)).subtract(right.logicalPose().transformPosition(v));
                measuredYaw = Math.toDegrees(Math.atan2(Math.abs(axis.z), axis.x));
            }
            h.assertTrue(joint == null || joint.isValid() && Math.abs(measuredYaw - mode.yaw()) < .2
                    && Math.abs(gap - Math.sin(Math.toRadians(mode.yaw()) / 2)) < .02, "Deck alignment " + gap);
            int last = mode == Case.LAST_RIGHT ? 2 : 1;
            var sand = Blocks.SOUL_SAND.defaultBlockState();
            var skull = Blocks.WITHER_SKELETON_SKULL.defaultBlockState();
            level.setBlockAndUpdate(at(1, 1), sand);
            for (int x = 0; x < 3; x++) {
                level.setBlockAndUpdate(at(x, 2), sand);
                if (x != last) level.setBlockAndUpdate(at(x, 3), skull);
            }

            if (mode == Case.WRONG_SKULL) level.setBlockAndUpdate(b.above(3), Blocks.SKELETON_SKULL.defaultBlockState());
            if (mode == Case.OBSTRUCTED) level.setBlockAndUpdate(b.above(), Blocks.STONE.defaultBlockState());
            if (mode == Case.OVERLAP) level.setBlockAndUpdate(a.offset(2, 2, 0), Blocks.STONE.defaultBlockState());
            if (mode == Case.DETACHED) {
                joint.remove();
                h.assertTrue(!joint.isValid(), "Joint not detached");
            }
            var before = level.getEntities(EntityType.WITHER, e -> true);
            var items = level.getEntities(EntityType.ITEM, e -> true);
            var player = MotionTests.player(level);
            var stack = new ItemStack(Items.WITHER_SKELETON_SKULL);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var support = at(last,2);
            var position = last == 2 ? right.logicalPose().transformPosition(Vec3.atCenterOf(support)) : world(support);
            player.setPos(position.add(0, 1.5, 1.5));
            player.setXRot(75);
            var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0, .5, 0), Direction.UP, support, false);
            var adapter = right == null || mode == Case.SPLIT ? null :
                    new JointPatternBridge(level, left, right, joint, mode.flexible());
            Supplier<InteractionResult> place = () ->
                    player.gameMode.useItemOn(player, level, stack, InteractionHand.MAIN_HAND, hit);
            var placed = adapter == null ? place.get() : adapter.duringPlacement(place);
            var added = level.getEntities(EntityType.WITHER, e -> !before.contains(e));
            try {
                var drops = level.getEntities(EntityType.ITEM, e -> !items.contains(e));
                double offset = added.isEmpty() ? -1 : added.getFirst().position().distanceTo(world(at(1, 1)));
                int remaining = 0;
                for (int x = 0; x < 3; x++) for (int y = 1; y <= 3; y++) {
                    if ((x == 1 || y != 1) && !level.isEmptyBlock(at(x,y))) remaining++;
                }
                LogUtils.getLogger().info("PATTERN_RESULT mode={} yaw={} gap={} mapped={} placed={} spawned={} remaining={} drops={} offset={}",
                        mode, measuredYaw, gap, adapter != null && adapter.accepted(), placed, added.size(), remaining, drops.size(), offset);
                boolean expect = mode == Case.WORLD || mode == Case.SINGLE || mode.adapted();
                h.assertTrue((adapter != null && adapter.accepted()) == mode.adapted(), "Wrong adapter decision " + mode);
                if (mode == Case.OBSTRUCTED || mode == Case.OVERLAP) {
                    var stone = mode == Case.OBSTRUCTED ? b.above() : a.offset(2, 2, 0);
                    h.assertTrue(level.getBlockState(stone).is(Blocks.STONE), "Unrelated block consumed");
                }
                h.assertTrue(placed.consumesAction() && stack.isEmpty(), "Last skull not placed " + mode);
                h.assertTrue(added.size() == (expect ? 1 : 0) && remaining == (expect ? 0 : 7),
                        "Unexpected match " + mode + " " + added.size() + "/" + remaining);
                h.assertTrue(drops.isEmpty(), "Unexpected drops " + mode);
                h.assertTrue(!expect || Math.abs(offset - .05) < .02, "Spawned far from support " + offset);
                if (!expect) {
                    for (int x = 0; x < 3; x++) {
                        var head = mode == Case.WRONG_SKULL && x == 2 ? Blocks.SKELETON_SKULL : Blocks.WITHER_SKELETON_SKULL;
                        h.assertTrue(level.getBlockState(at(x, 3)).is(head) && level.getBlockState(at(x, 2)).is(Blocks.SOUL_SAND),
                                "Failed match changed column " + x + " in " + mode);
                    }
                    h.assertTrue(level.getBlockState(at(1, 1)).is(Blocks.SOUL_SAND), "Lost support in " + mode);
                }
            } finally {
                added.forEach(e -> e.discard());
            }
        }

        void close() {
            if (joint != null && joint.isValid()) joint.remove();
            if (anchor != null) anchor.remove();
            if (right != null && !right.isRemoved()) MotionTests.release(right);
            if (left != null && !left.isRemoved()) MotionTests.release(left);
            if (mode == Case.WORLD) {
                for (int x = 0; x < 3; x++) for (int y = 3; y >= 1; y--) level.removeBlock(at(x,y), false);
                level.removeBlock(root.east(), false);
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 150)
    public static void skullAcrossJoint(GameTestHelper h) {
        var level = h.getLevel();
        var server = level.getServer();
        h.assertTrue(server instanceof GameTestServer, "Dedicated GameTest only");
        var forced = new ArrayList<ChunkPos>();
        for (int x = 45; x <= 51; x++) {
            if (level.setChunkForced(x, 2, true)) forced.add(new ChunkPos(x, 2));
        }
        var trials = new ArrayList<Trial>();
        for (var mode : Case.values()) trials.add(new Trial(mode, level));
        h.runAfterDelay(80, () -> {
            var difficulty = level.getDifficulty();
            try {
                if (difficulty == Difficulty.PEACEFUL) server.setDifficulty(Difficulty.NORMAL, true);
                for (var trial : trials) trial.test(h);
            } finally {
                if (difficulty == Difficulty.PEACEFUL) server.setDifficulty(difficulty, true);
                trials.forEach(Trial::close);
                for (var pos : forced) level.setChunkForced(pos.x, pos.z, false);
            }
            h.succeed();
        });
    }
}
