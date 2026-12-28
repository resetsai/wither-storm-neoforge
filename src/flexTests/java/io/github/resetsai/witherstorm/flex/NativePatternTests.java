package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WitherSkullBlock;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.state.pattern.BlockPattern;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Test the game's full rule directly. No item placement, summoning callbacks or joint bridge. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class NativePatternTests {
    // The public dispenser precheck only needs a base. Fail if the private full rule changes.
    private static BlockPattern fullRule() {
        try {
            var factory = WitherSkullBlock.class.getDeclaredMethod("getOrCreateWitherFull");
            factory.setAccessible(true);
            return (BlockPattern) factory.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Vanilla full pattern unavailable", e);
        }
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void nativePatternAcrossBends(GameTestHelper h) {
        new RigFixture(h, 59) {
            final BlockPattern rule = fullRule();
            final BlockPos[] tops = {new BlockPos(4, 3, 3), new BlockPos(8, 3, 3)};
            int tick, matches, misses;
            double firstYaw, previousYaw;

            void set(BlockPos p, Block block) {
                h.assertTrue(rig.contains(p) && grid.setBlockAndUpdate(origin.offset(p), block.defaultBlockState()),
                        "Failed fixture write at " + p);
            }

            void install() {
                h.assertTrue(grid.dimension() == Level.END && world.dimension() == Level.OVERWORLD,
                        "Unexpected test dimensions");
                h.assertTrue((origin.getX() + 4) % 16 == 0, "First seam must cross a chunk boundary");
                for (var top : tops) {
                    set(top.below(2), Blocks.SOUL_SAND);
                    for (int dx = -1; dx <= 1; dx++) {
                        set(top.east(dx).below(), Blocks.SOUL_SAND);
                        set(top.east(dx), Blocks.WITHER_SKELETON_SKULL);
                    }
                }
            }

            void defect(BlockPos top, int which, boolean restore) {
                switch (which) {
                    case 0 -> set(top.west(), restore ? Blocks.WITHER_SKELETON_SKULL : Blocks.AIR);
                    case 1 -> set(top, restore ? Blocks.WITHER_SKELETON_SKULL : Blocks.SKELETON_SKULL);
                    case 2 -> set(top.west().below(), restore ? Blocks.SOUL_SAND : Blocks.AIR);
                    case 3 -> set(top.west().below(2), restore ? Blocks.AIR : Blocks.STONE);
                    default -> throw new AssertionError(which);
                }
            }

            void verify(BlockPos top, boolean complete) {
                var middle = origin.offset(top);
                var match = rule.find(grid, middle);
                h.assertTrue((match != null) == complete, "Unexpected match at " + top + " tick=" + tick);
                var scene = rig.projected();
                var center = Vec3.atLowerCornerOf(top).add(.5, .25, .5);
                var projected = scene.map.project(center);
                var actual = BlockPos.containing(projected);
                h.assertTrue(world.isEmptyBlock(actual) && rule.find(world, actual) == null,
                        "Unexpected material copy in Overworld");
                if (match == null) {
                    misses++;
                    return;
                }
                matches++;
                h.assertTrue(match.getBlock(1, 0, 0).getPos().equals(middle)
                        && match.getBlock(1, 2, 0).getPos().equals(middle.below(2)), "Matched a different structure");
                for (int i = 0; i < 3; i++) {
                    var head = match.getBlock(i, 0, 0);
                    var local = head.getPos().subtract(origin);
                    h.assertTrue(head.getLevel() == grid && head.getEntity() instanceof SkullBlockEntity
                            && head.getState().is(Blocks.WITHER_SKELETON_SKULL)
                            && local.getY() == top.getY() && local.getZ() == top.getZ()
                            && Math.abs(local.getX() - top.getX()) == Math.abs(i - 1), "Wrong skull at " + local);
                    var p = Vec3.atLowerCornerOf(local).add(.5, .25, .5);
                    var hit = scene.pick(scene.map.project(p.add(0, 1, 0)), scene.map.project(p));
                    h.assertTrue(hit != null && hit.pos().equals(local), "Missed projected cell " + local);
                }
            }

            // Turning angle between successive steps on the projected three-cell row.
            double turn(BlockPos top) {
                var map = rig.projected().map;
                var mid = map.project(Vec3.atCenterOf(top));
                var a = mid.subtract(map.project(Vec3.atCenterOf(top.west()))).normalize();
                var b = map.project(Vec3.atCenterOf(top.east())).subtract(mid).normalize();
                return Math.toDegrees(Math.atan2(a.cross(b).length(), a.dot(b)));
            }

            @Override boolean sample() {
                tick++;
                h.assertTrue(rig.obstacle() == null && rig.projected().cells.current(grid, origin),
                        "Motion blocked or stale material snapshot");
                if (tick == 1) install();
                if (tick == 20) rig.setTarget("bend", 24);
                boolean moving = tick >= 26;
                int phase = tick - (moving ? 26 : 6);
                if (phase < 0 || phase > 12) return false;
                double yaw = rig.pose().yaw();
                if (phase == 0) firstYaw = yaw;
                else h.assertTrue(moving ? yaw > previousYaw : Math.abs(yaw - firstYaw) < .1, "Invalid motion " + yaw);
                previousYaw = yaw;
                // Every third sample both are intact. Damage just one lane while testing its neighbour.
                for (int i = 0; i < tops.length; i++) verify(tops[i], phase % 3 != i + 1);
                if (phase != 12) {
                    if (phase % 3 != 0) defect(tops[phase % 3 - 1], phase / 3, true);
                    if (phase % 3 != 2) defect(tops[phase % 3], phase / 3, false);
                    return false;
                }
                double a = turn(tops[0]), b = turn(tops[1]);
                h.assertTrue(moving ? yaw - firstYaw > 4 && Math.min(a, b) > .1 : Math.max(a, b) < .1,
                        "No verified local bend " + a + "/" + b);
                h.assertTrue(matches == 18 && misses == 8, "Incomplete pattern sequence");
                LogUtils.getLogger().info("NATIVE_PATTERN moving={} grid={} yawDelta={} turn4={} turn8={} "
                        + "matched={} rejected={} overworldMatches=0", moving, grid.dimension().location(),
                        yaw - firstYaw, a, b, matches, misses);
                if (moving) return true;
                var id = rig.id();
                var tag = rig.save(new CompoundTag(), world.registryAccess());
                rig.release();
                rig = FlexRig.read(tag, world.registryAccess());
                h.assertTrue(id.equals(rig.id()) && rig.origin().equals(origin), "Lost grid after restore");
                matches = misses = 0;
                return false;
            }
        }.run(380);
    }
}
