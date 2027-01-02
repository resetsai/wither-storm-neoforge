package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
 * 1. BodyConnectivity bounded zero-sync-chunk-load BFS (isolated islands, real authored cold chunks, cross-border BFS, glass, connected body).
 * 2. Overworld 3D target projection (CachedProjector identity reuse, deformed StormFrame, FlowReplica null-projector skip & deferred sparks).
 * 3. Full closed-loop carve -> glass-lining deflect -> unline -> heal + strict material conservation.
 * 4. Projected Overworld knockdown at mid-flight (non-zero origin, deformed frame, raw-coord miss, null-projector guard, 70-tick cooldown).
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class R3FullBodyRepairE2ETests {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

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
                    int count = 0;
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                int s = volume.stateAt(x + dx, y + dy, z + dz);
                                if (s > 0 && s < palette.length) count++;
                            }
                        }
                    }
                    if (count >= 90) return new BlockPos(x, y, z);
                }
            }
        }
        throw new IllegalStateException("No dense Overworld-height authored body site found in StormVolume");
    }

    private static BlockPos findUnloadedAuthoredCell(StormVolume volume, ServerLevel world) {
        var b = volume.bounds();
        int minY = Math.max(b.y0(), world.getMinBuildHeight() + 4);
        int maxY = Math.min(b.y1(), world.getMaxBuildHeight() - 4);
        for (int z = b.z0(); z < b.z1(); z += 16) {
            for (int x = b.x0(); x < b.x1(); x += 16) {
                if (world.getChunkSource().getChunkNow(x >> 4, z >> 4) != null) continue;
                for (int y = minY; y < maxY; y += 4) {
                    if (volume.stateAt(x, y, z) > 0) return new BlockPos(x, y, z);
                }
            }
        }
        throw new IllegalStateException("No unloaded authored cell found inside StormVolume");
    }

    private static BlockPos[] findHotColdBorderPair(StormVolume volume, ServerLevel world) {
        var b = volume.bounds();
        int minY = Math.max(b.y0() + 1, world.getMinBuildHeight() + 4);
        int maxY = Math.min(b.y1() - 1, world.getMaxBuildHeight() - 4);
        for (int z = b.z0() + 1; z < b.z1() - 1; z += 4) {
            for (int x = b.x0() + 1; x < b.x1() - 1; x += 4) {
                int cx = x >> 4, cz = z >> 4;
                if (world.getChunkSource().getChunkNow(cx, cz) != null) continue;
                for (Direction d : HORIZONTAL) {
                    int hx = x + d.getStepX(), hz = z + d.getStepZ();
                    if ((hx >> 4) == cx && (hz >> 4) == cz) continue;
                    if (world.getChunkSource().getChunkNow(hx >> 4, hz >> 4) == null) continue;
                    for (int y = minY; y < maxY; y += 4) {
                        if (volume.stateAt(x, y, z) > 0 && volume.stateAt(hx, y, hz) > 0
                                && !volume.coreBounds().contains(hx, y, hz)) {
                            return new BlockPos[]{new BlockPos(hx, y, hz), new BlockPos(x, y, z)};
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("No hot/cold chunk-border authored pair found inside StormVolume");
    }

    private static StageSupply createSeededSupply(ServerLevel overworld, Vec3 center, double radius, int orbitCount, int reserveCount) {
        UUID stageId = UUID.randomUUID();
        var file = new StageSupplyFile(overworld, stageId);
        var ids = new StageSupplyIds(stageId);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        for (int i = 0; i < orbitCount; i++) {
            UUID uid = new UUID(0x1000_0000_0000_0000L + (long) i * 0x37E2_91A5_4B0CL,
                    0x2000_0000_0000_0001L + (long) i * 0x51A7_C3D9_8F13L);
            ids.add(file, uid);
            BlockPos src = BlockPos.containing(center).offset(i * 12, 4, 0);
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

    /** 1. BodyConnectivity rejects real authored cold chunks & cross-border cold BFS without sync load, plus isolated islands & glass. */
    @GameTest(template = "joint", batch = "r35Conn", timeoutTicks = 200)
    public static void connectivityPredicateRejectsIsolatedAndColdNeighbors(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);
        BlockPos site = findOverworldCompatibleBodySite(volume, world);
        BlockPos coldAuthored = findUnloadedAuthoredCell(volume, world);

        var saved = new LinkedHashMap<BlockPos, BlockState>();
        try {
            // (A) Small isolated 2x2x2 island (< MIN_COMPONENT_MASS=64, outside core)
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dx = -3; dx <= 3; dx++) {
                        BlockPos p = site.offset(dx, dy, dz);
                        saved.put(p, world.getBlockState(p));
                        world.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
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
            var wounds = new BodyWounds();
            var connSmall = new BodyConnectivity(world, wounds, volume);
            h.assertFalse(connSmall.isConnected(site), "Isolated small island must fail connectivity");

            // (B) Real authored cold cell inside volume.bounds() (stateAt > 0) -> must reach liveState and NEVER sync-load
            h.assertTrue(volume.stateAt(coldAuthored.getX(), coldAuthored.getY(), coldAuthored.getZ()) > 0,
                    "Cold probe must be an authored volume cell");
            h.assertTrue(world.getChunkSource().getChunkNow(coldAuthored.getX() >> 4, coldAuthored.getZ() >> 4) == null,
                    "Precondition: authored cold chunk must be unloaded");
            h.assertFalse(connSmall.isConnected(coldAuthored), "Authored cold chunk cell must fail closed");
            h.assertTrue(world.getChunkSource().getChunkNow(coldAuthored.getX() >> 4, coldAuthored.getZ() >> 4) == null,
                    "BodyConnectivity must NEVER synchronously load authored cold chunks");

            // (B2) Cross-border BFS: hot chunk authored edge adjacent to unloaded authored coldNeighbor
            BlockPos[] borderPair = findHotColdBorderPair(volume, world);
            BlockPos hotEdge = borderPair[0], coldNeighbor = borderPair[1];
            var hotChunk = world.getChunkSource().getChunkNow(hotEdge.getX() >> 4, hotEdge.getZ() >> 4);
            h.assertTrue(hotChunk != null, "Precondition: hotEdge chunk must already be loaded");
            int hotSt = volume.stateAt(hotEdge.getX(), hotEdge.getY(), hotEdge.getZ());
            var hotSec = hotChunk.getSection(hotChunk.getSectionIndex(hotEdge.getY()));
            BlockState prevHot = hotSec.setBlockState(hotEdge.getX() & 15, hotEdge.getY() & 15, hotEdge.getZ() & 15, palette[hotSt], false);
            try {
                h.assertTrue(world.getChunkSource().getChunkNow(coldNeighbor.getX() >> 4, coldNeighbor.getZ() >> 4) == null,
                        "Precondition: cross-border cold neighbor chunk must remain unloaded");
                var connEdge = new BodyConnectivity(world, wounds, volume);
                h.assertFalse(connEdge.isConnected(hotEdge), "Hot edge abutting unloaded cold chunk must fail closed below 64 mass");
                h.assertTrue(world.getChunkSource().getChunkNow(coldNeighbor.getX() >> 4, coldNeighbor.getZ() >> 4) == null,
                        "Cross-border BFS must NEVER synchronously load adjacent cold chunk");
            } finally {
                hotSec.setBlockState(hotEdge.getX() & 15, hotEdge.getY() & 15, hotEdge.getZ() & 15, prevHot, false);
            }

            // (C) Fill full 5x5x5 authored mass (>= 64 intact cells) -> must pass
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
            h.assertTrue(new BodyConnectivity(world, wounds, volume).isConnected(site),
                    "Connected >=64-block intact body mass must pass connectivity");

            // (D) Glass cell and wounded cell itself must fail connectivity
            world.setBlock(site, Blocks.GLASS.defaultBlockState(), 2);
            h.assertFalse(new BodyConnectivity(world, wounds, volume).isConnected(site),
                    "Glass-lined cell must not count as intact structural mass");
            world.setBlock(site, Blocks.AIR.defaultBlockState(), 2);
            wounds.recordSection(Section.at(site.getX(), site.getY(), site.getZ()), new long[]{site.asLong()}, null);
            h.assertFalse(new BodyConnectivity(world, wounds, volume).isConnected(site),
                    "Wounded cell must not count as intact structural mass");

            LOG.info("R3-5 connectivityPredicateRejectsIsolatedAndColdNeighbors PASS site={} cold={} filled={}",
                    site.toShortString(), coldAuthored.toShortString(), filled);
            h.succeed();
        } finally {
            for (var e : saved.entrySet()) world.setBlock(e.getKey(), e.getValue(), 2);
        }
    }

    /** 2. Deformed StormFrame 3D projection, CachedProjector reuse, and FlowReplica null-projector skip + deferred sparks. */
    @GameTest(template = "joint", batch = "r35Proj", timeoutTicks = 100)
    public static void overworldTargetProjectionMatchesDeformedStormFrame(GameTestHelper h) {
        StormRig rig = StormAssets.load().join();
        StormVolume volume = rig.design().volume();
        BlockPos origin = new BlockPos(80, 720, 160);
        StormFrame frame = rig.frame(StormScore.sample(45.0, StormScore.idle()));
        var projector = FlowPath.projector(origin, 1, frame);
        h.assertTrue(projector != null, "Projector must be non-null for valid frame");

        BlockPos bodyPos = new BlockPos(2, -582, 998);
        Direction face = Direction.SOUTH;
        var projected = projector.project(bodyPos, face);
        h.assertTrue(projector.project(bodyPos, face) == projected,
                "CachedProjector must reuse ProjectedTarget instance on repeated same-frame queries");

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

        Vec3 center = Vec3.atLowerCornerOf(origin);
        UUID id = new UUID(0x2000_0000_0000_0001L, 0x3000_0000_0000_0001L);
        var repairTgt = new FlowPath.Target(bodyPos, 100L, 40, face, FlowPath.Target.MODE_REPAIR);
        var repairUnit = new FlowPath.Unit(id, 0L, center.add(20, 0, 20), center, null,
                FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0), repairTgt);
        Vec3 arrivalPos = FlowPath.position(repairUnit, center, 120.0, 140.0, projector);
        h.assertTrue(arrivalPos.distanceTo(expectedWorld) < 1e-4, "MODE_REPAIR arrival must land on deformed wound center");

        var deflectTgt = new FlowPath.Target(bodyPos, 100L, 44, face, FlowPath.Target.MODE_DEFLECT);
        var deflectUnit = new FlowPath.Unit(id, 0L, center.add(20, 0, 20), center, null,
                FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STONE, 0), deflectTgt);
        double peakTick = 100.0 + 44.0 * RepairArc.DEFLECT_SPLIT;
        Vec3 deflectPeak = FlowPath.position(deflectUnit, center, 120.0, peakTick, projector);
        Vec3 expectedStandoff = expectedWorld.add(projected.worldNormal().scale(RepairArc.STANDOFF));
        h.assertTrue(deflectPeak.distanceTo(expectedStandoff) < 1e-3, "MODE_DEFLECT peak must land on 0.5-block projected standoff");

        // Verify FlowReplica skips targeted flight & defers sparks when projector==null, then emits once projector arrives
        var replica = new FlowReplica();
        replica.accept(new FlowPacket(UUID.randomUUID(), 1L, 125L, -1L, 1L, center, 120.0, List.of(deflectUnit), List.of()), 200L);
        int drawnNull = replica.draw(200L, 0.0, (uid, pos) -> {}, null);
        h.assertTrue(drawnNull == 0 && replica.sparks().activeCount() == 0,
                "Targeted flight must not draw or consume sparks while projector==null");
        int drawnReady = replica.draw(200L, 0.0, (uid, pos) -> {}, projector);
        h.assertTrue(drawnReady == 1 && replica.sparks().activeCount() > 0,
                "Targeted deflect flight must draw and emit sparks once projector becomes ready");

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

        BlockPos site = findOverworldCompatibleBodySite(volume, targetLevel);
        Section siteSection = Section.at(site.getX(), site.getY(), site.getZ());
        BlockState authoredState = palette[volume.stateAt(site.getX(), site.getY(), site.getZ())];

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (targetLevel.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0};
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
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                BlockPos p = site.offset(dx, dy, dz);
                                saved.put(p, targetLevel.getBlockState(p));
                                int st = volume.stateAt(p.getX(), p.getY(), p.getZ());
                                if (st > 0 && st < palette.length) targetLevel.setBlock(p, palette[st], 2);
                            }
                        }
                    }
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
                    h.assertTrue(targetLevel.getBlockState(site).is(Blocks.GLASS), "Glass lining must remain untouched");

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
                            "Deflect must preserve 100% material conservation");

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
                    h.assertTrue(targetLevel.getBlockState(site).equals(authoredState), "Healed cell must match authored state");
                    h.assertFalse(dispatch.isLeased(site), "Lease must clear after commit");

                    long finalTotal = supply.flightsMap().size() + supply.reserve().size() + supply.placed();
                    h.assertTrue(finalTotal == initialTotalBox[0] && supply.placed() == 1,
                            "Strict conservation violated: initial=" + initialTotalBox[0] + " final=" + finalTotal);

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

    /** 4. Non-zero origin deformed mid-flight knockdown: raw coords miss, null-projector blocked, projected hit + 70-tick cooldown. */
    @GameTest(template = "joint", batch = "r35Knock", timeoutTicks = 350)
    public static void projectedKnockdownReleasesLeaseAndEnforcesCooldown(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);
        BlockPos site = findOverworldCompatibleBodySite(volume, overworld);
        StormFrame deformed = rig.frame(StormScore.sample(45.0, StormScore.idle()));
        Vec3 p0 = FlowPath.projector(BlockPos.ZERO, 1, deformed).project(site, Direction.UP).worldCenter();
        int originY = Math.clamp(120 - (int) Math.round(p0.y),
                overworld.getMinBuildHeight() + 32 - (int) Math.floor(p0.y),
                overworld.getMaxBuildHeight() - 32 - (int) Math.ceil(p0.y));
        BlockPos origin = new BlockPos(site.getX() + 96, originY, site.getZ() + 128);
        Vec3 center = new Vec3(origin.getX(), originY, origin.getZ());
        var projector = FlowPath.projector(origin, 1, deformed);

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (overworld.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0}; // 0=waitChunks, 1=waitMidFlight, 2=waitCooldown, 3=done
        boolean[] checked69 = {false};
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        Runnable restore = () -> {
            if (stage[0] == 3) return;
            stage[0] = 3;
            for (var e : saved.entrySet()) overworld.setBlock(e.getKey(), e.getValue(), 2);
            saved.clear();
            for (var cp : forced) overworld.setChunkForced(cp.x, cp.z, false);
            forced.clear();
        };
        h.runAfterDelay(345, restore);

        StageSupply[] supplyBox = {null};
        RepairDispatch[] dispatchBox = {null};
        BodyWounds[] woundsBox = {null};
        UUID[] targetedIdBox = {null};
        long[] midClockBox = {0L};
        long[] knockdownTickBox = {0L};
        Vec3[] worldPosBox = {null};

        h.onEachTick(() -> {
            if (stage[0] == 3) return;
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
                    supply.setTargetProjector(projector);

                    var s0 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s0.dispatched() == 1 && dispatch.isLeased(site), "Expected 1 dispatched repair flight");

                    StageSupply.Flight targeted = null;
                    for (var f : supply.flightsMap().values()) {
                        if (f.unit().target() != null) { targeted = f; break; }
                    }
                    h.assertTrue(targeted != null, "Expected targeted flight in StageSupply");
                    var tgt = targeted.unit().target();
                    supplyBox[0] = supply;
                    dispatchBox[0] = dispatch;
                    woundsBox[0] = wounds;
                    targetedIdBox[0] = targeted.unit().id();
                    midClockBox[0] = tgt.launchTick() + Math.max(8, (int) (tgt.duration() * 0.65));
                    Vec3 estWorld = FlowPath.position(targeted.unit(), center, 60.0, midClockBox[0], projector);
                    int dcx = BlockPos.containing(estWorld).getX() >> 4, dcz = BlockPos.containing(estWorld).getZ() >> 4;
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                        var cp = new ChunkPos(dcx + dx, dcz + dz);
                        if (overworld.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
                    }
                    stage[0] = 1;
                    return;
                }

                var supply = supplyBox[0];
                var dispatch = dispatchBox[0];
                var wounds = woundsBox[0];
                if (stage[0] == 1 && supply.time() + 1L >= midClockBox[0]) {
                    var tgtCheck = supply.flightsMap().get(targetedIdBox[0]);
                    if (tgtCheck != null) {
                        Vec3 nextPos = FlowPath.position(tgtCheck.unit(),
                                supply.laggedCenter(FlowPath.lagTicks(tgtCheck.unit().id())), supply.radius(), supply.time() + 1L, projector);
                        BlockPos dp = BlockPos.containing(nextPos);
                        if (!overworld.isPositionEntityTicking(dp)) {
                            int ncx = dp.getX() >> 4, ncz = dp.getZ() >> 4;
                            for (int dx = -1; dx <= 1; dx++) {
                                for (int dz = -1; dz <= 1; dz++) {
                                    var cp = new ChunkPos(ncx + dx, ncz + dz);
                                    if (overworld.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
                                }
                            }
                            return;
                        }
                    }
                }
                supply.tick(overworld, center, 60.0);

                if (stage[0] == 1) {
                    if (supply.time() < midClockBox[0]) return;
                    var targeted = supply.flightsMap().get(targetedIdBox[0]);
                    h.assertTrue(targeted != null && targeted.unit().target() != null, "Targeted flight must still be active");
                    Vec3 lagged = supply.laggedCenter(FlowPath.lagTicks(targeted.unit().id()));
                    Vec3 worldPos = FlowPath.position(targeted.unit(), lagged, supply.radius(), supply.time(), projector);
                    Vec3 rawPos = FlowPath.position(targeted.unit(), lagged, supply.radius(), supply.time(), null);
                    BlockPos dropBlock = BlockPos.containing(worldPos);
                    h.assertTrue(overworld.isInWorldBounds(dropBlock), "Projected dropBlock must stay in Overworld Y bounds: " + dropBlock);
                    h.assertTrue(rawPos.distanceTo(worldPos) > 10.0,
                            "Deformed projected mid-flight pos must diverge >10 blocks from raw body_v1 coords");

                    // P1-High guard: clearing projector forbids knockdown of targeted flights
                    supply.setTargetProjector(null);
                    h.assertTrue(RingKnockdown.knockdownExplosion(supply, overworld, worldPos, 4.0,
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS).isEmpty(),
                            "Targeted flight must not be knockable while targetProjector==null");
                    supply.setTargetProjector(projector);

                    // Raw unprojected coords must MISS; projected coords must HIT and drop at worldPos
                    h.assertTrue(RingKnockdown.knockdownExplosion(supply, overworld, rawPos, 4.0,
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS).isEmpty(),
                            "Raw unprojected body_v1 coords must NOT hit projected repair flight");
                    var knocked = RingKnockdown.knockdownExplosion(supply, overworld, worldPos, 4.0,
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
                    h.assertTrue(knocked.size() == 1, "Projected knockdown must hit targeted repair flight, got " + knocked.size());
                    h.assertTrue(knocked.get(0).position().distanceTo(worldPos) < 1e-4,
                            "Knocked drop position must match projected worldPos");
                    var dropped = overworld.getEntitiesOfClass(net.minecraft.world.entity.Entity.class,
                            net.minecraft.world.phys.AABB.ofSize(worldPos, 2.0, 2.0, 2.0),
                            e -> e.getPersistentData().getLong(StageSupply.KNOCKDOWN_PROTECT_TAG) > 0);
                    h.assertFalse(dropped.isEmpty(), "Spawned knockdown entity must exist in world at projected worldPos");
                    h.assertFalse(dispatch.isLeased(site), "Lease must be released immediately on knockdown");

                    knockdownTickBox[0] = overworld.getGameTime();
                    worldPosBox[0] = worldPos;
                    var s1 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s1.dispatched() == 0, "P5 70-tick cooldown must block immediate re-dispatch");
                    stage[0] = 2;
                    return;
                }

                long elapsed = overworld.getGameTime() - knockdownTickBox[0];
                if (elapsed == WoundQueue.KNOCKDOWN_COOLDOWN_TICKS - 1 && !checked69[0]) {
                    checked69[0] = true;
                    var s69 = dispatch.tick(overworld, supply, wounds, volume, center, 60.0,
                            BlockPos.ZERO, null, p -> false, new BodyConnectivity(overworld, wounds, volume).predicate());
                    h.assertTrue(s69.dispatched() == 0 && !dispatch.isLeased(site), "Cooldown must still block at tick 69");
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
