package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ConnectivityTests {
    private static BlockPos beam(int x) { return new BlockPos(x, 0, 3); }

    // One cell wide. The short detour touches the severed halves only diagonally.
    private static Connectivity beamWith(Block joint, boolean bypass, boolean anchor) {
        return Connectivity.analyze(CellGrid.of(BlockPos.ZERO, new BlockPos(43, 0, 3), p -> {
            if (p.getZ() == 2 && Math.abs(p.getX() - 21) <= (bypass ? 1 : 0)) return Blocks.STONE.defaultBlockState();
            if (p.getZ() != 3 || (!anchor && p.getX() == 0)) return Blocks.AIR.defaultBlockState();
            return (p.getX() == 21 ? joint : Blocks.STONE).defaultBlockState();
        }), true);
    }

    @GameTest(template = "joint")
    public static void structuralPaths(GameTestHelper h) {
        var whole = beamWith(Blocks.STONE, false, true);
        h.assertTrue(whole.driveable() && whole.mass() == 45 && whole.components() == 1, "Invalid full beam");
        for (var material : new Block[]{Blocks.COBBLESTONE, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIRT})
            h.assertTrue(beamWith(material, false, true).controlled(beam(21)), "Unsupported growth material " + material);
        for (var material : new Block[]{Blocks.AIR, Blocks.HOPPER, Blocks.CHEST,
                Blocks.REDSTONE_BLOCK, Blocks.REDSTONE_LAMP, Blocks.LADDER, Blocks.REPEATER}) {
            var broken = beamWith(material, false, true);
            h.assertTrue(!broken.driveable() && !broken.controlled(beam(43)), "False load path through " + material);
            h.assertTrue(broken.supports() == 44 && broken.mass() == (material == Blocks.AIR ? 44 : 45),
                    "Structural and total mass were conflated");
            h.assertTrue(!broken.owner(beam(20)).equals(broken.owner(beam(22))), "Separated components merged");
            h.assertTrue(broken.rooted(beam(20)) && !broken.rooted(beam(22)), "Wrong rooted component");
            h.assertTrue(broken.components() == 3, "Diagonal contact transmitted load");
        }
        var bypass = beamWith(Blocks.CHEST, true, true);
        h.assertTrue(bypass.driveable() && bypass.controlled(beam(43)) && !bypass.controlled(beam(21)),
                "Failed to route around the non-structural chest");
        h.assertTrue(bypass.components() == 1 && bypass.mass() == 47 && bypass.rootMass() == 47,
                "Attachment mass lost or double-counted");
        h.assertTrue(bypass.sectionMass(0) == 15 && bypass.sectionMass(1) == 18 && bypass.sectionMass(2) == 14,
                "Incorrect section totals");
        var unanchored = beamWith(Blocks.STONE, false, false);
        h.assertTrue(!unanchored.driveable() && unanchored.rootMass() == 0 && !unanchored.joint(0),
                "A neighbouring block silently replaced a missing root");
        // A second root socket alone is sufficient. An isolated machine retains a unique owner and mass.
        var looseBox = new BlockPos(4, 0, 0);
        var single = Connectivity.analyze(CellGrid.of(BlockPos.ZERO, new BlockPos(11, 0, 2), p ->
                (p.getZ() == 2 ? Blocks.STONE : p.equals(looseBox) ? Blocks.CHEST : Blocks.AIR).defaultBlockState()), false);
        h.assertTrue(single.driveable() && single.components() == 2 && single.mass() == 13 && single.rootMass() == 12,
                "Missing alternative root socket or orphan machine");
        h.assertTrue(looseBox.equals(single.owner(looseBox)) && !single.controlled(looseBox), "Unattached machine lost");
        LogUtils.getLogger().info("FLEX_PATHS_OK full={} bypass={} missingRoot={} isolated={}",
                whole.status(), bypass.status(), unanchored.status(), single.status());
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 440)
    public static void severAndRepair(GameTestHelper h) {
        new RigFixture(h, 34) {
            final BlockPos chest = new BlockPos(10, 1, 4);
            final BlockPos baseChest = new BlockPos(8, 1, 4);
            int tick, intact;
            Vec3 stopped;
            UUID id;
            BlockPos detached;

            private ChestBlockEntity box(BlockPos local) {
                return (ChestBlockEntity) grid.getBlockEntity(origin.offset(local));
            }

            private void inventory() {
                h.assertTrue(box(baseChest).countItem(Items.DIAMOND) == 3 && box(chest).countItem(Items.DIAMOND) == 5,
                        "Root and detached inventories changed at " + tick);
                int diamonds = 0;
                for (var cell : rig.projected().cells.occupied()) {
                    if (cell.state().hasBlockEntity() && grid.getBlockEntity(origin.offset(cell.pos())) instanceof Container c)
                        diamonds += c.countItem(Items.DIAMOND);
                }
                h.assertTrue(diamonds == 8, "Unexpected extra inventory in logical grid");
                var display = BlockPos.containing(rig.projected().map.project(Vec3.atCenterOf(chest)));
                h.assertTrue(world.getBlockEntity(display) == null, "Duplicate inventory in display world");
            }

            private void gap(boolean solid) {
                var scene = rig.projected();
                Vec3 top = scene.map.project(9.5, 1, 3.5);
                var hit = scene.pick(top.add(0, .6, 0), top.add(0, -.6, 0));
                var feet = new AABB(top.x - .2, top.y, top.z - .2, top.x + .2, top.y + 1.8, top.z + .2);
                h.assertTrue(solid ? hit != null && hit.pos().equals(beam(9)) : hit == null, "Stale ray target");
                h.assertTrue((new SurfaceMotion(scene).support(feet, .02, .02) != null) == solid, "Stale support");
            }

            @Override boolean sample() {
                var links = rig.connectivity();
                var tip = rig.projected().map.project(11.5, .5, 3.5);
                if (++tick == 1) {
                    id = rig.id();
                    h.assertTrue(links.driveable(), "New workshop is not connected");
                    grid.setBlockAndUpdate(origin.offset(chest), Blocks.CHEST.defaultBlockState());
                    box(baseChest).setItem(0, new ItemStack(Items.DIAMOND, 3));
                    box(chest).setItem(0, new ItemStack(Items.DIAMOND, 5));
                    rig.setTarget("bend", 22);
                    return false;
                }
                inventory();
                if (tick == 16) {
                    intact = links.mass();
                    h.assertTrue(Math.abs(rig.pose().yaw()) > 1, "No motion before cut");
                    for (int z = 0; z < 6; z++) if (z != 3) grid.removeBlock(origin.offset(9, 0, z), false);
                } else if (tick == 17) {
                    h.assertTrue(links.driveable() && links.mass() == intact - 5, "Last bridge did not carry load");
                    gap(true);
                    grid.removeBlock(origin.offset(beam(9)), false);
                } else if (tick >= 18 && tick <= 28) {
                    h.assertTrue(!links.driveable() && !links.controlled(beam(11)) && links.components() == 2,
                            "Load or control crossed the gap");
                    h.assertTrue(links.rooted(baseChest) && !links.rooted(chest)
                            && links.owner(chest).equals(links.owner(beam(11))), "Wrong inventory owner after cut");
                    h.assertTrue(links.mass() == intact - 6 && links.rootMass() < links.mass(), "Severed mass mismatch");
                    gap(false);
                    if (tick == 18) {
                        stopped = tip;
                        detached = links.owner(chest);
                    }
                    h.assertTrue(detached.equals(links.owner(chest)), "Unchanged component changed owner on read");
                    h.assertTrue(!links.joint(0) && !links.joint(1) && !links.joint(2), "Severed drive still enabled");
                    h.assertTrue(tip.distanceTo(stopped) < 1e-5, "Detached part kept moving");
                    if (tick == 22) {
                        var saved = rig.save(new CompoundTag(), world.registryAccess());
                        rig.release();
                        h.assertTrue(!rig.ownsResources(), "Stale runtime retained");
                        rig = FlexRig.read(saved, world.registryAccess());
                        h.assertTrue(rig.id().equals(id) && rig.origin().equals(origin), "Ownership changed on read");
                    }
                    if (tick == 28) {
                        LogUtils.getLogger().info("FLEX_SEVER id={} {} inventory=3+5 drift={} restored=true",
                                id, links.status(), stopped.distanceTo(tip));
                        grid.setBlockAndUpdate(origin.offset(beam(9)), Blocks.STONE.defaultBlockState());
                    }
                } else if (tick == 29) {
                    gap(true);
                    h.assertTrue(tip.distanceTo(stopped) < .22, "Reconnection skipped the prior pose");
                    h.assertTrue(links.driveable() && links.components() == 1 && links.rootMass() == intact - 5,
                            "Single bridge did not restore drive");
                    rig.setTarget("bend", -12);
                } else if (tick == 80) {
                    h.assertTrue(rig.pose().yaw() < -6 && tip.distanceTo(stopped) > .5, "Motion did not resume");
                    LogUtils.getLogger().info("FLEX_REPAIR_OK id={} mass={}→{}→{} inventory=3+5 yaw={}",
                            id, intact, intact - 6, links.mass(), rig.pose().yaw());
                    return true;
                }
                return false;
            }
        }.run(420);
    }
}
