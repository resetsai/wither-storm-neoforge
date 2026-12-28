package io.github.resetsai.witherstorm.flex;

import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Initial fixture only. Every scale, ridge and luminous inclusion is a real, removable block. */
final class Armature {
    private Armature() {}

    static void build(ServerLevel grid, BlockPos origin) {
        // A conflict even at the last tooth must be discovered before adding the first plate.
        plan((p, state) -> {
            var target = origin.offset(p);
            if (!grid.isInWorldBounds(target) || !grid.isEmptyBlock(target) || grid.getBlockEntity(target) != null)
                throw new IllegalStateException("长臂装配位置被占用 " + p.toShortString());
        });
        plan((p, state) -> {
            if (!grid.setBlockAndUpdate(origin.offset(p), state))
                throw new IllegalStateException("长臂方块未能写入 " + p.toShortString());
        });
    }

    private static void plan(BiConsumer<BlockPos, BlockState> emit) {
        // Longitudinal sections, z=0..5. X starts at -1 on the rear shell, then 12 columns
        // over and under the workshop, followed by four groups of eight towards the fork.
        slice(emit, 0,
                ". .......#.... ........ ........ ........ ........",
                ". ..B...#VK... ........ ........ ........ ........",
                ". .........#V# K.#..... ........ ........ ........",
                "K ...VO#...OVA #VO..... ........ ........ ........",
                "B ...V.....#VO .V#V..O. ........ ........ ........",
                "# .........O.. .#VAKOO. ..VOO... ........ ........",
                "# ..........#O ..#VV#.. .KO.VO.. ..#A..OO ........",
                ". .........#VK OV.V.#.. .###VO.. .VA#.OO# ........",
                ". ............ VO#..... .OV..O.. .OO..... ........",
                ". .B#......O#. K#...... .V.....O ........ ........",
                ". ..#......#O. ..O..... ........ ........ ........");
        slice(emit, 1,
                ". ............ O#...... ........ ........ ........",
                ". ...K#..KV.OO #OOO.... ........ ........ ........",
                "B .........#K# #VV#O#.. ........ ........ ........",
                "# ...........# OVV#VO#. ......O. ........ ........",
                "V ..........VV O..##V#V #....OO. ........ ........",
                "O ............ O..KVVOO V#.AOV#. ........ .......O",
                ". ...........# K.#VOOV# OV#VAOOO O.OO#VVO V....V#O",
                ". ............ #OV#.##V OOO.OOVO O##V##O# OV.#OVOO",
                ". ............ OKK##OOO OO#VOOOV OOVOO#VO OOOVOOKO",
                ". .B....KK#O.# ..#V#... #APVO..# O....... .O..#O..",
                ". .......#.... #.V....# OOV..... ........ ........");
        slice(emit, 2,
                ". ......OV.... ..O..... ........ ........ ........",
                ". .....KKO..O# OVO#O... ........ ........ ........",
                ". .........K#V ##V##... ........ ........ ........",
                ". ............ OOAK.... .......O ........ ........",
                ". ............ .O...... ......VO ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ #O#-VKOO OVO##OVO VV#OOO#O OVV#OOVO",
                "# K#--..K#VOO# #V..K#OO #O-..OVO O#OOV..O #VO#VOO.",
                ". .K.........# O.....## V.....OV #......O ...OO...");
        slice(emit, 3,
                ". ............ .O...... ........ ........ ........",
                ". ......O#..OA VOOOO... ........ ........ ........",
                ". .........#OV K#OO.... ........ ........ ........",
                ". ............ VO...... .......O ........ ........",
                ". ............ ........ ......AV ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ ........ ........ ........ ........",
                ". ............ K--##O#K OOO#OVOO #V##OOOV OVOA#VOO",
                "# #---##BO#K## K##O..#O #O...#VO O#OO..## OOOVOO#.",
                ". ...........O #K.....O O....K#O O....... ........");
        slice(emit, 4,
                ". .......O.... ........ ........ ........ ........",
                ". ...K..O#V..V #K....VO O....... ........ ........",
                "# .........OVO #VO..OO# ........ .OO..... ........",
                "B ............ ##VVKV#. .......O O#...... ........",
                "# ...........V ##VVPVO. .....#VO O#OO.... ........",
                "O ...........O #OVAO..# ...VOVO# ..VOO..O O...VOV.",
                ". ...........# OV#....V #.VOV#OA ..VOOVO. OO.VOVOO",
                ". ...........B #O.##.VO ###OOO.# OOO..#VO V#OOOVAO",
                ". ............ O#OOVOVO K#VOO#OO OOVO#OO# OOOVOO#O",
                ". .#....B#OB#. .OO..... .O..O..O VO#....# O##...O.",
                ". ......##O.#. ........ ........ #OVO.... ........");
        slice(emit, 5,
                ". ......KO.... ........ ........ ........ ........",
                ". .....#VO##.. ......OO ........ ........ ........",
                ". .........K#K #O...OO. ........ ........ ........",
                "# ....#V...OO# #K#.OV.. ........ ........ ........",
                "K .....O...O#V .#OO.... ......OO ........ ........",
                "V ...........# ..VOOK.. .....VA# ........ ........",
                "O ............ ..AVO..K ..#VO#O. ..#.O... ........",
                "# ...........V .#VO..## .#VAK... #.OV.... ..#.....",
                ". ............ #OO....O O#V.#... OVO..... ........",
                ". .KO..#...#V. ##...... .O#..... #OO..... ........",
                ". ..K.......O. .K...... ........ ........ ........");
    }

    private static void slice(BiConsumer<BlockPos, BlockState> emit, int z, String... rows) {
        if (rows.length != 11) throw new IllegalStateException("长臂截面高度必须为 11");
        int y = 8;
        for (var row : rows) {
            int x = -1;
            for (int i = 0; i < row.length(); i++) {
                char material = row.charAt(i);
                if (material == ' ') continue;
                if (material != '.') emit.accept(new BlockPos(x, y, z), material(material));
                x++;
            }
            if (x != 44) throw new IllegalStateException("长臂截面宽度必须为 45");
            y--;
        }
    }

    private static BlockState material(char symbol) {
        return switch (symbol) {
            case 'B' -> Blocks.GRAY_TERRACOTTA.defaultBlockState();
            case '#' -> Blocks.BLACKSTONE.defaultBlockState();
            case 'K' -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case 'O' -> ShellBlocks.PLATE.get().defaultBlockState();
            case '-' -> Blocks.POLISHED_BASALT.defaultBlockState()
                    .setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
            case 'V' -> ShellBlocks.VEIN.get().defaultBlockState();
            case 'A' -> Blocks.AMETHYST_BLOCK.defaultBlockState();
            case 'P' -> ShellBlocks.NODE.get().defaultBlockState();
            default -> throw new IllegalArgumentException("未知的长臂材料 " + symbol);
        };
    }
}
