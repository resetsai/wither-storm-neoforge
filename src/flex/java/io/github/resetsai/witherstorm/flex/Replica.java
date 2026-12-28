package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.world.level.Level;

/** Only client payloads populate this view, including on an integrated server. */
final class Replica {
    private static Replica current;
    private static Replica carried;
    final Level world;
    final UUID id;
    final long version, revision, received;
    final PoseSample pose, prior;
    final ProjectedGrid grid;
    final ProjectedGrid previous;

    private Replica(Level world, FramePacket packet, Replica before) {
        this.world = world;
        id = packet.id();
        version = packet.version();
        revision = packet.revision();
        received = world.getGameTime();
        pose = packet.pose();
        boolean continuous = before != null && version == before.version+1;
        prior = continuous ? before.pose : pose;
        var cells = before == null ? null : before.grid.cells;
        // A periodic full baseline must not force a static model rebuild.
        if (before == null || revision != before.revision) cells = packet.apply(cells);
        grid = new ProjectedGrid(cells, Lattice.accept(null, Lattice.workshop(pose)));
        previous = continuous ? before.grid : grid;
    }

    static void receive(Level world, FramePacket packet) {
        if (!world.isClientSide || world.dimension() != Level.OVERWORLD) return;
        var before = get(world);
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
        return current != null && current.world == world && world.getGameTime()-current.received < 30 ? current : null;
    }

    static void clear() { current = carried = null; }

    static ProjectedGrid consumePrevious(Replica view) {
        var old = carried;
        carried = view;
        if (view == null || view == old || old == null || old.world != view.world || !old.id.equals(view.id)
                || view.version <= old.version || view.version-old.version > 6) return null;
        return old.grid;
    }

    Lattice renderMap(double partial) {
        if (pose == prior) return grid.map;
        return Lattice.accept(grid.map, Lattice.workshop(prior.interpolate(pose,partial)));
    }
}
