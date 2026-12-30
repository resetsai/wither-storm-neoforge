package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Immutable journal payload. No live inventory, item handler or retained level reference. */
final class BlockCargo {
    private static final Set<Block> AXIAL = Set.of(Blocks.OAK_LOG,Blocks.SPRUCE_LOG,Blocks.BIRCH_LOG,
            Blocks.JUNGLE_LOG,Blocks.ACACIA_LOG,Blocks.DARK_OAK_LOG,Blocks.MANGROVE_LOG,Blocks.CHERRY_LOG,
            Blocks.QUARTZ_PILLAR,Blocks.DEEPSLATE,Blocks.BASALT,Blocks.POLISHED_BASALT,Blocks.HAY_BLOCK,
            Blocks.BONE_BLOCK,Blocks.PURPUR_PILLAR);
    private static final Set<String> FIELDS = Set.of("id","x","y","z","Items","CustomName","components");
    private static final Set<String> COMPONENTS = Set.of("minecraft:block_state","minecraft:custom_data",
            "minecraft:lore","minecraft:custom_model_data","minecraft:item_name","minecraft:enchantment_glint_override");
    private final BlockState state;
    private final CompoundTag data;

    private BlockCargo(BlockState state, CompoundTag data) {
        this.state = state;
        this.data = data == null ? null : data.copy();
    }

    BlockState state() { return state; }

    static boolean supports(Block block) {
        return GrowthRules.MATERIALS.contains(block) || AXIAL.contains(block)
                || BeamExcavation.natural(block.defaultBlockState())
                || block == Blocks.CHEST || block == Blocks.BARREL;
    }

    static BlockCargo legacy(Block block) {
        require(GrowthRules.MATERIALS.contains(block),"旧版台账缺少方块数据");
        return new BlockCargo(block.defaultBlockState(),null);
    }

    private static void validate(BlockState state) {
        require(supports(state.getBlock()) && state.getFluidState().isEmpty()
                && (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE)==ChestType.SINGLE)
                && (!state.is(Blocks.BARREL) || !state.getValue(BarrelBlock.OPEN)),
                "仅可搬运白名单实心材料、干燥单箱或关闭的木桶");
    }

    private static void validate(CompoundTag tag, BlockState state) {
        String kind = state.is(Blocks.CHEST) ? "minecraft:chest" : "minecraft:barrel";
        require(tag.sizeInBytes() >= 0 && tag.sizeInBytes() <= 262144 && FIELDS.containsAll(tag.getAllKeys())
                && kind.equals(tag.getString("id")) && tag.contains("x",Tag.TAG_INT) && tag.contains("y",Tag.TAG_INT)
                && tag.contains("z",Tag.TAG_INT) && tag.contains("Items",Tag.TAG_LIST)
                && COMPONENTS.containsAll(tag.getCompound("components").getAllKeys()),
                "容器上锁、附带未知数据、类型不符或超过存储限额");
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.put("State",NbtUtils.writeBlockState(state));
        if (data != null) tag.put("Entity",data.copy());
        return tag;
    }

    static BlockCargo read(CompoundTag tag) {
        return read(tag,false);
    }

    /** Body debris may be an authored storm block outside the carry whitelist. */
    static BlockCargo debris(BlockState state) {
        require(state!=null && !state.isAir() && !state.hasBlockEntity() && state.getFluidState().isEmpty(),
                "残骸必须是无方块实体的实心状态");
        return new BlockCargo(state,null);
    }

    static BlockCargo readDebris(CompoundTag tag) {
        return read(tag,true);
    }

    private static BlockCargo read(CompoundTag tag,boolean debris) {
        var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),tag.getCompound("State"));
        if (debris) require(!state.isAir() && !state.hasBlockEntity() && state.getFluidState().isEmpty(),
                "残骸必须是无方块实体的实心状态");
        else validate(state);
        var entity = state.hasBlockEntity() ? tag.getCompound("Entity") : null;
        if (entity != null) validate(entity,state);
        var cargo = new BlockCargo(state,entity);
        require(cargo.save().equals(tag),"方块数据缺失或含未知属性");
        return cargo;
    }

    private static void ready(ServerLevel level,BlockPos pos) {
        require(level.getServer().isSameThread() && !level.noSave && level.isInWorldBounds(pos)
                && level.isPositionEntityTicking(pos) && level.hasChunkAt(pos),"方块所在区块不可用");
    }

    private static void idle(ServerLevel level,BlockPos pos,BlockState state) {
        var block = state.getBlock();
        require(!level.getBlockTicks().hasScheduledTick(pos,block)
                && !level.getBlockTicks().willTickThisTick(pos,block),"方块仍有待执行的更新");
        if (!state.hasBlockEntity()) return;
        for (var face : Direction.values()) {
            var n = pos.relative(face);
            require(level.hasChunkAt(n),"容器周围未加载");
            var adjacent = level.getBlockState(n);
            require(!adjacent.hasBlockEntity() && !adjacent.is(Blocks.MOVING_PISTON)
                    && !adjacent.is(Blocks.PISTON_HEAD),"容器可能连接相邻设备");
        }
    }

    private static RandomizableContainerBlockEntity container(ServerLevel level,BlockPos pos,BlockState state) {
        var entity = level.getBlockEntity(pos);
        require(entity != null && !entity.isRemoved() && entity.getBlockState() == state
                && entity.getClass() == (state.is(Blocks.CHEST) ? ChestBlockEntity.class : BarrelBlockEntity.class),
                "容器类型或状态不符");
        var box = (RandomizableContainerBlockEntity)entity;
        // Never access a slot or clear a container until a deferred loot table has been ruled out.
        require(box.getLootTable()==null && (!state.is(Blocks.CHEST) || ChestBlockEntity.getOpenCount(level,pos)==0),
                "容器正在使用或持有未生成的战利品");
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            if (player.containerMenu == player.inventoryMenu) continue;
            for (var slot : player.containerMenu.slots)
                require(slot.container != box && !(slot.container instanceof CompoundContainer pair && pair.contains(box)),
                        "容器正在被菜单使用");
        }
        return box;
    }

    static BlockCargo capture(ServerLevel level,BlockPos pos) {
        ready(level,pos);
        var state = level.getBlockState(pos);
        validate(state);
        idle(level,pos,state);
        if (!state.hasBlockEntity()) {
            require(level.getBlockEntity(pos)==null,"意外的方块实体");
            return new BlockCargo(state,null);
        }
        var box = container(level,pos,state);
        var tag = box.saveWithFullMetadata(level.registryAccess());
        validate(tag,state);
        require(BlockEntity.getPosFromTag(tag).equals(pos),"容器地址不符");
        var result = new BlockCargo(state,tag);
        var copy = result.decode(level.registryAccess(),pos);
        require(box.components().equals(copy.components()),"存在无法保存的方块组件");
        for (int i=0;i<box.getContainerSize();i++) {
            var stack = box.getItem(i);
            require(ItemStack.matches(stack,copy.getItem(i)) && stack.getCount()<=stack.getMaxStackSize(),
                    "第 " + i + " 格物品组件或数量无法无损往返");
        }
        return result;
    }

    private CompoundTag at(BlockPos pos) {
        var relocated = data.copy();
        relocated.putInt("x",pos.getX());
        relocated.putInt("y",pos.getY());
        relocated.putInt("z",pos.getZ());
        return relocated;
    }

    private RandomizableContainerBlockEntity blank(BlockPos pos) {
        return state.is(Blocks.CHEST) ? new ChestBlockEntity(pos,state) : new BarrelBlockEntity(pos,state);
    }

    /** Decode only the two known constructors, never a class selected by arbitrary NBT. */
    private RandomizableContainerBlockEntity decode(HolderLookup.Provider access,BlockPos pos) {
        var box = blank(pos);
        box.loadWithComponents(at(pos),access);
        require(box.saveWithFullMetadata(access).equals(at(pos)),"容器数据无法完整往返");
        return box;
    }

    boolean matches(ServerLevel level,BlockPos pos) {
        try {
            ready(level,pos);
            if (level.getBlockState(pos)!=state) return false;
            if (data == null) return level.getBlockEntity(pos)==null;
            return at(pos).equals(capture(level,pos).data);
        } catch (IllegalStateException invalid) {
            return false;
        }
    }

    void remove(ServerLevel level,BlockPos pos) {
        require(matches(level,pos),"原方块或容器内容已变化");
        idle(level,pos,state);
        // ChestBlock and BarrelBlock call dropContentsOnDestroy even for removeBlock(false).
        // Empty their live slots only after the caller has journaled or approved the operation.
        var box = data == null ? null : container(level,pos,state);
        if (box != null) box.clearContent();
        try {
            require(level.removeBlock(pos,false) && level.isEmptyBlock(pos) && level.getBlockEntity(pos)==null,
                    "方块移除不明确，暂停核账");
        } catch (RuntimeException failure) {
            if (box != null && level.getBlockState(pos)==state && level.getBlockEntity(pos)==box && !box.isRemoved()
                    && box.getLootTable()==null && box.isEmpty()) {
                box.loadWithComponents(at(pos),level.registryAccess());
                box.setChanged();
            }
            throw failure;
        }
    }

    void destination(ServerLevel level,BlockPos pos) {
        ready(level,pos);
        idle(level,pos,state);
        require(level.isEmptyBlock(pos) && level.getBlockEntity(pos)==null && state.canSurvive(level,pos),"目标不可写");
        if (data != null) decode(level.registryAccess(),pos);
    }

    void place(ServerLevel level,BlockPos pos) {
        destination(level,pos);
        require(level.setBlockAndUpdate(pos,state),"方块写入失败，暂停核账");
        restore(level,pos);
    }

    boolean emptyShell(ServerLevel level,BlockPos pos) {
        ready(level,pos);
        if (level.getBlockState(pos)!=state) return false;
        if (data == null) return level.getBlockEntity(pos)==null;
        var access = level.registryAccess();
        return container(level,pos,state).saveWithFullMetadata(access).equals(blank(pos).saveWithFullMetadata(access));
    }

    /** Fill only an untouched new shell. In a refund, the cancellable event runs on this shell first. */
    void restore(ServerLevel level,BlockPos pos) {
        require(emptyShell(level,pos),"目标已变化，不能覆盖容器");
        if (data == null) return;
        idle(level,pos,state);
        var box = container(level,pos,state);
        box.loadWithComponents(at(pos),level.registryAccess());
        box.setChanged();
        level.sendBlockUpdated(pos,state,state,Block.UPDATE_CLIENTS);
        require(matches(level,pos),"方块实体写入不明确，暂停核账");
    }

    void verifyStored(CompoundTag chunk,BlockPos pos) {
        var list = chunk.getList("block_entities",Tag.TAG_COMPOUND);
        int found = 0;
        for (int i=0;i<list.size();i++) {
            var entry = list.getCompound(i);
            if (!BlockEntity.getPosFromTag(entry).equals(pos)) continue;
            var canonical = entry.copy();
            require(!canonical.getBoolean("keepPacked"),"方块实体仍被封装");
            canonical.remove("keepPacked");
            require(data != null && canonical.equals(at(pos)),"落盘方块实体内容或坐标不符");
            found++;
        }
        require(found == (data == null ? 0 : 1),"落盘方块实体缺失或重复");
    }

    /** Only for an authorized Silk Touch break. Caller emits this item once after successful removal. */
    ItemStack silk(HolderLookup.Provider access) {
        var stack = new ItemStack(state.getBlock());
        if (data != null) decode(access,BlockPos.ZERO).saveToItem(stack,access);
        require(!stack.has(DataComponents.BLOCK_ENTITY_DATA) && !stack.has(DataComponents.CONTAINER_LOOT),
                "存在不可封装的数据");
        var properties = BlockItemStateProperties.EMPTY;
        for (var property : state.getProperties()) properties = properties.with(property,state);
        if (!properties.isEmpty()) stack.set(DataComponents.BLOCK_STATE,properties);
        var checked = ItemStack.parse(access,stack.save(access));
        require(checked.isPresent() && ItemStack.matches(stack,checked.get()),"精准采集物品无法完整往返");
        return stack;
    }
}
