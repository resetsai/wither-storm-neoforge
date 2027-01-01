package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Structural connectivity predicate for full-body 1:1 repair (R3-5).
 * Runs a bounded 6-axial BFS strictly over loaded chunks via {@link BodyWounds#liveState}
 * ({@code getChunkNow} only — zero synchronous chunk loads). Fails closed on cold, unknown,
 * glass-lined, non-authored, or isolated small islands.
 */
final class BodyConnectivity {
    static final int MIN_COMPONENT_MASS = 64;
    private static final Direction[] AXIAL = Direction.values();

    private final ServerLevel level;
    private final BodyWounds wounds;
    private final StormVolume volume;
    private final StormVolume.Bounds coreBounds;
    private final BlockState[] palette;
    private final Map<BlockPos, Boolean> cache = new HashMap<>();

    BodyConnectivity(ServerLevel level, BodyWounds wounds, StormVolume volume) {
        this.level = Objects.requireNonNull(level, "level");
        this.wounds = Objects.requireNonNull(wounds, "wounds");
        this.volume = Objects.requireNonNull(volume, "volume");
        this.coreBounds = volume.coreBounds();
        this.palette = wounds.paletteFor(volume);
    }

    Predicate<BlockPos> predicate() {
        return this::isConnected;
    }

    boolean isConnected(BlockPos start) {
        if (start == null) {
            return false;
        }
        BlockPos key = start.immutable();
        Boolean cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        if (!isIntactStructural(key)) {
            cache.put(key, Boolean.FALSE);
            return false;
        }
        if (coreBounds.contains(key.getX(), key.getY(), key.getZ())) {
            cache.put(key, Boolean.TRUE);
            return true;
        }

        Set<BlockPos> visited = new HashSet<>(MIN_COMPONENT_MASS * 2);
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(MIN_COMPONENT_MASS);
        visited.add(key);
        queue.add(key);

        boolean connected = false;
        while (!queue.isEmpty() && visited.size() < MIN_COMPONENT_MASS) {
            BlockPos cur = queue.poll();
            if (coreBounds.contains(cur.getX(), cur.getY(), cur.getZ())
                    || visited.size() >= MIN_COMPONENT_MASS) {
                connected = true;
                break;
            }
            for (Direction dir : AXIAL) {
                BlockPos next = cur.relative(dir);
                if (visited.contains(next)) {
                    continue;
                }
                Boolean prior = cache.get(next);
                if (prior != null) {
                    if (prior) {
                        connected = true;
                        break;
                    }
                    continue;
                }
                if (!isIntactStructural(next)) {
                    continue;
                }
                visited.add(next);
                if (coreBounds.contains(next.getX(), next.getY(), next.getZ())
                        || visited.size() >= MIN_COMPONENT_MASS) {
                    connected = true;
                    break;
                }
                queue.add(next);
            }
            if (connected) {
                break;
            }
        }

        if (connected) {
            for (BlockPos p : visited) {
                cache.put(p, Boolean.TRUE);
            }
        } else {
            // Component exhausted below MIN_COMPONENT_MASS without hitting coreBounds: cache false.
            for (BlockPos p : visited) {
                cache.put(p, Boolean.FALSE);
            }
        }
        return connected;
    }

    private boolean isIntactStructural(BlockPos pos) {
        if (wounds.isUnknown(pos) || wounds.isUnknownCell(pos)
                || wounds.containsWound(pos) || wounds.isPersistentlyDamaged(pos)) {
            return false;
        }
        int baseState = volume.stateAt(pos.getX(), pos.getY(), pos.getZ());
        if (baseState <= 0 || baseState >= palette.length) {
            return false;
        }
        BlockState live = BodyWounds.liveState(level, pos);
        if (live == null || live.isAir() || live.is(Blocks.GLASS)) {
            return false;
        }
        if (live.hasBlockEntity() || !live.getFluidState().isEmpty() || live.isSignalSource() || live.is(Blocks.REDSTONE_LAMP)) {
            return false;
        }
        return live.equals(palette[baseState]);
    }
}
