package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

/**
 * Verifies body_v1 assimilated block identity persistence, RepairDispatch recording,
 * Silk Touch original-block + ADR 0004 safe NBT recovery, plain STORM fallback, and overwrite cleanup.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyTissueHarvestTests {
    private static final Logger LOG = LogUtils.getLogger();

    private BodyTissueHarvestTests() {}

    private static BlockCargo captureNamedChestCargo(GameTestHelper h, BlockPos relPos) {
        ServerLevel world = h.getLevel();
        BlockPos abs = h.absolutePos(relPos);
        BlockState prev = world.getBlockState(abs);
        BlockState eastChest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.EAST);
        world.setBlock(abs, eastChest, 2);
        try {
            var be = world.getBlockEntity(abs);
            h.assertTrue(be instanceof ChestBlockEntity, "Expected ChestBlockEntity at " + abs);
            ChestBlockEntity chest = (ChestBlockEntity) be;
            chest.setItem(5, new ItemStack(Items.EMERALD, 2));
            CompoundTag full = chest.saveWithFullMetadata(world.registryAccess());
            full.putString("CustomName", Component.Serializer.toJson(Component.literal("躯体箱"), world.registryAccess()));
            chest.loadWithComponents(full, world.registryAccess());
            return BlockCargo.capture(world, abs);
        } finally {
            world.removeBlockEntity(abs);
            world.setBlock(abs, prev, 2);
        }
    }

    /** 1. FORMAT 2 save/load round-trip, overwrite/removal cleanup, and legacy FORMAT 1 compatibility. */
    @GameTest(template = "joint", timeoutTicks = 200)
    public static void assimilatedIdentityPersistsAcrossReloadAndLegacyFormat1Loads(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        BlockCargo oakCargo = BlockCargo.plain(Blocks.OAK_LOG.defaultBlockState());
        BlockCargo chestCargo = captureNamedChestCargo(h, new BlockPos(1, 2, 1));

        BlockPos p1 = new BlockPos(1, -588, 998);
        BlockPos p2 = new BlockPos(2, -588, 998);
        Section sec = Section.at(p1.getX(), p1.getY(), p1.getZ());

        StormDamageStore store = new StormDamageStore();
        store.update(Map.of(sec, new long[]{p1.asLong()}));
        store.recordAssimilated(p1, oakCargo);
        store.recordAssimilated(p2, chestCargo);

        CompoundTag saved = store.save(new CompoundTag(), world.registryAccess());
        h.assertTrue(saved.getInt("Format") == 2, "Expected StormDamageStore Format 2");

        StormDamageStore reloaded = StormDamageStore.read(saved);
        h.assertTrue(!reloaded.isUnverified(), "Reloaded FORMAT 2 store must be verified");
        h.assertTrue(reloaded.snapshot().containsKey(sec), "DamagedCells must survive FORMAT 2 reload");
        h.assertTrue(reloaded.assimilated(p1) != null && reloaded.assimilated(p1).state().is(Blocks.OAK_LOG),
                "Assimilated OAK_LOG must survive reload");
        h.assertTrue(reloaded.assimilated(p2) != null
                        && reloaded.assimilated(p2).state().is(Blocks.CHEST)
                        && reloaded.assimilated(p2).state().getValue(ChestBlock.FACING) == Direction.EAST,
                "Assimilated CHEST with facing must survive reload");

        // Removal clears entry and persists removal
        BlockCargo removed = reloaded.removeAssimilated(p1);
        h.assertTrue(removed != null && reloaded.assimilated(p1) == null, "removeAssimilated must clear entry");

        // Legacy FORMAT 1 tag must load cleanly with empty assimilated map
        CompoundTag legacy = new CompoundTag();
        legacy.putInt("Format", 1);
        CompoundTag cells = new CompoundTag();
        cells.putLongArray(sec.x() + "," + sec.y() + "," + sec.z(), new long[]{p1.asLong()});
        legacy.put("DamagedCells", cells);
        StormDamageStore fromLegacy = StormDamageStore.read(legacy);
        h.assertTrue(!fromLegacy.isUnverified() && fromLegacy.assimilated(p1) == null
                        && fromLegacy.snapshot().containsKey(sec),
                "Legacy FORMAT 1 store must load cleanly");

        // Corrupt duplicate Pos in Assimilated must fail closed
        CompoundTag corrupt = saved.copy();
        ListTag dupList = corrupt.getList("Assimilated", 10);
        dupList.add(dupList.getCompound(0).copy());
        StormDamageStore rejected = StormDamageStore.read(corrupt);
        h.assertTrue(rejected.isUnverified(), "Duplicate assimilated Pos must fail closed");

        LOG.info("BODY_TISSUE_HARVEST persist+legacy+failClosed PASS");
        h.succeed();
    }

    /** 2. Silk Touch recovers original block + ADR 0004 safe NBT; plain mining drops STORM without NBT leak. */
    @GameTest(template = "joint", timeoutTicks = 200)
    public static void bodyTissueHarvestSilkTouchVsPlainAndNbtSafety(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        BlockPos pos = new BlockPos(1, -588, 998);
        BlockCargo oakCargo = BlockCargo.plain(Blocks.OAK_LOG.defaultBlockState());
        BlockCargo chestCargo = captureNamedChestCargo(h, new BlockPos(1, 2, 1));

        ItemStack silkTool = new ItemStack(Items.DIAMOND_PICKAXE);
        silkTool.enchant(world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
        ItemStack plainTool = new ItemStack(Items.DIAMOND_PICKAXE);

        // Silk Touch on solid OAK_LOG -> original OAK_LOG
        ItemStack oakSilk = BodyTissueHarvest.rewardForBreak(world, pos, silkTool, oakCargo);
        h.assertTrue(oakSilk.is(Items.OAK_LOG) && oakSilk.getCount() == 1,
                "Silk Touch on assimilated OAK_LOG must return OAK_LOG");

        // Plain pickaxe on solid OAK_LOG -> STORM block
        ItemStack oakPlain = BodyTissueHarvest.rewardForBreak(world, pos, plainTool, oakCargo);
        h.assertTrue(oakPlain.is(ShellBlocks.STORM.get().asItem()) && oakPlain.getCount() == 1,
                "Plain mining on assimilated OAK_LOG must return STORM block");

        // Silk Touch on container CHEST -> original CHEST + facing + name + inventory, zero dangerous NBT
        ItemStack chestSilk = BodyTissueHarvest.rewardForBreak(world, pos, silkTool, chestCargo);
        h.assertTrue(chestSilk.is(Items.CHEST) && chestSilk.getCount() == 1, "Silk Touch must return CHEST");
        h.assertTrue(chestSilk.get(DataComponents.BLOCK_STATE) != null
                        && chestSilk.get(DataComponents.BLOCK_STATE).apply(Blocks.CHEST.defaultBlockState())
                                .getValue(ChestBlock.FACING) == Direction.EAST,
                "Silk Touch must preserve CHEST facing");
        h.assertTrue(Component.literal("躯体箱").equals(chestSilk.get(DataComponents.CUSTOM_NAME)),
                "Silk Touch must preserve CustomName");
        h.assertTrue(chestSilk.get(DataComponents.CONTAINER) != null
                        && ItemStack.matches(chestSilk.get(DataComponents.CONTAINER).getStackInSlot(5),
                                new ItemStack(Items.EMERALD, 2)),
                "Silk Touch must preserve container slot 5 emeralds");
        h.assertTrue(!chestSilk.has(DataComponents.BLOCK_ENTITY_DATA) && !chestSilk.has(DataComponents.CONTAINER_LOOT),
                "Silk Touch must reject dangerous BLOCK_ENTITY_DATA / CONTAINER_LOOT (ADR 0004)");

        // Plain mining on container CHEST -> STORM block, zero NBT leak
        ItemStack chestPlain = BodyTissueHarvest.rewardForBreak(world, pos, plainTool, chestCargo);
        h.assertTrue(chestPlain.is(ShellBlocks.STORM.get().asItem()) && chestPlain.getCount() == 1,
                "Plain mining on assimilated CHEST must return STORM block");
        h.assertTrue(!chestPlain.has(DataComponents.CONTAINER) && !chestPlain.has(DataComponents.CUSTOM_NAME)
                        && !chestPlain.has(DataComponents.BLOCK_ENTITY_DATA),
                "Plain mining must not leak container or name NBT");

        // Overworld drop emission spawns exactly one ItemEntity at target center
        Vec3 dropCenter = Vec3.atCenterOf(h.absolutePos(new BlockPos(2, 3, 2)));
        boolean emitted = BodyTissueHarvest.emitOverworldDrop(world, world, pos, dropCenter, null, silkTool, oakCargo);
        h.assertTrue(emitted, "emitOverworldDrop must spawn ItemEntity in overworld");
        List<ItemEntity> spawned = world.getEntitiesOfClass(ItemEntity.class, new AABB(dropCenter, dropCenter).inflate(1.5));
        h.assertTrue(spawned.size() == 1 && spawned.getFirst().getItem().is(Items.OAK_LOG),
                "Expected single OAK_LOG ItemEntity in overworld");
        spawned.getFirst().discard();

        LOG.info("BODY_TISSUE_HARVEST silk+plain+nbtSafety+emit PASS");
        h.succeed();
    }

    private static BlockPos findAuthoredSiteInLevel(StormVolume volume, ServerLevel world, BlockState[] palette) {
        var b = volume.bounds();
        int minY = Math.max(b.y0() + 4, world.getMinBuildHeight() + 8);
        int maxY = Math.min(b.y1() - 4, world.getMaxBuildHeight() - 16);
        for (int y = minY; y < maxY; y += 3) {
            for (int z = b.z0() + 4; z < b.z1() - 4; z += 5) {
                for (int x = b.x0() + 4; x < b.x1() - 4; x += 5) {
                    int st = volume.stateAt(x, y, z);
                    if (st <= 0 || st >= palette.length || palette[st].is(Blocks.OAK_LOG)
                            || volume.coreBounds().contains(x, y, z)) continue;
                    var pos = new BlockPos(x, y, z);
                    for (Direction dir : Direction.values()) {
                        var n = pos.relative(dir);
                        int nst = volume.stateAt(n.getX(), n.getY(), n.getZ());
                        if (nst > 0 && nst < palette.length) return pos;
                    }
                }
            }
        }
        throw new IllegalStateException("No authored non-OAK_LOG body site with solid neighbor found in level height bounds");
    }

    /** 3. RepairDispatch commit records assimilated OAK_LOG identity in StormDamageStore and overwrite clears it. */
    @GameTest(template = "joint", batch = "r35Harvest", timeoutTicks = 400)
    public static void repairDispatchRecordsAssimilatedIdentityOnBodyV1(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        ServerLevel body = overworld.getServer().getLevel(StormGenerator.KEY);
        ServerLevel level = body != null ? body : overworld;
        var rig = StormAssets.load().join();
        StormVolume volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);

        BlockPos site = body != null ? new BlockPos(1, -588, 998) : findAuthoredSiteInLevel(volume, level, palette);
        int baseState = volume.stateAt(site.getX(), site.getY(), site.getZ());
        h.assertTrue(baseState > 0 && baseState < palette.length, "Site must be authored solid");
        BlockState authored = palette[baseState];
        h.assertTrue(!authored.is(Blocks.OAK_LOG), "Authored block must differ from OAK_LOG supply");

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (level.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0};
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        Runnable cleanup = () -> {
            if (stage[0] == 3) return;
            stage[0] = 3;
            for (var e : saved.entrySet()) level.setBlock(e.getKey(), e.getValue(), 2);
            StormScars.get(level).damageStore().removeAssimilated(site);
            BodyWounds bw = StormScars.bodyWounds();
            if (bw != null) bw.recordSection(Section.at(site.getX(), site.getY(), site.getZ()), new long[0]);
            for (var cp : forced) level.setChunkForced(cp.x, cp.z, false);
        };

        int[] ticks = {0};
        h.onEachTick(() -> {
            if (stage[0] == 3) return;
            ticks[0]++;
            if (ticks[0] >= 390) {
                cleanup.run();
                h.fail("Timed out waiting for repair commit");
                return;
            }
            boolean ready = level.isPositionEntityTicking(site);
            for (int dx = -1; dx <= 1 && ready; dx++) {
                for (int dz = -1; dz <= 1 && ready; dz++) {
                    if (level.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) ready = false;
                }
            }
            if (!ready) return;
            try {
                if (stage[0] == 0) {
                    stage[0] = 1;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                BlockPos nb = site.offset(dx, dy, dz);
                                saved.put(nb, level.getBlockState(nb));
                                int nst = volume.stateAt(nb.getX(), nb.getY(), nb.getZ());
                                if (nst > 0 && nst < palette.length) level.setBlock(nb, palette[nst], 2);
                            }
                        }
                    }
                    level.setBlockAndUpdate(site, Blocks.AIR.defaultBlockState());
                    StormScars scars = StormScars.get(level);
                    scars.damageStore().removeAssimilated(site);
                    BodyWounds wounds = StormScars.bodyWounds();
                    h.assertTrue(wounds != null, "StormScars authoritative BodyWounds must be active");
                    wounds.clear();
                    Section sec = Section.at(site.getX(), site.getY(), site.getZ());
                    wounds.recordSection(sec, new long[]{site.asLong()});

                    UUID stageId = UUID.randomUUID();
                    UUID unitId = UUID.randomUUID();
                    BlockCargo oakCargo = BlockCargo.plain(Blocks.OAK_LOG.defaultBlockState());
                    Vec3 center = Vec3.atCenterOf(site).add(24.0, 6.0, 0.0);
                    BlockPos srcPos = BlockPos.containing(center);
                    var sFile = new StageSupplyFile(overworld, stageId);
                    var sIds = new StageSupplyIds(stageId);
                    sIds.add(sFile, unitId);
                    var sFlights = new LinkedHashMap<UUID, StageSupply.Flight>();
                    var orbitUnit = new FlowPath.Unit(unitId, 200L, Vec3.atCenterOf(srcPos), center, null,
                            FlowPath.packVisual(FlowPath.PHASE_ORBIT, RingPalette.paletteFor(Blocks.OAK_LOG.defaultBlockState()), 0), null);
                    sFlights.put(unitId, new StageSupply.Flight(orbitUnit, srcPos, oakCargo, -1L, false, false));
                    sFile.commit(StageSupplyRecord.saveAsFormat(StageSupplyRecord.FORMAT, stageId, 200L, 0L, 0, sIds, new StormReserve(), new CarryRack(), sFlights));

                    StageSupply supply = new StageSupply(stageId);
                    supply.load(overworld);

                    var inspect = wounds.inspect(level, volume, site, p -> false, p -> true);
                    var dispatch = new RepairDispatch(rig);
                    var dRes = dispatch.tick(level, supply, wounds, volume, center, 120.0, site, new FeedThrottle(), p -> false, p -> true);
                    h.assertTrue(dRes.dispatched() == 1,
                            "Expected 1 dispatched repair, got " + dRes.dispatched()
                                    + " (body=" + (body != null) + ", site=" + site
                                    + ", inspect=" + inspect.map(f -> f.reason().name()).orElse("EMPTY")
                                    + ", flights=" + supply.flightsMap().size()
                                    + ", failed=" + supply.isFailed() + ", wounds=" + wounds.woundCount() + ")");
                    var flight = supply.flightsMap().values().iterator().next();
                    long advance = flight.unit().target().duration() + 2L;
                    supply.tick(overworld, center, 120.0);
                    for (var entry : supply.flightsMap().entrySet()) {
                        var fl = entry.getValue();
                        var t = fl.unit().target();
                        if (t != null && t.launchTick() >= advance) {
                            var shifted = new FlowPath.Target(t.pos(), t.launchTick() - advance, t.duration(), t.face(), t.mode());
                            var unit = new FlowPath.Unit(fl.unit().id(), Math.min(fl.unit().born(), shifted.launchTick()),
                                    fl.unit().source(), fl.unit().origin(), fl.unit().peel(), fl.unit().visual(), shifted);
                            entry.setValue(new StageSupply.Flight(unit, fl.source(), fl.cargo(), fl.shredStart(), fl.debris(), fl.fromReserve()));
                        }
                    }
                    supply.invalidateMotion();
                    supply.persist();
                    dispatch.rebuildLeases(supply);
                    var res = dispatch.tick(level, supply, wounds, volume, center, 120.0, site, null, p -> false, p -> true);
                    h.assertTrue(res.committed() == 1, "Expected 1 committed repair, got " + res.committed());
                    h.assertTrue(level.getBlockState(site).equals(authored),
                            "Level must restore authored blueprint block");

                    BlockCargo recorded = scars.damageStore().assimilated(site);
                    h.assertTrue(recorded != null && recorded.state().is(Blocks.OAK_LOG),
                            "RepairDispatch commit must record assimilated OAK_LOG identity in StormDamageStore");

                    // Verify Silk Touch vs plain drop from recorded assimilated identity
                    ItemStack silkTool = new ItemStack(Items.DIAMOND_PICKAXE);
                    silkTool.enchant(level.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                            .getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
                    ItemStack silkDrop = BodyTissueHarvest.rewardForBreak(level, site, silkTool, recorded);
                    ItemStack plainDrop = BodyTissueHarvest.rewardForBreak(level, site, new ItemStack(Items.DIAMOND_PICKAXE), recorded);
                    h.assertTrue(silkDrop.is(Items.OAK_LOG) && plainDrop.is(ShellBlocks.STORM.get().asItem()),
                            "Recorded identity must yield OAK_LOG on Silk Touch and STORM on plain break");

                    // Breaking/overwriting site must clear stale assimilated identity via StormScars.observeBlock
                    level.setBlock(site, Blocks.AIR.defaultBlockState(), 3);
                    scars.observeBlock(site, Blocks.AIR.defaultBlockState());
                    h.assertTrue(scars.damageStore().assimilated(site) == null,
                            "Breaking repaired cell must clear stale assimilated identity");

                    cleanup.run();
                    LOG.info("BODY_TISSUE_HARVEST repairDispatchBodyV1+silk+clear PASS site={}", site);
                    h.succeed();
                }
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });
    }
}
