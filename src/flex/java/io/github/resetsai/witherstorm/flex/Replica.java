package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.world.level.Level;

/** Only client payloads populate this view, including on an integrated server. */
final class Replica {
    private static Replica current;
    private static Replica carried;
    private static long clientTicks;
    private static Level boarding;
    private static long deadline;
    final Level world;
    final UUID id;
    final long version, revision, received;
    final ProjectedGrid grid;
    final ProjectedGrid previous;

    private Replica(Level world, FramePacket packet, Replica before) {
        this.world = world;
        id = packet.id();
        version = packet.version();
        revision = packet.revision();
        received = clientTicks;
        boolean continuous = before != null && version == before.version+1;
        var cells = before == null ? null : before.grid.cells;
        // A periodic full baseline must not force a static model rebuild.
        if (before == null || revision != before.revision) cells = packet.apply(cells);
        grid = new ProjectedGrid(cells, Lattice.accept(null, Lattice.workshop(packet.pose())));
        previous = continuous ? before.grid : grid;
    }

    static void receive(Level world, FramePacket packet) {
        if (!world.isClientSide || world.dimension() != Level.OVERWORLD) return;
        // A delayed packet can revive an exact baseline. Do not lose the baseline on a vanilla clock jump.
        var before = current != null && current.world == world ? current : null;
        if (before != null && !before.id.equals(packet.id())) before = null;
        if (packet.pose() == null) {
            if (before != null && packet.version() >= before.version) current = null;
            return;
        }
        if (before != null && packet.version() <= before.version) return;
        if (packet.baseRevision() >= 0 && (before == null || packet.baseRevision() != before.revision)) {
            current = null; // Ignore deltas until next full baseline. Never render stale occupancy.
            return;
        }
        current = new Replica(world,packet,before);
    }

    static Replica get(Level world) {
        return current != null && current.world == world && clientTicks-current.received < 40 ? current : null;
    }

    static void tick() { clientTicks++; }

    static void clear() { current = carried = null; boarding = null; }

    static void landing(Level level,boolean waiting) {
        boarding = waiting ? level : null;
        deadline = clientTicks + Landings.TIMEOUT;
    }

    static boolean waiting(Level level) { return boarding == level && clientTicks < deadline; }

    static ProjectedGrid consumePrevious(Replica view) {
        var old = carried;
        carried = view;
        if (view == null || view == old || old == null || old.world != view.world || !old.id.equals(view.id)
                || view.version <= old.version || view.version-old.version > 6) return null;
        return old.grid;
    }

    Lattice renderMap(double partial) {
        return previous.map.between(grid.map,partial);
    }
}
