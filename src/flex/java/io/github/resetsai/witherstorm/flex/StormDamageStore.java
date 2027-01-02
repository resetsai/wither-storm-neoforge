package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;

/** Fail-closed SavedData persistence for per-cell damaged body identity and assimilated repair cargo across server restarts. */
final class StormDamageStore extends SavedData {
    static final String DATA_FILE = "witherstorm_damaged_cells";
    private static final int LEGACY_FORMAT = 1;
    private static final int FORMAT = 2;
    private static final int MAX_SECTIONS = 16_384;
    private static final int MAX_CELLS_PER_SECTION = 4096;
    private static final int MAX_TOTAL_CELLS = 262_144;

    private volatile Map<Section, long[]> snapshot = Map.of();
    private final ConcurrentHashMap<Long, BlockCargo> assimilated = new ConcurrentHashMap<>();
    private boolean unverified;

    static StormDamageStore open(ServerLevel level) {
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        Path dir = DimensionType.getStorageFolder(level.dimension(), root).resolve("data");
        var factory = new Factory<>(StormDamageStore::new, (tag, provider) -> read(tag));
        DimensionDataStorage storage = level.getDataStorage();
        StormDamageStore loaded = storage.get(factory, DATA_FILE);
        if (loaded != null) {
            return loaded;
        }
        StormDamageStore fresh = new StormDamageStore();
        if (!Files.notExists(dir.resolve(DATA_FILE + ".dat"), LinkOption.NOFOLLOW_LINKS)) {
            return fresh.reject("unreadable data");
        }
        storage.set(DATA_FILE, fresh);
        return fresh;
    }

    private StormDamageStore reject(String reason) {
        unverified = true;
        snapshot = Map.of();
        assimilated.clear();
        LogUtils.getLogger().warn("STORM_SCARS_DAMAGE_UNVERIFIED file={}.dat reason={}", DATA_FILE, reason);
        return this;
    }

    static StormDamageStore read(CompoundTag tag) {
        StormDamageStore s = new StormDamageStore();
        if (!tag.contains("Format", Tag.TAG_INT) || !tag.contains("DamagedCells", Tag.TAG_COMPOUND)) {
            return s.reject("missing or incompatible fields");
        }
        int fmt = tag.getInt("Format");
        if (fmt != LEGACY_FORMAT && fmt != FORMAT) {
            return s.reject("unsupported format " + fmt);
        }
        CompoundTag cellsTag = tag.getCompound("DamagedCells");
        if (cellsTag.size() > MAX_SECTIONS) {
            return s.reject("too many sections");
        }
        Map<Section, long[]> decoded = new HashMap<>(cellsTag.size());
        int total = 0;
        for (String key : cellsTag.getAllKeys()) {
            String[] parts = key.split(",", -1);
            if (parts.length != 3 || !cellsTag.contains(key, Tag.TAG_LONG_ARRAY)) {
                return s.reject("bad section entry " + key);
            }
            int sx, sy, sz;
            try {
                sx = Integer.parseInt(parts[0]);
                sy = Integer.parseInt(parts[1]);
                sz = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                return s.reject("invalid section key " + key);
            }
            if (!(sx + "," + sy + "," + sz).equals(key)) {
                return s.reject("non-canonical section key " + key);
            }
            if (!BodyWounds.isInBounds(sx, sy, sz)) {
                return s.reject("section out of bounds " + key);
            }
            long[] arr = cellsTag.getLongArray(key);
            if (arr.length > MAX_CELLS_PER_SECTION || arr.length > MAX_TOTAL_CELLS - total) {
                return s.reject("cell limit exceeded");
            }
            total += arr.length;
            HashSet<Long> seen = new HashSet<>(arr.length * 2);
            for (long p : arr) {
                if ((BlockPos.getX(p) >> 4) != sx
                        || (BlockPos.getY(p) >> 4) != sy
                        || (BlockPos.getZ(p) >> 4) != sz) {
                    return s.reject("cell outside section " + key);
                }
                if (!seen.add(p)) {
                    return s.reject("duplicate cell in section " + key);
                }
            }
            if (arr.length != 0) {
                Section section = new Section(sx, sy, sz);
                if (decoded.putIfAbsent(section, arr) != null) {
                    return s.reject("duplicate section key " + key);
                }
            }
        }
        if (fmt == FORMAT && tag.contains("Assimilated")) {
            Tag raw = tag.get("Assimilated");
            if (!(raw instanceof ListTag list)
                    || (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND)) {
                return s.reject("bad assimilated list");
            }
            if (list.size() > MAX_TOTAL_CELLS) {
                return s.reject("assimilated cell limit exceeded");
            }
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                if (!entry.contains("Pos", Tag.TAG_LONG) || !entry.contains("Cargo", Tag.TAG_COMPOUND)) {
                    return s.reject("bad assimilated entry " + i);
                }
                long packed = entry.getLong("Pos");
                if (!BodyWounds.isInBounds(BlockPos.getX(packed) >> 4, BlockPos.getY(packed) >> 4, BlockPos.getZ(packed) >> 4)) {
                    return s.reject("assimilated pos out of bounds");
                }
                BlockCargo cargo;
                try {
                    cargo = BlockCargo.read(entry.getCompound("Cargo"), true);
                } catch (IllegalArgumentException ex) {
                    return s.reject("invalid assimilated cargo: " + ex.getMessage());
                }
                if (s.assimilated.putIfAbsent(packed, cargo) != null) {
                    return s.reject("duplicate assimilated pos");
                }
            }
        }
        s.snapshot = decoded;
        return s;
    }

    Map<Section, long[]> snapshot() {
        return snapshot;
    }

    boolean isUnverified() {
        return unverified;
    }

    void update(Map<Section, long[]> next) {
        if (unverified) {
            return;
        }
        this.snapshot = next;
        setDirty();
    }

    void recordAssimilated(BlockPos pos, BlockCargo cargo) {
        if (unverified || pos == null || cargo == null) {
            return;
        }
        if (!BodyWounds.isInBounds(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4)) {
            return;
        }
        long packed = pos.asLong();
        if (!assimilated.containsKey(packed) && assimilated.size() >= MAX_TOTAL_CELLS) {
            return;
        }
        assimilated.put(packed, cargo);
        setDirty();
    }

    BlockCargo assimilated(BlockPos pos) {
        return pos == null ? null : assimilated.get(pos.asLong());
    }

    BlockCargo removeAssimilated(BlockPos pos) {
        if (unverified || pos == null) {
            return null;
        }
        BlockCargo removed = assimilated.remove(pos.asLong());
        if (removed != null) {
            setDirty();
        }
        return removed;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        if (unverified) {
            throw new IllegalStateException("Cannot rewrite unverified storm damage data");
        }
        tag.putInt("Format", FORMAT);
        CompoundTag cellsTag = new CompoundTag();
        for (var entry : snapshot.entrySet()) {
            Section sec = entry.getKey();
            cellsTag.putLongArray(sec.x() + "," + sec.y() + "," + sec.z(), entry.getValue());
        }
        tag.put("DamagedCells", cellsTag);
        if (!assimilated.isEmpty()) {
            ListTag list = new ListTag();
            for (var entry : assimilated.entrySet()) {
                CompoundTag item = new CompoundTag();
                item.putLong("Pos", entry.getKey());
                item.put("Cargo", entry.getValue().save());
                list.add(item);
            }
            tag.put("Assimilated", list);
        }
        return tag;
    }
}
