package io.github.resetsai.witherstorm.flex;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Derived from a single material snapshot. Ownership labels are local component representatives,
 * never inventory addresses. Recompute after loading or changing cells, not for new poses.
 */
final class Connectivity {
    private static final Direction[] FACES = Direction.values();
    // Full construction blocks with specialised vanilla classes used by the room and arm.
    private static final Set<Block> MATERIALS = Set.of(Blocks.DEEPSLATE, Blocks.DEEPSLATE_TILES,
            Blocks.POLISHED_DEEPSLATE, Blocks.DEEPSLATE_BRICKS, Blocks.POLISHED_BLACKSTONE_BRICKS,
            Blocks.CHISELED_POLISHED_BLACKSTONE, Blocks.AMETHYST_BLOCK, Blocks.PURPUR_BLOCK,
            Blocks.SEA_LANTERN, Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN, Blocks.BLACKSTONE,
            Blocks.POLISHED_BASALT, Blocks.SMOOTH_BASALT, Blocks.PEARLESCENT_FROGLIGHT);

    private final HashSet<BlockPos> bearings = new HashSet<>();
    private final HashMap<BlockPos, BlockPos> owners = new HashMap<>();
    private final int[] sectionMass = new int[3];
    private final int[] fineMass = new int[5], contactMass = new int[9];
    private final BlockPos root;
    private final boolean connected;
    private int components;

    static Connectivity analyze(CellGrid grid, boolean arm) {
        return new Connectivity(grid, arm);
    }

    static boolean structural(CellGrid grid,BlockPos p,BlockState state) {
        var block = state.getBlock();
        return !state.hasBlockEntity() && state.getFluidState().isEmpty() && !state.isSignalSource()
                && !state.is(Blocks.REDSTONE_LAMP) && state.isCollisionShapeFullBlock(grid,p)
                && (MATERIALS.contains(block) || BlockEdits.ordinary(block)
                || ShellBlocks.isShell(block) || BlockCargo.supports(block));
    }

    private Connectivity(CellGrid grid, boolean arm) {
        var occupied = new HashSet<BlockPos>();
        for (var cell : grid.occupied()) {
            var state = cell.state();
            if (state.getBlock() instanceof LiquidBlock) continue;
            occupied.add(cell.pos());
            if (structural(grid,cell.pos(),state)) bearings.add(cell.pos());
        }

        // First partition structural material. Only face-connected load paths transmit forces.
        var queue = new ArrayDeque<BlockPos>();
        partition(grid, bearings, queue);

        // A multi-source flood gives each attachment to exactly one nearest support. The stable
        // grid scan and face order resolve ties. A shared chain of devices can never merge owners.
        for (var cell : grid.occupied()) if (bearings.contains(cell.pos())) queue.add(cell.pos());
        flood(occupied, queue);
        // Entirely unsupported machines remain accounted for in their own components.
        partition(grid, occupied, queue);

        root = anchor(0);
        connected = root != null && root.equals(anchor(arm ? 43 : 11));
        int step = arm ? 15 : 4;
        for (var cell : occupied) {
            if (rooted(cell)) {
                sectionMass[Math.clamp(cell.getX() / step, 0, 2)]++;
                if (arm) {
                    int column = Math.clamp(cell.getX(),0,43);
                    fineMass[column*fineMass.length/44]++;
                    contactMass[column*contactMass.length/44]++;
                }
            }
        }
    }

    private void partition(CellGrid grid, Set<BlockPos> allowed, ArrayDeque<BlockPos> queue) {
        for (var cell : grid.occupied()) {
            var seed = cell.pos();
            if (!allowed.contains(seed) || owners.putIfAbsent(seed, seed) != null) continue;
            components++;
            queue.add(seed);
            flood(allowed, queue);
        }
    }

    private void flood(Set<BlockPos> allowed, ArrayDeque<BlockPos> queue) {
        while (!queue.isEmpty()) {
            var cell = queue.removeFirst();
            var owner = owners.get(cell);
            for (var face : FACES) {
                var next = cell.relative(face);
                if (allowed.contains(next) && owners.putIfAbsent(next, owner) == null) queue.addLast(next);
            }
        }
    }

    private BlockPos anchor(int x) {
        // The two sockets share a face, so if both are intact they always belong to one component.
        for (int z = 2; z <= 3; z++) {
            var cell = new BlockPos(x, 0, z);
            if (bearings.contains(cell)) return owners.get(cell);
        }
        return null;
    }

    int mass() { return owners.size(); }
    int supports() { return bearings.size(); }
    int components() { return components; }
    int sectionMass(int section) { return sectionMass[section]; }
    int controlMass(int n,int index) {
        return switch (n) {
            case 3 -> sectionMass[index];
            case 5 -> fineMass[index];
            case 9 -> contactMass[index];
            default -> throw new IllegalArgumentException("Invalid control count");
        };
    }
    int rootMass() { return sectionMass[0] + sectionMass[1] + sectionMass[2]; }
    BlockPos owner(BlockPos local) { return owners.get(local); }
    boolean rooted(BlockPos local) { return root != null && root.equals(owner(local)); }
    boolean driveable() { return connected; }

    /** The prototype has one coupled drive. A severed span disables all three constraints. */
    boolean joint(int index) { return index >= 0 && index < sectionMass.length && connected; }
    boolean controlled(BlockPos local) { return connected && rooted(local) && bearings.contains(local); }

    String status() {
        return "质量 " + mass() + "，承重格 " + supports() + "，根部质量 " + rootMass() + "，分量 " + components
                + (connected ? "，承重连通" : root == null ? "，根锚缺失" : "，承重断开");
    }
}
