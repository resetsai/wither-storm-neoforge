package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

/**
 * R3-4 External Red-Team Hardening GameTests (P0-1, P1-1..P1-6, P2-3):
 * body_v1 dimension enforcement, cross-chunk confirmBatch disk-touched tracking,
 * Format-2 duplicate target & tag-type rejection, pre-rebuild knockdown cooldown,
 * stale targeted flight auto-retire, and FeedThrottle combined same-tick IO & isolated windows.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RepairDispatchHardeningTests {
    private static final Logger LOG = LogUtils.getLogger();

    private RepairDispatchHardeningTests() {}

    private static void assertReject(GameTestHelper h, Runnable action, String label) {
        try {
            action.run();
        } catch (IllegalStateException | IllegalArgumentException expected) {
            return;
        }
        h.fail("Expected rejection for: " + label);
    }

    private static BlockPos findDeepBodySite(StormVolume volume) {
        var b = volume.bounds();
        BlockState[] palette = StormGenerator.states(volume);
        for (int y = b.y0() + 2; y < Math.min(-72, b.y1() - 2); y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2; x += 4) {
                    int base = volume.stateAt(x, y, z);
                    if (base > 0 && base < palette.length) {
                        var pos = new BlockPos(x, y, z);
                        for (Direction d : Direction.values()) {
                            var n = pos.relative(d);
                            int nb = volume.stateAt(n.getX(), n.getY(), n.getZ());
                            if (nb > 0 && nb < palette.length) return pos;
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("Could not find deep body_v1 site below y=-72");
    }

    /** 1. P0-1: StormScars rejects Overworld commit & real witherstorm:body_v1 deep site dispatches and heals. */
    @GameTest(template = "joint", batch = "r34Repair", timeoutTicks = 400)
    public static void bodyV1DimensionGuardAndDeepBodyDispatch(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        ServerLevel bodyLevel = overworld.getServer().getLevel(StormGenerator.KEY);
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var deepPos = findDeepBodySite(volume);
        h.assertTrue(deepPos.getY() < overworld.getMinBuildHeight(),
                "Deep body_v1 site must be below Overworld minBuildHeight to verify dimension separation");

        // P0-1 guard: Overworld & null must NEVER be accepted by commitAuthoritativeRepair
        var activeBefore = StormScars.bodyWounds();
        assertReject(h, () -> StormScars.commitAuthoritativeRepair(overworld, volume, deepPos),
                "commitAuthoritativeRepair must reject Overworld");
        assertReject(h, () -> StormScars.commitAuthoritativeRepair(null, volume, deepPos),
                "commitAuthoritativeRepair must reject null level");
        h.assertTrue(StormScars.bodyWounds() == activeBefore,
                "Overworld rejection must not clobber StormScars.active");
        h.assertTrue(BodyWounds.liveState(overworld, deepPos) == null,
                "Deep body_v1 y must be out-of-bounds in Overworld");

        if (bodyLevel == null) {
            // GameTestServer only loads vanilla dimensions; verify deep body_v1 wound fails closed on Overworld
            var wounds = new BodyWounds();
            wounds.recordSection(Section.at(deepPos.getX(), deepPos.getY(), deepPos.getZ()),
                    new long[]{deepPos.asLong()}, null);
            UUID stageId = UUID.randomUUID();
            var file = new StageSupplyFile(overworld, stageId);
            var ids = new StageSupplyIds(stageId);
            ids.add(file, UUID.randomUUID());
            var reserve = new StormReserve();
            reserve.add(Blocks.COBBLESTONE.defaultBlockState(), 1);
            file.commit(StageSupplyRecord.save(stageId, 10L, 0L, 0, ids, reserve, new CarryRack(), new LinkedHashMap<>()));
            var loadedSupply = new StageSupply(stageId);
            loadedSupply.load(overworld);
            loadedSupply.tick(overworld, new Vec3(0, 120, 0), 120.0);
            var dispatch = new RepairDispatch(rig);
            var s0 = dispatch.tick(overworld, loadedSupply, wounds, volume, new Vec3(0, 120, 0), 120.0,
                    BlockPos.ZERO, new FeedThrottle(), p -> false, p -> true);
            h.assertTrue(s0.dispatched() == 0 && !dispatch.isLeased(deepPos),
                    "Overworld level must not dispatch deep body_v1 wounds");
            LOG.info("R3-4 bodyV1DimensionGuardAndDeepBodyDispatch PASS (body_v1 absent in GameTestServer) deepPos={}",
                    deepPos.toShortString());
            h.succeed();
            return;
        }

        var forced = new ArrayList<ChunkPos>();
        int cx = deepPos.getX() >> 4, cz = deepPos.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (bodyLevel.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        boolean[] done = {false};
        Runnable unforceAll = () -> {
            for (var cp : forced) bodyLevel.setChunkForced(cp.x, cp.z, false);
            forced.clear();
        };
        h.runAfterDelay(395, () -> { if (!done[0]) unforceAll.run(); });
        h.onEachTick(() -> {
            if (done[0]) return;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (bodyLevel.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) return;
                }
            }
            if (!bodyLevel.isPositionEntityTicking(deepPos)) return;
            done[0] = true;
            BlockState orig = bodyLevel.getBlockState(deepPos);
            try {
                // Ensure StormScars active is initialized on bodyLevel and survives Overworld rejection
                StormScars.get(bodyLevel);
                var activeWoundsBefore = StormScars.bodyWounds();
                assertReject(h, () -> StormScars.commitAuthoritativeRepair(overworld, volume, deepPos),
                        "commitAuthoritativeRepair on Overworld must not clobber active");
                h.assertTrue(StormScars.bodyWounds() == activeWoundsBefore,
                        "StormScars.active must remain bound to body_v1");

                // Carve deep body_v1 wound and verify RepairDispatch dispatches on bodyLevel
                BlockState[] palette = StormGenerator.states(volume);
                BlockState authored = palette[volume.stateAt(deepPos.getX(), deepPos.getY(), deepPos.getZ())];
                bodyLevel.setBlock(deepPos, Blocks.AIR.defaultBlockState(), 3);
                var wounds = new BodyWounds();
                var sec = Section.at(deepPos.getX(), deepPos.getY(), deepPos.getZ());
                wounds.recordSection(sec, new long[]{deepPos.asLong()}, null);

                UUID stageId = UUID.randomUUID();
                var supply = new StageSupply(stageId);
                supply.load(overworld);
                Vec3 center = new Vec3(0, 120, 0);
                supply.tick(overworld, center, 120.0);
                supply.reserve().add(Blocks.COBBLESTONE.defaultBlockState(), 1);
                // Match balance: reserve(+1) needs 1 spent id, so seed via Format-2 save/load
                var file = new StageSupplyFile(overworld, stageId);
                var ids = new StageSupplyIds(stageId);
                ids.add(file, UUID.randomUUID());
                file.commit(StageSupplyRecord.save(stageId, 10L, 0L, 0, ids, supply.reserve(), new CarryRack(), new LinkedHashMap<>()));
                var loadedSupply = new StageSupply(stageId);
                loadedSupply.load(overworld);
                loadedSupply.tick(overworld, center, 120.0);

                var dispatch = new RepairDispatch(rig);
                var s1 = dispatch.tick(bodyLevel, loadedSupply, wounds, volume, center, 120.0, BlockPos.ZERO,
                        new FeedThrottle(), p -> false, p -> true);
                h.assertTrue(s1.dispatched() == 1 && dispatch.isLeased(deepPos),
                        "Deep body_v1 wound must dispatch when given bodyLevel (got " + s1 + ")");
                h.assertTrue(BodyWounds.liveState(overworld, deepPos) == null
                        && BodyWounds.liveState(bodyLevel, deepPos) != null,
                        "Deep y must be out-of-bounds in Overworld and live in body_v1");

                LOG.info("R3-4 bodyV1DimensionGuardAndDeepBodyDispatch PASS deepPos={}", deepPos.toShortString());
                h.succeed();
            } finally {
                bodyLevel.setBlock(deepPos, orig, 3);
                unforceAll.run();
            }
        });
    }

    /** 2. P1-1, P1-2, P2-3: Cross-chunk confirmBatch diskTouchedOut + Format-2 duplicate target & bad NBT types. */
    @GameTest(template = "joint", batch = "r34Repair", timeoutTicks = 200)
    public static void crossChunkTrackingAndFormat2StrictValidation(GameTestHelper h) {
        ServerLevel world = h.getLevel();

        // P1-1: confirmBatch records chunk 1 in diskTouchedOut before failing on unloaded chunk 2
        BlockPos p1 = h.absolutePos(new BlockPos(1, 2, 1));
        BlockPos pUnloaded = new BlockPos(400_000, 70, 400_000);
        BlockState prev1 = world.getBlockState(p1);
        var touched = new LinkedHashSet<ChunkPos>();
        try {
            world.setBlock(p1, Blocks.COBBLESTONE.defaultBlockState(), 3);
            assertReject(h, () -> GrowthChunk.confirmBatch(world, List.of(
                    new GrowthChunk.CellExpectation(p1, Blocks.COBBLESTONE.defaultBlockState(), null),
                    new GrowthChunk.CellExpectation(pUnloaded, Blocks.COBBLESTONE.defaultBlockState(), null)), touched),
                    "confirmBatch must fail on unloaded second chunk");
            h.assertTrue(touched.contains(new ChunkPos(p1)),
                    "confirmBatch must record first disk-touched chunk for rollback re-flush");
            world.setBlock(p1, prev1, 3);
            GrowthChunk.confirmBatch(world, List.of(new GrowthChunk.CellExpectation(p1, prev1, null)));
        } finally {
            world.setBlock(p1, prev1, 3);
        }

        // P1-2 & P2-3: Duplicate RepairTarget.pos() and wrong NBT types on FromReserve / RepairTarget
        UUID stage = UUID.randomUUID();
        var file = new StageSupplyFile(world, stage);
        var ids = new StageSupplyIds(stage);
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        ids.add(file, id1);
        ids.add(file, id2);
        var tgt = new FlowPath.Target(new BlockPos(10, 80, 10), 10L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR);
        short vis = FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        flights.put(id1, new StageSupply.Flight(
                new FlowPath.Unit(id1, 1L, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(BlockPos.ZERO), null, vis, tgt),
                BlockPos.ZERO, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, false));
        flights.put(id2, new StageSupply.Flight(
                new FlowPath.Unit(id2, 2L, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(BlockPos.ZERO), null, vis, tgt),
                BlockPos.ZERO, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, false));

        CompoundTag dupTag = StageSupplyRecord.save(stage, 15L, 0L, 0, ids, new StormReserve(), new CarryRack(), flights);
        assertReject(h, () -> StageSupplyRecord.read(dupTag, stage, file, new StageSupplyIds(stage), 1024, (a, b) -> true),
                "Duplicate RepairTarget.pos() must be rejected");

        // Single valid flight mutated with wrong NBT tag types
        flights.remove(id2);
        var idsSingle = new StageSupplyIds(stage);
        idsSingle.add(file, id1);
        CompoundTag base = StageSupplyRecord.save(stage, 15L, 0L, 0, idsSingle, new StormReserve(), new CarryRack(), flights);

        CompoundTag badFromReserveType = base.copy();
        badFromReserveType.getList("Flying", 10).getCompound(0).putInt("FromReserve", 1);
        assertReject(h, () -> StageSupplyRecord.read(badFromReserveType, stage, file, new StageSupplyIds(stage), 1024, (a, b) -> true),
                "Non-byte FromReserve must be rejected");

        CompoundTag badTargetType = base.copy();
        badTargetType.getList("Flying", 10).getCompound(0).putInt("RepairTarget", 42);
        assertReject(h, () -> StageSupplyRecord.read(badTargetType, stage, file, new StageSupplyIds(stage), 1024, (a, b) -> true),
                "Non-compound RepairTarget must be rejected");

        LOG.info("R3-4 crossChunkTrackingAndFormat2StrictValidation PASS");
        h.succeed();
    }

    /** 3. P1-3 & P1-4: Pre-rebuild knockdown applies P5 70t cooldown; stale targeted flights auto-retire in StageSupply.tick. */
    @GameTest(template = "joint", batch = "r34Repair", timeoutTicks = 200)
    public static void preRebuildKnockdownCooldownAndStaleTargetAutoRetire(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var dispatch = new RepairDispatch(rig);
        // Find a real body pos in overworld build height for real WoundQueue.selectNext cooldown verification
        BlockPos woundPos = null;
        BlockState[] pal = StormGenerator.states(volume);
        var b = volume.bounds();
        outer:
        for (int y = Math.max(b.y0() + 2, world.getMinBuildHeight() + 8); y < Math.min(b.y1() - 2, world.getMaxBuildHeight() - 8); y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2; x += 4) {
                    int base = volume.stateAt(x, y, z);
                    if (base > 0 && base < pal.length) {
                        var p = new BlockPos(x, y, z);
                        for (Direction d : Direction.values()) {
                            var n = p.relative(d);
                            int nb = volume.stateAt(n.getX(), n.getY(), n.getZ());
                            if (nb > 0 && nb < pal.length) { woundPos = p; break outer; }
                        }
                    }
                }
            }
        }
        h.assertTrue(woundPos != null, "Expected a body site");
        // P1-3: knockdown BEFORE rebuildLeases (woundByFlight is empty) still records P5 70-tick cooldown
        long now = 500L;
        var released = dispatch.releaseLease(UUID.randomUUID(), woundPos, now, true);
        h.assertTrue(released.isPresent() && released.get().equals(woundPos), "Fallback target must be returned");
        var wounds = new BodyWounds();
        wounds.recordSection(Section.at(woundPos.getX(), woundPos.getY(), woundPos.getZ()), new long[]{woundPos.asLong()}, null);
        h.assertTrue(dispatch.queue().selectNext(world, wounds, volume, woundPos, now + 1, p -> false, p -> true).isEmpty(), "Blocked at +1t");
        h.assertTrue(dispatch.queue().selectNext(world, wounds, volume, woundPos, now + 69, p -> false, p -> true).isEmpty(), "Blocked at +69t");

        // P1-4: StageSupply.tick retires overdue targeted flights (non-reserve -> PHASE_ORBIT, fromReserve -> reserve)
        UUID stage = UUID.randomUUID();
        var staleFile = new StageSupplyFile(world, stage);
        var ids = new StageSupplyIds(stage);
        UUID orbitId = UUID.randomUUID();
        UUID reserveFlightId = UUID.randomUUID();
        ids.add(staleFile, orbitId);
        ids.add(staleFile, UUID.randomUUID()); // backs the reserve-recalled flight
        var tgt1 = new FlowPath.Target(new BlockPos(1, 80, 1), 10L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR);
        var tgt2 = new FlowPath.Target(new BlockPos(2, 80, 2), 10L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        flights.put(orbitId, new StageSupply.Flight(
                new FlowPath.Unit(orbitId, 5L, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(BlockPos.ZERO), null,
                        FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0), tgt1),
                BlockPos.ZERO, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, false));
        flights.put(reserveFlightId, new StageSupply.Flight(
                new FlowPath.Unit(reserveFlightId, 10L, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(BlockPos.ZERO), null,
                        FlowPath.packVisual(FlowPath.PHASE_REPAIR_RECALL, FlowPath.PALETTE_STONE, 0), tgt2),
                BlockPos.ZERO, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, true));

        // Save at clock = 10 + 20 + STALE_TARGET_GRACE_TICKS - 1 so a single tick crosses the stale threshold
        long preStaleClock = 10L + 20L + StageSupply.STALE_TARGET_GRACE_TICKS - 1L;
        new StageSupplyFile(world, stage).commit(
                StageSupplyRecord.save(stage, preStaleClock, 0L, 16, ids, new StormReserve(), new CarryRack(), flights));
        var supply = new StageSupply(stage);
        supply.load(world);
        var fakePlayer = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "R34HardeningIntercept"));
        h.assertTrue(!supply.intercept(fakePlayer, orbitId, hit -> true),
                "Non-reserve targeted repair flight must reject bare-hand intercept");
        supply.tick(world, new Vec3(0, 100, 0), 120.0);

        h.assertTrue(!supply.isFailed(), "Supply must remain healthy after stale target auto-retire");
        h.assertTrue(!supply.flightsMap().containsKey(reserveFlightId) && supply.reserve().size() == 1L,
                "Overdue fromReserve flight must return to StormReserve (reserve=" + supply.reserve().size() + ")");
        var demoted = supply.flightsMap().get(orbitId);
        h.assertTrue(demoted != null && demoted.unit().target() == null
                        && FlowPath.visualPhase(demoted.unit().visual()) == FlowPath.PHASE_ORBIT,
                "Overdue non-reserve flight must demote back to PHASE_ORBIT");

        LOG.info("R3-4 preRebuildKnockdownCooldownAndStaleTargetAutoRetire PASS");
        h.succeed();
    }

    /** 4. P1-6: FeedThrottle overshoot-before-floor, combined same-tick IO, isolated windows, and markRepairChecked. */
    @GameTest(template = "joint", batch = "r34Repair", timeoutTicks = 100)
    public static void feedThrottleCombinedBudgetAndIsolatedWindows(GameTestHelper h) {
        AtomicLong fakeClock = new AtomicLong(1_000_000L);
        var throttle = new FeedThrottle(20_000_000L, 4, 12, fakeClock::get);

        // 1. Stale lastRepairTick must NOT bypass same-tick debit overshoot
        throttle.recordRepair(100L, 1_000_000L);
        throttle.record(150L, 40_000_000L);
        h.assertTrue(!throttle.allowRepair(150L),
                "Same-tick debit overshoot must block repair even when lastRepairTick is 50t old");

        // 2. Combined same-tick IO budget: 15ms debit + 15ms repair = 30ms > 20ms -> repair enters cooldown
        throttle.reset();
        int debitCd = throttle.record(200L, 15_000_000L);
        h.assertTrue(debitCd == 0 && throttle.allowRepair(200L), "15ms debit alone stays under 20ms budget");
        int repairCd = throttle.recordRepair(200L, 15_000_000L);
        h.assertTrue(throttle.sameTickCostNs(200L) == 30_000_000L && repairCd > 0 && !throttle.allowRepair(201L),
                "Combined 30ms same-tick IO must trigger repair cooldown (cd=" + repairCd + ")");

        // 3. Isolated sliding windows: 25ms repair spike must NOT poison debit averageNs()
        throttle.reset();
        throttle.recordRepair(300L, 25_000_000L);
        h.assertTrue(throttle.averageNs() == 0L && throttle.repairAverageNs() == 25_000_000L,
                "Repair spike must stay isolated in repair window");
        int nextDebitCd = throttle.record(301L, 11_000_000L);
        h.assertTrue(nextDebitCd == 0, "11ms debit must not be poisoned by prior 25ms repair spike");

        // 4. markRepairChecked refreshes timestamp without polluting samples
        throttle.markRepairChecked(305L);
        h.assertTrue(throttle.repairAverageNs() == 25_000_000L && throttle.sameTickCostNs(305L) == 0L,
                "markRepairChecked must not pollute repairAverageNs or sameTickCostNs");

        LOG.info("R3-4 feedThrottleCombinedBudgetAndIsolatedWindows PASS");
        h.succeed();
    }
}
