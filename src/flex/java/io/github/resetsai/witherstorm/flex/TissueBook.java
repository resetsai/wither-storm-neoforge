package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Local provenance, independent of material, inventories and the history of growth sites. */
final class TissueBook {
    private final Map<BlockPos,BlockState> intact = new HashMap<>();
    private final Set<BlockPos> wounds = new HashSet<>();
    private final Set<BlockPos> coat = new HashSet<>();
    private Set<BlockPos> snapshot = Set.of();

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
        require(rig.contains(p) && !p.equals(PulseCore.SOCKET) && BlockCargo.supports(state.getBlock()),
                "不能登记同化材料");
        p = p.immutable();
        wounds.remove(p);
        intact.put(p,state);
        if (coat.add(p)) snapshot = Set.copyOf(coat);
    }

    boolean damage(BlockPos p) {
        if (intact.remove(p)==null) return false;
        if (coat.remove(p)) snapshot = Set.copyOf(coat);
        wounds.add(p.immutable());
        return true;
    }

    boolean matches(BlockPos p,BlockState actual) {
        // Opening a barrel is transient. A different direction or block is a replacement.
        return intact.get(p) == (actual.is(Blocks.BARREL) ? actual.setValue(BarrelBlock.OPEN,false) : actual);
    }

    boolean reconcile(CellGrid cells) {
        boolean changed = false;
        for (var it = intact.keySet().iterator();it.hasNext();) {
            var p = it.next();
            if (!matches(p,cells.getBlockState(p))) {
                it.remove();
                wounds.add(p);
                coat.remove(p);
                changed = true;
            }
        }
        if (changed) snapshot = Set.copyOf(coat);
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
            require(intact.containsKey(p) && BlockCargo.supports(intact.get(p).getBlock()) && coat.add(p),
                    "同化位置不明确");
        }
        for (var e : intact.entrySet())
            require(!e.getValue().hasBlockEntity() || coat.contains(e.getKey()),"设备未登记为同化材料");
        snapshot = Set.copyOf(coat);
    }
}
