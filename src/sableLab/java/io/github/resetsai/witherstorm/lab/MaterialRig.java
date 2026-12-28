package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.github.resetsai.witherstorm.TendrilEntity;
import io.github.resetsai.witherstorm.TendrilMesh;
import io.github.resetsai.witherstorm.WitherStorm;
import java.util.ArrayList;
import java.util.BitSet;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

/** Test fixture. Each material cell owns one real stone position in a Sable plot.
 * Axial growth first extends the final body. Existing addresses never change. */
final class MaterialRig {
    private final GameTestHelper helper;
    final TendrilEntity model;
    private final BitSet live = new BitSet();
    private double massPerCell;
    private int initialCount;

    MaterialRig(GameTestHelper h, BlockPos root) {
        helper = h;
        model = new TendrilEntity(WitherStorm.TENDRIL.get(), h.getLevel());
        model.setPos(root.getX(), root.getY(), root.getZ());
        h.assertTrue(h.getLevel().addFreshEntity(model), "No material controller");
    }

    private static BlockPos address(BlockPos origin, int body, int cell) {
        // Spine along +X. Local U is +Y and local V is -Z.
        return origin.offset(cell / 25 - 3 * body, cell % 5 - 2, 2 - cell / 5 % 5);
    }

    ArrayList<BlockPos> seed(BlockPos origin, int body) {
        var cells = new ArrayList<BlockPos>();
        var shape = model.mesh(0);
        for (int cell = body * 75; cell < (body + 1) * 75; cell++) {
            if (shape.occupied(cell)) {
                cells.add(address(origin, body, cell));
                live.set(cell);
            }
        }
        initialCount = live.cardinality();
        return cells;
    }

    private BlockPos plot(ServerSubLevel[] bodies, int cell) {
        int body = Math.min(cell / 75, bodies.length - 1);
        return address(bodies[body].getPlot().getCenterBlock(), body, cell);
    }

    private void update(ServerSubLevel[] bodies) {
        var level = helper.getLevel();
        var shape = model.mesh(0);
        for (int cell = 0; cell < model.length() * 25; cell++) {
            boolean desired = shape.occupied(cell);
            if (desired == live.get(cell)) continue;
            var target = plot(bodies, cell);
            helper.assertTrue(desired ? level.isEmptyBlock(target) : level.getBlockState(target).is(Blocks.STONE),
                    "Unexpected material at " + cell);
            helper.assertTrue(level.setBlockAndUpdate(target, (desired ? Blocks.STONE : Blocks.AIR).defaultBlockState()),
                    "Could not update cell " + cell);
            live.set(cell, desired);
        }
    }

    private void verify(ServerSubLevel[] bodies, int tick) {
        var level = helper.getLevel();
        double total = 0;
        for (var body : bodies) total += body.getMassTracker().getMass();
        if (tick == 30) massPerCell = total / initialCount;
        int count = live.cardinality();
        helper.assertTrue(massPerCell > 0 && Math.abs(total / massPerCell - count) < 0.01,
                "Unexpected physical mass at " + tick + ": " + total + " vs " + massPerCell * count);
        var skin = model.mesh(0);
        for (int cell = 0; cell < model.length() * 25; cell++) {
            var state = level.getBlockState(plot(bodies, cell));
            helper.assertTrue(skin.occupied(cell) ? state.is(Blocks.STONE) : state.isAir(),
                    "Material mismatch at " + cell);
        }
        if (tick == 48) helper.assertTrue(count == initialCount - 20, "Missing tunnel");
        if (tick == 85) {
            helper.assertTrue(count > initialCount && model.length() == 21, "Missing extension");
            helper.assertTrue(!live.get(247) && !live.get(251), "Growth filled the wound");
        }
        if (tick == 155) helper.assertTrue(live.get(247) && live.get(251), "Physical repair failed");
        LogUtils.getLogger().info("MATERIAL tick={} length={} blocks={} mass={}", tick, model.length(), count, total);
    }

    void animate(ServerSubLevel[] bodies) {
        helper.runAfterDelay(43, () -> {
            for (int y = 9; y <= 10; y++) for (int z = 0; z < 5; z++) for (int x = 1; x <= 2; x++)
                helper.assertTrue(model.cut(y * 25 + z * 5 + x), "Cut failed");
            update(bodies);
        });
        helper.runAfterDelay(50, () -> model.grow(3));
        for (int i = 51; i <= 70; i++) helper.runAfterDelay(i, () -> update(bodies));
        helper.runAfterDelay(140, () -> {
            model.heal();
            update(bodies);
        });
        for (int tick : new int[]{30, 48, 85, 155}) helper.runAfterDelay(tick, () -> verify(bodies, tick));
    }
}
