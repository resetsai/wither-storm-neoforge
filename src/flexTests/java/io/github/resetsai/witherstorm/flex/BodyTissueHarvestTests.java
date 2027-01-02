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

    /** 3. RepairDispatch commit on body_v1 records assimilated OAK_LOG identity and overwrite clears it. */
    @GameTest(template = "joint", batch = "r35Harvest", timeoutTicks = 400)
    public static void repairDispatchRecordsAssimilatedIdentityOnBodyV1(GameTestHelper h) {
        ServerLevel overworld = h.getLevel();
        ServerLevel body = overworld.getServer().getLevel(StormGenerator.KEY);
        h.assertTrue(body != null, "witherstorm:body_v1 dimension must be loaded");
        var rig = StormAssets.load().join();
        StormVolume volume = rig.design().volume();
        BlockState[] palette = StormGenerator.states(volume);

        // Front sea_lantern tooth cell (guaranteed authored sea_lantern, distinct from OAK_LOG supply)
        BlockPos site = new BlockPos(1, -588, 998);
        int baseState = volume.stateAt(site.getX(), site.getY(), site.getZ());
        h.assertTrue(baseState > 0 && baseState < palette.length, "Tooth site must be authored solid");
        BlockState authored = palette[baseState];
        h.assertTrue(!authored.is(Blocks.OAK_LOG), "Authored tooth block must differ from OAK_LOG supply");

        var forced = new ArrayList<ChunkPos>();
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (body.setChunkForced(cp.x, cp.z, true)) forced.add(cp);
            }
        }

        int[] stage = {0};
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        Runnable cleanup = () -> {
            if (stage[0] == 3) return;
            stage[0] = 3;
            for (var e : saved.entrySet()) body.setBlock(e.getKey(), e.getValue(), 2);
            StormScars.get(body).damageStore().removeAssimilated(site);
            for (var cp : forced) body.setChunkForced(cp.x, cp.z, false);
        };

        int[] ticks = {0};
        h.onEachTick(() -> {
            if (stage[0] == 3) return;
            ticks[0]++;
            if (ticks[0] >= 390) {
                cleanup.run();
                h.fail("Timed out waiting for body_v1 repair commit");
                return;
            }
            if (body.getChunkSource().getChunkNow(cx, cz) == null) return;
            try {
                if (stage[0] == 0) {
                    stage[0] = 1;
                    saved.put(site, body.getBlockState(site));
                    body.setBlock(site, Blocks.AIR.defaultBlockState(), 3);
                    StormScars scars = StormScars.get(body);
                    scars.damageStore().removeAssimilated(site);
                    BodyWounds wounds = StormScars.bodyWounds();
                    h.assertTrue(wounds != null, "StormScars authoritative BodyWounds must be active");
                    wounds.markDamaged(Section.at(site.getX(), site.getY(), site.getZ()), site.asLong());

                    long now = body.getGameTime();
                    StageSupply supply = new StageSupply(UUID.randomUUID());
                    BlockCargo oakCargo = BlockCargo.plain(Blocks.OAK_LOG.defaultBlockState());
                    var tgt = new FlowPath.Target(site, now - 40L, 40, Direction.SOUTH, FlowPath.Target.MODE_REPAIR);
                    var unit = new FlowPath.Unit(UUID.randomUUID(), 0L, Vec3.atCenterOf(site), Vec3.atCenterOf(site),
                            null, FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.PALETTE_STONE, 0), tgt);
                    supply.flightsMap().put(unit.id(), new StageSupply.Flight(unit, site, oakCargo, -1L, false, false));

                    var dispatch = new RepairDispatch(rig);
                    var res = dispatch.tick(body, supply, wounds, volume, Vec3.atCenterOf(site), 80.0, site, new FeedThrottle(), p -> true, p -> true);
                    h.assertTrue(res.committed() == 1, "Expected 1 committed repair, got " + res.committed());
                    h.assertTrue(body.getBlockState(site).equals(authored),
                            "body_v1 must restore authored blueprint block");

                    BlockCargo recorded = scars.damageStore().assimilated(site);
                    h.assertTrue(recorded != null && recorded.state().is(Blocks.OAK_LOG),
                            "RepairDispatch commit must record assimilated OAK_LOG identity in StormDamageStore");

                    // Verify Silk Touch vs plain drop from recorded body_v1 identity
                    ItemStack silkTool = new ItemStack(Items.DIAMOND_PICKAXE);
                    silkTool.enchant(body.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                            .getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
                    ItemStack silkDrop = BodyTissueHarvest.rewardForBreak(body, site, silkTool, recorded);
                    ItemStack plainDrop = BodyTissueHarvest.rewardForBreak(body, site, new ItemStack(Items.DIAMOND_PICKAXE), recorded);
                    h.assertTrue(silkDrop.is(Items.OAK_LOG) && plainDrop.is(ShellBlocks.STORM.get().asItem()),
                            "Recorded body_v1 identity must yield OAK_LOG on Silk Touch and STORM on plain break");

                    // Breaking/overwriting site must clear stale assimilated identity via StormScars.observeBlock
                    body.setBlock(site, Blocks.AIR.defaultBlockState(), 3);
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
