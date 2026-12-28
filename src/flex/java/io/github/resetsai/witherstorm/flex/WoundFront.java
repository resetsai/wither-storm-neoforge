package io.github.resetsai.witherstorm.flex;

import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One local decision against one immutable material snapshot. The direction points from
 * target to source. A repaired cell can seed the next layer only after its damage is cleared.
 */
record WoundFront(Optional<Direction> source, Reason reason) {
    private static final Direction[] FACES = Direction.values();

    enum Reason {
        READY("有裸露的相邻组织面"),
        UNREGISTERED("不属于已登记组织"),
        INTACT("未登记损伤"),
        PROTECTED("目标已预留"),
        GLASS("普通玻璃覆盖伤口"),
        OCCUPIED("目标已有方块或流体"),
        DISCONNECTED("相邻组织未连到根部"),
        PROTECTED_FACE("相邻组织已预留"),
        GLASS_FACE("邻接面有普通玻璃，未找到其他修复来源"),
        NO_FACE("没有裸露的相邻组织面");

        private final String text;
        Reason(String text) { this.text = text; }
        String text() { return text; }
    }

    private static WoundFront blocked(Reason reason) {
        return new WoundFront(Optional.empty(),reason);
    }

    // Only use this overload when all potential sources are known to be rooted.
    static WoundFront inspect(CellGrid cells, BlockPos target, Predicate<BlockPos> isTissue,
            Predicate<BlockPos> isDamaged, Predicate<BlockPos> protectedCell) {
        return inspect(cells,target,isTissue,isDamaged,protectedCell,p -> true);
    }

    /**
     * isTissue means registered, in-volume tissue. A player cover, including the same kind
     * of stone, must remain marked damaged until a real repair commits. connected applies
     * only to the source, so a severed arm can regrow outward from its rooted half.
     */
    static WoundFront inspect(CellGrid cells, BlockPos target, Predicate<BlockPos> isTissue,
            Predicate<BlockPos> isDamaged, Predicate<BlockPos> protectedCell, Predicate<BlockPos> connected) {
        if (!isTissue.test(target)) return blocked(Reason.UNREGISTERED);
        if (!isDamaged.test(target)) return blocked(Reason.INTACT);
        if (protectedCell.test(target)) return blocked(Reason.PROTECTED);
        var gap = cells.getBlockState(target);
        if (gap.is(Blocks.GLASS)) return blocked(Reason.GLASS);
        if (!gap.isAir()) return blocked(Reason.OCCUPIED);

        // A covered face excludes only that side. Neither air nor glass can relay a source.
        Reason denied = Reason.NO_FACE;
        for (var face : FACES) {
            var next = target.relative(face);
            var state = cells.getBlockState(next);
            if (state.isAir() || !isTissue.test(next)) continue;
            if (state.is(Blocks.GLASS)) {
                if (denied == Reason.NO_FACE) denied = Reason.GLASS_FACE;
                continue;
            }
            if (isDamaged.test(next) || !material(state)) continue;
            if (protectedCell.test(next)) {
                if (denied != Reason.DISCONNECTED) denied = Reason.PROTECTED_FACE;
                continue;
            }
            if (connected.test(next)) return new WoundFront(Optional.of(face),Reason.READY);
            denied = Reason.DISCONNECTED;
        }
        return blocked(denied);
    }

    // Full construction blocks with specialised vanilla classes in the body and gallery.
    private static final Set<Block> SPECIAL = Set.of(Blocks.DEEPSLATE, Blocks.DEEPSLATE_TILES,
            Blocks.POLISHED_DEEPSLATE, Blocks.DEEPSLATE_BRICKS, Blocks.POLISHED_BLACKSTONE_BRICKS,
            Blocks.CHISELED_POLISHED_BLACKSTONE, Blocks.AMETHYST_BLOCK, Blocks.PURPUR_BLOCK,
            Blocks.SEA_LANTERN, Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN, Blocks.BLACKSTONE,
            Blocks.POLISHED_BASALT, Blocks.SMOOTH_BASALT, Blocks.PEARLESCENT_FROGLIGHT);

    private static boolean material(BlockState state) {
        var block = state.getBlock();
        return !state.hasBlockEntity() && !state.isSignalSource() && state.getFluidState().isEmpty()
                && (BlockEdits.ordinary(block) || SPECIAL.contains(block) || ShellBlocks.isShell(block));
    }
}
