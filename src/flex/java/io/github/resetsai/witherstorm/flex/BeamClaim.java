package io.github.resetsai.witherstorm.flex;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.core.BlockPos;

/** Per-cell ownership lease registry preventing concurrent eye beams and tendrils from double-debiting the same block. */
final class BeamClaim {
    static final long TTL_TICKS = StormLift.GRACE_TICKS;

    private record Entry(int group, long lastTick) {}

    private final HashMap<BlockPos, Entry> claims = new HashMap<>();

    private void prune(long tick) {
        Iterator<Map.Entry<BlockPos, Entry>> it = claims.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (tick - e.lastTick() > TTL_TICKS) {
                it.remove();
            }
        }
    }

    boolean tryAcquire(BlockPos pos, int group, long tick) {
        if (pos == null) {
            return false;
        }
        prune(tick);
        BlockPos key = pos.immutable();
        Entry existing = claims.get(key);
        if (existing != null && existing.group() != group) {
            return false;
        }
        claims.put(key, new Entry(group, tick));
        return true;
    }

    boolean tryAcquireAll(Collection<BlockPos> cells, int group, long tick) {
        if (cells == null || cells.isEmpty()) {
            return false;
        }
        prune(tick);
        for (BlockPos pos : cells) {
            if (pos == null) {
                return false;
            }
            Entry existing = claims.get(pos);
            if (existing != null && existing.group() != group) {
                return false;
            }
        }
        Entry entry = new Entry(group, tick);
        for (BlockPos pos : cells) {
            claims.put(pos.immutable(), entry);
        }
        return true;
    }

    void renewGroup(int group, long tick) {
        prune(tick);
        Entry renewed = new Entry(group, tick);
        for (Map.Entry<BlockPos, Entry> entry : claims.entrySet()) {
            if (entry.getValue().group() == group) {
                entry.setValue(renewed);
            }
        }
    }

    boolean release(BlockPos pos, int group) {
        if (pos == null) {
            return false;
        }
        Entry existing = claims.get(pos);
        if (existing != null && existing.group() == group) {
            claims.remove(pos);
            return true;
        }
        return false;
    }

    void releaseGroup(int group) {
        claims.values().removeIf(e -> e.group() == group);
    }

    void clear() {
        claims.clear();
    }

    boolean claimedByOther(BlockPos pos, int group, long tick) {
        int current = owner(pos, tick);
        return current >= 0 && current != group;
    }

    int owner(BlockPos pos, long tick) {
        if (pos == null) {
            return -1;
        }
        prune(tick);
        Entry existing = claims.get(pos);
        return existing == null ? -1 : existing.group();
    }

    /** Returns raw unpruned entry count; use {@link #size(long)} for active non-expired claims at {@code tick}. */
    int size() {
        return claims.size();
    }

    int size(long tick) {
        prune(tick);
        return claims.size();
    }
}
