package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Read-only, reconstructible render and query cache. No inventories or mutable level objects. */
final class CellGrid implements BlockGetter {
    record Face(Direction normal, Facet triangle) {}
    record Cell(BlockPos pos, BlockState state, List<Face> outline, List<Face> collision, List<AABB> solids) {}

    private final BlockPos min, max;
    private final int width, height;
    private final BlockState[] states;
    private final List<Cell> occupied;

    private CellGrid(BlockPos min, BlockPos max, BlockState[] states) {
        this.min = min;
        this.max = max;
        this.width = max.getX()-min.getX()+1;
        this.height = max.getY()-min.getY()+1;
        this.states = states;
        if (states.length != width * height * (max.getZ()-min.getZ()+1)) throw new IllegalArgumentException("Invalid volume");
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < states.length; i++) {
            var state = states[i];
            if (state.isAir()) continue;
            var p = position(i);
            var shape = state.getShape(this,p);
            var solid = state.getCollisionShape(this,p);
            var faces = faces(p,shape);
            cells.add(new Cell(p, state, faces, shape == solid ? faces : faces(p,solid),
                    solid.toAabbs().stream().map(a -> a.move(p)).toList()));
        }
        occupied = List.copyOf(cells);
    }

    private static List<Face> faces(BlockPos p, VoxelShape shape) {
        var list = new ArrayList<Face>();
        for (var box : shape.toAabbs()) {
            var bounds = box.move(p);
            for (var normal : Direction.values())
                for (var triangle : Facet.box(bounds,normal)) list.add(new Face(normal,triangle));
        }
        return List.copyOf(list);
    }

    static CellGrid of(BlockPos min, BlockPos max, Function<BlockPos, BlockState> read) {
        var entries = new ArrayList<BlockState>();
        for (var p : BlockPos.betweenClosed(min,max)) entries.add(read.apply(p));
        return new CellGrid(min,max,entries.toArray(BlockState[]::new));
    }

    static final int SIZE = (Workshop.MAX.getX()-Workshop.MIN.getX()+1)
            * (Workshop.MAX.getY()-Workshop.MIN.getY()+1) * (Workshop.MAX.getZ()-Workshop.MIN.getZ()+1);

    static int size(boolean arm) {
        return arm ? (Workshop.ARM_MAX.getX()-Workshop.MIN.getX()+1)
                * (Workshop.MAX.getY()-Workshop.MIN.getY()+1) * (Workshop.MAX.getZ()-Workshop.MIN.getZ()+1) : SIZE;
    }

    static CellGrid workshop(BlockState[] states, boolean arm) {
        return new CellGrid(Workshop.MIN,Workshop.max(arm),states.clone());
    }

    /** Bounded scan for the small prototype. Reuse an unchanged snapshot across poses. */
    static CellGrid capture(ServerLevel level, BlockPos origin, CellGrid last, boolean arm) {
        BlockState[] next = last == null ? new BlockState[size(arm)] : null;
        int index = 0;
        for (var p : BlockPos.betweenClosed(origin.offset(Workshop.MIN), origin.offset(Workshop.max(arm)))) {
            var state = level.getBlockState(p);
            if (next == null && last.states[index] != state) next = last.states.clone();
            if (next != null) next[index] = state;
            index++;
        }
        return next == null ? last : new CellGrid(Workshop.MIN, Workshop.max(arm), next);
    }

    boolean current(ServerLevel level, BlockPos origin) {
        int index = 0;
        for (var p : BlockPos.betweenClosed(origin.offset(min),origin.offset(max))) {
            if (level.getBlockState(p) != states[index++]) return false;
        }
        return true;
    }

    List<Cell> occupied() { return occupied; }
    BlockState[] copyStates() { return Arrays.copyOf(states,states.length); }
    BlockState state(int index) { return states[index]; }

    int index(BlockPos p) {
        return p.getX()-min.getX() + width * (p.getY()-min.getY() + height * (p.getZ()-min.getZ()));
    }

    BlockPos position(int index) {
        return min.offset(index % width, index / width % height, index / (width * height));
    }

    @Override public int getHeight() { return height; }
    @Override public int getMinBuildHeight() { return min.getY(); }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

    @Override public BlockState getBlockState(BlockPos p) {
        return p.getX() < min.getX() || p.getY() < min.getY() || p.getZ() < min.getZ()
                || p.getX() > max.getX() || p.getY() > max.getY() || p.getZ() > max.getZ()
                ? Blocks.AIR.defaultBlockState() : states[index(p)];
    }
}
