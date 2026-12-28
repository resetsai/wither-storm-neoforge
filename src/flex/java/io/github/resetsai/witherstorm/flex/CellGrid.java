package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Read-only, reconstructible render and query cache. No inventories or mutable level objects. */
final class CellGrid implements BlockGetter {
    record Face(Direction normal, Facet triangle) {}
    record Cell(BlockPos pos, BlockState state, List<Face> outline, List<Face> collision, List<AABB> solids,
                List<BlockPos> overhang) {}

    private final BlockPos min, max;
    private final int width, height;
    private final BlockState[] states;
    private final List<Cell> occupied;

    // The logical palette remains the unmodified grid. A second immutable view exists
    // only while at least one assimilated cell needs a distinct shell.
    private final java.util.BitSet covered;
    private final CellGrid visible;

    private CellGrid(CellGrid original, java.util.BitSet mask) {
        min = original.min;
        max = original.max;
        width = original.width;
        height = original.height;
        states = original.states;
        motion = original.motion;
        parts = original.parts;
        occupied = original.occupied;
        covered = (java.util.BitSet)mask.clone();
        if (covered.isEmpty()) {
            visible = this;
        } else {
            var surface = copyStates();
            var shell = ShellBlocks.STORM.get().defaultBlockState();
            for (int i = covered.nextSetBit(0); i >= 0; i = covered.nextSetBit(i+1)) {
                if (i>=states.length || !BlockCargo.supports(states[i].getBlock()) || !states[i].getFluidState().isEmpty())
                    throw new IllegalArgumentException("Invalid shell cell");
                surface[i] = shell;
            }
            visible = new CellGrid(min,max,surface,motion);
        }
    }

    CellGrid surface() { return visible; }
    boolean coated(int i) { return covered.get(i); }
    boolean coated(BlockPos p) { return !getBlockState(p).isAir() && coated(index(p)); }
    java.util.BitSet copyCover() { return (java.util.BitSet)covered.clone(); }
    CellGrid cover(java.util.BitSet mask) { return covered.equals(mask) ? this : new CellGrid(this,mask); }

    CellGrid cover(java.util.Set<BlockPos> positions) {
        if (positions.isEmpty() && covered.isEmpty()) return this;
        var mask = new java.util.BitSet();
        for (var p : positions) {
            if (getBlockState(p).isAir()) throw new IllegalArgumentException("Empty shell cell");
            mask.set(index(p));
        }
        return cover(mask);
    }

    final List<PistonSample> motion;
    private final Map<BlockPos,PistonMovingBlockEntity> parts;

    private CellGrid(BlockPos min, BlockPos max, BlockState[] states, List<PistonSample> motion) {
        this.min = min;
        this.max = max;
        this.width = max.getX()-min.getX()+1;
        this.height = max.getY()-min.getY()+1;
        this.states = states;
        covered = new java.util.BitSet();
        visible = this;
        if (states.length != width * height * (max.getZ()-min.getZ()+1)) throw new IllegalArgumentException("Invalid volume");
        this.motion = List.copyOf(motion);
        var readers = new HashMap<BlockPos,PistonMovingBlockEntity>();
        for (var m : motion) {
            var reader = m.shapeReader(getBlockState(m.pos()));
            if (readers.put(m.pos(),reader) != null) throw new IllegalArgumentException("Duplicate piston part");
        }
        parts = Map.copyOf(readers);
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < states.length; i++) {
            var state = states[i];
            if (state.isAir()) continue;
            var p = position(i);
            var shape = state.getShape(this,p);
            var solid = state.getCollisionShape(this,p);
            var faces = faces(p,shape);
            cells.add(new Cell(p, state, faces, shape == solid ? faces : faces(p,solid),
                    solid.toAabbs().stream().map(a -> a.move(p)).toList(), overhang(p,shape,solid)));
        }
        occupied = List.copyOf(cells);
    }

    // A sliding block and a piston arm can occupy a different cell than the state that owns them.
    private static List<BlockPos> overhang(BlockPos p, VoxelShape outline, VoxelShape solid) {
        if (outline.isEmpty() && solid.isEmpty()) return List.of();
        var box = outline.isEmpty() ? solid.bounds() : outline.bounds();
        if (solid != outline && !solid.isEmpty()) box = box.minmax(solid.bounds());
        if (box.minX >= 0 && box.minY >= 0 && box.minZ >= 0
                && box.maxX <= 1 && box.maxY <= 1 && box.maxZ <= 1) return List.of();
        var extra = new ArrayList<BlockPos>();
        var low = p.offset(BlockPos.containing(box.minX,box.minY,box.minZ));
        var high = p.offset(BlockPos.containing(Math.nextDown(box.maxX), Math.nextDown(box.maxY), Math.nextDown(box.maxZ)));
        for (var neighbor : BlockPos.betweenClosed(low,high))
            if (!neighbor.equals(p)) extra.add(neighbor.immutable());
        return List.copyOf(extra);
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
        return new CellGrid(min,max,entries.toArray(BlockState[]::new),List.of());
    }

    static final int SIZE = GridLayout.ROOM.size();

    static int size(boolean arm) { return GridLayout.of(arm).size(); }

    boolean matches(GridLayout layout) {
        return min.equals(layout.min()) && max.equals(layout.max());
    }

    static CellGrid workshop(BlockState[] states, boolean arm) {
        return workshop(states,arm,List.of());
    }

    static CellGrid workshop(BlockState[] states, boolean arm, List<PistonSample> motion) {
        return workshop(states,GridLayout.of(arm),motion);
    }

    static CellGrid workshop(BlockState[] states, GridLayout layout, List<PistonSample> motion) {
        return new CellGrid(layout.min(),layout.max(),states.clone(),motion);
    }

    static CellGrid capture(ServerLevel level, BlockPos origin, CellGrid last, boolean arm) {
        return capture(level,origin,last,GridLayout.of(arm));
    }

    /** Read the live palette on every scan. Only the current chunk row is reused, never across ticks. */
    static CellGrid capture(ServerLevel level, BlockPos origin, CellGrid last, GridLayout layout) {
        if (last!=null && !last.matches(layout)) throw new IllegalArgumentException("Incompatible volume baseline");
        BlockState[] next = last == null ? new BlockState[layout.size()] : null;
        var samples = new ArrayList<PistonSample>();
        var low = origin.offset(layout.min());
        var high = origin.offset(layout.max());
        int firstX = low.getX() >> 4;
        var chunks = new LevelChunk[(high.getX() >> 4) - firstX + 1];
        var p = new BlockPos.MutableBlockPos();
        int index = 0;
        // Keep X fastest for state indices and piston sample order, including negative coordinates.
        for (int z = low.getZ(); z <= high.getZ(); z++) {
            if (z == low.getZ() || (z & 15) == 0) {
                for (int i = 0; i < chunks.length; i++) chunks[i] = level.getChunk(firstX+i,z >> 4);
            }
            for (int y = low.getY(); y <= high.getY(); y++) {
                int x = low.getX();
                for (var chunk : chunks) {
                    int end = Math.min(high.getX(), x | 15);
                    // Match LevelChunk's all-air handling. Let Level handle debug and out-of-height reads.
                    var section = level.isOutsideBuildHeight(y) || level.isDebug() ? null
                            : chunk.getSection(chunk.getSectionIndex(y));
                    boolean air = section != null && section.hasOnlyAir();
                    for (; x <= end; x++) {
                        var state = air ? Blocks.AIR.defaultBlockState() : section == null
                                ? level.getBlockState(p.set(x,y,z)) : section.getBlockState(x & 15,y & 15,z & 15);
                        if (state.is(Blocks.MOVING_PISTON) && level.getBlockEntity(p.set(x,y,z)) instanceof PistonMovingBlockEntity part)
                            samples.add(PistonSample.of(p.subtract(origin),part));
                        if (next == null && last.states[index] != state) next = last.states.clone();
                        if (next != null) next[index] = state;
                        index++;
                    }
                }
            }
        }
        if (next == null && samples.equals(last.motion)) return last;
        return new CellGrid(layout.min(), layout.max(), next == null ? last.states : next, samples);
    }

    boolean current(ServerLevel level, BlockPos origin) {
        int index = 0, sampled = 0;
        for (var p : BlockPos.betweenClosed(origin.offset(min),origin.offset(max))) {
            var state = level.getBlockState(p);
            if (state != states[index++]) return false;
            if (state.is(Blocks.MOVING_PISTON) && level.getBlockEntity(p) instanceof PistonMovingBlockEntity part) {
                if (sampled == motion.size() || !motion.get(sampled++).equals(PistonSample.of(p.subtract(origin),part))) return false;
            }
        }
        return sampled == motion.size();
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
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return parts.get(pos); }
    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

    @Override public BlockState getBlockState(BlockPos p) {
        return p.getX() < min.getX() || p.getY() < min.getY() || p.getZ() < min.getZ()
                || p.getX() > max.getX() || p.getY() > max.getY() || p.getZ() > max.getZ()
                ? Blocks.AIR.defaultBlockState() : states[index(p)];
    }
}
