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
    private final long motions;
    private final PoseSample pose;
    final ProjectedGrid grid;
    final ProjectedGrid previous;
    final FramePacket.Cargo cargo, priorCargo;

    private Replica(Level world, FramePacket packet, Replica before) {
        this.world = world;
        id = packet.id();
        version = packet.version();
        revision = packet.revision();
        received = clientTicks;
        boolean continuous = before != null && version == before.version+1;
        pose = packet.pose();
        // SweepGuard can keep a pose stationary while the local client catches up.
        // Consume time for such a frame, but do not spend a physical displacement.
        motions = before == null ? 0 : before.motions + (!continuous ? RideHistory.MAX_BATCH + 1
                : pose.equals(before.pose) ? 0 : 1);
        var cells = before == null ? null : before.grid.cells;
        // A periodic full baseline must not force a static model rebuild.
        if (before == null || revision != before.revision) cells = packet.apply(cells);
        grid = new ProjectedGrid(cells, Lattice.accept(null, Lattice.workshop(packet.pose(),packet.arm())));
        previous = continuous ? before.grid : grid;
        cargo = packet.cargo();
        priorCargo = continuous && cargo != null && before.cargo != null && cargo.id().equals(before.cargo.id())
                ? before.cargo : cargo;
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
        current.alignItem();
    }

    static Replica get(Level world) {
        return current != null && current.world == world && clientTicks-current.received < 40 ? current : null;
    }

    private void alignItem() {
        if (cargo == null || clientTicks-received > 3) return;
        var entity = world.getEntity(cargo.entity());
        if (!(entity instanceof net.minecraft.world.entity.item.ItemEntity item)
                || !item.isAlive() || !item.getUUID().equals(cargo.id())) return;
        // Interpolate the actual tracked item over the same two server frames as the contact faces.
        var old = priorCargo.feet();
        item.xo = item.xOld = old.x;
        item.yo = item.yOld = old.y;
        item.zo = item.zOld = old.z;
        item.setPos(cargo.feet());
        item.setDeltaMovement(0,item.getGravity(),0);
    }

    static void tick() {
        clientTicks++;
        if (current != null) current.alignItem();
    }

    static void clear() { current = carried = null; boarding = null; }

    static void landing(Level level,boolean waiting) {
        // Give the just-arrived baseline one client tick before resuming vanilla gravity.
        boarding = level;
        deadline = clientTicks + (waiting ? Landings.TIMEOUT : 2);
    }

    static boolean waiting(Level level) { return boarding == level && clientTicks < deadline; }

    static ProjectedGrid consumePrevious(Replica view) {
        var old = carried;
        carried = view;
        if (view == null || view == old || old == null || old.world != view.world || !old.id.equals(view.id)
                || view.version <= old.version || view.version-old.version > RideHistory.MAX_SPAN
                || view.motions < old.motions || view.motions-old.motions > RideHistory.MAX_BATCH
                || view.version-old.version > RideHistory.MAX_BATCH && old.revision != view.revision) return null;
        return old.grid;
    }

    Lattice renderMap(double partial) {
        return previous.map.between(grid.map,partial);
    }
}
