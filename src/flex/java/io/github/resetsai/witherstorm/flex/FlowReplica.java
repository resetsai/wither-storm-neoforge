package io.github.resetsai.witherstorm.flex;

import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Client-only view of the current registered structure. No world mutation or independent flight clock. */
final class FlowReplica {
    static final int TIMEOUT = 12;
    private static Level level;
    private static FlowReplica active;
    private UUID structure;
    private long serial, revision, received;
    private Anchor prior, latest;
    private LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();

    @FunctionalInterface interface Sink {
        void cube(UUID id,Vec3 center);
        default void cube(UUID id,Vec3 center,byte look,long age) { cube(id,center); }
        default void handoff(UUID id,Vec3 center) { cube(id,center); }
    }

    private record Anchor(long serial,long tick,Vec3 center,double radius,java.util.List<Vec3> lag) {
        Vec3 position(FlowPath.Unit unit) {
            RingDisk.adopt(lag.toArray(Vec3[]::new));
            return FlowPath.position(unit,center,radius,tick);
        }
    }

    private static final class Track {
        final FlowPath.Unit unit;
        final long since;
        long sampled;
        Vec3 from, to, shown;
        Track(FlowPath.Unit unit,long since) { this.unit = unit; this.since = since; }
    }

    static void receive(Level world,FlowPacket packet) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (world!=level) {
            active = new FlowReplica();
            level = world;
            RingDisk.clear();
            RingWave.clear();
        }
        if (packet.center()==null) {
            RingDisk.clear();
            RingWave.clear();
        } else {
            RingDisk.adopt(packet.lag().toArray(Vec3[]::new));
            RingWave.adopt(packet.pulse());
        }
        active.accept(packet,world.getGameTime());
    }

    static void clear() { active = null; level = null; RingDisk.clear(); RingWave.clear(); }

    static FlowReplica view(Level world) {
        return active!=null && world==level && active.visible(world.getGameTime()) ? active : null;
    }

    static FlowPath.Hit pick(Level world,Vec3 from,Vec3 to) {
        var current = view(world);
        return current==null ? null : current.hit(from,to,world.getGameTime());
    }

    boolean accept(FlowPacket p,long now) {
        if (p.serial()<=serial) return false;
        serial = p.serial();
        boolean same = p.structure().equals(structure);
        if (p.center()==null) {
            if (same) forget();
            return same;
        }
        if (p.base()>=0 && (!same || p.base()!=revision || latest==null
                || tracks.size()-p.removed().size()+p.added().size()>FlowPacket.LIMIT)) {
            forget();
            return false;
        }
        boolean continuous = same && visible(now) && latest.tick+1==p.tick();
        if (p.base()<0) {
            var next = new LinkedHashMap<UUID,Track>();
            for (var unit : p.added()) {
                var old = continuous ? tracks.get(unit.id()) : null;
                next.put(unit.id(),old!=null && old.unit.equals(unit) ? old : new Track(unit,serial));
            }
            tracks = next;
        } else {
            for (var id : p.removed()) if (tracks.remove(id)==null) {
                forget();
                return false;
            }
            for (var unit : p.added()) if (tracks.putIfAbsent(unit.id(),new Track(unit,serial))!=null) {
                forget();
                return false;
            }
        }
        prior = continuous ? latest : null;
        latest = new Anchor(serial,p.tick(),p.center(),p.radius(),RingDisk.lagList());
        structure = p.structure();
        revision = p.revision();
        received = now;
        return true;
    }

    private void forget() {
        tracks.clear();
        prior = latest = null;
        revision = 0;
    }

    boolean visible(long now) { return latest!=null && now>=received && now-received<=TIMEOUT && !tracks.isEmpty(); }

    // Only interpolate between two consecutive accepted positions. Drops, cold joins, gaps and
    // motion restarts snap to the latest authoritative point, never extrapolate through a wall.
    int draw(long now,double partial,Sink sink) {
        if (!visible(now)) return 0;
        double fraction = now>received ? 1 : Math.clamp(partial,0,1);
        for (var track : tracks.values()) {
            if (track.sampled!=latest.serial) {
                var end = latest.position(track.unit);
                track.from = prior==null || track.since>prior.serial ? end
                        : track.sampled==prior.serial ? track.to : prior.position(track.unit);
                track.to = end;
                track.sampled = latest.serial;
            }
            track.shown = track.from==track.to ? track.to : track.from.lerp(track.to,fraction);
            if (track.unit.peel()!=null && track.unit.source().equals(track.shown))
                sink.handoff(track.unit.id(),track.shown);
            else sink.cube(track.unit.id(),track.shown,track.unit.look(),Math.max(0,latest.tick-track.unit.born()));
        }
        return tracks.size();
    }

    FlowPath.Hit hit(Vec3 from,Vec3 to,long now) {
        if (!visible(now) || !FlowPath.valid(from) || !FlowPath.valid(to)) return null;
        FlowPath.Hit best = null;
        for (var track : tracks.values()) if (track.shown!=null)
            best = FlowPath.nearer(best,track.unit.id(),track.shown,RingDisk.drawScale(track.unit.look()),from,to);
        return best;
    }
}
