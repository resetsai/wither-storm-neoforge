package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Connected one-layer (optionally single-fold convex-edge) slab plan and resistance budget. */
final class BeamSlab {
    static final int MIN_RADIUS = 1;
    static final int MAX_RADIUS = 3;
    static final int BUDGET_PER_CELL = 9;
    static final int BACK_SUPPORT_COST = 8;
    static final int SIDE_SUPPORT_COST = 3;
    static final double MAX_RANGE = 128.0;
    private static final double SECONDARY_MIN_COS = 0.10;
    private static final Direction[] SIDES = Direction.values();

    final Direction face;
    final int size, budget, resistance;
    final HashMap<BlockPos, BlockState> samples;
    final HashMap<BlockPos, Direction> faces;
    final ArrayDeque<BlockPos> queue;

    private BeamSlab(Direction face, HashMap<BlockPos, BlockState> samples,
                     HashMap<BlockPos, Direction> faces, ArrayDeque<BlockPos> queue,
                     int budget, int resistance) {
        this.face = face;
        this.samples = samples;
        this.faces = faces;
        this.queue = queue;
        this.size = queue.size();
        this.budget = budget;
        this.resistance = resistance;
    }

    // Precisely the plain beam palette plus existing cargo types. No change to
    // old single-cell, arm, assimilation or player build authorizations.
    static boolean material(BlockState state) {
        return BeamExcavation.natural(state) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.OAK_LOG);
    }

    static int effectiveBudget(int budget, double gain) {
        return (int) Math.floor(budget * Math.clamp(gain, 0., 1.));
    }

    static int weight(BlockState state) {
        if (state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.CLAY)) return 2;
        if (state.is(Blocks.OAK_LOG)) return 4;
        if (state.is(Blocks.DEEPSLATE)) return 7;
        return 6;
    }

    /** The second normal faces the eye too. No unfolding an arbitrarily
     * branching wall, no turning away from the eye or past a second edge. */
    static Direction secondary(Direction face, Vec3 toEye) {
        Direction best = null;
        double projected = SECONDARY_MIN_COS * toEye.length();
        for (var side : SIDES) {
            if (side.getAxis() == face.getAxis()) continue;
            double dot = toEye.dot(Vec3.atLowerCornerOf(side.getNormal()));
            if (dot > projected) { best = side; projected = dot; }
        }
        require(best != null, "视角过正，不能确认第二暴露面");
        return best;
    }

    static BeamSlab plan(ServerPlayer player, UUID stage, BlockPos center, Direction face, int radius, Direction turn) {
        var world = player.serverLevel();
        var samples = new HashMap<BlockPos, BlockState>();
        var faces = new HashMap<BlockPos, Direction>();
        var queue = new ArrayDeque<BlockPos>();
        require(radius >= MIN_RADIUS && radius <= MAX_RADIUS && StormStage.bondVersion(world, stage) >= 0,
                "仅允许本场 1～3 格的表面授权");
        require(material(read(world, samples, center)) && read(world, samples, center.relative(face)).isAir(),
                "中心没有朝向眼部的暴露面");
        require(turn == null || turn.getAxis() != face.getAxis() && read(world, samples, center.relative(turn)).isAir(),
                "瞄点必须位于朝眼的凸棱上");
        faces.put(center.immutable(), face);
        queue.add(center.immutable());
        int load = 0;
        var pending = new ArrayDeque<>(queue);
        while (!pending.isEmpty()) {
            var p = pending.removeFirst();
            require(player.distanceToSqr(Vec3.atCenterOf(p)) <= MAX_RANGE * MAX_RANGE
                    && world.mayInteract(player, p)
                    && StormStage.permittedTarget(world, stage, p), "表面包含未授权、被占用或未知的格子");
            var normal = faces.get(p);
            require(read(world, samples, p.relative(normal, 2)).isAir(), "牵引面前方缺少两格脱离空间");
            load += weight(samples.get(p));
            for (var side : SIDES) {
                var q = p.relative(side);
                if (read(world, samples, q).isAir() || faces.containsKey(q) || q.distManhattan(center) > radius) continue;
                var next = normal;
                if (side == normal.getOpposite()) {
                    // Only the edge through the target can lead around to the second sheet.
                    if (turn == null || normal != face || p.get(turn.getAxis()) != center.get(turn.getAxis())
                            || !read(world, samples, p.relative(turn)).isAir()) continue;
                    next = turn;
                } else if (turn != null && normal == face && side == turn
                        && p.get(turn.getAxis()) == center.get(turn.getAxis())) continue;
                else if (turn != null && normal == turn && side == face
                        && q.get(face.getAxis()) == center.get(face.getAxis())) continue;
                if (!read(world, samples, q.relative(next)).isAir()) continue;
                faces.put(q, next);
                queue.add(q);
                pending.add(q);
            }
        }
        require(turn == null || faces.containsValue(turn), "第二面没有朝眼相连的格子");
        int size = queue.size();
        require(size <= 1 + 2 * radius * (radius + 1), "取料超过单层折面范围");
        int cost = 0;
        for (var p : queue) for (var side : SIDES) {
            var q = p.relative(side);
            if (!faces.containsKey(q) && !samples.get(q).isAir())
                cost += side == faces.get(p).getOpposite() ? BACK_SUPPORT_COST : SIDE_SUPPORT_COST;
        }
        int budget = BUDGET_PER_CELL * size;
        int resistance = cost + load;
        require(resistance < budget, "受力不足，质量与连接 " + resistance + " 达到试验阈值 " + budget);
        return new BeamSlab(face, samples, faces, queue, budget, resistance);
    }

    private static BlockState read(ServerLevel world, Map<BlockPos, BlockState> samples, BlockPos p) {
        return samples.computeIfAbsent(p, key -> {
            require(TendrilTrace.loaded(world, key), "取料表面或相邻区域未激活");
            var state = world.getBlockState(key);
            require((state.isAir() || material(state)) && world.getBlockEntity(key) == null,
                    "取料面接触设备、流体、高抗性或未授权材料");
            return state;
        });
    }
}
