package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** End-to-end tests for M6.3 / M6.3a: sourced wound repair flights, glass liners, bending, reload, and chest contrast. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueLiningFlightTests {
    private static final BlockPos WOUND_A = new BlockPos(19, 1, 1);
    private static final BlockPos CAVITY_A = new BlockPos(26, 1, 1);
    private static final BlockPos LINER_A = new BlockPos(25, 1, 1);
    private static final BlockPos CAVITY_B = new BlockPos(28, 1, 1);
    private static final BlockPos WOUND_B = new BlockPos(27, 1, 1);
    private static final BlockPos LAMP_POS = new BlockPos(26, 2, 0);
    private static final BlockPos RESERVED = new BlockPos(29, 1, 1);
    private static final BlockPos CHEST_SITE = new BlockPos(19, 1, 0);
    private static final BlockPos PLAYER_CHEST = new BlockPos(27, 1, 0);

    @GameTest(template = "joint", timeoutTicks = 900)
    public static void halfLinedAndSealedWhileBending(GameTestHelper h) {
        new StormIntakeTests.Test(h, 480) {
            int phase;
            double maxYaw;
            BlockPos sourceB;
            int repairTicks;

            @Override boolean step(VolumeAccess ctx, int f) {
                var a = origin.offset(CAVITY_A);
                var b = origin.offset(CAVITY_B);
                var liner = origin.offset(LINER_A);
                var lamp = origin.offset(LAMP_POS);
                var res = origin.offset(RESERVED);
                maxYaw = Math.max(maxYaw, rig.pose().yaw());

                if (phase == 0) {
                    // Sync ledger from freshly registered arm tissue.
                    ledger.read(rig.growth.save(), rig);
                    h.assertTrue(ledger.tissue.registered(CAVITY_A) && ledger.tissue.registered(CAVITY_B),
                            "Arm tissue not registered");
                    // Cavity A: player-dug wound, half-lined with glass on WEST side only.
                    grid.removeBlock(a, false);
                    ledger.protect(CAVITY_A);
                    grid.setBlockAndUpdate(liner, Blocks.GLASS.defaultBlockState());
                    ledger.protect(LINER_A);
                    // Cavity B: battle damage, fully sealed with glass on the wound cell.
                    grid.removeBlock(b, false);
                    ledger.tissue.damage(CAVITY_B);
                    grid.setBlockAndUpdate(b, Blocks.GLASS.defaultBlockState());
                    // Adjacent redstone lamp and explicit reservation must stay untouched.
                    grid.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
                    ledger.protect(LAMP_POS);
                    ledger.reserve(rig, RESERVED, RESERVED);
                    // Sync rig.growth with ledger state before next snapshot.
                    rig.growth.read(ledger.save(), rig);
                    sourceB = BlockPos.containing(ctx.center(CAVITY_B).add(0, 0, -10));
                    world.setBlockAndUpdate(source, Blocks.AIR.defaultBlockState());
                    world.setBlockAndUpdate(sourceB, Blocks.GRANITE.defaultBlockState());
                    PlayerFixture.look(player, Vec3.atCenterOf(sourceB).add(0, -2, 0), Vec3.atCenterOf(sourceB));
                    // Verify natural chest rejection on repair endpoint.
                    phase = 1;
                    return false;
                }
                if (phase == 1) {
                    // Ordinary growth must still refuse player-dug wound A, while repair sees READY on A and GLASS on B.
                    h.assertTrue(ledger.front(rig, CAVITY_A).reason() == WoundFront.Reason.READY,
                            "Half-lined wound A should be READY, got " + ledger.front(rig, CAVITY_A));
                    h.assertTrue(ledger.front(rig, CAVITY_B).reason() == WoundFront.Reason.GLASS,
                            "Sealed wound B should be GLASS, got " + ledger.front(rig, CAVITY_B));
                    h.assertTrue(ledger.front(rig, RESERVED).reason() == WoundFront.Reason.INTACT
                            || !ledger.tissue.damaged(RESERVED), "Reserved intact cell marked damaged");
                    h.assertTrue(!GrowthRules.candidate(ctx, CAVITY_A, java.util.Set.of(CAVITY_A), java.util.Set.of()),
                            "Ordinary growth bypassed reserved player-dug wound");
                    // Even though sourceB is closer to B than A, sealed B must be skipped and granite must fly to A.
                    world.setBlockAndUpdate(sourceB, Blocks.CHEST.defaultBlockState());
                    boolean chestDenied = false;
                    try {
                        intake.startRepair(ctx, sourceB, sourceB);
                    } catch (IllegalStateException expected) {
                        chestDenied = true;
                    }
                    h.assertTrue(chestDenied && world.getBlockState(sourceB).is(Blocks.CHEST),
                            "Repair accepted a container source");
                    world.setBlockAndUpdate(sourceB, Blocks.GRANITE.defaultBlockState());
                    intake.startRepair(ctx, sourceB, sourceB);
                    h.assertTrue(world.isEmptyBlock(sourceB) && stages.contains("HELD"),
                            "Repair did not debit sourceB into HELD");
                    repairTicks = 0;
                    phase = 2;
                    return false;
                }
                if (phase == 2) {
                    if (!grid.getBlockState(a).is(Blocks.GRANITE)) {
                        repairTicks++;
                        intake.tick(rig, world, grid);
                        h.assertTrue(repairTicks < 180, "Repair flight A timed out: " + intake.status());
                        if (grid.getBlockState(a).is(Blocks.GRANITE)) {
                            rig.setTarget("bend", 15);
                            repairTicks = 0;
                        }
                        return false;
                    }
                    // Let the bend reach steady yaw > 12 degrees before cold reload so breach repair runs bent.
                    if (maxYaw < 14.5 || ++repairTicks < 110) {
                        h.assertTrue(repairTicks < 220, "Arm did not settle bent: yaw=" + maxYaw);
                        return false;
                    }
                    h.assertTrue(grid.getBlockState(a).is(Blocks.GRANITE)
                            && ledger.tissue.assimilated(CAVITY_A)
                            && !ledger.tissue.damaged(CAVITY_A)
                            && grid.getBlockState(b).is(Blocks.GLASS)
                            && grid.getBlockState(liner).is(Blocks.GLASS)
                            && grid.getBlockState(lamp).is(Blocks.REDSTONE_LAMP),
                            "Repair A failed or touched glass/lamp");
                    // Sync rig.growth and verify covered() reflects assimilated granite on A.
                    rig.growth.read(ledger.save(), rig);
                    // Now test re-opening ONE glass cell (B) after cold NBT reload while bent.
                    var savedRig = rig.save(new CompoundTag(), world.registryAccess());
                    rig.release();
                    rig = FlexRig.read(savedRig, world.registryAccess());
                    ledger.read(rig.growth.save(), rig);
                    h.assertTrue(ledger.tissue.assimilated(CAVITY_A) && ledger.tissue.damaged(CAVITY_B)
                            && grid.getBlockState(b).is(Blocks.GLASS) && grid.getBlockState(liner).is(Blocks.GLASS),
                            "Reload lost lining or assimilated state");
                    // Remove the single glass block sealing B.
                    grid.removeBlock(b, false);
                    phase = 3;
                    return false;
                }
                if (phase == 3) {
                    h.assertTrue(ledger.front(rig, CAVITY_B).reason() == WoundFront.Reason.READY,
                            "Breached cavity B did not reopen: " + ledger.front(rig, CAVITY_B));
                    // Launch a second real block (calcite) perpendicular to the bent north wall into B.
                    Vec3 out = ctx.center(CAVITY_B).subtract(ctx.center(CAVITY_B.south())).normalize();
                    sourceB = BlockPos.containing(ctx.center(CAVITY_B).add(out.scale(6)));
                    world.setBlockAndUpdate(sourceB, Blocks.CALCITE.defaultBlockState());
                    PlayerFixture.look(player, Vec3.atCenterOf(sourceB).add(out.scale(2)), Vec3.atCenterOf(sourceB));
                    intake.startRepair(ctx, sourceB, sourceB);
                    repairTicks = 0;
                    phase = 4;
                    return false;
                }
                if (phase == 4) {
                    repairTicks++;
                    intake.tick(rig, world, grid);
                    if (grid.isEmptyBlock(b)) {
                        h.assertTrue(repairTicks < 180, "Breach repair B timed out: " + intake.status());
                        return false;
                    }
                    h.assertTrue(grid.getBlockState(b).is(Blocks.CALCITE)
                            && ledger.tissue.assimilated(CAVITY_B)
                            && !ledger.tissue.damaged(CAVITY_B)
                            && grid.getBlockState(liner).is(Blocks.GLASS)
                            && grid.getBlockState(lamp).is(Blocks.REDSTONE_LAMP)
                            && !grid.isEmptyBlock(res)
                            && maxYaw > 10.0,
                            "Breach repair failed invariants yaw=" + maxYaw);
                    // Verify re-damage and second repair on the exact same cell B.
                    grid.removeBlock(b, false);
                    ledger.protect(CAVITY_B);
                    rig.growth.read(ledger.save(), rig);
                    phase = 5;
                    return false;
                }
                if (phase == 5) {
                    h.assertTrue(ledger.front(rig, CAVITY_B).reason() == WoundFront.Reason.READY,
                            "Re-damaged B was not repairable again");
                    Vec3 out = ctx.center(CAVITY_B).subtract(ctx.center(CAVITY_B.south())).normalize();
                    sourceB = BlockPos.containing(ctx.center(CAVITY_B).add(out.scale(6)));
                    world.setBlockAndUpdate(sourceB, Blocks.ANDESITE.defaultBlockState());
                    PlayerFixture.look(player, Vec3.atCenterOf(sourceB).add(out.scale(2)), Vec3.atCenterOf(sourceB));
                    intake.startRepair(ctx, sourceB, sourceB);
                    repairTicks = 0;
                    phase = 6;
                    return false;
                }
                repairTicks++;
                intake.tick(rig, world, grid);
                if (grid.isEmptyBlock(b)) {
                    h.assertTrue(repairTicks < 180, "Re-repair B timed out: " + intake.status());
                    return false;
                }
                rig.growth.read(ledger.save(), rig);
                h.assertTrue(grid.getBlockState(b).is(Blocks.ANDESITE)
                        && rig.growth.tissue.covered().contains(CAVITY_A)
                        && rig.growth.tissue.covered().contains(CAVITY_B)
                        && world.isEmptyBlock(sourceB)
                        && grid.getBlockState(liner).is(Blocks.GLASS)
                        && grid.getBlockState(lamp).is(Blocks.REDSTONE_LAMP)
                        && !grid.isEmptyBlock(res),
                        "Final conservation or shell state mismatch");
                LogUtils.getLogger().info(
                        "FLEX_LINING_FLIGHT yaw={} halfLined=repaired sealedSkipped=true chestSource=blocked ordinaryBlocked=true reload=ok breach=repaired redamage=repaired glassKept=true lampKept=true reservedKept=true",
                        maxYaw);
                return true;
            }
        }.run(850);
    }

    @GameTest(template = "joint", timeoutTicks = 700)
    public static void repairRespectsMidFlightGlassAndRefund(GameTestHelper h) {
        new StormIntakeTests.Test(h, 481) {
            int phase;
            BlockPos[] faceLiners = {
                    new BlockPos(26, 1, 1), new BlockPos(28, 1, 1),
                    new BlockPos(27, 2, 1), new BlockPos(27, 0, 1)
            };
            BlockPos repairSrc;

            @Override boolean step(VolumeAccess ctx, int f) {
                var b = origin.offset(WOUND_B);
                if (phase == 0) {
                    ledger.read(rig.growth.save(), rig);
                    // First prove 4-sided glass surround yields GLASS_FACE even when the wound itself is air.
                    grid.removeBlock(b, false);
                    ledger.protect(WOUND_B);
                    for (var fl : faceLiners) {
                        grid.setBlockAndUpdate(origin.offset(fl), Blocks.GLASS.defaultBlockState());
                        ledger.protect(fl);
                    }
                    rig.growth.read(ledger.save(), rig);
                    repairSrc = BlockPos.containing(ctx.center(WOUND_B).add(0, 2, -8));
                    world.setBlockAndUpdate(source, Blocks.AIR.defaultBlockState());
                    world.setBlockAndUpdate(repairSrc, Blocks.GRANITE.defaultBlockState());
                    PlayerFixture.look(player, Vec3.atCenterOf(repairSrc).add(0, -2, 0), Vec3.atCenterOf(repairSrc));
                    phase = 1;
                    return false;
                }
                if (phase == 1) {
                    h.assertTrue(ledger.front(rig, WOUND_B).reason() == WoundFront.Reason.GLASS_FACE,
                            "4-sided glass liner should yield GLASS_FACE, got " + ledger.front(rig, WOUND_B));
                    boolean blocked = false;
                    try {
                        intake.startRepair(ctx, repairSrc, repairSrc);
                    } catch (IllegalStateException expected) {
                        blocked = true;
                    }
                    h.assertTrue(blocked && world.getBlockState(repairSrc).is(Blocks.GRANITE),
                            "Repair launched into fully face-lined wound");
                    // Remove one face liner so B becomes READY, then launch granite into flight.
                    grid.removeBlock(origin.offset(faceLiners[0]), false);
                    grid.setBlockAndUpdate(origin.offset(faceLiners[0]), Blocks.STONE.defaultBlockState());
                    // Restore intact stone on faceLiners[0] only via tissue register check — simulate intact neighbor by removing glass on east instead.
                    grid.removeBlock(origin.offset(faceLiners[1]), false);
                    // Register east face as intact tissue isn't needed if we clear the glass on the intact arm side? Wait: faceLiners were damaged when glass was placed.
                    // Repair faceLiners[0] isn't needed: use WOUND_A as exposed wound and place glass INSIDE WOUND_A mid-flight!
                    grid.removeBlock(origin.offset(WOUND_A), false);
                    ledger.protect(WOUND_A);
                    rig.growth.read(ledger.save(), rig);
                    repairSrc = BlockPos.containing(ctx.center(WOUND_A).add(0, 2, -8));
                    world.setBlockAndUpdate(repairSrc, Blocks.GRANITE.defaultBlockState());
                    PlayerFixture.look(player, Vec3.atCenterOf(repairSrc).add(0, -2, 0), Vec3.atCenterOf(repairSrc));
                    phase = 2;
                    return false;
                }
                if (phase == 2) {
                    h.assertTrue(ledger.front(rig, WOUND_A).reason() == WoundFront.Reason.READY,
                            "Wound A not READY");
                    intake.startRepair(ctx, repairSrc, repairSrc);
                    h.assertTrue(world.isEmptyBlock(repairSrc), "Source not debited");
                    // Place glass directly into target wound A WHILE the granite is mid-flight!
                    grid.setBlockAndUpdate(origin.offset(WOUND_A), Blocks.GLASS.defaultBlockState());
                    ledger.protect(WOUND_A);
                    rig.growth.read(ledger.save(), rig);
                    phase = 3;
                    return false;
                }
                if (phase == 3) {
                    intake.tick(rig, world, grid);
                    // Intake should immediately pause on glass/path check, leaving material safely HELD.
                    if (intake.target() != null) return false;
                    h.assertTrue(grid.getBlockState(origin.offset(WOUND_A)).is(Blocks.GLASS)
                            && world.isEmptyBlock(repairSrc)
                            && ledger.save().getString("Stage").equals("HELD")
                            && ledger.save().getBoolean("ToRepair"),
                            "Mid-flight glass did not preserve HELD repair: " + ledger.save());
                    // Round-trip negative controls on GrowthLedger.read.
                    var heldTag = ledger.save();
                    var conflict = heldTag.copy();
                    conflict.putBoolean("ToStock", true);
                    expectReject(h, conflict, "ToStock+ToRepair accepted");
                    var badStage = heldTag.copy();
                    badStage.putString("Stage", "DONE");
                    expectReject(h, badStage, "ToRepair+DONE accepted");
                    // Recover must refuse while glass remains in place.
                    boolean recoverBlocked = false;
                    try {
                        ledger.recover(ctx);
                    } catch (IllegalStateException expected) {
                        recoverBlocked = true;
                    }
                    h.assertTrue(recoverBlocked && grid.getBlockState(origin.offset(WOUND_A)).is(Blocks.GLASS),
                            "Recover bypassed glass");
                    // Refund must restore exact granite block to repairSrc with zero loss.
                    ledger.refund(ctx);
                    h.assertTrue(world.getBlockState(repairSrc).is(Blocks.GRANITE)
                            && ledger.save().getString("Stage").equals("REFUNDED")
                            && !ledger.save().getBoolean("ToRepair"),
                            "Refund failed to restore granite cleanly");
                    LogUtils.getLogger().info(
                            "FLEX_LINING_MIDFLIGHT glassFace=blocked midFlightGlass=held recoverRefused=true negativeNbt=2 refund=ok");
                    return true;
                }
                return false;
            }
        }.run(650);
    }

    private static void expectReject(GameTestHelper h, CompoundTag tag, String message) {
        try {
            new GrowthLedger().read(tag);
            h.fail(message);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            // Expected rejection
        }
    }

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void assimilatedAndPlayerChestsSideBySide(GameTestHelper h) {
        new StormIntakeTests.Test(h, 482) {
            final BlockPos chestTarget = origin.offset(CHEST_SITE);
            final BlockPos playerPos = origin.offset(PLAYER_CHEST);
            final ItemStack loot = new ItemStack(Items.DIAMOND, 3);
            int phase;

            @Override boolean step(VolumeAccess ctx, int f) {
                if (phase == 0) {
                    ledger.read(rig.growth.save(), rig);
                    loot.set(DataComponents.CUSTOM_NAME, Component.literal("同化对照"));
                    world.setBlockAndUpdate(source, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH));
                    ((ChestBlockEntity) world.getBlockEntity(source)).setItem(4, loot.copy());
                    intake.start(ctx, source, source);
                    phase = 1;
                    return false;
                }
                if (phase == 1) {
                    intake.tick(rig, world, grid);
                    if (grid.isEmptyBlock(chestTarget)) {
                        h.assertTrue(f < 150, "Chest intake timed out");
                        return false;
                    }
                    rig.growth.read(ledger.save(), rig);
                    // Place an ordinary player chest right beside the assimilated chest.
                    grid.setBlockAndUpdate(playerPos, Blocks.CHEST.defaultBlockState()
                            .setValue(ChestBlock.FACING, Direction.NORTH)
                            .setValue(ChestBlock.TYPE, ChestType.SINGLE));
                    ((ChestBlockEntity) grid.getBlockEntity(playerPos)).setItem(0, new ItemStack(Items.EMERALD, 2));
                    ledger.protect(PLAYER_CHEST);
                    rig.growth.read(ledger.save(), rig);
                    phase = 2;
                    return false;
                }
                if (phase == 2) {
                    var cells = rig.projected().cells;
                    var surface = cells.surface();
                    h.assertTrue(cells.getBlockState(CHEST_SITE).is(Blocks.CHEST)
                            && surface.getBlockState(CHEST_SITE).is(ShellBlocks.STORM.get())
                            && cells.coated(CHEST_SITE)
                            && cells.getBlockState(PLAYER_CHEST).is(Blocks.CHEST)
                            && surface.getBlockState(PLAYER_CHEST).is(Blocks.CHEST)
                            && !cells.coated(PLAYER_CHEST),
                            "Surface shell mismatch between assimilated and player chest");
                    // Vetoed normal break must lose 0 items and keep both chests intact.
                    var veto = new TissueTests.Veto(chestTarget);
                    NeoForge.EVENT_BUS.register(veto);
                    var targetFace = ctx.center(CHEST_SITE).add(0, 0, -.5);
                    PlayerFixture.look(player, targetFace.add(0, 0, -2), targetFace);
                    var hit = Aim.pick(player, rig.projected());
                    h.assertTrue(hit != null && hit.pos().equals(CHEST_SITE),
                            "Ray pick missed assimilated chest: " + hit);
                    boolean vetoed;
                    try {
                        vetoed = !BlockEdits.destroy(ctx, hit, cells.getBlockState(CHEST_SITE));
                    } finally {
                        NeoForge.EVENT_BUS.unregister(veto);
                    }
                    var afterVeto = (ChestBlockEntity) grid.getBlockEntity(chestTarget);
                    h.assertTrue(vetoed && veto.calls == 1 && afterVeto != null
                            && ItemStack.matches(afterVeto.getItem(4), loot),
                            "Veto lost assimilated chest contents");
                    // Normal creative break (no Silk Touch) drops exactly 1 storm_block and destroys contents.
                    var before = new ArrayList<ItemEntity>(world.getEntitiesOfClass(ItemEntity.class,
                            new AABB(hit.world(), hit.world()).inflate(4)));
                    h.assertTrue(BlockEdits.destroy(ctx, hit, cells.getBlockState(CHEST_SITE)),
                            "Normal break of assimilated chest failed");
                    var drops = new ArrayList<ItemEntity>(world.getEntitiesOfClass(ItemEntity.class,
                            new AABB(hit.world(), hit.world()).inflate(4)));
                    drops.removeAll(before);
                    h.assertTrue(drops.size() == 1
                            && drops.getFirst().getItem().is(ShellBlocks.STORM.get().asItem())
                            && drops.getFirst().getItem().getCount() == 1
                            && grid.isEmptyBlock(chestTarget),
                            "Unexpected drops from normal assimilated harvest: " + drops);
                    drops.getFirst().discard();
                    // Ordinary player chest must remain untouched with its emerald contents.
                    var playerBox = (ChestBlockEntity) grid.getBlockEntity(playerPos);
                    h.assertTrue(playerBox != null && playerBox.getItem(0).is(Items.EMERALD)
                            && playerBox.getItem(0).getCount() == 2,
                            "Player chest was altered by assimilated harvest");
                    LogUtils.getLogger().info(
                            "FLEX_ASSIM_SIDE assimSurface=storm_block playerSurface=chest veto=preserved normalDrop=storm_block:1 contentsDestroyed=true playerChest=intact");
                    return true;
                }
                return false;
            }
        }.run(550);
    }
}
