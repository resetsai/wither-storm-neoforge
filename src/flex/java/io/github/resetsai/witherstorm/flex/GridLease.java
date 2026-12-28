package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.world.chunk.TicketController;

/** Tickets are derived from the registry on activation. Never revive stale leases after a crash. */
final class GridLease implements AutoCloseable {
    static final TicketController CONTROLLER = new TicketController(
            ResourceLocation.fromNamespaceAndPath("witherstorm", "workshop"),
            (level, tickets) -> tickets.getEntityTickets().keySet().forEach(tickets::removeAllTickets));

    final ServerLevel grid;
    private final UUID owner;
    private final ArrayList<ChunkPos> chunks = new ArrayList<>();

    GridLease(ServerLevel grid, UUID owner, BlockPos origin, boolean arm) {
        this(grid,owner,origin,GridLayout.of(arm));
    }

    GridLease(ServerLevel grid, UUID owner, BlockPos origin, GridLayout layout) {
        this.grid = grid;
        this.owner = owner;
        ChunkPos first = new ChunkPos(origin.offset(layout.min()));
        ChunkPos last = new ChunkPos(origin.offset(layout.max()));
        try {
            for (int x = first.x; x <= last.x; x++) for (int z = first.z; z <= last.z; z++) {
                if (!CONTROLLER.forceChunk(grid, owner, x, z, true, true))
                    throw new IllegalStateException("区块票已被占用");
                chunks.add(new ChunkPos(x, z));
            }
        } catch (RuntimeException ex) {
            close();
            throw ex;
        }
    }

    boolean ready() {
        for (ChunkPos chunk : chunks) {
            if (!grid.shouldTickBlocksAt(chunk.toLong()) || !grid.isPositionEntityTicking(chunk.getMiddleBlockPosition(110)))
                return false;
        }
        return !chunks.isEmpty();
    }

    int size() { return chunks.size(); }

    @Override public void close() {
        boolean missing = false;
        for (ChunkPos chunk : chunks)
            if (!CONTROLLER.forceChunk(grid, owner, chunk.x, chunk.z, false, true)) missing = true;
        chunks.clear();
        if (missing) throw new IllegalStateException("一张工作区票据已提前丢失");
    }
}
