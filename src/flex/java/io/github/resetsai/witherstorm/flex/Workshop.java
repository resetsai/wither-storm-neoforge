package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;

/** Local construction bounds include empty build space. Only the initial build places a fixture. */
final class Workshop {
    static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("witherstorm", "workshop"));
    static final BlockPos ORIGIN = new BlockPos(12, 110, 0);
    static final BlockPos MIN = new BlockPos(-1, -2, 0);
    static final BlockPos MAX = new BlockPos(14, 8, 5);

    static final BlockPos ARM_MAX = new BlockPos(47, 8, 5);

    static BlockPos max(boolean arm) { return arm ? ARM_MAX : MAX; }

    static boolean contains(BlockPos p) { return contains(p, false); }

    static boolean contains(BlockPos p, boolean arm) {
        return p.getX() >= MIN.getX() && p.getX() <= max(arm).getX() && p.getY() >= MIN.getY()
                && p.getY() <= MAX.getY() && p.getZ() >= MIN.getZ() && p.getZ() <= MAX.getZ();
    }

    static void requireClear(ServerLevel world, BlockPos anchor, boolean arm) {
        var low = anchor.offset(-3, -5, -6);
        var high = anchor.offset(arm ? 51 : 18, 12, 15);
        var container = SubLevelContainer.getContainer(world);
        for (var p : BlockPos.betweenClosed(low, high)) {
            if (!world.isInWorldBounds(p) || !world.isLoaded(p) || !world.getWorldBorder().isWithinBounds(p)
                    || container.inBounds(p) || !world.isEmptyBlock(p))
                throw new IllegalStateException("需要已加载的空旷区域，受阻于 " + p.toShortString());
        }
        var volume = AABB.encapsulatingFullBlocks(low, high);
        if (!world.getEntities(null, volume).isEmpty()) throw new IllegalStateException("请先移开活动区域中的实体");
        for (var other : container.getAllSubLevels()) {
            var bounds = other.boundingBox();
            if (volume.intersects(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ()))
                throw new IllegalStateException("与其他移动结构重叠");
        }
    }

    static void install(ServerLevel grid, BlockPos origin) { install(grid,origin,false); }

    static void install(ServerLevel grid, BlockPos origin, boolean arm) {
        for (var p : BlockPos.betweenClosed(origin.offset(MIN), origin.offset(max(arm)))) {
            if (!grid.isInWorldBounds(p) || !grid.isEmptyBlock(p) || grid.getBlockEntity(p) != null)
                throw new IllegalStateException("逻辑区非空，停止装配 " + p.toShortString());
        }
        // Open gallery, an internal corridor two blocks wide and a ladder from deck to roof.
        for (int x = 0; x < 12; x++) for (int z = 0; z < 6; z++) {
            boolean rim = z == 0 || z == 5;
            boolean rib = x == 0 || x == 4 || x == 8 || x == 11;
            var floor = rim ? (rib ? Blocks.CRYING_OBSIDIAN : Blocks.POLISHED_BLACKSTONE_BRICKS)
                    : z == 2 || z == 3 ? Blocks.DEEPSLATE_TILES : Blocks.POLISHED_DEEPSLATE;
            grid.setBlockAndUpdate(origin.offset(x, 0, z), floor.defaultBlockState());
            if (rim && rib) grid.setBlockAndUpdate(origin.offset(x, -1, z), Blocks.AMETHYST_BLOCK.defaultBlockState());
            if (x == 0) for (int y = 1; y <= 5; y++) {
                var wall = (y == 4 && (z == 1 || z == 4)) ? Blocks.SEA_LANTERN : Blocks.POLISHED_BLACKSTONE_BRICKS;
                grid.setBlockAndUpdate(origin.offset(0, y, z), wall.defaultBlockState());
            }
            if (x <= 8 && !(x == 1 && (z == 2 || z == 3)))
                grid.setBlockAndUpdate(origin.offset(x, 6, z),
                        (rim ? Blocks.CHISELED_POLISHED_BLACKSTONE : Blocks.DEEPSLATE_TILES).defaultBlockState());
            if (rim && (x == 1 || x == 2 || x == 6 || x == 7 || x == 8)) for (int y = 1; y <= 5; y++) {
                if (y == 3 && x == 7) continue; // real window
                var wall = y == 5 ? Blocks.PURPUR_BLOCK : y == 4 && (x == 1 || x == 8)
                        ? Blocks.SEA_LANTERN : Blocks.DEEPSLATE_BRICKS;
                grid.setBlockAndUpdate(origin.offset(x, y, z), wall.defaultBlockState());
            }
        }
        for (int y = 1; y <= 6; y++) for (int z = 2; z <= 3; z++)
            grid.setBlockAndUpdate(origin.offset(1, y, z),
                    Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.EAST));
        grid.setBlockAndUpdate(origin.offset(3, 1, 1), Blocks.LEVER.defaultBlockState()
                .setValue(LeverBlock.FACE, AttachFace.FLOOR).setValue(LeverBlock.FACING, Direction.WEST));
        for (int x = 4; x <= 7; x++) grid.setBlockAndUpdate(origin.offset(x, 1, 1),
                Blocks.REPEATER.defaultBlockState().setValue(RepeaterBlock.FACING, Direction.WEST));
        grid.setBlockAndUpdate(origin.offset(8, 1, 1), Blocks.REDSTONE_LAMP.defaultBlockState());
        grid.setBlockAndUpdate(origin.offset(8, 1, 4), Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH));
        for (int x = 3; x <= 7; x++) grid.setBlockAndUpdate(origin.offset(x, 1, 4),
                Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        if (arm) Armature.build(grid,origin);
    }

    private Workshop() {}
}
