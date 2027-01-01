package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Lightweight 4-bit visual terrain palette mapping for ring-flow flights. */
final class RingPalette {
    private RingPalette() {}

    /** Map a real BlockState to its lightweight 4-bit visual terrain palette index. */
    static int paletteFor(BlockState state) {
        if (state.is(Blocks.GRASS_BLOCK)) return FlowPath.PALETTE_GRASS;
        if (state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL)) return FlowPath.PALETTE_DIRT;
        if (state.is(Blocks.STONE)) return FlowPath.PALETTE_STONE;
        if (state.is(Blocks.COBBLESTONE)) return FlowPath.PALETTE_COBBLESTONE;
        if (state.is(Blocks.ANDESITE) || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE)) return FlowPath.PALETTE_ANDESITE;
        if (state.is(Blocks.DEEPSLATE) || state.is(Blocks.COBBLED_DEEPSLATE)) return FlowPath.PALETTE_DEEPSLATE;
        if (state.is(Blocks.OAK_LOG) || state.is(Blocks.SPRUCE_LOG) || state.is(Blocks.BIRCH_LOG)) return FlowPath.PALETTE_OAK_LOG;
        if (state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)) return FlowPath.PALETTE_SAND;
        if (state.is(Blocks.GRAVEL)) return FlowPath.PALETTE_GRAVEL;
        if (state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN)) return FlowPath.PALETTE_OBSIDIAN;
        return FlowPath.PALETTE_STORM;
    }
}
