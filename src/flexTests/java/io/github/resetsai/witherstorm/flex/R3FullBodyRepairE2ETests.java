package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;
import org.slf4j.Logger;

/**
 * R3-5 Full-Body Repair End-to-End Acceptance GameTests:
 * 1. BodyConnectivity bounded zero-sync-chunk-load BFS (isolated islands, cold chunks, glass, connected body).
 * 2. Overworld 3D target projection (FlowPath.TargetProjector + RepairArc + FlowReplica sparks).
 * 3. Full closed-loop carve -> glass-lining deflect -> unline -> heal + strict material conservation.
 * 4. Projected Overworld knockdown + 70-tick WoundQueue cooldown + re-dispatch.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class R3FullBodyRepairE2ETests {
    private static final Logger LOG = LogUtils.getLogger();

    private R3FullBodyRepairE2ETests() {}

    private static BlockPos findOverworldCompatibleBodySite(StormVolume volume, ServerLevel world) {
        var b = volume.bounds();
        BlockState[] palette = StormGenerator.states(volume);
        int minY = Math.max(b.y0() + 4, world.getMinBuildHeight() + 8);
        int maxY = Math.min(b.y1() - 4, world.getMaxBuildHeight() - 16);
        for (int y = minY; y < maxY; y += 3) {
            for (int z = b.z0() + 4; z < b.z1() - 4; z += 5) {
                for (int x = b.x0() + 4; x < b.x1() - 4; x += 5) {
                    int base = volume.stateAt(x, y, z);
                    if (base <= 0 || base >= palette.length || volume.coreBounds().contains(x, y, z)) continue;
                    // Check a dense 5x5x5 authored neighborhood (>= 64 authored cells)
                    int count = 0;
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                int s = volume.stateAt(x + dx, y + dy, z + dz);
                                if (s > 0 && s < palette.length) count++;
                            }
                        }
                    }
                    if (count >= 90) {
                        return new BlockPos(x, y, z);
                    }
                }
            }
        }
        throw new IllegalStateException("No dense Overworld-height authored body site found in StormVolume");
    }

    private static StageSupply createSeededSupply(ServerLevel overworld, Vec3 center, double radius, int orbitCount, int reserveCount) {
        UUID stageId = UUID.randomUUID();
        var file = new StageSupplyFile(overworld, stageId);
        var ids = new StageSupplyIds(stageId);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        for (int i = 0; i < orbitCount; i++) {
            UUID uid = UUID.randomUUID();
            ids.add(file, uid);
            BlockPos src = BlockPos.containing(center).offset(i * 2, 4, 0);
            short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
            var unit = new FlowPath.Unit(uid, 0L, Vec3.atCenterOf(src), center, null, vis, null);
            flights.put(uid, new StageSupply.Flight(unit, src, BlockCargo.plain(Blocks.COBBLESTONE.defaultBlockState()), -1L, false, false));
        }
        var reserve = new StormReserve();
        for (int i = 0; i < reserveCount; i++) {
            ids.add(file, UUID.randomUUID());
            reserve.add(Blocks.COBBLESTONE.defaultBlockState(), 1L);
        }
        file.commit(StageSupplyRecord.save(stageId, 100L, 0L, Math.max(8, orbitCount + 4), ids, reserve, new CarryRack(), flights));
        var supply = new StageSupply(stageId);
        supply.load(overworld);
        supply.tick(overworld, center, radius);
        return supply;
    }

    private static boolean allForcedLoaded(ServerLevel level, int cx, int cz, BlockPos site) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (level.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) return false;
            }
        }
        return level.isPositionEntityTicking(site);
    }

    /** 1. BodyConnectivity rejects cold chunks (zero sync load), isolated islands, glass/wounds; accepts connected mass. */
    @GameTest(template = "joint", batch = "r35Conn", timeoutTicks = 200)
    public static void connectivityPredicateRejectsIsolatedAndColdNeighbors(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);
        BlockPos site = findOverworldCompatibleBodySite(volume, world);

        // Prepare a loaded 5x5x5 region around site on the test level
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        try {
            // Clear a 7x7x7 shell around site first to isolate it cleanly
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dx = -3; dx <= 3; dx++) {
                        BlockPos p = site.offset(dx, dy, dz);
                        saved.put(p, world.getBlockState(p));
                        world.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }

            // (A) Small isolated 2x2x2 island (<= 8 authored blocks < MIN_COMPONENT_MASS=64, outside core)
            int islandCount = 0;
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    for (int dx = 0; dx <= 1; dx++) {
                        BlockPos p = site.offset(dx, dy, dz);
                        int st = volume.stateAt(p.getX(), p.getY(), p.getZ());
                        if (st > 0 && st < palette.length && !volume.coreBounds().contains(p.getX(), p.getY(), p.getZ())) {
                            world.setBlock(p, palette[st], 2);
                            islandCount++;
                        }
                    }
                }
            }
            h.assertTrue(islandCount > 0 && islandCount < BodyConnectivity.MIN_COMPONENT_MASS,
                    "Expected small isolated island < MIN_COMPONENT_MASS, got " + islandCount);
            h.assertTrue(!world.getBlockState(site).isAir() && !volume.coreBounds().contains(site.getX(), site.getY(), site.getZ()),
                    "Site must be non-air and outside coreBounds to exercise BFS mass threshold");
            var wounds = new BodyWounds();
            var connSmall = new BodyConnectivity(world, wounds, volume);
            h.assertFalse(connSmall.isConnected(site), "Isolated small island must fail connectivity");

            // (B) Cold chunk probe must return false and NEVER force-load the chunk
            BlockPos coldPos = new BlockPos(400_000, site.getY(), 400_000);
            h.assertTrue(world.getChunkSource().getChunkNow(coldPos.getX() >> 4, coldPos.getZ() >> 4) == null,
                    "Precondition: cold probe chunk must be unloaded");
            h.assertFalse(connSmall.isConnected(coldPos), "Cold chunk cell must fail closed");
            h.assertTrue(world.getChunkSource().getChunkNow(coldPos.getX() >> 4, coldPos.getZ() >> 4) == null,
                    "BodyConnectivity must NEVER synchronously load cold chunks");

            // (C) Fill full 5x5x5 authored mass (>= 90 intact cells >= MIN_COMPONENT_MASS=64) -> must pass
            int filled = 0;
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        BlockPos p = site.offset(dx, dy, dz);
                        int st = volume.stateAt(p.getX(), p.getY(), p.getZ());
                        if (st > 0 && st < palette.length) {
                            world.setBlock(p, palette[st], 2);
                            filled++;
                        }
                    }
                }
            }
            h.assertTrue(filled >= BodyConnectivity.MIN_COMPONENT_MASS, "Expected >= 64 intact authored blocks");
            var connFull = new BodyConnectivity(world, wounds, volume);
            h.assertTrue(connFull.isConnected(site), "Connected >=64-block intact body mass must pass connectivity");

            // (D) Glass cell and wounded cell itself must fail connectivity
            world.setBlock(site, Blocks.GLASS.defaultBlockState(), 2);
            var connGlass = new BodyConnectivity(world, wounds, volume);
            h.assertFalse(connGlass.isConnected(site), "Glass-lined cell must not count as intact structural mass");
            world.setBlock(site, Blocks.AIR.defaultBlockState(), 2);
            wounds.recordSection(Section.at(site.getX(), site.getY(), site.getZ()), new long[]{site.asLong()}, null);
            var connWound = new BodyConnectivity(world, wounds, volume);
            h.assertFalse(connWound.isConnected(site), "Wounded cell must not count as intact structural mass");

            LOG.info("R3-5 connectivityPredicateRejectsIsolatedAndColdNeighbors PASS site={} filled={}",
                    site.toShortString(), filled);
            h.succeed();
        } finally {
            for (var e : saved.entrySet()) {
                world.setBlock(e.getKey(), e.getValue(), 2);
            }
        }
    }

    /** 2. Overworld 3D target projection maps body_v1 wound coordinates onto deformed StormFrame surface & sparks. */
    @GameTest(template = "joint", batch = "r35Proj", timeoutTicks = 100)
    public static void overworldTargetProjectionMatchesDeformedStormFrame(GameTestHelper h) {
        StormRig rig = StormAssets.load().join();
        StormVolume volume = rig.design().volume();
        BlockPos origin = new BlockPos(80, 720, 160);
        StormScore.Pose pose = StormScore.sample(45.0, StormScore.idle());
        StormFrame frame = rig.frame(pose);
        var projector = FlowPath.projector(origin, 1, frame);
        h.assertTrue(projector != null, "Projector must be non-null for valid frame");

        BlockPos bodyPos = new BlockPos(2, -582, 998);
        Direction face = Direction.SOUTH;
        var projected = projector.project(bodyPos, face);

        // Manually verify exact match with StormFrame.project(rig.bind(...)) + origin
        int g = volume.groupAt(bodyPos.getX(), bodyPos.getY(), bodyPos.getZ());
        double cx = bodyPos.getX() + 0.5, cy = bodyPos.getY() + 0.5, cz = bodyPos.getZ() + 0.5;
        var expectedModel = frame.project(rig.bind(Math.max(0, g), cx, cy, cz), new Vector3d(cx, cy, cz));
        Vec3 expectedWorld = new Vec3(origin.getX() + expectedModel.x, origin.getY() + expectedModel.y, origin.getZ() + expectedModel.z);

        h.assertTrue(projected.worldCenter().distanceTo(expectedWorld) < 1e-6,
                "Projected worldCenter must match StormFrame.project + origin");
        h.assertTrue(projected.worldCenter().distanceTo(Vec3.atCenterOf(bodyPos)) > 500.0,
                "Projected Overworld target must be transformed away from raw body_v1 coords");
        h.assertTrue(Math.abs(projected.worldNormal().length() - 1.0) < 1e-6,
                "Projected worldNormal must be unit length");

        // Verify FlowPath.position at arrival u=1.0 lands on projected worldCenter
        Vec3 center = Vec3.atLowerCornerOf(origin);
        UUID id = UUID.randomUUID();
        var repairTgt = new FlowPath.Target(bodyPos, 100L, 40, face, FlowPath.Target.MODE_REPAIR);
        var repairUnit = new FlowPath.Unit(id, 0L, center.add(20, 0, 20), center, null,
                FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0), repairTgt);
        Vec3 arrivalPos = FlowPath.position(repairUnit, center, 120.0, 140.0, projector);
        h.assertTrue(arrivalPos.distanceTo(expectedWorld) < 1e-4,
                "MODE_REPAIR arrival must land on deformed Overworld wound center, delta="
                        + arrivalPos.distanceTo(expectedWorld));

        // Verify MODE_DEFLECT at DEFLECT_SPLIT lands on 0.5-block projected standoff plane
        var deflectTgt = new FlowPath.Target(bodyPos, 100L, 44, face, FlowPath.Target.MODE_DEFLECT);
        var deflectUnit = new FlowPath.Unit(id, 0L, center.add(20, 0, 20), center, null,
                FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STONE, 0), deflectTgt);
        double peakTick = 100.0 + 44.0 * RepairArc.DEFLECT_SPLIT;
        Vec3 deflectPeak = FlowPath.position(deflectUnit, center, 120.0, peakTick, projector);
        Vec3 expectedStandoff = expectedWorld.add(projected.worldNormal().scale(RepairArc.STANDOFF));
        h.assertTrue(deflectPeak.distanceTo(expectedStandoff) < 1e-3,
                "MODE_DEFLECT peak must land on 0.5-block projected standoff plane, delta="
                        + deflectPeak.distanceTo(expectedStandoff));

        LOG.info("R3-5 overworldTargetProjectionMatchesDeformedStormFrame PASS worldCenter={}", expectedWorld);
        h.succeed();
    }

    /** 3. Full closed-loop: carve -> glass lining deflect -> remove glass -> heal + strict material conservation. */
    @GameTest(template = "joint", batch = "r35Loop", timeoutTicks = 400)
    public static void fullBodyClosedLoopRepairDeflectHealAndConservation(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        ServerLevel bodyLevel = overworld.getServer().getLevel(StormGenerator.KEY);
        ServerLevel targetLevel = bodyLevel != null ? bodyLevel : overworld;
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);

        // Use Overworld-compatible dense body site so test works on both body_v1 and fallback GameTestServer
        BlockPos site = findOverworldCompatibleBodySite(volume, targetLevel);
        Section siteSection = Section.at(site.getX(), site.getY(), site.getZ());
        int authoredIdx = volume.stateAt(site.getX(), site.getY(), site.getZ());
        BlockState authoredState = palette[authoredIdx];

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (targetLevel.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0}; // 0=waitChunks, 1=waitDeflect, 2=waitRepair, 3=done
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        Runnable cleanup = () -> {
            if (stage[0] == 3) return;
            stage[0] = 3;
            for (var e : saved.entrySet()) targetLevel.setBlock(e.getKey(), e.getValue(), 2);
            saved.clear();
            for (var cp : forced) targetLevel.setChunkForced(cp.x, cp.z, false);
            forced.clear();
        };
        h.runAfterDelay(395, cleanup);

        Vec3 center = new Vec3(0, 140, 0);
        StageSupply[] supplyBox = {null};
        RepairDispatch[] dispatchBox = {null};
        BodyWounds[] woundsBox = {null};
        long[] initialTotalBox = {0L};
        long[] targetClockBox = {0L};

        h.onEachTick(() -> {
            if (stage[0] == 3) return;
            try {
                if (stage[0] == 0) {
                    if (!allForcedLoaded(targetLevel, cx, cz, site)) return;
                    // Build intact 5x5x5 authored structural neighborhood around site
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                BlockPos p = site.offset(dx, dy, dz);
                                saved.put(p, targetLevel.getBlockState(p));
                                int st = volume.stateAt(p.getX(), p.getY(), p.getZ());
                                if (st > 0 && st < palette.length) {
                                    targetLevel.setBlock(p, palette[st], 2);
                                }
                            }
                        }
                    }

                    // Step 1: Line carved site with glass -> expect MODE_DEFLECT, glass untouched, zero material loss
                    targetLevel.setBlock(site, Blocks.GLASS.defaultBlockState(), 2);
                    var wounds = new BodyWounds();
                    wounds.recordSection(siteSection, new long[]{site.asLong()}, null);
                    var supply = createSeededSupply(overworld, center, 80.0, 2, 1);
                    long initialTotal = supply.flightsMap().size() + supply.reserve().size() + supply.placed();
                    var dispatch = new RepairDispatch(rig);
                    var deflectTick = dispatch.tick(targetLevel, supply, wounds, volume, center, 80.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(targetLevel, wounds, volume).predicate());
                    h.assertTrue(deflectTick.deflected() == 1 && deflectTick.dispatched() == 0,
                            "Glass-lined wound must trigger MODE_DEFLECT feedback, got " + deflectTick);
                    h.assertTrue(targetLevel.getBlockState(site).is(Blocks.GLASS),
                            "Glass lining must remain completely untouched");

                    supplyBox[0] = supply;
                    dispatchBox[0] = dispatch;
                    woundsBox[0] = wounds;
                    initialTotalBox[0] = initialTotal;
                    targetClockBox[0] = supply.time() + RepairDispatch.DEFLECT_DURATION_TICKS + 1;
                    stage[0] = 1;
                    return;
                }

                var supply = supplyBox[0];
                var dispatch = dispatchBox[0];
                var wounds = woundsBox[0];
                supply.tick(overworld, center, 80.0);

                if (stage[0] == 1) {
                    if (supply.time() < targetClockBox[0]) return;
                    dispatch.tick(targetLevel, supply, wounds, volume, center, 80.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(targetLevel, wounds, volume).predicate());
                    long afterDeflectTotal = supply.flightsMap().size() + supply.reserve().size() + supply.placed();
                    h.assertTrue(afterDeflectTotal == initialTotalBox[0] && supply.placed() == 0,
                            "Deflect must preserve 100% material conservation without consuming blocks");

                    // Step 2: Remove glass -> reconfirm air cell -> dispatch & heal
                    targetLevel.setBlock(site, Blocks.AIR.defaultBlockState(), 2);
                    wounds.recordSection(siteSection, null, new long[]{site.asLong()});
                    wounds.recordSection(siteSection, new long[]{site.asLong()}, null);
                    var repairStart = dispatch.tick(targetLevel, supply, wounds, volume, center, 80.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(targetLevel, wounds, volume).predicate());
                    h.assertTrue(repairStart.dispatched() == 1 && dispatch.isLeased(site),
                            "Unlined wound with connected neighbors must dispatch repair, got " + repairStart);

                    long arrivalClock = supply.time() + RepairDispatch.MAX_FLIGHT_TICKS;
                    for (var f : supply.flightsMap().values()) {
                        var t = f.unit().target();
                        if (t != null && t.pos().equals(site)) {
                            arrivalClock = t.launchTick() + t.duration();
                            break;
                        }
                    }
                    targetClockBox[0] = arrivalClock;
                    stage[0] = 2;
                    return;
                }

                if (stage[0] == 2) {
                    if (supply.time() < targetClockBox[0]) return;
                    var repairDone = dispatch.tick(targetLevel, supply, wounds, volume, center, 80.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(targetLevel, wounds, volume).predicate());
                    h.assertTrue(repairDone.committed() == 1, "Repair arrival must commit 1 block, got " + repairDone);
                    h.assertTrue(targetLevel.getBlockState(site).equals(authoredState),
                            "Healed cell must match authored StormVolume block state");
                    h.assertFalse(dispatch.isLeased(site), "Lease must clear after commit");

                    long finalTotal = supply.flightsMap().size() + supply.reserve().size() + supply.placed();
                    h.assertTrue(finalTotal == initialTotalBox[0] && supply.placed() == 1,
                            "Strict conservation violated: initial=" + initialTotalBox[0] + " final=" + finalTotal
                                    + " placed=" + supply.placed());

                    cleanup.run();
                    LOG.info("R3-5 fullBodyClosedLoopRepairDeflectHealAndConservation PASS level={} site={} total={}",
                            targetLevel.dimension().location(), site.toShortString(), finalTotal);
                    h.succeed();
                }
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });
    }

    /** 4. Projected Overworld knockdown drops block at projected world coords and enforces 70-tick cooldown. */
    @GameTest(template = "joint", batch = "r35Knock", timeoutTicks = 250)
    public static void projectedKnockdownReleasesLeaseAndEnforcesCooldown(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);
        BlockPos site = findOverworldCompatibleBodySite(volume, overworld);

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (overworld.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0}; // 0=waitChunks, 1=waitCooldown, 2=done
        boolean[] checked69 = {false};
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        Runnable restore = () -> {
            if (stage[0] == 2) return;
            stage[0] = 2;
            for (var e : saved.entrySet()) overworld.setBlock(e.getKey(), e.getValue(), 2);
            saved.clear();
            for (var cp : forced) overworld.setChunkForced(cp.x, cp.z, false);
            forced.clear();
        };
        h.runAfterDelay(245, restore);

        Vec3 center = new Vec3(0, 120, 0);
        StageSupply[] supplyBox = {null};
        RepairDispatch[] dispatchBox = {null};
        BodyWounds[] woundsBox = {null};
        long[] knockdownTickBox = {0L};
        Vec3[] worldPosBox = {null};

        h.onEachTick(() -> {
            if (stage[0] == 2) return;
            try {
                if (stage[0] == 0) {
                    if (!allForcedLoaded(overworld, cx, cz, site)) return;
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                BlockPos p = site.offset(dx, dy, dz);
                                saved.put(p, overworld.getBlockState(p));
                                int st = volume.stateAt(p.getX(), p.getY(), p.getZ());
                                if (st > 0 && st < palette.length) overworld.setBlock(p, palette[st], 2);
                            }
                        }
                    }
                    overworld.setBlock(site, Blocks.AIR.defaultBlockState(), 2);
                    var wounds = new BodyWounds();
                    wounds.recordSection(Section.at(site.getX(), site.getY(), site.getZ()), new long[]{site.asLong()}, null);

                    var supply = createSeededSupply(overworld, center, 60.0, 2, 0);
                    var dispatch = new RepairDispatch(rig);
                    supply.setRepairKnockdownHandler((flightId, targetPos, nowTick) -> dispatch.releaseLease(flightId, targetPos, nowTick, true));
                    var projector = FlowPath.projector(BlockPos.ZERO, 1, rig.rest());
                    supply.setTargetProjector(projector);

                    var s0 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s0.dispatched() == 1 && dispatch.isLeased(site), "Expected 1 dispatched repair flight");

                    StageSupply.Flight targeted = null;
                    for (var f : supply.flightsMap().values()) {
                        if (f.unit().target() != null) { targeted = f; break; }
                    }
                    h.assertTrue(targeted != null, "Expected targeted flight in StageSupply");
                    Vec3 worldPos = FlowPath.position(targeted.unit(),
                            supply.laggedCenter(FlowPath.lagTicks(targeted.unit().id())), supply.radius(), supply.time(), projector);
                    var knocked = RingKnockdown.knockdownExplosion(supply, overworld, worldPos, 4.0,
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
                    h.assertTrue(knocked.size() == 1, "Projected knockdown must hit targeted repair flight, got " + knocked.size());
                    h.assertFalse(dispatch.isLeased(site), "Lease must be released immediately on knockdown");

                    long knockdownTick = overworld.getGameTime();
                    var s1 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s1.dispatched() == 0, "P5 70-tick cooldown must block immediate re-dispatch after knockdown");

                    supplyBox[0] = supply;
                    dispatchBox[0] = dispatch;
                    woundsBox[0] = wounds;
                    knockdownTickBox[0] = knockdownTick;
                    worldPosBox[0] = worldPos;
                    stage[0] = 1;
                    return;
                }

                var supply = supplyBox[0];
                var dispatch = dispatchBox[0];
                var wounds = woundsBox[0];
                long elapsed = overworld.getGameTime() - knockdownTickBox[0];
                supply.tick(overworld, center, 60.0);
                if (elapsed == WoundQueue.KNOCKDOWN_COOLDOWN_TICKS - 1 && !checked69[0]) {
                    checked69[0] = true;
                    var s69 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s69.dispatched() == 0 && !dispatch.isLeased(site),
                            "Cooldown must still block at tick 69");
                } else if (elapsed >= WoundQueue.KNOCKDOWN_COOLDOWN_TICKS) {
                    var s70 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s70.dispatched() == 1 && dispatch.isLeased(site),
                            "Expected re-dispatch after 70-tick cooldown expired, got " + s70.dispatched());
                    restore.run();
                    LOG.info("R3-5 projectedKnockdownReleasesLeaseAndEnforcesCooldown PASS worldPos={} elapsed={}",
                            worldPosBox[0], elapsed);
                    h.succeed();
                }
            } catch (RuntimeException ex) {
                restore.run();
                throw ex;
            }
        });
    }
}
