package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class FlexLightingTests {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState();
    private static final BlockPos END = new BlockPos(4, 1, 0);

    private static CellGrid tunnel(boolean powered, BlockState gate, BlockState skylight) {
        return CellGrid.of(new BlockPos(-4, 0, -1), new BlockPos(4, 2, 1), p -> {
            if (p.getZ() != 0) return STONE;
            if (p.getX() == 3 && p.getY() == 2) return skylight;
            if (p.getY() != 1 || Math.abs(p.getX()) == 4) return STONE;
            return switch (p.getX()) {
                case -3 -> Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, powered);
                case -1 -> gate;
                default -> AIR;
            };
        });
    }

    private static FlexLighting.Sample end(FlexLighting lighting) {
        return lighting.sample(END, Direction.WEST, new Vec3(4, 1.5, .5));
    }

    @GameTest(template = "joint")
    public static void tunnelLight(GameTestHelper h) {
        var tunnel = tunnel(true, AIR, STONE);
        var lit = new FlexLighting(tunnel);
        var source = lit.sample(new BlockPos(-3, 1, 0), Direction.EAST, new Vec3(-2, 1.5, .5));
        var near = lit.sample(new BlockPos(-2, 0, 0), Direction.UP, new Vec3(-1.5, 1, .5));
        h.assertTrue(source.block() == 15 && source.ao() == 1 && near.block() == 14, "unlit lamp or adjacent surface");
        var far = end(lit);
        h.assertTrue(far.block() == 9 && far.sky() == 0, "indoor falloff " + far);
        var shut = end(new FlexLighting(tunnel(true, STONE, STONE)));
        var glass = end(new FlexLighting(tunnel(true, Blocks.GLASS.defaultBlockState(), STONE)));
        var off = end(new FlexLighting(tunnel(false, AIR, STONE)));
        h.assertTrue(shut.block() == 0 && glass.block() == 9 && off.block() == 0 && far.equals(end(lit)),
                "gate, power or snapshot isolation failed " + shut + glass + off);
        var sun = end(new FlexLighting(tunnel(false, AIR, AIR)));
        var slab = end(new FlexLighting(tunnel(false, AIR, Blocks.STONE_SLAB.defaultBlockState())));
        h.assertTrue(sun.sky() == 15 && sun.block() == 0 && slab.sky() == 0, "skylight shape " + sun + slab);
        h.assertTrue(off.sky() == 0 && shut.sky() == 0 && glass.sky() == 0, "external sky leaked into tunnel");
        int samples = 0;
        for (var cell : tunnel.occupied()) for (var face : cell.outline()) {
            var triangle = face.triangle();
            for (var vertex : new Vec3[]{triangle.a(), triangle.b(), triangle.c(), triangle.center()}) {
                var s = lit.sample(cell.pos(), face.normal(), vertex);
                h.assertTrue(s.block() >= 0 && s.block() <= 15 && s.sky() >= 0 && s.sky() <= 15
                        && s.ao() >= 0 && s.ao() <= 1, "invalid corner " + s);
                samples++;
            }
        }
        LogUtils.getLogger().info("FLEX_LIGHT source={} adjacent={} far={} wall={} glass={} sky={} slab={} samples={}",
                source.block(), near.block(), far.block(), shut.block(), glass.block(), sun.sky(), slab.sky(), samples);
        h.succeed();
    }

    private static FlexLighting.Sample diagonal(boolean open) {
        var cells = CellGrid.of(new BlockPos(-1, 0, -1), new BlockPos(2, 2, 2), p -> {
            if (p.getY() != 1) return STONE;
            if (p.getX() == 1 && p.getZ() == 1) return Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState();
            if (p.getZ() == 0 && (p.getX() == 0 || open && p.getX() == 1)) return AIR;
            return STONE;
        });
        return new FlexLighting(cells).sample(BlockPos.ZERO, Direction.UP, new Vec3(1, 1, 1));
    }

    @GameTest(template = "joint")
    public static void ambientCorners(GameTestHelper h) {
        var cells = CellGrid.of(BlockPos.ZERO, new BlockPos(1, 1, 1), p -> {
            if (p.equals(BlockPos.ZERO)) return STONE;
            return p.getY() == 1 && p.getX() + p.getZ() == 1 ? STONE : AIR;
        });
        var lighting = new FlexLighting(cells);
        var clear = lighting.sample(BlockPos.ZERO, Direction.UP, new Vec3(0, 1, 0));
        var dark = lighting.sample(BlockPos.ZERO, Direction.UP, new Vec3(1, 1, 1));
        var middle = lighting.sample(BlockPos.ZERO, Direction.UP, new Vec3(.5, 1, .5));
        h.assertTrue(clear.ao() == 1 && Math.abs(dark.ao() - .4) < 1e-6 && Math.abs(middle.ao() - .75) < 1e-6,
                "corner interpolation failed " + clear + dark + middle);
        h.assertTrue(dark.shade(0xFFA06432) == 0xFF402814 && clear.shade(0xFFA06432) == 0xFFA06432,
                "AO corrupted tint");
        var closed = diagonal(false);
        var open = diagonal(true);
        h.assertTrue(closed.block() == 0 && open.block() == 13 && open.sky() == 0, "diagonal leak " + closed + open);
        LogUtils.getLogger().info("FLEX_LIGHT_AO clear={} corner={} middle={} diagonal={}/{}",
                clear.ao(), dark.ao(), middle.ao(), closed.block(), open.block());
        h.succeed();
    }
}
