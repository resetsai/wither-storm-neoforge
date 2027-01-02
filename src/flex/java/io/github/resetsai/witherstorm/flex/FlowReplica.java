package io.github.resetsai.witherstorm.flex;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Client-only view of the current registered structure. No world mutation or independent flight clock. */
final class FlowReplica {
    static final int TIMEOUT = 12;
    static final int CLIENT_RESYNC_COOLDOWN_TICKS = 10;
    static final int PAGE_TIMEOUT_TICKS = 20;
    private static final int HISTORY = 16;
    private static Level level;
    private static FlowReplica active;
    private static WakePoseLookup wakeLookup;
    private static ResyncSink resyncSink;
    static volatile long lastWakeTick = Long.MIN_VALUE;
    static volatile int lastWakeCapsules, lastWakeDisplaced;

    private UUID structure;
    private long serial, revision, received;
    private Anchor prior, latest;
    private final Vec3[] centerHistory = new Vec3[HISTORY];
    private int historyHead, historyCount;
    private LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();
    private final FlowSparks sparks = new FlowSparks();
    private final TentacleWake wake = new TentacleWake();
    private long wakeRecordedSerial = -1L;
    private TentacleWake.Pose wakeRecordedPose;
    private boolean wakeActive;
    private long wakeEpoch;
    private long lastTelemetrySerial = -1L;
    private final Vector3d sparkScratch = new Vector3d();
    private double lastSparkTick = Double.NaN;
    private long shownTick = Long.MIN_VALUE;
    private float shownPartial = 1.0F;
    private ResyncSink instanceResyncSink;
    private long lastResyncClientTick = Long.MIN_VALUE;
    private PageAssembler assembler;

    @FunctionalInterface interface WakePoseLookup {
        TentacleWake.Pose pose(UUID structureId, long flowTick);
    }

    @FunctionalInterface interface ResyncSink {
        void request(UUID structure, long lastSerial, long lastRevision, byte reason);
    }

    private static final class PageAssembler {
        final UUID structure;
        final long pageId, revision;
        final int pageCount;
        final LinkedHashMap<UUID,FlowPath.Unit> staged = new LinkedHashMap<>();
        int expectedIndex;
        long lastUpdate;

        PageAssembler(UUID structure,long pageId,long revision,int pageCount,long now) {
            this.structure = structure;
            this.pageId = pageId;
            this.revision = revision;
            this.pageCount = pageCount;
            this.lastUpdate = now;
        }
    }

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
        long sampled, projSerial = -1L, wakeEpoch = -1L;
        boolean sparkEmitted;
        FlowPath.TargetProjector cachedProj;
        double cachedTick = Double.NaN, cachedFrac = Double.NaN;
        Vec3 from, to, shown;
        float shownPartial = 1.0F;
        Track(FlowPath.Unit unit,long since) {
            this.unit = unit;
            this.lag = FlowPath.lagTicks(unit.id());
            this.since = since;
        }
    }

    static void setWakePoseLookup(WakePoseLookup lookup) { wakeLookup = lookup; }
    static void setResyncSink(ResyncSink sink) { resyncSink = sink; }
    void setInstanceResyncSink(ResyncSink sink) { instanceResyncSink = sink; }

    static void receive(Level world,FlowPacket packet) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (world!=level) {
            active = new FlowReplica();
            level = world;
        }
        active.accept(packet,world.getGameTime(),wakeLookup);
    }

    static void clear() {
        if (active!=null) active.sparks.clear();
        active = null;
        level = null;
        lastWakeTick = Long.MIN_VALUE;
        lastWakeCapsules = 0;
        lastWakeDisplaced = 0;
    }

    static FlowReplica view(Level world) {
        return active!=null && world==level && active.visible(world.getGameTime()) ? active : null;
    }

    record Pick(FlowPath.Hit hit,long sampleTick,float samplePartial) {}

    static FlowPath.Hit pick(Level world,Vec3 from,Vec3 to) {
        var current = view(world);
        return current==null ? null : current.hit(from,to,world.getGameTime());
    }

    static Pick pickSample(Level world,Vec3 from,Vec3 to) {
        var current = view(world);
        return current==null ? null : current.hitSample(from,to,world.getGameTime());
    }

    static UUID stageId(Level world) {
        var current = view(world);
        return current==null ? null : current.structure;
    }

    FlowSparks sparks() { return sparks; }
    long receivedTick() { return received; }
    long flowTick() { return latest==null ? Long.MIN_VALUE : latest.tick; }
    long shownTick() { return shownTick>=0L ? shownTick : flowTick(); }
    float shownPartial() { return shownTick>=0L ? shownPartial : 1.0F; }
    TentacleWake wake() { return wake; }

    boolean accept(FlowPacket p,long now) {
        return accept(p,now,null);
    }

    boolean accept(FlowPacket p,long now,WakePoseLookup poseLookup) {
        if (p.serial()<=serial) return false;
        boolean same = p.structure().equals(structure);
        if (p.center()==null) {
            if (same || structure==null) {
                structure = p.structure();
                serial = p.serial();
                assembler = null;
                forget();
            }
            return same;
        }
        if (p.isPaged()) {
            return acceptPage(p,now,poseLookup);
        }
        if (p.base()<0) assembler = null;
        if (p.base()>=0 && (!same || p.base()!=revision || latest==null
                || tracks.size()-p.removed().size()+p.added().size()>FlowPacket.LIMIT)) {
            forget();
            maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_BASE_MISMATCH);
            return false;
        }
        long nextSerial = p.serial();
        long prevTick = latest!=null ? latest.tick : Long.MIN_VALUE;
        boolean continuous = same && visible(now) && latest.tick+1==p.tick();
        boolean sameTick = same && visible(now) && latest.tick==p.tick();
        if (p.base()<0) {
            var next = new LinkedHashMap<UUID,Track>();
            for (var unit : p.added()) {
                var old = (continuous || sameTick) ? tracks.get(unit.id()) : null;
                if (old!=null && old.unit.equals(unit)) {
                    next.put(unit.id(),old);
                } else {
                    var fresh = new Track(unit,nextSerial);
                    if (old!=null && Objects.equals(old.unit.target(),unit.target())) fresh.sparkEmitted = old.sparkEmitted;
                    next.put(unit.id(),fresh);
                }
            }
            tracks = next;
        } else {
            for (var id : p.removed()) if (!tracks.containsKey(id)) {
                forget();
                maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_UUID_CONFLICT);
                return false;
            }
            for (var unit : p.added()) if (tracks.containsKey(unit.id())) {
                forget();
                maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_UUID_CONFLICT);
                return false;
            }
            for (var unit : p.updated()) if (!tracks.containsKey(unit.id())) {
                forget();
                maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_UUID_CONFLICT);
                return false;
            }
            for (var id : p.removed()) tracks.remove(id);
            for (var unit : p.added()) tracks.put(unit.id(),new Track(unit,nextSerial));
            for (var unit : p.updated()) {
                var prev = tracks.get(unit.id());
                var next = new Track(unit,nextSerial);
                if (prev!=null && Objects.equals(prev.unit.target(),unit.target())) next.sparkEmitted = prev.sparkEmitted;
                tracks.put(unit.id(),next);
            }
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
            if (!same || prevTick==Long.MIN_VALUE || p.tick()<prevTick || p.tick()-prevTick>=TentacleWake.WAKE_WINDOW) {
                wake.reset();
            }
            wakeRecordedSerial = -1L;
            wakeRecordedPose = null;
        }
        structure = p.structure();
        revision = p.revision();
        received = now;
        if (poseLookup!=null) applyWakePose(poseLookup.pose(p.structure(),p.tick()));
        return true;
    }

    private boolean applyWakePose(TentacleWake.Pose wakePose) {
        if (wakePose==null) {
            if (!wakeActive && wakeRecordedSerial==-1L && wakeRecordedPose==null) return false;
            wake.reset();
            wakeRecordedSerial = -1L;
            wakeRecordedPose = null;
            wakeActive = false;
            wakeEpoch++;
            lastWakeTick = Long.MIN_VALUE;
            lastWakeCapsules = 0;
            lastWakeDisplaced = 0;
            return true;
        }
        boolean changed = !wakeActive;
        if (wakeRecordedSerial!=latest.serial || wakeRecordedPose!=wakePose) {
            wake.record(latest.tick,wakePose.frame(),wakePose.origin(),wakePose.divisor(),latest.center,latest.radius);
            wakeRecordedSerial = latest.serial;
            wakeRecordedPose = wakePose;
            changed = true;
        }
        wakeActive = true;
        if (changed) wakeEpoch++;
        return changed;
    }

    private boolean acceptPage(FlowPacket p,long now,WakePoseLookup poseLookup) {
        if (p.pageIndex()==0) {
            assembler = new PageAssembler(p.structure(),p.pageId(),p.revision(),p.pageCount(),now);
        } else if (assembler==null || assembler.pageId!=p.pageId()
                || !assembler.structure.equals(p.structure()) || p.pageIndex()!=assembler.expectedIndex) {
            assembler = null;
            maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_PAGE_TIMEOUT);
            return false;
        }
        for (var unit : p.added()) {
            if (assembler.staged.size()>=FlowPacket.LIMIT || assembler.staged.put(unit.id(),unit)!=null) {
                assembler = null;
                forget();
                maybeRequestResync(p.structure(),now,FlowPacket.Resync.REASON_UUID_CONFLICT);
                return false;
            }
        }
        serial = p.serial();
        assembler.expectedIndex++;
        assembler.lastUpdate = now;
        if (assembler.expectedIndex<assembler.pageCount) return true;
        var completed = assembler;
        assembler = null;
        boolean same = p.structure().equals(structure);
        long prevTick = latest!=null ? latest.tick : Long.MIN_VALUE;
        boolean continuous = same && visible(now) && latest.tick+1==p.tick();
        boolean sameTick = same && visible(now) && latest.tick==p.tick();
        var next = new LinkedHashMap<UUID,Track>(completed.staged.size());
        for (var unit : completed.staged.values()) {
            var old = (continuous || sameTick) ? tracks.get(unit.id()) : null;
            if (old!=null && old.unit.equals(unit)) {
                next.put(unit.id(),old);
            } else {
                var fresh = new Track(unit,serial);
                if (old!=null && Objects.equals(old.unit.target(),unit.target())) fresh.sparkEmitted = old.sparkEmitted;
                next.put(unit.id(),fresh);
            }
        }
        tracks = next;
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
            if (!same || prevTick==Long.MIN_VALUE || p.tick()<prevTick || p.tick()-prevTick>=TentacleWake.WAKE_WINDOW) {
                wake.reset();
            }
            wakeRecordedSerial = -1L;
            wakeRecordedPose = null;
        }
        structure = p.structure();
        revision = completed.revision;
        received = now;
        if (poseLookup!=null) applyWakePose(poseLookup.pose(p.structure(),p.tick()));
        return true;
    }

    private void maybeRequestResync(UUID targetStructure,long now,byte reason) {
        if (targetStructure==null) return;
        var sink = instanceResyncSink!=null ? instanceResyncSink : resyncSink;
        if (sink==null) return;
        if (lastResyncClientTick!=Long.MIN_VALUE && now-lastResyncClientTick<CLIENT_RESYNC_COOLDOWN_TICKS) return;
        lastResyncClientTick = now;
        sink.request(targetStructure,serial,revision,reason);
    }

    private void forget() {
        tracks.clear();
        sparks.clear();
        wake.reset();
        wakeRecordedSerial = -1L;
        wakeRecordedPose = null;
        wakeActive = false;
        wakeEpoch++;
        lastTelemetrySerial = -1L;
        lastWakeTick = Long.MIN_VALUE;
        lastWakeCapsules = 0;
        lastWakeDisplaced = 0;
        lastSparkTick = Double.NaN;
        shownTick = Long.MIN_VALUE;
        shownPartial = 1.0F;
        prior = latest = null;
        historyHead = historyCount = 0;
        revision = 0;
    }

    private Vec3 laggedCenter(int stepsBack) {
        if (historyCount<=0) return latest.center;
        int clamped = Math.min(stepsBack,historyCount-1);
        return centerHistory[(historyHead-clamped)&(HISTORY-1)];
    }

    boolean visible(long now) {
        if (assembler!=null && now-assembler.lastUpdate>PAGE_TIMEOUT_TICKS) {
            UUID target = assembler.structure;
            assembler = null;
            maybeRequestResync(target,now,FlowPacket.Resync.REASON_PAGE_TIMEOUT);
        }
        return latest!=null && now>=received && now-received<=TIMEOUT && !tracks.isEmpty();
    }

    // Only interpolate between two consecutive accepted positions. Drops, cold joins, gaps and
    // motion restarts snap to the latest authoritative point, never extrapolate through a wall.
    int draw(long now,double partial,Sink sink) {
        return draw(now,partial,sink,null,null);
    }

    int draw(long now,double partial,Sink sink,FlowPath.TargetProjector projector) {
        return draw(now,partial,sink,projector,null);
    }

    int draw(long now,double partial,Sink sink,FlowPath.TargetProjector projector,TentacleWake.Pose wakePose) {
        if (!visible(now)) return 0;
        boolean wakeUpdated = applyWakePose(wakePose);
        TentacleWake evalWake = wakeActive ? wake : null;
        boolean recordTelemetry = wakeActive && (lastTelemetrySerial!=latest.serial || wakeUpdated);
        if (recordTelemetry) wake.resetDisplacedCount();
        double fraction = now>received ? 1 : Math.clamp(partial,0,1);
        double interpTick = prior==null ? latest.tick : prior.tick+(latest.tick-prior.tick)*fraction;
        shownTick = latest.tick;
        shownPartial = prior==null ? 1.0F : (float)fraction;
        if (Double.isNaN(lastSparkTick) || interpTick<lastSparkTick) {
            lastSparkTick = interpTick;
        } else if (interpTick>lastSparkTick) {
            sparks.step((float)(interpTick-lastSparkTick));
            lastSparkTick = interpTick;
        }
        int drawn = 0;
        for (var track : tracks.values()) {
            if (track.unit.target()!=null) {
                if (projector==null || projector.project(track.unit.target().pos(),track.unit.target().face())==null) {
                    track.shown = null;
                    continue;
                }
                if (track.cachedProj!=projector || track.projSerial!=latest.serial
                        || track.cachedTick!=interpTick || track.cachedFrac!=fraction || track.shown==null) {
                    var endCenter = laggedCenter(track.lag);
                    var priorCenter = prior==null ? endCenter : laggedCenter(track.lag+1);
                    var interpCenter = prior==null ? endCenter : priorCenter.lerp(endCenter,fraction);
                    double interpRadius = prior==null ? latest.radius : prior.radius+(latest.radius-prior.radius)*fraction;
                    track.shown = FlowPath.position(track.unit,interpCenter,interpRadius,interpTick,projector);
                    track.from = track.to = track.shown;
                    track.cachedProj = projector; track.projSerial = latest.serial;
                    track.cachedTick = interpTick; track.cachedFrac = fraction; track.sampled = -1;
                }
                track.shownPartial = prior==null ? 1.0F : (float)fraction;
            } else {
                if (track.sampled!=latest.serial || track.wakeEpoch!=wakeEpoch || wakeUpdated) {
                    var endCenter = laggedCenter(track.lag);
                    var end = FlowPath.position(track.unit,endCenter,latest.radius,latest.tick,null,evalWake);
                    if (prior==null || track.since>prior.serial) {
                        track.from = end;
                    } else if (track.sampled==prior.serial && track.wakeEpoch==wakeEpoch) {
                        track.from = track.to;
                    } else {
                        var priorCenter = laggedCenter(track.lag+1);
                        track.from = FlowPath.position(track.unit,priorCenter,prior.radius,prior.tick,null,evalWake);
                    }
                    track.to = end;
                    track.sampled = latest.serial;
                    track.wakeEpoch = wakeEpoch;
                }
                track.shown = track.from==track.to ? track.to : track.from.lerp(track.to,fraction);
                track.shownPartial = track.from==track.to ? 1.0F : (float)fraction;
            }
            maybeEmitSparks(track,interpTick,projector);
            var ringCenter = laggedCenter(track.lag);
            if (track.unit.peel()!=null && track.unit.source().equals(track.shown))
                sink.handoff(track.unit,track.shown,interpTick,latest.radius,ringCenter);
            else sink.cube(track.unit,track.shown,interpTick,latest.radius,ringCenter);
            drawn++;
        }
        if (recordTelemetry) {
            lastWakeTick = latest.tick;
            lastWakeCapsules = wake.lastCapsuleCount();
            lastWakeDisplaced = wake.displacedUnits();
            lastTelemetrySerial = latest.serial;
        }
        return drawn;
    }

    private void maybeEmitSparks(Track track,double interpTick,FlowPath.TargetProjector projector) {
        var tgt = track.unit.target();
        if (tgt==null || track.sparkEmitted || projector==null || interpTick<tgt.launchTick()) return;
        double u = Math.clamp((interpTick-tgt.launchTick())/tgt.duration(),0.0,1.0);
        if (tgt.mode()==FlowPath.Target.MODE_DEFLECT && u>=RepairArc.DEFLECT_SPLIT) {
            var proj = projector.project(tgt.pos(),tgt.face());
            if (proj==null) return;
            track.sparkEmitted = true;
            var center = proj.worldCenter();
            var normal = proj.worldNormal();
            RepairArc.standoffPoint(center.x,center.y,center.z,normal.x,normal.y,normal.z,sparkScratch);
            sparks.emitDeflect(sparkScratch.x,sparkScratch.y,sparkScratch.z,normal.x,normal.y,normal.z,14,
                    FlowPath.seed(track.unit.id())^tgt.launchTick());
        } else if (tgt.mode()==FlowPath.Target.MODE_REPAIR && u>=0.98) {
            var proj = projector.project(tgt.pos(),tgt.face());
            if (proj==null) return;
            track.sparkEmitted = true;
            var center = proj.worldCenter();
            sparks.emitArrival(center.x,center.y,center.z,8,FlowPath.seed(track.unit.id())^tgt.launchTick());
        }
    }

    FlowPath.Hit hit(Vec3 from,Vec3 to,long now) {
        var picked = hitSample(from,to,now);
        return picked==null ? null : picked.hit();
    }

    Pick hitSample(Vec3 from,Vec3 to,long now) {
        if (!visible(now) || !FlowPath.valid(from) || !FlowPath.valid(to)) return null;
        FlowPath.Hit best = null;
        float bestPartial = 1.0F;
        for (var track : tracks.values()) {
            int phase = FlowPath.visualPhase(track.unit.visual());
            if (track.shown!=null && phase!=FlowPath.PHASE_OVERCAP_SHRED && phase!=FlowPath.PHASE_LINED_DEFLECT) {
                var next = FlowPath.nearer(best,track.unit.id(),track.shown,from,to);
                if (next!=best) {
                    best = next;
                    bestPartial = track.shownPartial;
                }
            }
        }
        return best==null ? null : new Pick(best,shownTick(),bestPartial);
    }
}
