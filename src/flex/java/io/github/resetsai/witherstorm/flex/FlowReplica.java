package io.github.resetsai.witherstorm.flex;

import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Client-only view of the current registered structure. No world mutation or independent flight clock. */
final class FlowReplica {
    static final int TIMEOUT = 12;
    private static final int HISTORY = 16;
    private static Level level;
    private static FlowReplica active;
    private UUID structure;
    private long serial, revision, received;
    private Anchor prior, latest;
    private final Vec3[] centerHistory = new Vec3[HISTORY];
    private int historyHead, historyCount;
    private LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();

    @FunctionalInterface interface Sink {
        void cube(UUID id,Vec3 center);
        default void cube(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            cube(unit.id(),center);
        }
        default void handoff(UUID id,Vec3 center) { cube(id,center); }
        default void handoff(FlowPath.Unit unit,Vec3 center,double tick,double radius,Vec3 ringCenter) {
            handoff(unit.id(),center);
        }
    }

    private record Anchor(long serial,long tick,Vec3 center,double radius) {}

    private static final class Track {
        final FlowPath.Unit unit;
        final int lag;
        final long since;
        long sampled;
        Vec3 from, to, shown;
        Track(FlowPath.Unit unit,long since) {
            this.unit = unit;
            this.lag = FlowPath.lagTicks(unit.id());
            this.since = since;
        }
    }

    static void receive(Level world,FlowPacket packet) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (world!=level) {
            active = new FlowReplica();
            level = world;
        }
        active.accept(packet,world.getGameTime());
    }

    static void clear() { active = null; level = null; }

    static FlowReplica view(Level world) {
        return active!=null && world==level && active.visible(world.getGameTime()) ? active : null;
    }

    static FlowPath.Hit pick(Level world,Vec3 from,Vec3 to) {
        var current = view(world);
        return current==null ? null : current.hit(from,to,world.getGameTime());
    }

    static UUID stageId(Level world) {
        var current = view(world);
        return current==null ? null : current.structure;
    }

    boolean accept(FlowPacket p,long now) {
        if (p.serial()<=serial) return false;
        boolean same = p.structure().equals(structure);
        if (p.center()==null) {
            if (same || structure==null) {
                structure = p.structure();
                serial = p.serial();
                forget();
            }
            return same;
        }
        if (p.base()>=0 && (!same || p.base()!=revision || latest==null
                || tracks.size()-p.removed().size()+p.added().size()>FlowPacket.LIMIT)) {
            forget();
            return false;
        }
        long nextSerial = p.serial();
        boolean continuous = same && visible(now) && latest.tick+1==p.tick();
        boolean sameTick = same && visible(now) && latest.tick==p.tick();
        if (p.base()<0) {
            var next = new LinkedHashMap<UUID,Track>();
            for (var unit : p.added()) {
                var old = (continuous || sameTick) ? tracks.get(unit.id()) : null;
                next.put(unit.id(),old!=null && old.unit.equals(unit) ? old : new Track(unit,nextSerial));
            }
            tracks = next;
        } else {
            for (var id : p.removed()) if (!tracks.containsKey(id)) {
                forget();
                return false;
            }
            for (var unit : p.added()) if (tracks.containsKey(unit.id()) && !p.removed().contains(unit.id())) {
                forget();
                return false;
            }
            for (var id : p.removed()) tracks.remove(id);
            for (var unit : p.added()) tracks.put(unit.id(),new Track(unit,nextSerial));
        }
        serial = nextSerial;
        prior = continuous ? latest : sameTick ? prior : null;
        latest = new Anchor(serial,p.tick(),p.center(),p.radius());
        if (continuous) {
            historyHead = (historyHead+1)&(HISTORY-1);
            centerHistory[historyHead] = p.center();
            if (historyCount<HISTORY) historyCount++;
        } else if (sameTick) {
            centerHistory[historyHead] = p.center();
        } else {
            historyHead = 0;
            centerHistory[0] = p.center();
            historyCount = 1;
        }
        structure = p.structure();
        revision = p.revision();
        received = now;
        return true;
    }

    private void forget() {
        tracks.clear();
        prior = latest = null;
        historyHead = historyCount = 0;
        revision = 0;
    }

    private Vec3 laggedCenter(int stepsBack) {
        if (historyCount<=0) return latest.center;
        int clamped = Math.min(stepsBack,historyCount-1);
        return centerHistory[(historyHead-clamped)&(HISTORY-1)];
    }

    boolean visible(long now) { return latest!=null && now>=received && now-received<=TIMEOUT && !tracks.isEmpty(); }

    // Only interpolate between two consecutive accepted positions. Drops, cold joins, gaps and
    // motion restarts snap to the latest authoritative point, never extrapolate through a wall.
    int draw(long now,double partial,Sink sink) {
        if (!visible(now)) return 0;
        double fraction = now>received ? 1 : Math.clamp(partial,0,1);
        double interpTick = prior==null ? latest.tick : prior.tick+(latest.tick-prior.tick)*fraction;
        for (var track : tracks.values()) {
            if (track.sampled!=latest.serial) {
                var endCenter = laggedCenter(track.lag);
                var end = FlowPath.position(track.unit,endCenter,latest.radius,latest.tick);
                if (prior==null || track.since>prior.serial) {
                    track.from = end;
                } else if (track.sampled==prior.serial) {
                    track.from = track.to;
                } else {
                    var priorCenter = laggedCenter(track.lag+1);
                    track.from = FlowPath.position(track.unit,priorCenter,prior.radius,prior.tick);
                }
                track.to = end;
                track.sampled = latest.serial;
            }
            track.shown = track.from==track.to ? track.to : track.from.lerp(track.to,fraction);
            var ringCenter = laggedCenter(track.lag);
            if (track.unit.peel()!=null && track.unit.source().equals(track.shown))
                sink.handoff(track.unit,track.shown,interpTick,latest.radius,ringCenter);
            else sink.cube(track.unit,track.shown,interpTick,latest.radius,ringCenter);
        }
        return tracks.size();
    }

    FlowPath.Hit hit(Vec3 from,Vec3 to,long now) {
        if (!visible(now) || !FlowPath.valid(from) || !FlowPath.valid(to)) return null;
        FlowPath.Hit best = null;
        for (var track : tracks.values()) if (track.shown!=null && FlowPath.visualPhase(track.unit.visual())!=FlowPath.PHASE_OVERCAP_SHRED)
            best = FlowPath.nearer(best,track.unit.id(),track.shown,from,to);
        return best;
    }
}
