package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class DeckItemTests {
    @GameTest(template = "joint", timeoutTicks = 440)
    public static void fallThroughCut(GameTestHelper h) {
        new RigFixture(h, 48) {
            @Override boolean sample() {
                var top = rig.projected().map.project(10.5, 1, 3.5);
                var item = new ItemEntity(world, top.x, top.y + 12, top.z, new ItemStack(Items.COPPER_INGOT, 7), 0, 0, 0);
                // RigFixture runs in a dedicated GameTest world without a custom workshop dimension.
                // Expose its rig to EntityMovement only for these synchronous vanilla physics steps.
                h.assertTrue(FlexRig.find(world) == null, "unexpected registered test structure");
                h.assertTrue(world.addFreshEntity(item), "missing test drop");
                try {
                    world.getDataStorage().set("witherstorm_flex", rig);
                    h.assertTrue(FlexRig.find(world) == rig, "test rig missing from movement hook");
                    int steps = 0;
                    while (!item.onGround() && steps < 40) {
                        item.tick();
                        steps++;
                    }
                    h.assertTrue(item.onGround() && item.position().distanceTo(top) < .001, "fell through deck " + item.position());
                    double landed = item.getY();
                    grid.removeBlock(origin.offset(10, 0, 3), false);
                    rig.tick(world, grid);
                    h.assertTrue(!item.onGround(), "missing plate still supporting drop");
                    for (int i = 0; i < 9; i++) item.tick();
                    h.assertTrue(item.getY() < landed - 1 && world.getEntity(item.getUUID()) == item
                            && item.getItem().getCount() == 7, "lost drop or blocked by hole");
                    LogUtils.getLogger().info("FLEX_DECK_FALL height=12 steps={} gapFall={} count=7", steps, landed - item.getY());
                } finally {
                    world.getDataStorage().set("witherstorm_flex", null);
                    item.discard();
                }
                return true;
            }
        }.run(420);
    }

    private static ProjectedGrid scene(CellGrid cells, Vec3 point) {
        var q = new Quaterniond();
        var pose = new PoseSample(point.add(-42.5, -.5, .875), q, q, q, 1);
        return new ProjectedGrid(cells, Lattice.workshop(pose, true));
    }

    @GameTest(template = "joint", timeoutTicks = 120)
    public static void freeAndReleased(GameTestHelper h) {
        var world = h.getLevel();
        var site = Vec3.atBottomCenterOf(h.absolutePos(BlockPos.ZERO)).add(0, 30, 0);
        var wall = BlockPos.containing(site).east();
        var cells = CellGrid.of(Workshop.MIN, Workshop.ARM_MAX, p -> {
            boolean floor = p.getY() == 0 && p.getX() >= 0 && p.getX() <= 43 && p.getZ() == 2;
            boolean tooth = p.getX() == 42 && p.getZ() == 1 && (p.getY() == 0 || p.getY() == 1);
            return (floor || tooth ? Blocks.BLACKSTONE : Blocks.AIR).defaultBlockState();
        });
        var links = Connectivity.analyze(cells, true);
        var grip = new Grip();
        var first = scene(cells, site);
        var item = new ItemEntity(world, site.x, site.y + .09, site.z, new ItemStack(Items.GOLD_INGOT, 4), 0, -.2, 0);
        h.assertTrue(world.isEmptyBlock(wall), "unexpected fixture obstruction");
        h.assertTrue(world.addFreshEntity(item), "missing item");
        try {
            var up = site.add(0, .16, 0);
            var raised = scene(cells, up);
            DeckItems.move(world, first, raised, grip);
            h.assertTrue(item.onGround() && item.position().distanceTo(up) < 1e-6 && item.getDeltaMovement().y == 0,
                    "rising surface crossed the falling item");
            try {
                world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                var last = raised;
                for (int i = 1; i <= 6; i++) {
                    var now = scene(cells, up.add(.08 * i, 0, 0));
                    DeckItems.move(world, last, now, grip);
                    if (i <= 4) h.assertTrue(Math.abs(item.getX() - up.x - .08 * i) < 1e-6, "stationary free item");
                    h.assertTrue(world.noCollision(item, item.getBoundingBox().deflate(1e-6)), "crossed terrain");
                    last = now;
                }
                h.assertTrue(Math.abs(item.getBoundingBox().maxX - wall.getX()) < 1e-6, "failed to slide against wall");
            } finally {
                world.removeBlock(wall, false);
            }
            item.setPos(site);
            h.assertTrue(grip.take(world, first, links), "missing fork contact");
            var throwStep = new Vec3(.10, .12, 0);
            var moved = scene(cells, site.add(throwStep));
            DeckItems.move(world, first, moved, grip);
            h.assertTrue(item.position().distanceTo(site) < 1e-6, "carried a gripped object twice");
            grip.follow(world, moved, links);
            grip.release();
            h.assertTrue(!item.onGround() && item.getDeltaMovement().distanceTo(throwStep) < 1e-6, "release velocity lost");
            var before = item.position();
            item.tick();
            DeckItems.move(world, moved, scene(cells, site.add(throwStep).add(.10, 0, 0)), grip);
            var actual = item.position().subtract(before);
            h.assertTrue(actual.distanceTo(throwStep.add(0, -item.getGravity(), 0)) < 1e-6
                    && item.getItem().getCount() == 4 && world.getEntity(item.getUUID()) == item,
                    "overrode or doubled free flight " + actual);
            LogUtils.getLogger().info("FLEX_DECK_FREE lift=.16 wall=.375 release={} step={} count=4", throwStep, actual);
        } finally {
            grip.clear();
            item.discard();
        }
        h.succeed();
    }
}
