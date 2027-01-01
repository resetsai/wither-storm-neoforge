package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkDataEvent;

/** Synchronous receipt for existing full chunks (single-cell or per-chunk batched). Never clears vanilla's dirty flag. */
final class GrowthChunk {
    record CellExpectation(BlockPos pos, BlockState state, BlockCargo cargo) {}

    private static final Codec<PalettedContainer<BlockState>> STATES = PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES,
            Blocks.AIR.defaultBlockState());

    private GrowthChunk() {}

    static void confirm(ServerLevel level, BlockPos p, BlockState expected) {
        confirmBatch(level, List.of(new CellExpectation(p, expected, null)));
    }

    static void confirm(ServerLevel level, BlockPos p, BlockCargo cargo) {
        confirmBatch(level, List.of(new CellExpectation(p, cargo.state(), cargo)));
    }

    /** Batches multiple expected cells by ChunkPos so same-chunk repairs perform a single write + flush + readback. */
    static void confirmBatch(ServerLevel level, List<CellExpectation> cells) {
        confirmBatch(level, cells, null);
    }

    /** Same as {@link #confirmBatch(ServerLevel, List)} while recording every ChunkPos whose disk write was attempted. */
    static void confirmBatch(ServerLevel level, List<CellExpectation> cells, Collection<ChunkPos> diskTouchedOut) {
        if (cells == null || cells.isEmpty()) return;
        require(level.getServer().isSameThread(), "必须在服务器主线程核对区块");
        var byChunk = new LinkedHashMap<ChunkPos, List<CellExpectation>>();
        for (var cell : cells) {
            byChunk.computeIfAbsent(new ChunkPos(cell.pos()), k -> new ArrayList<>()).add(cell);
        }
        var source = level.getChunkSource();
        var map = source.chunkMap;
        for (var entry : byChunk.entrySet()) {
            var pos = entry.getKey();
            var group = entry.getValue();
            var chunk = source.getChunkNow(pos.x, pos.z);
            require(chunk != null && chunk.getLevel() == level && chunk.getPersistedStatus() == ChunkStatus.FULL,
                    "吸附所需的完整区块不可用");
            long start = System.nanoTime();
            try {
                for (var c : group) current(level, chunk, c.pos(), c.state(), c.cargo());
                level.getPoiManager().flush(pos);
                var tag = ChunkSerializer.write(level, chunk);
                NeoForge.EVENT_BUS.post(new ChunkDataEvent.Save(chunk, level, tag));
                var image = tag.copy();
                for (var c : group) {
                    current(level, chunk, c.pos(), c.state(), c.cargo());
                    verify(image, c.pos(), c.state(), c.cargo());
                }
                long encoded = System.nanoTime();
                if (diskTouchedOut != null) diskTouchedOut.add(pos);
                map.write(pos, image).join();
                map.flushWorker();
                var stored = map.read(pos).join();
                require(stored.isPresent() && image.equals(stored.get()), "吸附区块回读不一致");
                for (var c : group) current(level, chunk, c.pos(), c.state(), c.cargo());
                LogUtils.getLogger().debug("FLEX_GROWTH_CHUNK dim={} chunk={} cells={} encodeUs={} ioUs={} checked=true",
                        level.dimension().location(), pos, group.size(), (encoded - start) / 1000, (System.nanoTime() - encoded) / 1000);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("FLEX_GROWTH_CHUNK failed dim={} chunk={} cells={}",
                        level.dimension().location(), pos, group.size(), failure);
                throw new IllegalStateException("吸附区块未能确认写入，保留上一阶段并暂停核账", failure);
            }
        }
    }

    private static void current(ServerLevel level, LevelChunk chunk, BlockPos p, BlockState expected, BlockCargo cargo) {
        var pos = chunk.getPos();
        require(!level.noSave && level.isPositionEntityTicking(p)
                && level.getChunkSource().getChunkNow(pos.x, pos.z) == chunk
                && chunk.getBlockState(p) == expected && (cargo == null ? level.getBlockEntity(p) == null : cargo.matches(level, p)),
                "吸附方块或区块已变化");
    }

    static void verify(CompoundTag tag, BlockPos p, BlockState expected) {
        verify(tag, p, expected, null);
    }

    static void verify(CompoundTag tag, BlockPos p, BlockState expected, BlockCargo cargo) {
        require(tag.contains("xPos", Tag.TAG_INT) && tag.contains("zPos", Tag.TAG_INT)
                && tag.getInt("xPos") == p.getX() >> 4 && tag.getInt("zPos") == p.getZ() >> 4
                && BuiltInRegistries.CHUNK_STATUS.getKey(ChunkStatus.FULL).toString().equals(tag.getString("Status")),
                "区块坐标或状态不符");
        var sections = tag.getList("sections", Tag.TAG_COMPOUND);
        boolean found = false;
        for (int i = 0; i < sections.size(); i++) {
            var section = sections.getCompound(i);
            if (section.getByte("Y") != p.getY() >> 4) continue;
            require(!found && section.contains("Y", Tag.TAG_BYTE) && section.contains("block_states", Tag.TAG_COMPOUND),
                    "方块截面不明确");
            var states = STATES.parse(NbtOps.INSTANCE, section.getCompound("block_states")).getOrThrow();
            require(states.get(p.getX() & 15, p.getY() & 15, p.getZ() & 15) == expected, "落盘方块材料不符");
            found = true;
        }
        require(found, "未找到方块截面");
        if (cargo != null) {
            cargo.verifyStored(tag, p);
            return;
        }
        var entities = tag.getList("block_entities", Tag.TAG_COMPOUND);
        for (int i = 0; i < entities.size(); i++) {
            var block = entities.getCompound(i);
            require(block.getInt("x") != p.getX() || block.getInt("y") != p.getY() || block.getInt("z") != p.getZ(),
                    "吸附格存在方块实体");
        }
    }
}
