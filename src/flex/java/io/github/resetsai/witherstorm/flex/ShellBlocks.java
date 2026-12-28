package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Full, harvestable shell materials. Only the pulse node's texture animates. */
public final class ShellBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("witherstorm");
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("witherstorm");

    /** The visual shell of a captured block. The original state stays in its own grid cell. */
    public static final DeferredBlock<Block> STORM = material("storm_block", MapColor.COLOR_BLACK,
            SoundType.DEEPSLATE, 3.5f, 9, 0);
    public static final DeferredBlock<Block> PLATE = material("night_plate", MapColor.COLOR_BLACK,
            SoundType.DEEPSLATE, 3.5f, 7, 0);
    public static final DeferredBlock<Block> VEIN = material("crystal_vein", MapColor.TERRACOTTA_PURPLE,
            SoundType.CALCITE, 2.5f, 5, 6);
    public static final DeferredBlock<Block> NODE = material("pulse_node", MapColor.COLOR_PURPLE,
            SoundType.AMETHYST, 1.8f, 3, 14);

    private static DeferredBlock<Block> material(String name, MapColor map, SoundType sound,
                                                 float hardness, float resistance, int light) {
        var block = BLOCKS.registerSimpleBlock(name, BlockBehaviour.Properties.of().mapColor(map)
                .sound(sound).strength(hardness, resistance).requiresCorrectToolForDrops().lightLevel(s -> light));
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    public static boolean isShell(Block block) {
        return block == STORM.get() || block == PLATE.get() || block == VEIN.get() || block == NODE.get();
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
    }

    private ShellBlocks() {}
}
