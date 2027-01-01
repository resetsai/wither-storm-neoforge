package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Repair material allowlist (locked P4) and ADR 0003 glass-lining debounce throat router.
 * Tiers 1-3 admit {@link BeamSlab#material(BlockState)} default solid states (natural terrain plus
 * {@code OAK_LOG} and {@code COBBLESTONE}), while tier 4 admits cooled debris (including
 * {@link ShellBlocks#STORM}) and never touches sealed container payloads.
 */
final class ThroatRouter {
    private ThroatRouter() {}

    /** P4 tiers 1-3 repair allowlist: natural terrain + OAK_LOG + COBBLESTONE, dry non-BE default states only. */
    static boolean isTier1to3(BlockState state) {
        return state != null
                && BeamSlab.material(state)
                && !state.hasBlockEntity()
                && state.getFluidState().isEmpty()
                && state == state.getBlock().defaultBlockState();
    }

    /** P4 tier-4 cooled debris allowlist: StormReserve.cooledDebris candidates (never BEs or fluids). */
    static boolean isTier4(BlockState state) {
        return state != null
                && (state.is(ShellBlocks.STORM.get()) || BlockCargo.supports(state.getBlock()))
                && !state.hasBlockEntity()
                && state.getFluidState().isEmpty();
    }

    /**
     * Legacy rig throat split routing (~0.3s compression decision): checks P4 tiers 1-3 allowlist,
     * refreshes ADR 0003 LINED_BLOCKED glass debounce state, and selects REPAIR_DIRECT,
     * LINED_BLOCKED (0.5-block micro-voxel spark deflect), or ORBIT_INJECTION.
     */
    static TissueRepair.Dispatch routeThroat(
            GrowthLedger ledger,
            FlexRig rig,
            BlockState candidate,
            Vec3 unitPos,
            Set<BlockPos> linedBlockedWounds) {
        if (!isTier1to3(candidate)) {
            return new TissueRepair.Dispatch(TissueRepair.Route.ORBIT_INJECTION, null, 0);
        }
        var wounds = ledger.tissue.wounds();
        linedBlockedWounds.removeIf(p -> !wounds.contains(p) || !ledger.front(rig, p).linedBlocked());
        BlockPos bestReady = null;
        double bestReadyDist = Double.MAX_VALUE;
        BlockPos newlyBlocked = null;
        double bestBlockedDist = Double.MAX_VALUE;
        for (var p : wounds) {
            var front = ledger.front(rig, p);
            double d = rig.projected().bounds(p).getCenter().distanceToSqr(unitPos);
            if (front.linedBlocked()) {
                if (linedBlockedWounds.add(p) && d < bestBlockedDist) {
                    bestBlockedDist = d;
                    newlyBlocked = p;
                }
                continue;
            }
            if (front.reason() == WoundFront.Reason.READY
                    && (d < bestReadyDist || d == bestReadyDist && (bestReady == null || p.compareTo(bestReady) < 0))) {
                bestReadyDist = d;
                bestReady = p;
            }
        }
        if (bestReady != null) return new TissueRepair.Dispatch(TissueRepair.Route.REPAIR_DIRECT, bestReady, 0);
        if (newlyBlocked != null) {
            return new TissueRepair.Dispatch(
                    TissueRepair.Route.LINED_BLOCKED, newlyBlocked, WoundFront.GLASS_DEFLECT_STANDOFF);
        }
        return new TissueRepair.Dispatch(TissueRepair.Route.ORBIT_INJECTION, null, 0);
    }

    /** Re-verify an in-flight rig repair unit on arrival; glass placed mid-flight triggers LINED_BLOCKED rebound. */
    static TissueRepair.Route verifyRepairArrival(
            GrowthLedger ledger,
            FlexRig rig,
            BlockPos target,
            Set<BlockPos> linedBlockedWounds) {
        var front = ledger.front(rig, target);
        if (front.linedBlocked()) {
            linedBlockedWounds.add(target);
            return TissueRepair.Route.LINED_BLOCKED;
        }
        linedBlockedWounds.remove(target);
        return front.reason() == WoundFront.Reason.READY
                ? TissueRepair.Route.REPAIR_DIRECT
                : TissueRepair.Route.ORBIT_INJECTION;
    }

    /**
     * Full-body 1:1 throat dispatch against {@link BodyWounds} + {@link WoundQueue}.
     * Respects P2 cold-chunk fail-closed semantics, P4 tiers 1-3 allowlist, and ADR 0003 glass debounce
     * (emitting LINED_BLOCKED with 0.5-block standoff on first glass-lined hit when no READY wound exists).
     */
    static TissueRepair.Dispatch routeBody(
            ServerLevel level,
            BodyWounds wounds,
            WoundQueue queue,
            StormVolume volume,
            BlockPos anchor,
            BlockState candidate,
            long nowTick,
            Predicate<BlockPos> leased,
            Predicate<BlockPos> reserved,
            Predicate<BlockPos> connected,
            IntFunction<StormEyeMask> eyeMaskSampler) {
        if (!level.getServer().isSameThread() || level.noSave || !isTier1to3(candidate)) {
            return new TissueRepair.Dispatch(TissueRepair.Route.ORBIT_INJECTION, null, 0);
        }
        WoundQueue.Selection selection = queue.selectWithLiningFeedback(
                level, wounds, volume, anchor, nowTick, leased, reserved, connected, eyeMaskSampler);
        if (selection.ready().isPresent()) {
            return new TissueRepair.Dispatch(TissueRepair.Route.REPAIR_DIRECT, selection.ready().get().pos(), 0);
        }
        if (selection.newlyLined().isPresent()) {
            return new TissueRepair.Dispatch(
                    TissueRepair.Route.LINED_BLOCKED,
                    selection.newlyLined().get(),
                    WoundFront.GLASS_DEFLECT_STANDOFF);
        }
        return new TissueRepair.Dispatch(TissueRepair.Route.ORBIT_INJECTION, null, 0);
    }

    /**
     * Full-body 1:1 arrival re-verification before committing repair.
     * Cold/unloaded target fails closed to ORBIT_INJECTION; glass lining triggers 100-tick debounce + rebound.
     */
    static TissueRepair.Route verifyBodyArrival(
            ServerLevel level,
            BodyWounds wounds,
            WoundQueue queue,
            StormVolume volume,
            BlockPos target,
            long nowTick,
            Predicate<BlockPos> reserved,
            Predicate<BlockPos> connected) {
        if (!level.getServer().isSameThread() || level.noSave) {
            return TissueRepair.Route.ORBIT_INJECTION;
        }
        Optional<WoundFront> inspected = wounds.inspect(level, volume, target, reserved, connected);
        if (inspected.isEmpty()) {
            return TissueRepair.Route.ORBIT_INJECTION;
        }
        WoundFront front = inspected.get();
        if (front.linedBlocked()) {
            int mask = front.reason() == WoundFront.Reason.GLASS_FACE ? WoundQueue.glassFaceMask(level, wounds, volume, target) : 0;
            queue.recordGlassLined(target, nowTick, mask);
            return TissueRepair.Route.LINED_BLOCKED;
        }
        queue.clearGlassDebounceSingle(target);
        return front.reason() == WoundFront.Reason.READY
                ? TissueRepair.Route.REPAIR_DIRECT
                : TissueRepair.Route.ORBIT_INJECTION;
    }
}
