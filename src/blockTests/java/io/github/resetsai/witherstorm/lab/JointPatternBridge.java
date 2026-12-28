package io.github.resetsai.witherstorm.lab;

import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.block.state.pattern.BlockPattern;
import net.minecraft.world.level.block.state.pattern.BlockPattern.BlockPatternMatch;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in experiment for one registered, vertical, 2+1 seam in the GameTest fixture.
 * Does not scan for nearby plots, modify Level lookup, copy blocks, or spawn entities.
 */
public final class JointPatternBridge {
    private static final ThreadLocal<JointPatternBridge> ACTIVE = new ThreadLocal<>();
    private final ServerLevel level;
    private final ServerSubLevel left, right;
    private final PhysicsConstraintHandle joint;
    private final BlockPos a, b;
    private final boolean allowBend;
    private boolean accepted;

    JointPatternBridge(ServerLevel level, ServerSubLevel left, ServerSubLevel right,
                       PhysicsConstraintHandle joint, boolean allowBend) {
        this.level = level;
        this.left = left;
        this.right = right;
        this.joint = joint;
        this.allowBend = allowBend;
        a = left.getPlot().getCenterBlock();
        b = right.getPlot().getCenterBlock();
    }

    <T> T duringPlacement(Supplier<T> place) {
        if (!(level.getServer() instanceof GameTestServer) || !level.getServer().isSameThread()
                || ACTIVE.get() != null) throw new IllegalStateException("Only a dedicated test placement is allowed");
        ACTIVE.set(this);
        try {
            return place.get();
        } finally {
            ACTIVE.remove();
        }
    }

    boolean accepted() { return accepted; }

    private boolean validPose() {
        if (!joint.isValid() || left == right || left.isRemoved() || right.isRemoved()
                || left.getLevel() != level || right.getLevel() != level) return false;
        // The entire hinge axis must still coincide. In flexible mode only yaw is free.
        for (int y : new int[]{1, 3}) {
            Vec3 l = left.logicalPose().transformPosition(Vec3.atCenterOf(a.above(y)).add(1.5, 0, 0));
            Vec3 r = right.logicalPose().transformPosition(Vec3.atCenterOf(b.above(y)).add(-.5, 0, 0));
            if (!(l.distanceTo(r) < .02)) return false;
            for (int z : new int[]{-1, 1}) {
                Vec3 expected = left.logicalPose().transformPosition(Vec3.atCenterOf(a.offset(2, y, z)));
                Vec3 actual = right.logicalPose().transformPosition(Vec3.atCenterOf(b.offset(0, y, z)));
                // For this 1.118-block lever arm, .40 permits about 20.6 degrees.
                if (!(expected.distanceTo(actual) < (allowBend ? .40 : .02))) return false;
            }
        }
        return true;
    }

    public static BlockPatternMatch fallback(BlockPattern pattern, LevelReader view, BlockPos trigger) {
        var scope = ACTIVE.get();
        if (scope == null || scope.accepted || view != scope.level
                || !scope.validPose()) return null;
        if (!trigger.equals(scope.a.offset(1, 3, 0)) && !trigger.equals(scope.b.above(3))) return null;
        return scope.match(pattern);
    }

    private BlockPatternMatch match(BlockPattern pattern) {
        if (pattern.getWidth() != 3 || pattern.getHeight() != 3 || pattern.getDepth() != 1) return null;
        var cache = BlockPattern.createLevelCache(level, false);
        var predicates = pattern.getPattern();
        for (int row = 0; row < 3; row++) for (int x = 0; x < 3; x++) {
            var virtual = a.offset(x, 3 - row, 0);
            var other = b.offset(x - 2, 3 - row, 0);
            var actual = x == 2 ? other : virtual;
            // Each logical cell must have an unambiguous owner, including the two air cells.
            if (!level.isEmptyBlock(x == 2 ? virtual : other)) return null;
            var cell = new BlockInWorld(level, actual, false);
            if (!predicates[0][row][x].test(cell)) return null;
            cache.put(virtual, cell);
        }
        // Vanilla reads getBlock(...).getPos() to clear the ingredients at their REAL addresses.
        var result = new BlockPatternMatch(a.above(3), Direction.NORTH, Direction.UP, cache, 3, 3, 1);
        for (int row = 0; row < 3; row++) for (int x = 0; x < 3; x++) {
            var expected = x == 2 ? b.above(3 - row) : a.offset(x, 3 - row, 0);
            if (!result.getBlock(x, row, 0).getPos().equals(expected)) return null;
        }
        accepted = true;
        return result;
    }
}
