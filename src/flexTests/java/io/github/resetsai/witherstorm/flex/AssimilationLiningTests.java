package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import io.netty.buffer.Unpooled;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * R3-2 Dedicated GameTests: P4 tiers 1-4 repair allowlist, ThroatRouter glass-lining debounce,
 * TissueBook + CellGrid + TissueHarvest ShellBlocks.STORM assimilation/harvest, StormReserve.consumeDebris
 * conservation, StageSupply Format-1 split round-trip, and WoundQueue 6-neighbor GLASS_FACE clear +
 * leased-vs-reserved isolation + routeBody LINED_BLOCKED feedback.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class AssimilationLiningTests {
    private static final BlockPos SITE = new BlockPos(19, 1, 0);
    private static final BlockPos PANEL = SITE.south();

    private static void releaseForced(ServerLevel world, List<ChunkPos> forced) {
        for (var pos : forced) {
            world.setChunkForced(pos.x, pos.z, false);
        }
        forced.clear();
    }

    private static void pollUntilReady(
            GameTestHelper h,
            ServerLevel world,
            List<ChunkPos> forced,
            int timeoutTicks,
            BooleanSupplier step) {
        var driver = new Object() {
            boolean done;
            boolean cleaned;
            int elapsed;

            void cleanup() {
                if (cleaned) return;
                cleaned = true;
                releaseForced(world, forced);
            }
        };
        h.onEachTick(() -> {
            if (driver.done) return;
            driver.elapsed++;
            if (driver.elapsed >= timeoutTicks - 2) {
                driver.done = true;
                driver.cleanup();
                h.fail("AssimilationLiningTests timed out");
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
    }

    @GameTest(batch = "r32Lining", template = "joint", timeoutTicks = 450)
    public static void p4AllowlistAndThroatRouting(GameTestHelper h) {
        h.assertTrue(ThroatRouter.isTier1to3(Blocks.STONE.defaultBlockState()), "STONE must qualify tier 1-3");
        h.assertTrue(ThroatRouter.isTier1to3(Blocks.DIRT.defaultBlockState()), "DIRT must qualify tier 1-3");
        h.assertTrue(ThroatRouter.isTier1to3(Blocks.COBBLESTONE.defaultBlockState()), "COBBLESTONE must qualify tier 1-3");
        h.assertTrue(ThroatRouter.isTier1to3(Blocks.OAK_LOG.defaultBlockState()), "OAK_LOG must qualify tier 1-3");
        h.assertFalse(ThroatRouter.isTier1to3(Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)),
                "Non-default OAK_LOG axis must be rejected");
        h.assertFalse(ThroatRouter.isTier1to3(Blocks.GLASS.defaultBlockState()), "GLASS must not qualify tier 1-3");
        h.assertFalse(ThroatRouter.isTier1to3(Blocks.CHEST.defaultBlockState()), "CHEST must not qualify tier 1-3");
        h.assertFalse(ThroatRouter.isTier1to3(Blocks.BARREL.defaultBlockState()), "BARREL must not qualify tier 1-3");
        h.assertFalse(ThroatRouter.isTier1to3(Blocks.OBSIDIAN.defaultBlockState()), "OBSIDIAN must not qualify tier 1-3");
        h.assertFalse(ThroatRouter.isTier1to3(ShellBlocks.STORM.get().defaultBlockState()), "STORM must be tier 4 only");
        h.assertTrue(ThroatRouter.isTier4(ShellBlocks.STORM.get().defaultBlockState()), "STORM must qualify tier 4");
        h.assertFalse(ThroatRouter.isTier4(Blocks.CHEST.defaultBlockState()), "CHEST must never qualify tier 4");
        h.assertFalse(BeamExcavation.natural(Blocks.OAK_LOG.defaultBlockState()), "BeamExcavation.natural must remain untouched");

        new RigFixture(h, 580, true) {
            int frame;
            final Set<BlockPos> blocked = new HashSet<>();

            @Override
            boolean sample() {
                var ledger = rig.growth;
                var at = origin.offset(PANEL);
                switch (frame++) {
                    case 0 -> grid.removeBlock(at, false);
                    case 1 -> {
                        var cobble = TissueRepair.routeThroat(ledger, rig, Blocks.COBBLESTONE.defaultBlockState(), Vec3.ZERO, blocked);
                        h.assertTrue(cobble.route() == TissueRepair.Route.REPAIR_DIRECT && PANEL.equals(cobble.target()),
                                "COBBLESTONE must route REPAIR_DIRECT");
                        var log = TissueRepair.routeThroat(ledger, rig, Blocks.OAK_LOG.defaultBlockState(), Vec3.ZERO, blocked);
                        h.assertTrue(log.route() == TissueRepair.Route.REPAIR_DIRECT && PANEL.equals(log.target()),
                                "OAK_LOG must route REPAIR_DIRECT");
                        var chest = TissueRepair.routeThroat(ledger, rig, Blocks.CHEST.defaultBlockState(), Vec3.ZERO, blocked);
                        h.assertTrue(chest.route() == TissueRepair.Route.ORBIT_INJECTION && chest.target() == null,
                                "CHEST must route ORBIT_INJECTION");
                        grid.setBlockAndUpdate(at, Blocks.GLASS.defaultBlockState());
                        ledger.protect(PANEL);
                    }
                    default -> {
                        var first = TissueRepair.routeThroat(ledger, rig, Blocks.OAK_LOG.defaultBlockState(), Vec3.ZERO, blocked);
                        h.assertTrue(first.route() == TissueRepair.Route.LINED_BLOCKED
                                && PANEL.equals(first.target())
                                && first.standoff() == WoundFront.GLASS_DEFLECT_STANDOFF,
                                "First glass-lined hit must deflect with 0.5 standoff");
                        var second = TissueRepair.routeThroat(ledger, rig, Blocks.COBBLESTONE.defaultBlockState(), Vec3.ZERO, blocked);
                        h.assertTrue(second.route() == TissueRepair.Route.ORBIT_INJECTION && second.target() == null,
                                "Debounced glass-lined wound must skip to ORBIT_INJECTION");
                        var arrival = TissueRepair.verifyRepairArrival(ledger, rig, PANEL, blocked);
                        h.assertTrue(arrival == TissueRepair.Route.LINED_BLOCKED, "Mid-flight glass arrival must deflect");
                        return true;
                    }
                }
                return false;
            }
        }.run(420);
    }

    @GameTest(batch = "r32Lining", template = "joint", timeoutTicks = 500)
    public static void stormBlockAssimilateSaveLoadAndHarvest(GameTestHelper h) {
        h.assertFalse(BlockCargo.supports(ShellBlocks.STORM.get()), "BlockCargo.supports must not be widened for STORM");
        h.assertTrue(TissueBook.accepts(ShellBlocks.STORM.get()), "TissueBook.accepts must admit STORM");

        new StormIntakeTests.Test(h, 581) {
            final BlockPos target = origin.offset(PANEL);
            final BlockState stormState = ShellBlocks.STORM.get().defaultBlockState();
            int phase;

            @Override
            boolean step(VolumeAccess ctx, int frame) {
                var tissue = rig.growth.tissue;
                if (phase == 0) {
                    grid.setBlockAndUpdate(target, stormState);
                    tissue.assimilate(rig, PANEL, stormState);
                    h.assertTrue(tissue.assimilated(PANEL) && tissue.owns(rig, PANEL, stormState),
                            "Assimilated STORM must be owned");
                    var saved = tissue.save();
                    var reloaded = new TissueBook();
                    reloaded.read(saved, rig::contains);
                    h.assertTrue(reloaded.save().equals(saved) && reloaded.assimilated(PANEL),
                            "TissueBook save/read must round-trip assimilated STORM");
                    phase = 1;
                    return false;
                }
                // Next tick after phase 0 already ran FlexRig.tick -> CellGrid.cover(covered())!
                if (phase == 1) {
                    h.assertTrue(rig.projected().cells.coated(PANEL),
                            "CellGrid.cover must accept assimilated STORM without throwing");
                    var pkt = FramePacket.between(rig, null, -1L);
                    var raw = new RegistryFriendlyByteBuf(
                            Unpooled.buffer(), world.registryAccess(), ConnectionType.NEOFORGE);
                    try {
                        FramePacket.CODEC.encode(raw, pkt);
                        var applied = FramePacket.CODEC.decode(raw).apply(null);
                        h.assertTrue(applied.coated(PANEL) && raw.readableBytes() == 0,
                                "FramePacket CODEC/apply must round-trip COVER-flagged STORM cleanly");
                    } finally {
                        raw.release();
                    }
                    var center = ctx.center(PANEL);
                    PlayerFixture.look(player, center.add(0, 0, -3), center);
                    var hit = Aim.pick(player, rig.projected());
                    h.assertTrue(hit != null && PANEL.equals(hit.pos()), "Player must aim at PANEL for silk harvest");
                    boolean[] breakFired = {false};
                    Consumer<BlockEvent.BreakEvent> spy = e -> {
                        if (target.equals(e.getPos())) breakFired[0] = true;
                    };
                    NeoForge.EVENT_BUS.addListener(spy);
                    boolean prevNoSave = grid.noSave;
                    try {
                        grid.noSave = true;
                        h.assertFalse(TissueHarvest.destroy(ctx, hit, stormState),
                                "TissueHarvest.destroy must fail closed when grid.noSave is true");
                        h.assertFalse(breakFired[0], "grid.noSave fail-closed must not fire BreakEvent");
                        h.assertTrue(grid.getBlockState(target).equals(stormState),
                                "grid.noSave fail-closed must leave STORM block untouched");
                    } finally {
                        grid.noSave = prevNoSave;
                        NeoForge.EVENT_BUS.unregister(spy);
                    }
                    var silkTool = new ItemStack(Items.DIAMOND_PICKAXE);
                    var silk = world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                            .getHolderOrThrow(Enchantments.SILK_TOUCH);
                    silkTool.enchant(silk, 1);
                    player.setItemInHand(InteractionHand.MAIN_HAND, silkTool);
                    var box = new AABB(hit.world(), hit.world()).inflate(2.0);
                    int before = world.getEntitiesOfClass(ItemEntity.class, box).size();
                    h.assertTrue(TissueHarvest.destroy(ctx, hit, stormState),
                            "Silk harvest of assimilated STORM must succeed");
                    h.assertTrue(grid.isEmptyBlock(target), "Harvested STORM cell must be removed");
                    var drops = world.getEntitiesOfClass(ItemEntity.class, box);
                    h.assertTrue(drops.size() == before + 1
                            && drops.getLast().getItem().is(ShellBlocks.STORM.get().asItem()),
                            "Silk harvest of STORM must yield 1x STORM block");
                    drops.forEach(ItemEntity::discard);
                    grid.setBlockAndUpdate(target, stormState);
                    tissue.assimilate(rig, PANEL, stormState);
                    phase = 2;
                    return false;
                }
                var center = ctx.center(PANEL);
                PlayerFixture.look(player, center.add(0, 0, -3), center);
                var hit = Aim.pick(player, rig.projected());
                h.assertTrue(hit != null && PANEL.equals(hit.pos()), "Player must aim at PANEL for plain harvest");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                var box = new AABB(hit.world(), hit.world()).inflate(2.0);
                int before = world.getEntitiesOfClass(ItemEntity.class, box).size();
                h.assertTrue(TissueHarvest.destroy(ctx, hit, stormState),
                        "Plain harvest of assimilated STORM must succeed");
                h.assertTrue(grid.isEmptyBlock(target), "Plain-harvested STORM cell must be removed");
                var drops = world.getEntitiesOfClass(ItemEntity.class, box);
                h.assertTrue(drops.size() == before + 1
                        && drops.getLast().getItem().is(ShellBlocks.STORM.get().asItem()),
                        "Plain harvest of STORM must yield 1x STORM block");
                drops.forEach(ItemEntity::discard);
                return true;
            }
        }.run(460);
    }

    @GameTest(batch = "r32Lining", template = "joint", timeoutTicks = 60)
    public static void stormReserveConsumeDebrisAndConservation(GameTestHelper h) {
        var reserve = new StormReserve();
        var storm = ShellBlocks.STORM.get().defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        reserve.add(stone, 5);
        reserve.addDebris(storm, 3);
        h.assertTrue(reserve.size() == 8 && reserve.naturalCount() == 5 && reserve.debrisCount() == 3,
                "Initial dual-bucket counts must match");

        reserve.consumeDebris(storm, 2);
        h.assertTrue(reserve.size() == 6 && reserve.debrisCount() == 1 && reserve.debrisCount(storm) == 1,
                "consumeDebris(2) must decrement debrisLoose and size");

        try {
            reserve.consumeDebris(storm, 2);
            h.fail("Over-consumption of cooledDebris must throw");
        } catch (IllegalStateException expected) {}

        try {
            reserve.consumeDebris(storm, 0);
            h.fail("Zero-amount consumeDebris must throw");
        } catch (IllegalStateException expected) {}

        reserve.consumeDebris(storm, 1);
        h.assertTrue(reserve.size() == 5 && reserve.debrisCount() == 0 && reserve.debrisCount(storm) == 0,
                "Full debris drain must leave clean zero bucket");

        var saved = reserve.save();
        var reloaded = StormReserve.read(saved, UUID.randomUUID());
        h.assertTrue(reloaded.save().equals(saved) && reloaded.size() == 5 && reloaded.debrisCount() == 0,
                "Post-consumeDebris StormReserve must round-trip cleanly");

        var corrupt = saved.copy();
        corrupt.putLong("Packed", 1L);
        try {
            StormReserve.read(corrupt, UUID.randomUUID());
            h.fail("Corrupted reserve with Packed but no Owner must fail closed");
        } catch (IllegalStateException expected) {}

        h.assertTrue(RingPalette.paletteFor(Blocks.GRASS_BLOCK.defaultBlockState()) == FlowPath.PALETTE_GRASS,
                "RingPalette GRASS mapping");
        h.assertTrue(StageSupply.paletteFor(ShellBlocks.STORM.get().defaultBlockState()) == FlowPath.PALETTE_STORM,
                "StageSupply.paletteFor delegate");
        h.succeed();
    }

    @GameTest(batch = "r32Lining", template = "joint", timeoutTicks = 120)
    public static void stageSupplySplitFormat1RoundTrip(GameTestHelper h) {
        var world = h.getLevel();
        var stageId = UUID.randomUUID();
        var supply = new StageSupply(stageId);
        supply.load(world);
        supply.setRingCapacity(12);
        var file = new StageSupplyFile(world, stageId);
        var saved = file.open();
        h.assertTrue(saved != null && saved.getInt("Format") == StageSupplyRecord.FORMAT
                && saved.getInt("RingCap") == 12, "StageSupplyRecord must persist Format=1 and RingCap");

        var reloaded = new StageSupply(stageId);
        reloaded.load(world);
        h.assertTrue(reloaded.ringCapacity() == 12 && reloaded.stored() == 0 && reloaded.placed() == 0,
                "Reloaded StageSupply must preserve Format-1 state and conservation");

        var recStage = UUID.randomUUID();
        var recFile = new StageSupplyFile(world, recStage);
        var ids = new StageSupplyIds(recStage);
        var unitId = UUID.randomUUID();
        ids.add(recFile, unitId);
        var reserve = new StormReserve();
        reserve.add(Blocks.STONE.defaultBlockState(), 2);
        reserve.addDebris(ShellBlocks.STORM.get().defaultBlockState(), 1);
        var src = new BlockPos(10, 64, 10);
        short visual = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var unit = new FlowPath.Unit(unitId, 12L, Vec3.atCenterOf(src), Vec3.atCenterOf(src), null, visual);
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        flights.put(unitId, new StageSupply.Flight(unit, src, BlockCargo.legacy(Blocks.STONE), -1L, false));
        var nonEmpty = StageSupplyRecord.save(recStage, 40L, 3L, 12, ids, reserve, new CarryRack(), flights);
        var readIds = new StageSupplyIds(recStage);
        var loaded = StageSupplyRecord.read(nonEmpty, recStage, recFile, readIds, 4, (a, b) -> a.distanceToSqr(b) <= 4.0);
        h.assertTrue(loaded.clock() == 40L && loaded.placed() == 3L && loaded.ringCapacity() == 12
                && loaded.reserve().size() == 3 && loaded.reserve().debrisCount() == 1
                && loaded.flights().size() == 1 && loaded.flights().containsKey(unitId),
                "StageSupplyRecord must round-trip non-empty Flying/Reserve/Spent");
        var resaved = StageSupplyRecord.save(recStage, loaded.clock(), loaded.placed(), loaded.ringCapacity(),
                readIds, loaded.reserve(), loaded.hands(), loaded.flights());
        h.assertTrue(resaved.equals(nonEmpty), "StageSupplyRecord save/read must remain NBT-equivalent");
        var badShred = nonEmpty.copy();
        badShred.getList("Flying", 10).getCompound(0).putLong("ShredStart", 20L);
        try {
            StageSupplyRecord.read(badShred, recStage, recFile, new StageSupplyIds(recStage), 4, (a, b) -> true);
            h.fail("Mismatched ShredStart without shred phase must fail closed");
        } catch (IllegalStateException expected) {}
        h.succeed();
    }

    private static BlockPos[] findAdjacentBodyPair(StormVolume volume, WoundQueue queue, int minY, int maxY) {
        var b = volume.bounds();
        int yStart = Math.max(b.y0() + 2, minY);
        int yEnd = Math.min(b.y1() - 2, maxY);
        BlockState[] states = StormGenerator.states(volume);
        int[] head = new int[1];
        int[] ch = new int[1];
        for (int y = yStart; y < yEnd; y += 2) {
            for (int z = b.z0() + 2; z < b.z1() - 2; z += 4) {
                for (int x = b.x0() + 2; x < b.x1() - 2; x += 4) {
                    if (volume.stateAt(x, y, z) <= 0) continue;
                    var a = new BlockPos(x, y, z);
                    if (queue.classifyTier(a, head, ch) != WoundQueue.TIER_BODY) continue;
                    var secA = Section.at(a.getX(), a.getY(), a.getZ());
                    BlockPos bPos = null;
                    BlockPos supportB = null;
                    for (Direction d : Direction.values()) {
                        var cand = a.relative(d);
                        int cs = volume.stateAt(cand.getX(), cand.getY(), cand.getZ());
                        if (cs <= 0 || states[cs].is(Blocks.GLASS)) continue;
                        if (secA.equals(Section.at(cand.getX(), cand.getY(), cand.getZ()))) {
                            for (Direction d2 : Direction.values()) {
                                var sup = cand.relative(d2);
                                if (sup.equals(a) || !secA.equals(Section.at(sup.getX(), sup.getY(), sup.getZ()))) {
                                    continue;
                                }
                                int ss = volume.stateAt(sup.getX(), sup.getY(), sup.getZ());
                                if (ss > 0 && !states[ss].is(Blocks.GLASS)) {
                                    bPos = cand;
                                    supportB = sup;
                                    break;
                                }
                            }
                        }
                        if (bPos != null) break;
                    }
                    if (bPos != null) {
                        for (Direction d3 : Direction.values()) {
                            var other = a.relative(d3);
                            if (other.equals(bPos) || other.equals(supportB)) continue;
                            if (!secA.equals(Section.at(other.getX(), other.getY(), other.getZ()))) continue;
                            int os = volume.stateAt(other.getX(), other.getY(), other.getZ());
                            if (os > 0 && !states[os].is(Blocks.GLASS)) {
                                return new BlockPos[]{a, bPos, other, supportB};
                            }
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("No adjacent body pair found in Y=[" + yStart + "," + yEnd + ")");
    }

    @GameTest(batch = "r32Lining", template = "joint", timeoutTicks = 400)
    public static void woundQueueGlassFaceSixNeighborClearAndLeasedVsReserved(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");

        var rig = StormAssets.load().join();
        var volume = rig.design().volume();
        var palette = StormGenerator.states(volume);
        var queue = new WoundQueue(rig);
        var wounds = new BodyWounds();

        var trio = findAdjacentBodyPair(volume, queue, world.getMinBuildHeight() + 4, world.getMaxBuildHeight() - 4);
        var cellA = trio[0];
        var cellB = trio[1];
        var otherAdj = trio[2];
        var supportB = trio[3];
        var sec = Section.at(cellA.getX(), cellA.getY(), cellA.getZ());
        var authoredSupportB = palette[volume.stateAt(supportB.getX(), supportB.getY(), supportB.getZ())];
        int cx = cellA.getX() >> 4;
        int cz = cellA.getZ() >> 4;

        var forced = new ArrayList<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.setChunkForced(cx + dx, cz + dz, true)) {
                    forced.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }
        pollUntilReady(h, world, forced, 390, () -> {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (world.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) {
                        return false;
                    }
                }
            }
            var origA = world.getBlockState(cellA);
            var origB = world.getBlockState(cellB);
            var origOther = world.getBlockState(otherAdj);
            var origSup = world.getBlockState(supportB);
            try {
                world.setBlockAndUpdate(supportB, authoredSupportB);
                world.setBlockAndUpdate(cellA, Blocks.AIR.defaultBlockState());
                world.setBlockAndUpdate(cellB, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), cellB.asLong()});

                // 1. leased vs reserved: leasing cellA must NOT block adjacent cellB as PROTECTED_FACE
                Set<BlockPos> leased = Set.of(cellA);
                Optional<WoundQueue.Candidate> chosen = queue.selectNext(
                        world, wounds, volume, cellA, 500L,
                        leased::contains, p -> false, p -> true,
                        head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(chosen.isPresent() && cellB.equals(chosen.get().pos()),
                        "Leasing cellA must allow selecting adjacent cellB without PROTECTED_FACE");

                // 2. Real GLASS_FACE trigger + directional bitmask isolation on unrelated neighbor otherAdj
                world.setBlockAndUpdate(cellB, Blocks.GLASS.defaultBlockState());
                world.setBlockAndUpdate(otherAdj, Blocks.SPONGE.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong()});
                var oak = Blocks.OAK_LOG.defaultBlockState();
                var faceHit = ThroatRouter.routeBody(world, wounds, queue, volume, cellA, oak, 500L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(faceHit.route() == TissueRepair.Route.LINED_BLOCKED && cellA.equals(faceHit.target())
                        && faceHit.standoff() == WoundFront.GLASS_DEFLECT_STANDOFF && queue.isGlassDebounced(cellA, 505L),
                        "Real GLASS_FACE via routeBody must emit LINED_BLOCKED and debounce cellA");
                var faceRetry = ThroatRouter.routeBody(world, wounds, queue, volume, cellA, oak, 506L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(faceRetry.route() == TissueRepair.Route.ORBIT_INJECTION && faceRetry.target() == null,
                        "Debounced GLASS_FACE wound must fall back to ORBIT_INJECTION");
                world.setBlockAndUpdate(otherAdj, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), otherAdj.asLong()});
                queue.sync(wounds);
                h.assertTrue(queue.isGlassDebounced(cellA, 510L), "Unrelated neighbor otherAdj becoming air must not clear cellA GLASS_FACE debounce");
                world.setBlockAndUpdate(cellB, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), cellB.asLong(), otherAdj.asLong()});
                queue.sync(wounds);
                h.assertFalse(queue.isGlassDebounced(cellA, 510L), "Breaking actual glass at cellB must clear cellA GLASS_FACE debounce");

                // 2b. Two-face GLASS_FACE mask: breaking 1 of 2 glass faces keeps debounce; breaking 2nd clears it
                world.setBlockAndUpdate(cellB, Blocks.GLASS.defaultBlockState());
                world.setBlockAndUpdate(otherAdj, Blocks.GLASS.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong()});
                var twoHit = ThroatRouter.routeBody(world, wounds, queue, volume, cellA, oak, 512L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(twoHit.route() == TissueRepair.Route.LINED_BLOCKED && queue.isGlassDebounced(cellA, 513L),
                        "Two-face GLASS_FACE must emit LINED_BLOCKED and debounce cellA");
                world.setBlockAndUpdate(otherAdj, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), otherAdj.asLong()});
                queue.sync(wounds);
                var oneLeft = ThroatRouter.routeBody(world, wounds, queue, volume, cellA, oak, 514L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(queue.isGlassDebounced(cellA, 514L) && oneLeft.route() == TissueRepair.Route.ORBIT_INJECTION,
                        "Breaking 1 of 2 glass faces must preserve GLASS_FACE debounce (remaining != 0)");
                world.setBlockAndUpdate(cellB, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), cellB.asLong(), otherAdj.asLong()});
                queue.sync(wounds);
                h.assertFalse(queue.isGlassDebounced(cellA, 515L), "Breaking 2nd glass face must clear GLASS_FACE debounce (remaining == 0)");

                // 3. Direct GLASS debounce on cellA must survive neighbor cellB reconfirm via queue.sync
                world.setBlockAndUpdate(cellA, Blocks.GLASS.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong()});
                var directHit = ThroatRouter.routeBody(
                        world, wounds, queue, volume, cellA, Blocks.OAK_LOG.defaultBlockState(),
                        520L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                h.assertTrue(directHit.route() == TissueRepair.Route.LINED_BLOCKED && queue.isGlassDebounced(cellA, 521L),
                        "Direct GLASS at cellA must emit LINED_BLOCKED");
                world.setBlockAndUpdate(cellB, Blocks.SPONGE.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong()});
                world.setBlockAndUpdate(cellB, Blocks.AIR.defaultBlockState());
                wounds.recordSection(sec, new long[]{cellA.asLong(), cellB.asLong()});
                queue.sync(wounds);
                h.assertTrue(queue.isGlassDebounced(cellA, 522L),
                        "Neighbor cellB reconfirm via sync must not clear direct GLASS debounce on cellA");

                // 4. verifyBodyArrival mid-flight glass -> LINED_BLOCKED & cold-section markUnknown -> ORBIT_INJECTION
                var arrival = ThroatRouter.verifyBodyArrival(
                        world, wounds, queue, volume, cellA, 525L, p -> false, p -> true);
                h.assertTrue(arrival == TissueRepair.Route.LINED_BLOCKED,
                        "Mid-flight glass at cellA must deflect in verifyBodyArrival");
                wounds.markUnknown(sec);
                var coldRoute = ThroatRouter.routeBody(
                        world, wounds, queue, volume, cellB, Blocks.OAK_LOG.defaultBlockState(),
                        530L, p -> false, p -> false, p -> true, head -> StormEyeMask.UNVERIFIED);
                var coldArrive = ThroatRouter.verifyBodyArrival(
                        world, wounds, queue, volume, cellB, 530L, p -> false, p -> true);
                h.assertTrue(coldRoute.route() == TissueRepair.Route.ORBIT_INJECTION
                        && coldArrive == TissueRepair.Route.ORBIT_INJECTION,
                        "Cold/unknown section must fail closed to ORBIT_INJECTION");
                return true;
            } finally {
                world.setBlockAndUpdate(cellA, origA);
                world.setBlockAndUpdate(cellB, origB);
                world.setBlockAndUpdate(otherAdj, origOther);
                world.setBlockAndUpdate(supportB, origSup);
            }
        });
    }
}
