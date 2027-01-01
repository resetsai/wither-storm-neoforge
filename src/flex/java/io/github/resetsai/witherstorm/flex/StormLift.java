package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** One layer, optionally folded once on a specified convex edge. A reverse breadth-first peel keeps the remaining
 * patch connected to its last cell (the actual point of aim). */
final class StormLift {
    static final int GRACE_TICKS = 4;
    static final int MAX_DEFER_TICKS = 16;
    static final int MAX_THROTTLE_DEFER_TICKS = 32;

    private final BeamSlab slab;
    private final UUID stage;
    private final long bond;
    private final ArrayList<UUID> debitedIds = new ArrayList<>();
    private long paidAt = Long.MIN_VALUE;
    private long deferredAt = Long.MIN_VALUE;
    private int deferredTicks;
    private int throttleDeferTicks;
    private int stallTicks;
    final Direction face;
    final int size, budget, resistance;

    static boolean material(BlockState state) {
        return BeamSlab.material(state);
    }

    static Direction secondary(Direction face, Vec3 toEye) {
        return BeamSlab.secondary(face, toEye);
    }

    StormLift(ServerPlayer player, UUID id, BlockPos center, Direction face, int radius) {
        this(player, id, center, face, radius, null);
    }

    StormLift(ServerPlayer player, UUID id, BlockPos center, Direction face, int radius, Direction turn) {
        this.stage = id;
        this.bond = StormStage.bondVersion(player.serverLevel(), id);
        this.slab = BeamSlab.plan(player, id, center, face, radius, turn);
        this.face = slab.face;
        this.size = slab.size;
        this.budget = slab.budget;
        this.resistance = slab.resistance;
    }

    BlockPos next() { return slab.queue.getLast(); }
    int paid() { return size - slab.queue.size(); }
    boolean done() { return slab.queue.isEmpty(); }
    Direction nextFace() { return slab.faces.get(next()); }

    Vec3 paymentPoint() {
        var p = Vec3.atCenterOf(next());
        // Aim just inside the exposed side, never through the nearer sheet.
        return nextFace() == face ? p : p.relative(nextFace(), .4975);
    }

    FlowPath.Peel peel() { return new FlowPath.Peel(nextFace(), slab.queue.size() - 1); }

    void acknowledge(BlockPos source, long time) {
        paidAt = time;
        deferredAt = Long.MIN_VALUE;
        deferredTicks = 0;
        throttleDeferTicks = 0;
        stallTicks = 0;
        require(next().equals(source), "光束实材与原格不一致");
        slab.queue.removeLast();
        slab.samples.put(source, Blocks.AIR.defaultBlockState());
    }

    void acknowledge(TendrilCut.Receipt receipt, long time) {
        acknowledge(receipt.source(), time);
        debitedIds.add(receipt.id());
    }

    List<UUID> debitedIds() { return List.copyOf(debitedIds); }
    List<BlockPos> cells() { return List.copyOf(slab.queue); }

    void markDeferred(long time) {
        if (!done() && deferredTicks < MAX_DEFER_TICKS && (deferredAt == Long.MIN_VALUE || time > deferredAt)) {
            deferredAt = time;
            deferredTicks++;
        }
    }

    /** Preserve active lift across FeedThrottle back-pressure ticks within a bounded budget. */
    void deferThrottle(long time) {
        if (paidAt != Long.MIN_VALUE && !done() && throttleDeferTicks < MAX_THROTTLE_DEFER_TICKS
                && (deferredAt == Long.MIN_VALUE || time > deferredAt)) {
            deferredAt = time;
            throttleDeferTicks++;
        }
    }

    boolean absorbStall() {
        if (done() || stallTicks >= GRACE_TICKS) return false;
        stallTicks++;
        return true;
    }

    boolean safe(ServerLevel world, ServerPlayer owner) {
        if (StormStage.bondVersion(world, stage) != bond || done()) return false;
        long now = world.getGameTime();
        if (paidAt != Long.MIN_VALUE && now - paidAt > GRACE_TICKS) {
            if (deferredAt == Long.MIN_VALUE || now - deferredAt > GRACE_TICKS
                    || now - paidAt > GRACE_TICKS + MAX_DEFER_TICKS + throttleDeferTicks) return false;
        }
        for (var sample : slab.samples.entrySet()) {
            var p = sample.getKey();
            if (!TendrilTrace.loaded(world, p) || world.getBlockState(p) != sample.getValue()
                    || world.getBlockEntity(p) != null) return false;
        }
        for (var p : slab.queue) if (owner.distanceToSqr(Vec3.atCenterOf(p)) > BeamSlab.MAX_RANGE * BeamSlab.MAX_RANGE
                || StormStage.nearBond(world, stage, p)
                || StormWork.nearBondedPet(world, stage, p)) return false;
        return StormStage.permittedTarget(world, stage, next());
    }

    String status() { return "已取 " + paid() + "/" + size + " 格，质量与连接 " + resistance + "/" + budget; }
}
