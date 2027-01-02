package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * R3-4 full-body ring repair dispatcher. Bridges {@link WoundQueue}, {@link StageSupply},
 * {@link StormReserve}, {@link ThroatRouter}, and {@link GrowthChunk} with strict material
 * conservation (Δ == 0), P4 4-tier priority, ADR 0003 glass deflection, and P5 70-tick knockdown cooldown.
 */
final class RepairDispatch {
    private static final Logger LOG = LogUtils.getLogger();
    static final int MAX_ACTIVE_REPAIRS = 4;
    static final int MIN_FLIGHT_TICKS = 16;
    static final int MAX_FLIGHT_TICKS = 160;
    static final double FLIGHT_SPEED_BLOCKS_PER_TICK = 1.35;
    static final int DEFLECT_DURATION_TICKS = 44;

    record Lease(UUID flightId, BlockPos target, boolean fromReserve, long launchTick, int duration, boolean deflect) {}
    record TickSummary(int dispatched, int committed, int deflected, int released) {}

    private final WoundQueue queue;
    private final Map<BlockPos, Lease> leasesByWound = new HashMap<>();
    private final Map<UUID, BlockPos> woundByFlight = new HashMap<>();
    private boolean rebuiltFromSupply;

    RepairDispatch(StormRig rig) {
        this(new WoundQueue(rig));
    }

    RepairDispatch(WoundQueue queue) {
        this.queue = queue;
    }

    WoundQueue queue() {
        return queue;
    }

    void reset() {
        leasesByWound.clear();
        woundByFlight.clear();
        rebuiltFromSupply = false;
    }

    int activeLeaseCount() {
        return leasesByWound.size();
    }

    boolean isLeased(BlockPos pos) {
        return pos != null && leasesByWound.containsKey(pos);
    }

    /** Reconstructs active wound leases from persisted Format-2 flights after world reload. */
    void rebuildLeases(StageSupply supply) {
        leasesByWound.clear();
        woundByFlight.clear();
        for (var f : supply.flightsMap().values()) {
            var tgt = f.unit().target();
            if (tgt == null) continue;
            int phase = FlowPath.visualPhase(f.unit().visual());
            if (phase != FlowPath.PHASE_REPAIR_DIRECT
                    && phase != FlowPath.PHASE_REPAIR_RECALL
                    && phase != FlowPath.PHASE_LINED_DEFLECT) {
                continue;
            }
            var pos = tgt.pos().immutable();
            boolean deflect = phase == FlowPath.PHASE_LINED_DEFLECT;
            if (leasesByWound.putIfAbsent(pos, new Lease(f.unit().id(), pos, f.fromReserve(), tgt.launchTick(), tgt.duration(), deflect)) == null) {
                woundByFlight.put(f.unit().id(), pos);
            }
        }
        rebuiltFromSupply = true;
    }

    /** Releases a flight's wound lease; applies locked P5 70-tick cooldown on player knockdown. */
    Optional<BlockPos> releaseLease(UUID flightId, long nowTick, boolean applyKnockdownCooldown) {
        return releaseLease(flightId, null, nowTick, applyKnockdownCooldown);
    }

    /** Releases a flight's wound lease; falls back to {@code fallbackTarget} if knockdown precedes rebuildLeases. */
    Optional<BlockPos> releaseLease(UUID flightId, BlockPos fallbackTarget, long nowTick, boolean applyKnockdownCooldown) {
        var pos = flightId == null ? null : woundByFlight.remove(flightId);
        if (pos != null) {
            var lease = leasesByWound.get(pos);
            if (lease != null && flightId.equals(lease.flightId())) {
                leasesByWound.remove(pos);
            }
        }
        var cooldownPos = pos != null ? pos : (fallbackTarget != null ? fallbackTarget.immutable() : null);
        if (applyKnockdownCooldown && cooldownPos != null) {
            queue.recordKnockdown(cooldownPos, nowTick);
        }
        return Optional.ofNullable(cooldownPos);
    }

    static int flightDurationTicks(Vec3 launchPos, Vec3 targetCenter) {
        double dist = launchPos.distanceTo(targetCenter);
        int ticks = (int) Math.ceil(dist / FLIGHT_SPEED_BLOCKS_PER_TICK);
        return Math.clamp(ticks, MIN_FLIGHT_TICKS, MAX_FLIGHT_TICKS);
    }

    TickSummary tick(
            ServerLevel level,
            StageSupply supply,
            BodyWounds wounds,
            StormVolume volume,
            Vec3 center,
            double radius,
            BlockPos anchor,
            FeedThrottle throttle,
            Predicate<BlockPos> reserved,
            Predicate<BlockPos> connected) {
        if (level == null || !level.getServer().isSameThread() || level.noSave
                || supply == null || supply.isFailed() || supply.isBusy()
                || wounds == null || volume == null || center == null || anchor == null
                || !FlowPath.valid(center) || !FlowPath.valid(radius)) {
            return new TickSummary(0, 0, 0, 0);
        }
        long nowTick = level.getGameTime();
        if (throttle != null && !throttle.allowRepair(nowTick)) {
            return new TickSummary(0, 0, 0, 0);
        }
        long startNs = throttle != null ? throttle.begin() : 0L;
        if (!rebuiltFromSupply) {
            rebuildLeases(supply);
        }
        pruneOrphanLeases(supply);

        int committed = 0;
        int deflected = 0;
        int released = 0;
        int dispatched = 0;
        long clock = supply.time();

        // Step A: Process completed flights (arrivals & finished deflect bounces)
        var arrivals = new ArrayList<Lease>();
        for (var lease : leasesByWound.values()) {
            if (clock >= lease.launchTick() + lease.duration()) {
                arrivals.add(lease);
            }
        }
        var batchCells = new ArrayList<GrowthChunk.CellExpectation>();
        var batchFlights = new ArrayList<StageSupply.Flight>();
        var batchPrevStates = new ArrayList<BlockState>();
        var batchPositions = new ArrayList<BlockPos>();

        for (var lease : arrivals) {
            var f = supply.flightsMap().get(lease.flightId());
            if (f == null || f.unit().target() == null) {
                releaseLease(lease.flightId(), nowTick, false);
                released++;
                continue;
            }
            var tgt = f.unit().target();
            if (tgt.mode() == FlowPath.Target.MODE_DEFLECT) {
                if (retireToOrbitOrReserve(supply, f, clock)) {
                    releaseLease(lease.flightId(), nowTick, false);
                    released++;
                }
                continue;
            }
            var route = ThroatRouter.verifyBodyArrival(level, wounds, queue, volume, tgt.pos(), nowTick, reserved, connected);
            if (route == TissueRepair.Route.LINED_BLOCKED) {
                if (divertToDeflect(supply, f, tgt, clock)) {
                    deflected++;
                }
                continue;
            }
            if (route != TissueRepair.Route.REPAIR_DIRECT) {
                if (retireToOrbitOrReserve(supply, f, clock)) {
                    releaseLease(lease.flightId(), nowTick, false);
                    released++;
                }
                continue;
            }
            var at = tgt.pos();
            BlockState authored = authoredState(wounds, volume, at);
            if (authored == null || !canPlaceAt(level, at, authored)) {
                if (retireToOrbitOrReserve(supply, f, clock)) {
                    releaseLease(lease.flightId(), nowTick, false);
                    released++;
                }
                continue;
            }
            BlockState prev = level.getBlockState(at);
            if (level.setBlock(at, authored, Block.UPDATE_ALL)) {
                batchCells.add(new GrowthChunk.CellExpectation(at, authored, null));
                batchFlights.add(f);
                batchPrevStates.add(prev);
                batchPositions.add(at);
            }
        }

        if (!batchCells.isEmpty()) {
            boolean chunkConfirmed = false;
            var diskTouchedChunks = new LinkedHashSet<ChunkPos>();
            try {
                GrowthChunk.confirmBatch(level, batchCells, diskTouchedChunks);
                chunkConfirmed = true;
                for (int i = 0; i < batchFlights.size(); i++) {
                    var f = batchFlights.get(i);
                    supply.flightsMap().remove(f.unit().id());
                    supply.incrementPlaced();
                }
                supply.invalidateMotion();
                supply.persist();
                committed += finalizeCommittedWounds(level, wounds, volume, batchFlights, batchPositions, nowTick);
            } catch (StageSupplyFile.PreCommitException pre) {
                rollbackArrivalBatch(level, supply, batchFlights, batchPositions, batchPrevStates, diskTouchedChunks, true);
                LOG.warn("RepairDispatch arrival rolled back before commit: {}", pre.getMessage());
            } catch (RuntimeException ex) {
                if (!chunkConfirmed) {
                    rollbackArrivalBatch(level, supply, batchFlights, batchPositions, batchPrevStates, diskTouchedChunks, false);
                } else {
                    // P2-1: post-ATOMIC_MOVE failure leaves blocks & ledger on disk (supply.failed==true); clear stale leases.
                    finalizeCommittedWounds(level, wounds, volume, batchFlights, batchPositions, nowTick);
                }
                LOG.error("RepairDispatch arrival commit failed: {}", ex.getMessage());
            }
        }

        // Step B: Dispatch new repairs up to MAX_ACTIVE_REPAIRS
        while (leasesByWound.size() < MAX_ACTIVE_REPAIRS && !supply.isFailed()) {
            var selection = queue.selectWithLiningFeedback(
                    level, wounds, volume, anchor, nowTick, this::isLeased, reserved, connected,
                    head -> StormEyeLedger.sample(level, head));
            if (selection.ready().isEmpty()) {
                if (selection.newlyLined().isPresent()) {
                    BlockPos lined = selection.newlyLined().get();
                    Direction face = Direction.getNearest(
                            (anchor.getX() + 0.5) - (lined.getX() + 0.5),
                            (anchor.getY() + 0.5) - (lined.getY() + 0.5),
                            (anchor.getZ() + 0.5) - (lined.getZ() + 0.5));
                    if (dispatchDeflectFeedback(supply, lined, face, center, anchor, radius, clock)) {
                        deflected++;
                    }
                }
                break;
            }
            var cand = selection.ready().get();
            Direction face = cand.front().source().map(Direction::getOpposite).orElse(Direction.UP);
            if (!dispatchRepairForWound(supply, cand.pos(), face, center, anchor, radius, clock)) {
                break;
            }
            dispatched++;
        }

        if (dispatched > 0 || committed > 0 || deflected > 0) {
            LOG.info("REPAIR_DISPATCH tick={} dispatched={} committed={} deflected={} activeLeases={}",
                    nowTick, dispatched, committed, deflected, leasesByWound.size());
        }
        if (throttle != null) {
            if (dispatched > 0 || committed > 0 || deflected > 0 || released > 0) {
                throttle.recordRepair(nowTick, throttle.elapsed(startNs));
            } else {
                throttle.markRepairChecked(nowTick);
            }
        }
        return new TickSummary(dispatched, committed, deflected, released);
    }

    private void pruneOrphanLeases(StageSupply supply) {
        var it = leasesByWound.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var f = supply.flightsMap().get(e.getValue().flightId());
            if (f == null || f.unit().target() == null) {
                woundByFlight.remove(e.getValue().flightId());
                it.remove();
            }
        }
    }

    private boolean dispatchRepairForWound(
            StageSupply supply, BlockPos pos, Direction face, Vec3 center, BlockPos anchor, double radius, long clock) {
        // Tier 1 (inner/any orbit) -> Tier 2 (outer orbit) -> Tier 3 (StormReserve bulk) -> Tier 4 (cooledDebris)
        StageSupply.Flight orbitPick = pickOrbitFlight(supply, false);
        if (orbitPick == null) orbitPick = pickOrbitFlight(supply, true);
        if (orbitPick != null) {
            int phase = FlowPath.layer(orbitPick.unit().id()) >= 2
                    ? FlowPath.PHASE_REPAIR_RECALL : FlowPath.PHASE_REPAIR_DIRECT;
            return launchOrbitFlight(supply, orbitPick, pos, face, phase, FlowPath.Target.MODE_REPAIR, center, anchor, radius, clock);
        }
        var reserve = supply.reserve();
        var loose = reserve.takeLoose(ThroatRouter::isTier1to3, false);
        if (loose.isEmpty()) loose = reserve.takeLoose(ThroatRouter::isTier4, true);
        if (loose.isEmpty()) return false;

        var picked = loose.get();
        UUID synthId = UUID.randomUUID();
        final StageSupply.Flight flight;
        final int duration;
        try {
            BlockPos srcPos = BlockPos.containing(center);
            Vec3 launchPos = Vec3.atCenterOf(srcPos);
            var proj = supply.targetProjector() != null ? supply.targetProjector().project(pos, face) : null;
            duration = proj != null
                    ? flightDurationTicks(launchPos, proj.worldCenter())
                    : flightDurationTicks(Vec3.atCenterOf(anchor), Vec3.atCenterOf(pos));
            int palette = picked.debris() ? FlowPath.PALETTE_STORM : RingPalette.paletteFor(picked.state());
            short visual = FlowPath.packVisual(FlowPath.PHASE_REPAIR_RECALL, palette, 0);
            var tgt = new FlowPath.Target(pos, clock, duration, face, FlowPath.Target.MODE_REPAIR);
            var unit = new FlowPath.Unit(synthId, clock, launchPos, center, null, visual, tgt);
            flight = new StageSupply.Flight(unit, srcPos, BlockCargo.plain(picked.state()), -1L, picked.debris(), true);
        } catch (RuntimeException ex) {
            // P2-2: BlockCargo.plain / Unit validation failure before persist rolls back reserve cleanly.
            reserve.rollbackTake(picked.state(), picked.debris());
            return false;
        }
        supply.flightsMap().put(synthId, flight);
        supply.invalidateMotion();
        try {
            supply.persist();
            var imm = pos.immutable();
            leasesByWound.put(imm, new Lease(synthId, imm, true, clock, duration, false));
            woundByFlight.put(synthId, imm);
            return true;
        } catch (StageSupplyFile.PreCommitException pre) {
            supply.flightsMap().remove(synthId);
            supply.invalidateMotion();
            reserve.rollbackTake(picked.state(), picked.debris());
            supply.clearFailedAfterRollback();
            return false;
        }
    }

    private boolean dispatchDeflectFeedback(
            StageSupply supply, BlockPos pos, Direction face, Vec3 center, BlockPos anchor, double radius, long clock) {
        var orbitPick = pickOrbitFlight(supply, false);
        if (orbitPick == null) orbitPick = pickOrbitFlight(supply, true);
        if (orbitPick == null) return false;
        return launchOrbitFlight(supply, orbitPick, pos, face, FlowPath.PHASE_LINED_DEFLECT,
                FlowPath.Target.MODE_DEFLECT, center, anchor, radius, clock);
    }

    private boolean launchOrbitFlight(
            StageSupply supply, StageSupply.Flight prev, BlockPos pos, Direction face,
            int phase, int mode, Vec3 center, BlockPos anchor, double radius, long clock) {
        Vec3 launchWorld = FlowPath.position(prev.unit(), center, radius, clock);
        var proj = supply.targetProjector() != null ? supply.targetProjector().project(pos, face) : null;
        int duration = mode == FlowPath.Target.MODE_DEFLECT
                ? DEFLECT_DURATION_TICKS
                : (proj != null
                        ? flightDurationTicks(launchWorld, proj.worldCenter())
                        : flightDurationTicks(launchWorld.subtract(center), Vec3.atCenterOf(pos).subtract(Vec3.atCenterOf(anchor))));
        int palette = FlowPath.visualPalette(prev.unit().visual());
        int bias = FlowPath.visualCorruptionBias(prev.unit().visual());
        short visual = FlowPath.packVisual(phase, palette, bias);
        var tgt = new FlowPath.Target(pos, clock, duration, face, mode);
        var nextUnit = new FlowPath.Unit(prev.unit().id(), prev.unit().born(), prev.unit().source(),
                prev.unit().origin(), prev.unit().peel(), visual, tgt);
        var nextFlight = new StageSupply.Flight(nextUnit, prev.source(), prev.cargo(), -1L, prev.debris(), prev.fromReserve());
        supply.flightsMap().put(prev.unit().id(), nextFlight);
        supply.invalidateMotion();
        try {
            supply.persist();
            var imm = pos.immutable();
            leasesByWound.put(imm, new Lease(prev.unit().id(), imm, prev.fromReserve(), clock, duration, mode == FlowPath.Target.MODE_DEFLECT));
            woundByFlight.put(prev.unit().id(), imm);
            return true;
        } catch (StageSupplyFile.PreCommitException pre) {
            supply.flightsMap().put(prev.unit().id(), prev);
            supply.invalidateMotion();
            supply.clearFailedAfterRollback();
            return false;
        }
    }

    private boolean divertToDeflect(StageSupply supply, StageSupply.Flight prev, FlowPath.Target oldTgt, long clock) {
        int palette = FlowPath.visualPalette(prev.unit().visual());
        int bias = FlowPath.visualCorruptionBias(prev.unit().visual());
        short visual = FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, palette, bias);
        var tgt = new FlowPath.Target(oldTgt.pos(), clock, DEFLECT_DURATION_TICKS, oldTgt.face(), FlowPath.Target.MODE_DEFLECT);
        // P2-4: reset born to clock for reserve-recalled flights so positionOrbit does not jump to outer ring.
        long nextBorn = prev.fromReserve() ? clock : prev.unit().born();
        var nextUnit = new FlowPath.Unit(prev.unit().id(), nextBorn, prev.unit().source(),
                prev.unit().origin(), prev.unit().peel(), visual, tgt);
        var nextFlight = new StageSupply.Flight(nextUnit, prev.source(), prev.cargo(), -1L, prev.debris(), prev.fromReserve());
        supply.flightsMap().put(prev.unit().id(), nextFlight);
        supply.invalidateMotion();
        try {
            supply.persist();
            var imm = oldTgt.pos().immutable();
            leasesByWound.put(imm, new Lease(prev.unit().id(), imm, prev.fromReserve(), clock, DEFLECT_DURATION_TICKS, true));
            return true;
        } catch (StageSupplyFile.PreCommitException pre) {
            supply.flightsMap().put(prev.unit().id(), prev);
            supply.invalidateMotion();
            supply.clearFailedAfterRollback();
            return false;
        }
    }

    private boolean retireToOrbitOrReserve(StageSupply supply, StageSupply.Flight prev, long clock) {
        if (prev.fromReserve()) {
            supply.flightsMap().remove(prev.unit().id());
            supply.reserve().rollbackTake(prev.cargo().state(), prev.debris());
            supply.invalidateMotion();
            try {
                supply.persist();
                return true;
            } catch (StageSupplyFile.PreCommitException pre) {
                supply.reserve().takeLooseExact(prev.cargo().state(), prev.debris());
                supply.flightsMap().put(prev.unit().id(), prev);
                supply.invalidateMotion();
                supply.clearFailedAfterRollback();
                return false;
            }
        }
        int palette = FlowPath.visualPalette(prev.unit().visual());
        int bias = FlowPath.visualCorruptionBias(prev.unit().visual());
        short visual = FlowPath.packVisual(FlowPath.PHASE_ORBIT, palette, bias);
        var nextUnit = new FlowPath.Unit(prev.unit().id(), prev.unit().born(), prev.unit().source(),
                prev.unit().origin(), prev.unit().peel(), visual, null);
        var nextFlight = new StageSupply.Flight(nextUnit, prev.source(), prev.cargo(), -1L, prev.debris(), false);
        supply.flightsMap().put(prev.unit().id(), nextFlight);
        supply.invalidateMotion();
        try {
            supply.persist();
            return true;
        } catch (StageSupplyFile.PreCommitException pre) {
            supply.flightsMap().put(prev.unit().id(), prev);
            supply.invalidateMotion();
            supply.clearFailedAfterRollback();
            return false;
        }
    }

    private static StageSupply.Flight pickOrbitFlight(StageSupply supply, boolean outerOnly) {
        for (var f : supply.flightsMap().values()) {
            if (f.fromReserve() || f.shredStart() >= 0 || f.unit().target() != null) continue;
            if (FlowPath.visualPhase(f.unit().visual()) != FlowPath.PHASE_ORBIT) continue;
            boolean outer = FlowPath.layer(f.unit().id()) >= 2;
            if (outer != outerOnly) continue;
            if (ThroatRouter.isTier1to3(f.cargo().state())) return f;
        }
        return null;
    }

    private static BlockState authoredState(BodyWounds wounds, StormVolume volume, BlockPos pos) {
        int base = volume.stateAt(pos.getX(), pos.getY(), pos.getZ());
        BlockState[] palette = wounds.paletteFor(volume);
        if (base <= 0 || base >= palette.length) return null;
        return palette[base];
    }

    private static boolean canPlaceAt(ServerLevel level, BlockPos at, BlockState state) {
        if (!level.isInWorldBounds(at) || !level.isPositionEntityTicking(at)
                || !level.getWorldBorder().isWithinBounds(at)
                || level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) == null) {
            return false;
        }
        return level.getBlockState(at).isAir() && level.getBlockEntity(at) == null && state.canSurvive(level, at);
    }

    private int finalizeCommittedWounds(
            ServerLevel level, BodyWounds wounds, StormVolume volume,
            List<StageSupply.Flight> flights, List<BlockPos> positions, long nowTick) {
        int healedCount = 0;
        for (int i = 0; i < flights.size(); i++) {
            var f = flights.get(i);
            var at = positions.get(i);
            try {
                boolean authoritative = level.dimension() == StormGenerator.KEY && StormScars.bodyWounds() == wounds;
                boolean healed = authoritative
                        ? StormScars.commitAuthoritativeRepair(level, volume, at)
                        : wounds.commitRepair(level, volume, at);
                if (healed && (authoritative || StormScars.bodyWounds() == wounds)) {
                    StormScars.get(level).damageStore().recordAssimilated(at.immutable(), f.cargo());
                }
                releaseLease(f.unit().id(), at, nowTick, false);
                if (healed) healedCount++;
                else LOG.warn("RepairDispatch persisted flight {} at {} but wound ledger did not clear", f.unit().id(), at);
            } catch (RuntimeException ex) {
                releaseLease(f.unit().id(), at, nowTick, false);
                LOG.error("RepairDispatch wound commit failed at {} after ledger persist: {}", at, ex.getMessage());
            }
        }
        return healedCount;
    }

    private static void rollbackArrivalBatch(
            ServerLevel level, StageSupply supply, List<StageSupply.Flight> flights,
            List<BlockPos> positions, List<BlockState> prevStates, Set<ChunkPos> diskTouchedChunks, boolean restoreSupply) {
        var revertedToFlush = new ArrayList<GrowthChunk.CellExpectation>(positions.size());
        for (int i = positions.size() - 1; i >= 0; i--) {
            var pos = positions.get(i);
            var prev = prevStates.get(i);
            level.setBlock(pos, prev, Block.UPDATE_ALL);
            if (restoreSupply || (diskTouchedChunks != null && diskTouchedChunks.contains(new ChunkPos(pos)))) {
                revertedToFlush.add(new GrowthChunk.CellExpectation(pos, prev, null));
            }
            if (restoreSupply) {
                var f = flights.get(i);
                supply.flightsMap().put(f.unit().id(), f);
                supply.decrementPlaced();
            }
        }
        boolean reflushOk = true;
        if (!revertedToFlush.isEmpty()) {
            try {
                GrowthChunk.confirmBatch(level, revertedToFlush);
            } catch (RuntimeException flushEx) {
                reflushOk = false;
                supply.markFailed();
                LOG.error("RepairDispatch rollback chunk re-flush failed; supply paused: {}", flushEx.getMessage());
            }
        }
        if (restoreSupply) {
            supply.invalidateMotion();
            if (reflushOk) supply.clearFailedAfterRollback();
        }
    }
}
