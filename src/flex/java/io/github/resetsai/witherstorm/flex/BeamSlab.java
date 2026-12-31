package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Shallow connected slab planning, per-layer resistance budget, breakup batch metadata,
 * and bonded-pet support protection for M6.2-A eye-beam lifts. */
final class BeamSlab {
    static final int MAX_RADIUS = 3;
    static final int MAX_PEEL_DELAY = 24;
    /** Bounded grace window in server ticks for brief mid-peel occlusion/hiccups. */
    static final int MAX_GRACE_TICKS = 6;
    static final int SIDE_LINK_COST = 3;
    static final int BACK_LINK_COST = 8;
    static final int BUDGET_PER_CELL = 9;
    static final int LAYER_COUPLING_PENALTY = 4;

    record Batch(UUID id, int totalCells, int paidCells, int resistance, int budget,
                 Direction face, Direction turn, boolean aborted) {
        Batch {
            if (id == null || totalCells < 1 || paidCells < 0 || paidCells > totalCells || face == null) {
                throw new IllegalArgumentException("Invalid breakup batch metadata");
            }
        }

        int remaining() {
            return totalCells - paidCells;
        }

        /** Clamps peel delay on partial abort so already-debited blocks do not hover invisibly. */
        int clampedDelay(int rawDelay) {
            return BeamSlab.clampAbortedDelay(rawDelay, paidCells, totalCells, aborted);
        }
    }

    static int weight(BlockState state) {
        if (state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.CLAY)) {
            return 2;
        }
        if (state.is(Blocks.OAK_LOG)) {
            return 4;
        }
        if (state.is(Blocks.DEEPSLATE)) {
            return 7;
        }
        return 6;
    }

    static int budgetFor(int cellCount) {
        return BUDGET_PER_CELL * Math.max(0, cellCount);
    }

    /** Exact resistance for a given surface layer depth (layer 0 preserves existing StormLift math). */
    static int layerResistance(int layerIndex, int linkCost, int materialLoad) {
        int depth = Math.max(0, layerIndex);
        return linkCost + materialLoad + depth * LAYER_COUPLING_PENALTY;
    }

    static int maxCells(int radius) {
        return 1 + 2 * radius * (radius + 1);
    }

    static int clampDelay(int rawDelay) {
        return Math.clamp(rawDelay, 0, MAX_PEEL_DELAY);
    }

    static int clampAbortedDelay(int rawDelay, int paidCells, int totalCells, boolean aborted) {
        int bounded = clampDelay(rawDelay);
        if (!aborted) {
            return bounded;
        }
        if (paidCells <= 0 || totalCells <= 1) {
            return 0;
        }
        int maxWait = Math.max(0, paidCells - 1);
        return Math.min(bounded, maxWait);
    }

    static FlowPath.Peel clampPeel(FlowPath.Peel original, int paidCells, int totalCells, boolean aborted) {
        return new FlowPath.Peel(original.face(), clampAbortedDelay(original.delay(), paidCells, totalCells, aborted));
    }

    static boolean withinGraceWindow(long paidAt, long gameTime) {
        if (paidAt == Long.MIN_VALUE) {
            return true;
        }
        long gap = gameTime - paidAt;
        return gap >= 0 && gap <= MAX_GRACE_TICKS;
    }

    /** True iff an alive OwnableEntity owned by the stage's bonded manager UUID stands on or touches block. */
    static boolean bondedPetOn(ServerLevel world, UUID stage, BlockPos block) {
        UUID ownerId = StormStage.bondId(world, stage);
        if (ownerId == null || !TendrilTrace.loaded(world, block)) {
            return false;
        }
        var zone = new AABB(block).inflate(1.0e-4);
        var search = zone.expandTowards(0.0, 0.0625, 0.0);
        return !world.getEntitiesOfClass(Entity.class, search,
                entity -> isBondedPet(ownerId, entity)
                        && zone.intersects(entity.getBoundingBox().expandTowards(0.0, -0.0625, 0.0))).isEmpty();
    }

    static boolean isBondedPet(UUID ownerId, Entity entity) {
        return ownerId != null
                && entity instanceof OwnableEntity pet
                && entity.isAlive()
                && !entity.isRemoved()
                && ownerId.equals(pet.getOwnerUUID());
    }

    static boolean nearBondOrPet(ServerLevel world, UUID stage, BlockPos block) {
        return StormStage.nearBond(world, stage, block) || bondedPetOn(world, stage, block);
    }

    private BeamSlab() {}
}
