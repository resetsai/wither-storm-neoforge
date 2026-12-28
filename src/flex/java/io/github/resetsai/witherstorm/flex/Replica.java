package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.world.level.Level;

/** Only client payloads populate this view, including on an integrated server. */
final class Replica {
    private static final boolean PROFILE_RIDE = Boolean.getBoolean("witherstorm.profileRide");
    private static Replica current;
    private static Replica carried;
    private static long clientTicks;
    private static Level boarding;
    private static long deadline;
    final Level world;
    final UUID id;
    final long version, revision, received;
    private final RideHistory.Window window;
    private final PoseSample pose;
    private final double leftStretch;
    final ProjectedGrid grid;
    final ProjectedGrid previous;
    final FramePacket.Cargo cargo, priorCargo;

    private Replica(Level world, FramePacket packet, Replica before, Lattice map) {
        this.world = world;
        id = packet.id();
        version = packet.version();
        revision = packet.revision();
        received = clientTicks;
        boolean continuous = before != null && version == before.version+1;
        // A fresh baseline can restore a different neck pose without intermediate material sweeps.
        if (continuous && packet.layout()==GridLayout.BODY)
            continuous=before.grid.map.withinStep(map,.22+1e-8) && before.grid.map.safeTo(map);
        pose = packet.pose();
        leftStretch = packet.leftStretch();
        // SweepGuard can keep a pose stationary while the local client catches up.
        // Consume time for such a frame, but do not spend a physical displacement.
        window = !continuous ? RideHistory.Window.first(version)
                : before.window.next(version,leftStretch!=before.leftStretch || !pose.equals(before.pose));
        var cells = before == null ? null : before.grid.cells;
        // A periodic full baseline must not force a static model rebuild.
        if (before == null || revision != before.revision) cells = packet.apply(cells);
        grid = new ProjectedGrid(cells,map);
        previous = continuous ? before.grid : grid;
        cargo = packet.cargo();
        priorCargo = continuous && cargo != null && before.cargo != null && cargo.id().equals(before.cargo.id())
                ? before.cargo : cargo;
    }

    static void receive(Level world, FramePacket packet) {
        if (!world.isClientSide || world.dimension() != Level.OVERWORLD) return;
        var old = current;
        current = next(world,packet,old);
        if (current!=null && current!=old) current.alignItem();
    }

    /** Apply a frame without touching client globals. Never interpolate different material charts. */
    static Replica next(Level world,FramePacket packet,Replica old) {
        // A delayed packet can revive an exact baseline. Do not lose the baseline on a vanilla clock jump.
        var before = old!=null && old.world==world && old.id.equals(packet.id()) ? old : null;
        if (packet.pose()==null) return before!=null && packet.version()>=before.version ? null : old;
        if (before!=null && packet.version()<=before.version) return old;
        if (before!=null && !before.grid.cells.matches(packet.layout())) before = null;
        if (packet.baseRevision()>=0 && (before==null || packet.baseRevision()!=before.revision))
            return null; // Ignore deltas until next full baseline. Never render stale occupancy.
        if (packet.layout()==GridLayout.BODY && before!=null && packet.revision()<before.revision) return old;
        Lattice map;
        try {
            map=packet.map();
        } catch (IllegalStateException unsafe) {
            if (packet.layout()!=GridLayout.BODY) throw unsafe;
            return null;
        }
        return new Replica(world,packet,before,map);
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
        if (PROFILE_RIDE && view != null && old != null && view.version > old.version+1)
            com.mojang.logging.LogUtils.getLogger().info(
                    "FLEX_RIDE_BATCH from={} to={} span={} motions={} revision={}/{} last={} eligible={}",
                    old.version,view.version,view.version-old.version,view.window.motions()-old.window.motions(),
                    old.revision,view.revision,view.window.lastMotion(),view.follows(old));
        return view != null && old != null && view.follows(old) ? old.grid : null;
    }

    boolean follows(Replica old) {
        return world == old.world && id.equals(old.id)
                && window.follows(old.window,grid.cells == old.grid.cells);
    }

    Lattice renderMap(double partial) {
        return previous.map.between(grid.map,partial);
    }
}
