package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class GripTests {
    private static final BlockPos LO = BlockPos.ZERO, HI = new BlockPos(47, 4, 5);

    private static CellGrid channel(int cut) {
        return CellGrid.of(LO, HI, p -> {
            boolean floor = p.getY() == 0 && p.getX() <= 43 && p.getZ() == 2 && p.getX() != cut;
            boolean tooth = p.getX() == 42 && p.getZ() == 1 && p.getY() < 2 && !(cut == 44 && p.getY() == 1);
            return (floor || tooth ? Blocks.BLACKSTONE : Blocks.AIR).defaultBlockState();
        });
    }

    private static ProjectedGrid scene(CellGrid cells, Vec3 start, double degrees) {
        var q = new Quaterniond().rotationZ(Math.toRadians(degrees)).rotateY(Math.toRadians(.4 * degrees));
        var pose = new PoseSample(start, new Quaterniond(), new Quaterniond().slerp(q, .5), q, 1);
        return new ProjectedGrid(cells, Lattice.accept(null, new Lattice(pose, 44, .5, 3, LO, HI)));
    }

    @GameTest(template = "joint", timeoutTicks = 120)
    public static void gripContacts(GameTestHelper h) {
        var world = h.getLevel();
        // The tooth moves north. At a random chunk edge the next chunk may not tick entities.
        var base = h.absolutePos(BlockPos.ZERO);
        var site = Vec3.atBottomCenterOf(new ChunkPos(base).getMiddleBlockPosition(base.getY()+30));
        var start = site.add(-42.5, -.5, .875);
        var intact = channel(-1);
        var frame = scene(intact, start, 0);
        var links = Connectivity.analyze(intact, true);
        var grip = new Grip();
        var item = new ItemEntity(world, site.x, site.y, site.z, new ItemStack(Items.DIAMOND, 3), 0, 0, 0);
        h.assertTrue(world.addFreshEntity(item), "missing item");
        try {
            for (var delta : new Vec3[]{new Vec3(0, 0, .02), new Vec3(0, .02, 0), new Vec3(0, -.02, 0)}) {
                item.setPos(site.add(delta));
                h.assertTrue(!grip.take(world, frame, links), "grabbed with only one contact or through solid");
            }
            item.setPos(site);
            item.setDeltaMovement(.6, 0, 0);
            h.assertTrue(!grip.take(world, frame, links), "stopped fast projectile");
            item.setDeltaMovement(Vec3.ZERO);
            h.assertTrue(grip.take(world, frame, links), "missing double contact");
            var before = site;
            double peak = 0;
            for (int step = 1; step <= 40; step++) {
                before = item.position();
                grip.follow(world, scene(intact, start, step * .2), links);
                h.assertTrue(grip.holding(), "lost inclined grip at " + step + " " + grip.status());
                peak = Math.max(peak, grip.load());
            }
            Vec3 terminal = item.position().subtract(before);
            double lift = item.getY() - site.y;
            grip.release();
            h.assertTrue(!grip.holding() && lift > 2 && terminal.y > .025 && terminal.z < -.01
                    && item.getDeltaMovement().distanceTo(terminal) < 1e-7, "lost actual release velocity");
            for (int cut : new int[]{20, 42, 44, -1}) {
                item.setPos(site);
                item.setDeltaMovement(Vec3.ZERO);
                h.assertTrue(grip.take(world, frame, links), "failed reacquisition");
                var changed = channel(cut);
                grip.follow(world, scene(changed, start, cut < 0 ? 2 : 0), Connectivity.analyze(changed, true));
                h.assertTrue(!grip.holding() && item.position().distanceTo(site) < 1e-6,
                        "held through severance, damage or excessive speed, cut=" + cut);
            }
            h.assertTrue(grip.take(world, frame, links), "failed acceleration setup");
            grip.follow(world, scene(intact, start.add(.18, 0, 0), 0), links);
            h.assertTrue(grip.holding(), "valid short movement rejected");
            grip.follow(world, frame, links);
            h.assertTrue(!grip.holding(), "excessive reversal impulse permitted");
            var wall = BlockPos.containing(site).above();
            h.assertTrue(world.isEmptyBlock(wall), "unexpected fixture obstruction");
            try {
                item.setPos(site.add(0, .7, 0));
                var raised = scene(intact, start.add(0, .7, 0), 0);
                h.assertTrue(grip.take(world, raised, links), "failed obstacle setup");
                world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                grip.follow(world, scene(intact, start.add(0, .8, 0), 0), links);
                h.assertTrue(!grip.holding() && Math.abs(item.getY() - site.y - .7) < 1e-6,
                        "held item moved into terrain");
            } finally {
                world.removeBlock(wall, false);
            }
            item.setPos(site);
            h.assertTrue(item.getItem().getCount() == 3 && !item.isNoGravity() && grip.take(world, frame, links),
                    "item count, gravity or identity changed");
            var player = PlayerFixture.make(world, "GripPickup");
            player.setPos(item.position());
            item.playerTouch(player);
            grip.follow(world, frame, links);
            h.assertTrue(!grip.holding() && item.isRemoved() && player.getInventory().countItem(Items.DIAMOND) == 3,
                    "pickup failed, duplicated items or retained constraint");
            LogUtils.getLogger().info("FLEX_GRIP_TEST lift={} terminal={} peakLoad={} doubleContact=true count=3", lift, terminal, peak);
        } finally {
            grip.clear();
            item.discard();
        }
        h.succeed();
    }
}
