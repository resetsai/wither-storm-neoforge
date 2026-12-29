package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Unit and conservation checks for M6.3 real-reserve scar repair on StormReserve and StageSupply. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StageSupplyRepairTests {
    @GameTest(template = "joint")
    public static void reserveTakeNaturalConservation(GameTestHelper h) {
        var reserve = new StormReserve();
        h.assertTrue(reserve.peekNatural() == null, "Empty reserve offered material");
        // Deterministic ordering: calcite sorts before granite.
        reserve.add(Blocks.GRANITE.defaultBlockState(), 1);
        reserve.add(Blocks.CALCITE.defaultBlockState(), 2);
        h.assertTrue(reserve.peekNatural().is(Blocks.CALCITE), "Expected calcite first");
        reserve.take(Blocks.CALCITE.defaultBlockState());
        h.assertTrue(reserve.size() == 2 && reserve.count(Blocks.CALCITE.defaultBlockState()) == 1,
                "Bulk decrement mismatch");
        reserve.take(Blocks.CALCITE.defaultBlockState());
        h.assertTrue(reserve.count(Blocks.CALCITE.defaultBlockState()) == 0
                && reserve.peekNatural().is(Blocks.GRANITE), "Expected granite after calcite spent");
        // Glass and missing states must never be dispensed as natural repair stock.
        expectReject(h, () -> reserve.take(Blocks.GLASS.defaultBlockState()), "Dispensed glass");
        expectReject(h, () -> reserve.take(Blocks.CALCITE.defaultBlockState()), "Double-spent calcite");
        reserve.take(Blocks.GRANITE.defaultBlockState());
        h.assertTrue(reserve.size() == 0 && reserve.peekNatural() == null && reserve.variants() == 0,
                "Reserve did not return cleanly to zero");
        LogUtils.getLogger().info("STORM_RESERVE_TAKE order=calcite,granite glass=blocked replay=blocked final=0");
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void supplyRepairBalanceAndReload(GameTestHelper h) {
        var stage = UUID.randomUUID();
        var world = h.getLevel().getServer().overworld();
        var supply = new StageSupply(stage);
        supply.load(world);
        h.assertTrue(supply.repaired() == 0 && supply.stored() == 0, "Fresh supply not empty");
        // Without real reserve material, repairScar must fail closed even on the authored dimension.
        var body = h.getLevel().getServer().getLevel(StormGenerator.KEY);
        h.assertTrue(!supply.repairScar(body) && supply.repaired() == 0, "Empty reserve healed a scar");
        // Legacy save format without Repaired must stay clean.
        h.assertTrue(!supply.status().contains("修复 "), "Zero repaired leaked into legacy status");
        // Persist a malformed record where Repaired exceeds credited IDs and prove load() rejects it.
        var badId = UUID.randomUUID();
        var badFile = new StageSupplyFile(world, badId);
        badFile.open();
        var spent = new StageSupplyIds(badId);
        var bad = new CompoundTag();
        bad.putInt("Format", 1);
        bad.putUUID("Stage", badId);
        bad.putLong("Clock", 0);
        bad.putLong("Placed", 0);
        bad.putLong("Repaired", 1);
        bad.put("Spent", spent.save());
        bad.put("Reserve", new StormReserve().save());
        bad.put("Carried", new ListTag());
        bad.put("Flying", new ListTag());
        badFile.commit(bad);
        expectReject(h, () -> new StageSupply(badId).load(world), "Accepted Repaired > credited IDs");
        LogUtils.getLogger().info("STORM_SUPPLY_REPAIR empty=blocked legacyStatus=clean badBalance=rejected");
        h.succeed();
    }

    private static void expectReject(GameTestHelper h, Runnable action, String message) {
        try {
            action.run();
            h.fail(message);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            // Expected rejection
        }
    }
}
