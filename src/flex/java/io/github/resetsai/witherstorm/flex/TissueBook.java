package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Local provenance, independent of material, inventories and the history of growth sites. */
final class TissueBook {
    private final Map<BlockPos,BlockState> intact = new HashMap<>();
    private final Set<BlockPos> wounds = new HashSet<>();
    private final Set<BlockPos> coat = new HashSet<>();
    // A type, a position and even identical saved NBT do not prove that the loaded box is ours.
    // No strong references to chunks or inventories. Null entries await the first post-load binding.
    private record Live(WeakReference<LevelChunk> chunk,WeakReference<BlockEntity> box) {
        Live(LevelChunk chunk,BlockEntity box) { this(new WeakReference<>(chunk),new WeakReference<>(box)); }
    }
    private final Map<BlockPos,Live> containers = new HashMap<>();
    // A waterlogged box cannot carry a dry shell on the wire. Retain ownership and deny
    // both harvesting modes until dry, without changing the saved dry palette.
    private final Set<BlockPos> wet = new HashSet<>();
    private Set<BlockPos> snapshot = Set.of();

    static boolean accepts(Block block) {
        return BlockCargo.supports(block) || block == ShellBlocks.STORM.get();
    }

    private void refresh() {
        if (wet.isEmpty()) snapshot = Set.copyOf(coat);
        else {
            var visible = new HashSet<>(coat);
            visible.removeAll(wet);
            snapshot = Set.copyOf(visible);
        }
    }

    int size() { return intact.size()+wounds.size(); }
    boolean registered(BlockPos p) { return intact.containsKey(p) || damaged(p); }
    boolean damaged(BlockPos p) { return wounds.contains(p); }
    boolean assimilated(BlockPos p) { return coat.contains(p); }
    Set<BlockPos> covered() { return snapshot; }
    Set<BlockPos> wounds() { return Set.copyOf(wounds); }

    /** Called only by the initial builder on its own successful placements, never inferred on load. */
    void register(FlexRig rig, BlockPos p, BlockState state) {
        require(rig.contains(p) && !registered(p) && !state.isAir() && !state.is(Blocks.GLASS)
                && !state.hasBlockEntity() && state.getFluidState().isEmpty() && !p.equals(PulseCore.SOCKET),
                "组织位置越界、重复或含受保护的设备");
        intact.put(p.immutable(),state);
    }

    /** Only after successful acquisition of a new cell or a verified repair. */
    void assimilate(FlexRig rig,BlockPos p,BlockState state) {
        require(rig.contains(p) && !p.equals(PulseCore.SOCKET) && accepts(state.getBlock()),
                "不能登记同化材料");
        p = p.immutable();
        if (state.hasBlockEntity()) {
            var at = rig.origin().offset(p);
            var chunk = loaded(rig,at);
            var box = container(chunk,at,state);
            require(box!=null,"同化容器身份不明确");
            containers.put(p,new Live(chunk,box));
        } else containers.remove(p);
        wounds.remove(p);
        intact.put(p,state);
        wet.remove(p);
        coat.add(p);
        refresh();
    }

    boolean damage(BlockPos p) {
        if (intact.remove(p)==null) return false;
        containers.remove(p);
        wet.remove(p);
        if (coat.remove(p)) refresh();
        wounds.add(p.immutable());
        return true;
    }

    private static LevelChunk loaded(FlexRig rig,BlockPos at) {
        return rig.activation() instanceof GridLease lease
                ? lease.grid.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4) : null;
    }

    private static BlockEntity container(LevelChunk chunk,BlockPos at,BlockState state) {
        if (chunk==null || !state.hasBlockEntity() || chunk.getBlockState(at)!=state) return null;
        var entity = chunk.getBlockEntity(at); // CHECK, never create a missing replacement
        return entity!=null && !entity.isRemoved() && entity.getBlockState()==state
                && entity.getClass()==(state.is(Blocks.CHEST) ? ChestBlockEntity.class : BarrelBlockEntity.class)
                ? entity : null;
    }

    boolean owns(FlexRig rig,BlockPos p,BlockState state) {
        if (!assimilated(p) || !state.getFluidState().isEmpty() || !matches(p,state)) return false;
        if (!state.hasBlockEntity()) return true;
        var live = containers.get(p);
        var at = rig.origin().offset(p);
        var chunk = loaded(rig,at);
        var entity = container(chunk,at,state);
        return live!=null && entity!=null && live.chunk.get()==chunk && live.box.get()==entity;
    }

    private static BlockState stable(BlockState actual) {
        if (actual.is(Blocks.CHEST)) return actual.setValue(ChestBlock.WATERLOGGED,false);
        return actual.is(Blocks.BARREL) ? actual.setValue(BarrelBlock.OPEN,false) : actual;
    }

    boolean matches(BlockPos p,BlockState actual) {
        return intact.get(p)==stable(actual);
    }

    boolean reconcile(FlexRig rig,CellGrid cells,boolean changedCells) {
        if (!changedCells && containers.isEmpty()) return false;
        boolean changed = false;
        // CellGrid is shared between ticks with equal block states. Only live container identities
        // need a check on those ticks. Never serialize or hash an inventory as part of this scan.
        for (var it = containers.entrySet().iterator();it.hasNext();) {
            var entry = it.next();
            var p = entry.getKey();
            var live = entry.getValue();
            var at = rig.origin().offset(p);
            var chunk = loaded(rig,at);
            if (chunk == null) continue;
            var state = cells.getBlockState(p);
            var entity = container(chunk,at,state);
            boolean bound = live!=null && live.chunk.get()==chunk;
            if (entity==null || !state.is(intact.get(p).getBlock())
                    || (bound ? live.box.get()!=entity : !matches(p,state))) {
                it.remove();
                intact.remove(p);
                wet.remove(p);
                coat.remove(p);
                wounds.add(p);
                changed = true;
                continue;
            }
            changed |= state.getFluidState().isEmpty() ? wet.remove(p) : wet.add(p);
            if (!bound) {
                entry.setValue(new Live(chunk,entity));
            } else if (!matches(p,state)) {
                // In-place rotation and pairing retain ownership. Unsafe states remain unharvestable.
                intact.put(p,stable(state));
                changed = true;
            }
        }
        if (changedCells) {
            for (var it = intact.keySet().iterator();it.hasNext();) {
                var p = it.next();
                if (containers.containsKey(p)) continue;
                if (!matches(p,cells.getBlockState(p))) {
                    it.remove();
                    wounds.add(p);
                    coat.remove(p);
                    changed = true;
                }
            }
        }
        if (changed) refresh();
        return changed;
    }

    private static long[] keys(Collection<BlockPos> positions) {
        return positions.stream().mapToLong(BlockPos::asLong).sorted().toArray();
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        var palette = new HashMap<BlockState,ArrayList<BlockPos>>();
        intact.forEach((p,state) -> palette.computeIfAbsent(state,k -> new ArrayList<>()).add(p));
        var entries = new ListTag();
        for (var state : palette.keySet().stream().sorted(Comparator.comparing(BlockState::toString)).toList()) {
            var entry = new CompoundTag();
            entry.put("State",NbtUtils.writeBlockState(state));
            entry.putLongArray("Cells",keys(palette.get(state)));
            entries.add(entry);
        }
        tag.put("Intact",entries);
        tag.putLongArray("Damage",keys(wounds));
        tag.putLongArray("Covered",keys(coat));
        return tag;
    }

    void read(CompoundTag tag,Predicate<BlockPos> inside) {
        intact.clear();
        wounds.clear();
        coat.clear();
        containers.clear();
        wet.clear();
        snapshot = Set.of();
        if (tag.isEmpty()) return;
        require(tag.contains("Intact",Tag.TAG_LIST) && tag.contains("Damage",Tag.TAG_LONG_ARRAY)
                && tag.contains("Covered",Tag.TAG_LONG_ARRAY),"组织记录不完整");
        var entries = tag.getList("Intact",Tag.TAG_COMPOUND);
        for (int i=0;i<entries.size();i++) {
            var entry = entries.getCompound(i);
            var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),entry.getCompound("State"));
            require(!state.isAir() && !state.is(Blocks.GLASS) && state.getFluidState().isEmpty()
                    && NbtUtils.writeBlockState(state).equals(entry.getCompound("State")), "未知组织材料");
            for (long key : entry.getLongArray("Cells")) {
                var p = BlockPos.of(key);
                require(inside.test(p) && !p.equals(PulseCore.SOCKET) && intact.putIfAbsent(p,state)==null,
                        "组织越界或重复");
            }
        }
        for (long key : tag.getLongArray("Damage")) {
            var p = BlockPos.of(key);
            require(inside.test(p) && !p.equals(PulseCore.SOCKET) && !intact.containsKey(p) && wounds.add(p),
                    "损伤位置不明确");
        }
        for (long key : tag.getLongArray("Covered")) {
            var p = BlockPos.of(key);
            require(intact.containsKey(p) && accepts(intact.get(p).getBlock()) && coat.add(p),
                    "同化位置不明确");
            if (intact.get(p).hasBlockEntity()) containers.put(p,null);
        }
        for (var e : intact.entrySet())
            require(!e.getValue().hasBlockEntity() || coat.contains(e.getKey()),"设备未登记为同化材料");
        refresh();
    }
}
