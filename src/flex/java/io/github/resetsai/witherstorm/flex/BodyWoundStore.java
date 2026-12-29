package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Dimension SavedData for the sparse authored wound list. Never stores blocks or inventories.
 * An unreadable file is left untouched; the in-memory book stays unverified until a later reload.
 */
final class BodyWoundStore extends SavedData {
    static final String FILE = "body_wounds";
    private static BodyWoundStore active;
    private static ServerLevel body;
    private BodyWoundBook book;
    private boolean unverified;

    private BodyWoundStore(BodyWoundBook book) {
        this.book = book;
    }

    BodyWoundBook book() {
        return book;
    }

    boolean unverified() {
        return unverified;
    }

    static BodyWoundStore open(ServerLevel level) {
        if (body != level) {
            body = level;
            active = null;
        }
        if (active != null) return active;
        var asset = StormAssets.load();
        if (!asset.isDone() || asset.isCompletedExceptionally()) {
            var pending = new BodyWoundStore(null);
            pending.unverified = true;
            return pending;
        }
        var volume = asset.join().design().volume();
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        var data = DimensionType.getStorageFolder(level.dimension(), root).resolve("data");
        active = load(level.getDataStorage(), data, volume);
        return active;
    }

    static BodyWoundStore load(DimensionDataStorage storage, Path directory, io.github.resetsai.witherstorm.flex.volume.StormVolume volume) {
        var factory = new Factory<>(() -> fresh(volume), (tag, provider) -> read(tag, volume));
        var store = storage.get(factory, FILE);
        if (store != null) return store;
        var created = fresh(volume);
        if (Files.notExists(directory.resolve(FILE + ".dat"), LinkOption.NOFOLLOW_LINKS)) return created;
        return created.reject("unreadable data");
    }

    private static BodyWoundStore fresh(io.github.resetsai.witherstorm.flex.volume.StormVolume volume) {
        return new BodyWoundStore(new BodyWoundBook(volume));
    }

    private static BodyWoundStore read(CompoundTag tag, io.github.resetsai.witherstorm.flex.volume.StormVolume volume) {
        var store = fresh(volume);
        try {
            store.book.read(tag);
            return store;
        } catch (RuntimeException failure) {
            return store.reject(failure.getMessage());
        }
    }

    private BodyWoundStore reject(String why) {
        unverified = true;
        book = null;
        LogUtils.getLogger().warn("FLEX_BODY_WOUND unverified file={}.dat reason={} 原记录已保留，修复后重开世界",
                FILE, why);
        return this;
    }

    void persist(ServerLevel level) {
        if (unverified || book == null) throw new IllegalStateException("Cannot rewrite unverified wound data");
        var snapshot = book.save();
        var probe = new BodyWoundBook(book.volume());
        probe.read(snapshot);
        if (probe.woundCount() != book.woundCount())
            throw new IllegalStateException("Wound snapshot read-back mismatch");
        level.getDataStorage().set(FILE, this);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        if (unverified || book == null) throw new IllegalStateException("Cannot rewrite unverified wound data");
        var saved = book.save();
        tag.putInt("Format", saved.getInt("Format"));
        tag.putString("Sha256", saved.getString("Sha256"));
        tag.put("Sections", saved.get("Sections"));
        return tag;
    }

    static void close(MinecraftServer server) {
        if (body != null && body.getServer() == server) {
            active = null;
            body = null;
        }
    }
}
