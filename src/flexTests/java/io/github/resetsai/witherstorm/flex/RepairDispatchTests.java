package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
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
 * R3-4 Dedicated GameTests: RepairDispatch direct orbit repair, StormReserve Tier-3/4 recall +
 * conservation + P1 intercept rejection, ADR 0003 glass-lining deflect + debounce + RingKnockdown
 * immunity, P5 70-tick knockdown cooldown, and Format-1/Format-2 persistence fail-closed matrix.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RepairDispatchTests {
    private static final Logger LOG = LogUtils.getLogger();
    private static final double RING_RADIUS = 120.0;

    private RepairDispatchTests() {}

    private record SitePair(BlockPos wound, BlockPos support, BlockState authoredWound, BlockState authoredSupport) {}

    private static List<SitePair> findBodySites(StormVolume volume, ServerLevel world, int needed, int skip) {
        var b = volume.bounds();
        int yStart = Math.max(b.y0() + 2, world.getMinBuildHeight() + 8);
        int yEnd = Math.min(b.y1() - 2, world.getMaxBuildHeight() - 8);
        BlockState[] palette = StormGenerator.states(volume);
        var found = new ArrayList<SitePair>();
        int targetCount = needed + skip;
        for (int y = yStart; y < yEnd && found.size() < targetCount; y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2 && found.size() < targetCount; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2 && found.size() < targetCount; x += 4) {
                    int base = volume.stateAt(x, y, z);
                    if (base <= 0 || base >= palette.length) continue;
                    var pos = new BlockPos(x, y, z);
                    if (found.stream().anyMatch(e -> e.wound().distManhattan(pos) < 4)) continue;
                    for (Direction dir : Direction.values()) {
                        var n = pos.relative(dir);
                        int nb = volume.stateAt(n.getX(), n.getY(), n.getZ());
                        if (nb > 0 && nb < palette.length) {
                            found.add(new SitePair(pos, n, palette[base], palette[nb]));
                            break;
                        }
                    }
                }
            }
        }
        if (found.size() < targetCount) throw new IllegalStateException("Could not find " + targetCount + " body sites");
        return new ArrayList<>(found.subList(skip, targetCount));
    }

    private static final java.util.Map<ChunkPos, Integer> FORCED_REFS = new java.util.HashMap<>();

    private static void forceChunks(ServerLevel world, BlockPos center, List<ChunkPos> forced) { forceChunks(world, center, 1, forced); }
    private static void forceChunks(ServerLevel world, BlockPos center, int r, List<ChunkPos> forced) {
        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            var cp = new ChunkPos(cx + dx, cz + dz);
            if (!forced.contains(cp)) { forced.add(cp); if (FORCED_REFS.merge(cp, 1, Integer::sum) == 1) world.setChunkForced(cp.x, cp.z, true); }
        }
    }

    private static void releaseForced(ServerLevel world, List<ChunkPos> forced) {
        for (var cp : forced) if (FORCED_REFS.merge(cp, -1, Integer::sum) <= 0) { FORCED_REFS.remove(cp); world.setChunkForced(cp.x, cp.z, false); }
        forced.clear();
    }

    private static boolean allLoaded(ServerLevel world, List<ChunkPos> chunks) {
        for (var cp : chunks) {
            if (world.getChunkSource().getChunkNow(cp.x, cp.z) == null
                    || !world.isPositionEntityTicking(cp.getMiddleBlockPosition(64))) return false;
        }
        return true;
    }

    private static void pollUntilReady(
            GameTestHelper h, ServerLevel world, List<ChunkPos> forced, int timeoutTicks, BooleanSupplier step) {
        var driver = new Object() {
            boolean done;
            boolean cleaned;
            int elapsed;

            void cleanup() { if (!cleaned) { cleaned = true; releaseForced(world, forced); } }
        };
        h.onEachTick(() -> {
            if (driver.done) return;
            driver.elapsed++;
            if (driver.elapsed >= timeoutTicks - 2) {
                driver.done = true;
                driver.cleanup();
                h.fail("RepairDispatchTests timed out");
                return;
            }
            try {
                if (step.getAsBoolean()) {
                    driver.done = true;
                    driver.cleanup();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                driver.done = true;
                driver.cleanup();
                throw failure;
            }
        });
        h.runAfterDelay(timeoutTicks - 1, () -> {
            if (!driver.done) { driver.done = true; driver.cleanup(); h.fail("RepairDispatchTests timed out"); }
        });
    }

    private static UUID uuidForLayer(boolean outer) {
        while (true) {
            UUID u = UUID.randomUUID();
            if ((FlowPath.layer(u) >= 2) == outer) return u;
        }
    }

    private static StageSupply seedSupply(ServerLevel world, UUID stage, Vec3 center, int format, long clock,
            List<BlockState> orbitStates, List<BlockState> bulkStates, List<BlockState> debrisStates) {
        var file = new StageSupplyFile(world, stage);
        var ids = new StageSupplyIds(stage);
        var reserve = new StormReserve();
        var hands = new CarryRack();
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        BlockPos src = BlockPos.containing(center);
        Vec3 srcCenter = Vec3.atCenterOf(src);
        for (int i = 0; i < orbitStates.size(); i++) {
            BlockState st = orbitStates.get(i);
            UUID uid = uuidForLayer(i > 0);
            ids.add(file, uid);
            short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, RingPalette.paletteFor(st), 0);
            var unit = new FlowPath.Unit(uid, clock, srcCenter, center, null, vis, null);
            flights.put(uid, new StageSupply.Flight(unit, src, BlockCargo.plain(st), -1L, false, false));
        }
        for (BlockState st : bulkStates) {
            ids.add(file, UUID.randomUUID());
            reserve.add(st, 1L);
        }
        for (BlockState st : debrisStates) {
            ids.add(file, UUID.randomUUID());
            reserve.addDebris(st, 1L);
        }
        CompoundTag tag = StageSupplyRecord.saveAsFormat(format, stage, clock, 0L, 0, ids, reserve, hands, flights);
        file.commit(tag);
        var supply = new StageSupply(stage);
        supply.load(world);
        return supply;
    }

    private static void advanceSupplyClock(StageSupply supply, RepairDispatch dispatch, ServerLevel world, Vec3 center, long ticks) {
        supply.tick(world, center, RING_RADIUS);
        if (ticks <= 1 || supply.flightsMap().isEmpty()) return;
        for (var entry : supply.flightsMap().entrySet()) {
            var f = entry.getValue();
            var t = f.unit().target();
            if (t != null && t.launchTick() >= ticks) {
                var shifted = new FlowPath.Target(t.pos(), t.launchTick() - ticks, t.duration(), t.face(), t.mode());
                var unit = new FlowPath.Unit(f.unit().id(), Math.min(f.unit().born(), shifted.launchTick()),
                        f.unit().source(), f.unit().origin(), f.unit().peel(), f.unit().visual(), shifted);
                entry.setValue(new StageSupply.Flight(unit, f.source(), f.cargo(), f.shredStart(), f.debris(), f.fromReserve()));
            }
        }
        supply.invalidateMotion();
        supply.persist();
        if (dispatch != null) dispatch.rebuildLeases(supply);
    }

    private static void assertConserved(GameTestHelper h, StageSupply supply, String ctx) {
        long accounted = supply.units().size() + supply.stored() + supply.placed();
        h.assertTrue(accounted == supply.credited(), ctx + ": conservation violated credited=" + supply.credited() + " accounted=" + accounted);
    }

    private static void assertReject(GameTestHelper h, Runnable action, String label) {
        try { action.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        h.fail("Expected fail-closed rejection for: " + label);
    }

    @GameTest(batch = "r34Repair", template = "joint", timeoutTicks = 400)
    public static void directRepairAndHealCommit(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var site = findBodySites(volume, world, 1, 0).getFirst();
        var forced = new ArrayList<ChunkPos>();
        forceChunks(world, site.wound(), forced);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!allLoaded(world, forced)) return false;
            var origW = world.getBlockState(site.wound());
            var origS = world.getBlockState(site.support());
            try {
                world.setBlockAndUpdate(site.support(), site.authoredSupport());
                world.setBlockAndUpdate(site.wound(), Blocks.AIR.defaultBlockState());
                var wounds = new BodyWounds();
                wounds.recordSection(Section.at(site.wound().getX(), site.wound().getY(), site.wound().getZ()),
                        new long[]{site.wound().asLong()});
                Vec3 center = Vec3.atCenterOf(site.wound()).add(24.0, 6.0, 0.0);
                UUID stage = UUID.randomUUID();
                var supply = seedSupply(world, stage, center, StageSupplyRecord.FORMAT, 200L,
                        List.of(Blocks.COBBLESTONE.defaultBlockState()), List.of(), List.of());
                var dispatch = new RepairDispatch(rig);

                var s1 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), new FeedThrottle(), p -> false, p -> true);
                h.assertTrue(s1.dispatched() == 1 && dispatch.activeLeaseCount() == 1 && dispatch.isLeased(site.wound()), "Expected 1 direct repair dispatched");
                var flight = supply.flightsMap().values().iterator().next();
                h.assertTrue(flight.unit().target() != null
                        && flight.unit().target().mode() == FlowPath.Target.MODE_REPAIR
                        && !flight.fromReserve(), "Expected MODE_REPAIR orbit flight");
                assertConserved(h, supply, "after-direct-dispatch");

                advanceSupplyClock(supply, dispatch, world, center, flight.unit().target().duration() + 2L);
                var s2 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s2.committed() == 1 && dispatch.activeLeaseCount() == 0, "Expected 1 repair committed and lease released");
                h.assertTrue(world.getBlockState(site.wound()).equals(site.authoredWound()), "Expected authored body tissue placed at wound");
                h.assertTrue(wounds.woundCount() == 0 && supply.placed() == 1 && supply.units().isEmpty(), "Expected wound cleared and supply placed==1");
                assertConserved(h, supply, "after-direct-commit");

                var reloaded = new StageSupply(stage);
                reloaded.load(world);
                assertConserved(h, reloaded, "after-reload");
                LOG.info("R3-4 directRepairAndHealCommit PASS");
                return true;
            } finally {
                world.setBlockAndUpdate(site.wound(), origW);
                world.setBlockAndUpdate(site.support(), origS);
            }
        });
    }

    @GameTest(batch = "r34Repair", template = "joint", timeoutTicks = 400)
    public static void reserveRecallTier3AndTier4Conservation(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var sites = findBodySites(volume, world, 2, 2);
        var forced = new ArrayList<ChunkPos>();
        for (var s : sites) forceChunks(world, s.wound(), forced);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!allLoaded(world, forced)) return false;
            var origW = new BlockState[2];
            var origS = new BlockState[2];
            for (int i = 0; i < 2; i++) {
                origW[i] = world.getBlockState(sites.get(i).wound());
                origS[i] = world.getBlockState(sites.get(i).support());
            }
            try {
                var wounds = new BodyWounds();
                var bySec = new java.util.HashMap<Section, List<Long>>();
                for (var s : sites) {
                    world.setBlockAndUpdate(s.support(), s.authoredSupport());
                    world.setBlockAndUpdate(s.wound(), Blocks.AIR.defaultBlockState());
                    bySec.computeIfAbsent(Section.at(s.wound().getX(), s.wound().getY(), s.wound().getZ()), k -> new ArrayList<>()).add(s.wound().asLong());
                }
                for (var e : bySec.entrySet()) wounds.recordSection(e.getKey(), e.getValue().stream().mapToLong(Long::longValue).toArray());
                Vec3 center = Vec3.atCenterOf(sites.getFirst().wound()).add(20.0, 4.0, 0.0);
                UUID stage = UUID.randomUUID();
                var supply = seedSupply(world, stage, center, StageSupplyRecord.FORMAT, 300L,
                        List.of(Blocks.COBBLESTONE.defaultBlockState(), Blocks.DIRT.defaultBlockState()),
                        List.of(Blocks.STONE.defaultBlockState()),
                        List.of(ShellBlocks.STORM.get().defaultBlockState()));
                var dispatch = new RepairDispatch(rig);
                // Step 1: Tier-1 inner orbit (COBBLESTONE) & Tier-2 outer orbit (DIRT) picked before reserve
                var sOrbit = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, sites.getFirst().wound(), null, p -> false, p -> true);
                h.assertTrue(sOrbit.dispatched() == 2 && supply.stored() == 2, "Tier-1/2 orbit must be dispatched before Tier-3/4 reserve");
                int t1 = 0, t2 = 0;
                for (var f : supply.flightsMap().values()) {
                    int ph = FlowPath.visualPhase(f.unit().visual());
                    if (ph == FlowPath.PHASE_REPAIR_DIRECT) t1++;
                    if (ph == FlowPath.PHASE_REPAIR_RECALL && !f.fromReserve()) t2++;
                }
                h.assertTrue(t1 == 1 && t2 == 1, "Expected 1 Tier-1 direct + 1 Tier-2 outer orbit");
                advanceSupplyClock(supply, dispatch, world, center, 170L);
                dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, sites.getFirst().wound(), null, p -> false, p -> true);
                // Step 2: Re-open 2 wounds -> Tier-3 bulk then Tier-4 debris recalled
                for (var s : sites) world.setBlockAndUpdate(s.wound(), Blocks.AIR.defaultBlockState());
                for (var e : bySec.entrySet()) wounds.recordSection(e.getKey(), e.getValue().stream().mapToLong(Long::longValue).toArray());
                var s1 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, sites.getFirst().wound(), null, p -> false, p -> true);
                h.assertTrue(s1.dispatched() == 2 && supply.stored() == 0 && supply.storedNatural() == 0 && supply.storedDebris() == 0, "Expected Tier-3+4 recalled");
                var fakeOp = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "R34InterceptTest"));
                int debrisCount = 0;
                for (var f : supply.flightsMap().values()) {
                    h.assertTrue(f.fromReserve() && FlowPath.visualPhase(f.unit().visual()) == FlowPath.PHASE_REPAIR_RECALL,
                            "Expected fromReserve=true and PHASE_REPAIR_RECALL");
                    h.assertTrue(!supply.intercept(fakeOp, f.unit().id(), hit -> true), "P1: fromReserve must reject intercept");
                    if (f.debris()) debrisCount++;
                }
                h.assertTrue(debrisCount == 1, "Expected exactly 1 Tier-4 debris flight");
                assertConserved(h, supply, "after-reserve-recall");

                // Reload from Format-2 disk and verify rebuildLeases restores both leases
                var reloaded = new StageSupply(stage);
                reloaded.load(world);
                h.assertTrue(reloaded.flightsMap().size() == 2, "Reloaded Format-2 must preserve both flights");
                var dispatch2 = new RepairDispatch(rig);
                dispatch2.rebuildLeases(reloaded);
                h.assertTrue(dispatch2.activeLeaseCount() == 2, "rebuildLeases must restore both leases");

                advanceSupplyClock(reloaded, dispatch2, world, center, 170L);
                var s2 = dispatch2.tick(world, reloaded, wounds, volume, center, RING_RADIUS, sites.getFirst().wound(), null, p -> false, p -> true);
                h.assertTrue(s2.committed() == 2 && reloaded.placed() == 4 && reloaded.units().isEmpty(), "Expected all 4 Tier-1..4 repairs committed");
                assertConserved(h, reloaded, "after-reserve-commit");
                LOG.info("R3-4 reserveRecallTier3AndTier4Conservation PASS");
                return true;
            } finally {
                for (int i = 0; i < 2; i++) {
                    world.setBlockAndUpdate(sites.get(i).wound(), origW[i]);
                    world.setBlockAndUpdate(sites.get(i).support(), origS[i]);
                }
            }
        });
    }

    @GameTest(batch = "r34Repair", template = "joint", timeoutTicks = 400)
    public static void glassLinedDeflectDebounceAndKnockdownImmunity(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var site = findBodySites(volume, world, 1, 5).getFirst();
        var forced = new ArrayList<ChunkPos>();
        forceChunks(world, site.wound(), forced);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!allLoaded(world, forced)) return false;
            var origW = world.getBlockState(site.wound());
            var origS = world.getBlockState(site.support());
            try {
                world.setBlockAndUpdate(site.support(), site.authoredSupport());
                world.setBlockAndUpdate(site.wound(), Blocks.GLASS.defaultBlockState());
                var wounds = new BodyWounds();
                wounds.recordSection(Section.at(site.wound().getX(), site.wound().getY(), site.wound().getZ()),
                        new long[]{site.wound().asLong()});
                Vec3 center = Vec3.atCenterOf(site.wound()).add(18.0, 4.0, 0.0);
                var supply = seedSupply(world, UUID.randomUUID(), center, StageSupplyRecord.FORMAT, 200L,
                        List.of(Blocks.STONE.defaultBlockState()), List.of(), List.of());
                supply.tick(world, center, RING_RADIUS);
                var dispatch = new RepairDispatch(rig);

                var s1 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s1.deflected() == 1 && s1.dispatched() == 0, "Expected 1 glass-lined deflect feedback flight");
                var flight = supply.flightsMap().values().iterator().next();
                h.assertTrue(FlowPath.visualPhase(flight.unit().visual()) == FlowPath.PHASE_LINED_DEFLECT
                        && flight.unit().target() != null
                        && flight.unit().target().mode() == FlowPath.Target.MODE_DEFLECT,
                        "Expected PHASE_LINED_DEFLECT + MODE_DEFLECT");

                // RingKnockdown & FlowPath.pick must exclude PHASE_LINED_DEFLECT
                h.assertTrue(supply.knockdown(world, flight.unit().id(), 80) == null, "PHASE_LINED_DEFLECT immune to direct knockdown");
                Vec3 uPos = FlowPath.position(flight.unit(), center, RING_RADIUS, supply.time());
                h.assertTrue(supply.knockdownExplosion(world, uPos, 16.0, 80).isEmpty(), "PHASE_LINED_DEFLECT immune to explosion knockdown");
                h.assertTrue(FlowPath.pick(supply.units(), center, RING_RADIUS, supply.time(),
                        uPos.add(0, 0, -2), uPos.add(0, 0, 2)) == null,
                        "FlowPath.pick must exclude PHASE_LINED_DEFLECT");

                advanceSupplyClock(supply, dispatch, world, center, RepairDispatch.DEFLECT_DURATION_TICKS + 2L);
                var s2 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s2.released() == 1 && dispatch.activeLeaseCount() == 0, "Expected deflected flight retired back to orbit");
                var retired = supply.flightsMap().get(flight.unit().id());
                h.assertTrue(retired != null && retired.unit().target() == null
                        && FlowPath.visualPhase(retired.unit().visual()) == FlowPath.PHASE_ORBIT,
                        "Expected flight returned to PHASE_ORBIT");
                assertConserved(h, supply, "after-deflect-retire");

                var s3 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s3.deflected() == 0 && s3.dispatched() == 0, "Expected glass-lining debounce to suppress repeat deflect");
                // Mid-flight glass placement -> divertToDeflect at arrival
                world.setBlockAndUpdate(site.wound(), Blocks.AIR.defaultBlockState());
                dispatch.queue().clearGlassDebounceSingle(site.wound());
                var s4 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s4.dispatched() == 1, "Expected fresh repair dispatch after glass cleared");
                world.setBlockAndUpdate(site.wound(), Blocks.GLASS.defaultBlockState());
                advanceSupplyClock(supply, dispatch, world, center, 170L);
                var s5 = dispatch.tick(world, supply, wounds, volume, center, RING_RADIUS, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s5.deflected() == 1 && FlowPath.visualPhase(supply.flightsMap().values().iterator().next().unit().visual()) == FlowPath.PHASE_LINED_DEFLECT,
                        "Expected mid-flight glass placement to trigger divertToDeflect");
                LOG.info("R3-4 glassLinedDeflectDebounceAndKnockdownImmunity PASS");
                return true;
            } finally {
                world.setBlockAndUpdate(site.wound(), origW);
                world.setBlockAndUpdate(site.support(), origS);
            }
        });
    }

    @GameTest(batch = "r34Repair", template = "joint", timeoutTicks = 400)
    public static void inFlightKnockdownCooldown70TicksAndNoDup(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var site = findBodySites(volume, world, 1, 7).getFirst();
        var forced = new ArrayList<ChunkPos>();
        forceChunks(world, site.wound(), 2, forced);
        pollUntilReady(h, world, forced, 390, () -> {
            if (!allLoaded(world, forced)) return false;
            var origW = world.getBlockState(site.wound());
            var origS = world.getBlockState(site.support());
            try {
                world.setBlockAndUpdate(site.support(), site.authoredSupport());
                world.setBlockAndUpdate(site.wound(), Blocks.AIR.defaultBlockState());
                var wounds = new BodyWounds();
                wounds.recordSection(Section.at(site.wound().getX(), site.wound().getY(), site.wound().getZ()),
                        new long[]{site.wound().asLong()});
                double kdRadius = 12.0;
                Vec3 center = Vec3.atCenterOf(site.wound()).add(2.0, 1.0, 0.0);
                var supply = seedSupply(world, UUID.randomUUID(), center, StageSupplyRecord.FORMAT, 200L,
                        List.of(Blocks.COBBLESTONE.defaultBlockState(), Blocks.DIRT.defaultBlockState()),
                        List.of(), List.of());
                supply.tick(world, center, kdRadius);
                supply.setTargetProjector((pos, face) -> new FlowPath.ProjectedTarget(Vec3.atCenterOf(pos), Vec3.atLowerCornerOf(face.getNormal())));
                var dispatch = new RepairDispatch(rig);
                supply.setRepairKnockdownHandler((id, pos, now) -> dispatch.releaseLease(id, pos, now, true));

                var s1 = dispatch.tick(world, supply, wounds, volume, center, kdRadius, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s1.dispatched() == 1 && dispatch.activeLeaseCount() == 1, "Expected 1 in-flight repair");
                UUID leasedId = null;
                for (var f : supply.flightsMap().values()) {
                    if (f.unit().target() != null) leasedId = f.unit().id();
                }
                h.assertTrue(leasedId != null, "Expected targeted flight");

                var kd = supply.knockdown(world, leasedId, StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
                h.assertTrue(kd != null && kd.entitySpawned(), "Expected in-flight repair knockdown to succeed");
                h.assertTrue(dispatch.activeLeaseCount() == 0 && supply.placed() == 1 && supply.units().size() == 1, "Expected lease released and placed==1");
                assertConserved(h, supply, "after-in-flight-knockdown");

                // Wound is now on 70-tick knockdown cooldown -> 2nd orbit flight must NOT immediately re-dispatch
                var s2 = dispatch.tick(world, supply, wounds, volume, center, kdRadius, site.wound(), null, p -> false, p -> true);
                h.assertTrue(s2.dispatched() == 0 && dispatch.activeLeaseCount() == 0, "Expected P5 70-tick cooldown to suppress re-dispatch");
                LOG.info("R3-4 inFlightKnockdownCooldown70TicksAndNoDup PASS");
                return true;
            } finally {
                world.setBlockAndUpdate(site.wound(), origW);
                world.setBlockAndUpdate(site.support(), origS);
            }
        });
    }

    @GameTest(batch = "r34Repair", template = "joint", timeoutTicks = 200)
    public static void format1LegacyReadFormat2FailClosedAndThrottleFloors(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        Vec3 center = new Vec3(0.0, 120.0, 0.0);

        // 1. Format-1 legacy lossless read + upgrade to Format-2 on next persist
        UUID legacyStage = UUID.randomUUID();
        var legacy = seedSupply(world, legacyStage, center, StageSupplyRecord.LEGACY_FORMAT, 50L,
                List.of(Blocks.STONE.defaultBlockState()), List.of(Blocks.DIRT.defaultBlockState()), List.of());
        assertConserved(h, legacy, "format1-legacy-read");
        legacy.setRingCapacity(64);
        CompoundTag upgraded = new StageSupplyFile(world, legacyStage).open();
        h.assertTrue(upgraded != null && upgraded.getInt("Format") == StageSupplyRecord.FORMAT,
                "Expected Format-1 ledger to upgrade to Format-2 on persist");

        // 2. Fail-closed matrix on StageSupplyRecord.read
        UUID badStage = UUID.randomUUID();
        var badFile = new StageSupplyFile(world, badStage);
        var badIds = new StageSupplyIds(badStage);
        UUID flightId = UUID.randomUUID();
        badIds.add(badFile, flightId);
        short orbitVis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var unit = new FlowPath.Unit(flightId, 10L, Vec3.atCenterOf(BlockPos.ZERO), center, null, orbitVis, null);
        var map = new LinkedHashMap<UUID, StageSupply.Flight>();
        map.put(flightId, new StageSupply.Flight(unit, BlockPos.ZERO, BlockCargo.plain(Blocks.STONE.defaultBlockState())));
        CompoundTag f1Base = StageSupplyRecord.saveAsFormat(StageSupplyRecord.LEGACY_FORMAT, badStage, 20L, 0L, 0,
                badIds, new StormReserve(), new CarryRack(), map);
        badFile.commit(f1Base);

        CompoundTag f1WithReserve = f1Base.copy();
        f1WithReserve.getList("Flying", 10).getCompound(0).putBoolean("FromReserve", true);
        assertReject(h, () -> StageSupplyRecord.read(f1WithReserve, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-1 with FromReserve");

        CompoundTag f1WithTarget = f1Base.copy();
        f1WithTarget.getList("Flying", 10).getCompound(0).put("RepairTarget",
                StageSupplyRecord.saveTarget(new FlowPath.Target(BlockPos.ZERO, 15L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR)));
        assertReject(h, () -> StageSupplyRecord.read(f1WithTarget, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-1 with RepairTarget");

        CompoundTag f2Base = f1Base.copy();
        f2Base.putInt("Format", StageSupplyRecord.FORMAT);
        CompoundTag f2Conflict = f2Base.copy();
        var rowConflict = f2Conflict.getList("Flying", 10).getCompound(0);
        rowConflict.putBoolean("FromReserve", true);
        rowConflict.putShort("Visual", FlowPath.packVisual(FlowPath.PHASE_REPAIR_RECALL, FlowPath.PALETTE_STONE, 0));
        rowConflict.put("RepairTarget", StageSupplyRecord.saveTarget(
                new FlowPath.Target(BlockPos.ZERO, 15L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR)));
        assertReject(h, () -> StageSupplyRecord.read(f2Conflict, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-2 FromReserve with Spent id");
        CompoundTag f2OrbitReserve = f2Base.copy();
        var rowOR = f2OrbitReserve.getList("Flying", 10).getCompound(0);
        rowOR.putUUID("Id", UUID.randomUUID());
        rowOR.putBoolean("FromReserve", true);
        assertReject(h, () -> StageSupplyRecord.read(f2OrbitReserve, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-2 FromReserve with PHASE_ORBIT");

        CompoundTag f2MissingTgt = f2Base.copy();
        f2MissingTgt.getList("Flying", 10).getCompound(0).putShort("Visual",
                FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0));
        assertReject(h, () -> StageSupplyRecord.read(f2MissingTgt, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-2 repair phase missing RepairTarget");

        CompoundTag f2FutureLaunch = f2Base.copy();
        var rowFuture = f2FutureLaunch.getList("Flying", 10).getCompound(0);
        rowFuture.putShort("Visual", FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0));
        rowFuture.put("RepairTarget", StageSupplyRecord.saveTarget(
                new FlowPath.Target(BlockPos.ZERO, 25L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR)));
        assertReject(h, () -> StageSupplyRecord.read(f2FutureLaunch, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-2 launchTick > clock");

        CompoundTag f2BadFace = f2Base.copy();
        var rowFace = f2BadFace.getList("Flying", 10).getCompound(0);
        rowFace.putShort("Visual", FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0));
        CompoundTag badTgt = StageSupplyRecord.saveTarget(
                new FlowPath.Target(BlockPos.ZERO, 15L, 20, Direction.UP, FlowPath.Target.MODE_REPAIR));
        badTgt.putByte("FaceMode", (byte) 0x40);
        rowFace.put("RepairTarget", badTgt);
        assertReject(h, () -> StageSupplyRecord.read(f2BadFace, badStage, badFile, new StageSupplyIds(badStage), 1024, (a, b) -> true), "Format-2 invalid FaceMode");

        // 3. FeedThrottle dual-lane anti-starvation floors (DEBIT >= 20t, REPAIR >= 8t)
        var throttle = new FeedThrottle();
        throttle.record(100L, 40_000_000L);
        h.assertTrue(!throttle.allowRepair(100L) && !throttle.allowDebit(101L) && throttle.allowDebit(120L),
                "Same-tick debit overshoot must defer repair; debit floor allows at +20t");
        throttle.recordRepair(200L, 40_000_000L);
        h.assertTrue(!throttle.allowRepair(201L) && throttle.allowRepair(208L),
                "Repair anti-starvation floor must allow at +8t");

        LOG.info("R3-4 format1LegacyReadFormat2FailClosedAndThrottleFloors PASS");
        h.succeed();
    }
}
