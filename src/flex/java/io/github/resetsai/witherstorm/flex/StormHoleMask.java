package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import java.util.HashMap;
import net.minecraft.core.BlockPos;

/**
 * Incrementally maintained per-64^3-page primitive hole mask for zero-allocation EXACT repack.
 * Stores exact hole bits per page so removing one hole from an overlapping 3x3x3 neighborhood
 * can never corrupt an adjacent hole's coverage.
 */
final class StormHoleMask implements StormPatch.Owners {
    private static final class Page {
        final long[] words = new long[4096];
        int count;
    }

    private final HashMap<Long, Page> byPage = new HashMap<>();
    private boolean hasLast;
    private long lastKey;
    private Page lastPage;

    private static long pageKey(int x, int y, int z) {
        return BlockPos.asLong(x >> 6, y >> 6, z >> 6);
    }

    private static int rowIndex(int y, int z) {
        return (y & 63) | ((z & 63) << 6);
    }

    private Page pageFor(long pk, boolean create) {
        if (hasLast && pk == lastKey && (lastPage != null || !create)) {
            return lastPage;
        }
        Page page = create ? byPage.computeIfAbsent(pk, ignored -> new Page()) : byPage.get(pk);
        lastKey = pk;
        lastPage = page;
        hasLast = true;
        return page;
    }

    int pageCount() {
        return byPage.size();
    }

    boolean hasPageNear(long pk) {
        if (byPage.isEmpty()) return false;
        if (byPage.containsKey(pk)) return true;
        int px = BlockPos.getX(pk), py = BlockPos.getY(pk), pz = BlockPos.getZ(pk);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx | dy | dz) != 0 && byPage.containsKey(BlockPos.asLong(px + dx, py + dy, pz + dz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    void clear() {
        byPage.clear();
        hasLast = false;
        lastPage = null;
    }

    void setAll(long[] holes) {
        if (holes == null) {
            return;
        }
        for (long encoded : holes) {
            setExact(BlockPos.getX(encoded), BlockPos.getY(encoded), BlockPos.getZ(encoded));
        }
    }

    void replaceSection(long[] prev, long[] next) {
        if (prev != null) {
            for (long encoded : prev) {
                clearExact(BlockPos.getX(encoded), BlockPos.getY(encoded), BlockPos.getZ(encoded));
            }
        }
        setAll(next);
    }

    private void setExact(int x, int y, int z) {
        Page page = pageFor(pageKey(x, y, z), true);
        int row = rowIndex(y, z);
        long bit = 1L << (x & 63);
        if ((page.words[row] & bit) == 0L) {
            page.words[row] |= bit;
            page.count++;
        }
    }

    private void clearExact(int x, int y, int z) {
        long pk = pageKey(x, y, z);
        Page page = pageFor(pk, false);
        if (page == null) {
            return;
        }
        int row = rowIndex(y, z);
        long bit = 1L << (x & 63);
        if ((page.words[row] & bit) != 0L) {
            page.words[row] &= ~bit;
            if (--page.count == 0) {
                byPage.remove(pk);
                if (hasLast && pk == lastKey) {
                    lastPage = null;
                }
            }
        }
    }

    private boolean hasExact(int x, int y, int z) {
        Page page = pageFor(pageKey(x, y, z), false);
        return page != null && (page.words[rowIndex(y, z)] & (1L << (x & 63))) != 0L;
    }

    @Override
    public boolean include(int x, int y, int z) {
        int lx = x & 63;
        int ly = y & 63;
        int lz = z & 63;
        if (lx >= 1 && lx <= 62 && ly >= 1 && ly <= 62 && lz >= 1 && lz <= 62) {
            Page page = pageFor(pageKey(x, y, z), false);
            if (page == null) {
                return false;
            }
            long[] w = page.words;
            long mask = 7L << (lx - 1);
            int r = (ly - 1) | ((lz - 1) << 6);
            if ((w[r] & mask) != 0L || (w[r + 1] & mask) != 0L || (w[r + 2] & mask) != 0L) {
                return true;
            }
            r += 64;
            if ((w[r] & mask) != 0L || (w[r + 1] & mask) != 0L || (w[r + 2] & mask) != 0L) {
                return true;
            }
            r += 64;
            return (w[r] & mask) != 0L || (w[r + 1] & mask) != 0L || (w[r + 2] & mask) != 0L;
        }
        for (int i = x - 1; i <= x + 1; i++) {
            for (int j = y - 1; j <= y + 1; j++) {
                for (int k = z - 1; k <= z + 1; k++) {
                    if (hasExact(i, j, k)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
