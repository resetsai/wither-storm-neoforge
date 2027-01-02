package io.github.resetsai.witherstorm.flex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Publish only accepted end-of-tick positions with paged cold-join/resync snapshots and dynamic delta scaling. */
final class FlowBroadcast {
    static final int BASELINE_INTERVAL = 100;
    static final int DELTA_REPLACE_THRESHOLD = 256;
    static final int PAGE_SIZE = 1024;
    static final int RESYNC_COOLDOWN_TICKS = 20;
    static final int MAX_RESYNCS_PER_TICK = 4;
    static final int MAX_PAGING_DELTAS = 16;

    private static long serial;
    private static long nextPageId = 1L;
    private final BiConsumer<ServerPlayer,FlowPacket> send;
    private final IdentityHashMap<ServerPlayer,WatcherState> watchers = new IdentityHashMap<>();
    private final IdentityHashMap<ServerPlayer,Long> resyncCooldown = new IdentityHashMap<>();
    private final ArrayDeque<ServerPlayer> pendingResyncs = new ArrayDeque<>();
    private final LinkedHashMap<UUID,Member> roster = new LinkedHashMap<>();
    private ServerLevel world;
    private UUID structure;
    private Vec3 lastCenter;
    private double lastRadius;
    private AABB lastBounds;
    private long revision, time;
    private long resyncBudgetWorldTick = Long.MIN_VALUE;
    private int resyncStartedThisTick;
    private Snapshot activeSnapshot;

    private static final class Member {
        final FlowPath.Unit unit;
        long seen;
        Member(FlowPath.Unit unit) { this.unit = unit; }
    }

    private record Snapshot(long pageId,long revision,long tick,Vec3 center,double radius,
                            List<FlowPath.Unit> units,int pageCount) {}

    private record QueuedDelta(long tick,long base,long revision,Vec3 center,double radius,
                               List<FlowPath.Unit> added,List<UUID> removed,List<FlowPath.Unit> updated) {}

    private static final class WatcherState {
        long seenVersion;
        long resyncedVersion;
        Snapshot snap;
        int nextPage;
        boolean needsRefresh;
        final ArrayDeque<QueuedDelta> pendingDeltas = new ArrayDeque<>();

        boolean isPaging() { return snap!=null; }

        void startPaging(Snapshot snapshot) {
            snap = snapshot;
            nextPage = 0;
            needsRefresh = false;
            pendingDeltas.clear();
        }

        void finishPaging(boolean keepRefresh) {
            snap = null;
            nextPage = 0;
            needsRefresh = keepRefresh;
            pendingDeltas.clear();
        }
    }

    FlowBroadcast() { this((player,packet) -> PacketDistributor.sendToPlayer(player,packet)); }

    FlowBroadcast(BiConsumer<ServerPlayer,FlowPacket> send) { this.send = send; }

    static int dynamicReplaceThreshold(int rosterSize) {
        return Math.max(DELTA_REPLACE_THRESHOLD,rosterSize/4);
    }

    void publish(ServerLevel world,UUID structure,Vec3 center,double radius,long tick,Collection<FlowPath.Unit> units) {
        publish(world,structure,center,radius,tick,units,world.players());
    }

    void publish(ServerLevel level,UUID id,Vec3 center,double radius,long tick,Collection<FlowPath.Unit> units,
                 List<ServerPlayer> audience) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Server thread required");
        if (level.dimension()!=Level.OVERWORLD || units.isEmpty() || units.size()>FlowPacket.LIMIT || tick<0
                || !FlowPath.valid(center) || !FlowPath.valid(radius) || id==null) {
            reset();
            return;
        }
        if (world!=level || !id.equals(structure) || tick<time) reset();
        world = level;
        structure = id;
        time = tick;
        lastCenter = center;
        lastRadius = radius;
        long worldTick = level.getGameTime();
        if (resyncBudgetWorldTick!=worldTick) {
            resyncBudgetWorldTick = worldTick;
            resyncStartedThisTick = 0;
        }
        long version = ++serial;
        long base = revision;
        boolean full = base==0;
        var added = new ArrayList<FlowPath.Unit>();
        var modified = new ArrayList<FlowPath.Unit>();
        var removed = new ArrayList<UUID>();
        double extent = 1.36*radius+5;
        double x0 = center.x-extent, x1 = center.x+extent, z0 = center.z-extent, z1 = center.z+extent;
        double height = 26*FlowPath.thickness(radius);
        double y0 = center.y-height, y1 = center.y+height;
        for (var unit : units) {
            var member = roster.get(unit.id());
            if (unit.born()>tick || (unit.target()!=null && unit.target().launchTick()>tick)
                    || member!=null && member.seen==version) {
                reset(); // Ambiguous ownership. Do not retain or show even a partial set.
                return;
            }
            if (member==null) {
                member = new Member(unit);
                roster.put(unit.id(),member);
                added.add(unit);
            } else if (!member.unit.equals(unit)) {
                member = new Member(unit);
                roster.put(unit.id(),member);
                modified.add(unit);
            }
            member.seen = version;
            if (tick-unit.born()<FlowPath.ingress(unit,center,radius)) {
                var p = unit.source();
                x0 = Math.min(x0,p.x-4); x1 = Math.max(x1,p.x+4);
                z0 = Math.min(z0,p.z-4); z1 = Math.max(z1,p.z+4);
                y0 = Math.min(y0,p.y-4); y1 = Math.max(y1,p.y+4);
            }
            var tgt = unit.target();
            if (tgt!=null && tick<=tgt.launchTick()+tgt.duration()+12) {
                var tp = tgt.pos();
                x0 = Math.min(x0,tp.getX()-4); x1 = Math.max(x1,tp.getX()+5);
                z0 = Math.min(z0,tp.getZ()-4); z1 = Math.max(z1,tp.getZ()+5);
                y0 = Math.min(y0,tp.getY()-4); y1 = Math.max(y1,tp.getY()+5);
            }
        }
        var entries = roster.values().iterator();
        while (entries.hasNext()) {
            var member = entries.next();
            if (member.seen!=version) {
                removed.add(member.unit.id());
                entries.remove();
            }
        }
        int threshold = dynamicReplaceThreshold(roster.size());
        if (!full && ((long)added.size()+removed.size()+modified.size()>FlowPacket.LIMIT
                || (!modified.isEmpty()
                && (modified.size()>threshold
                || 2L*modified.size()+added.size()+removed.size()>=roster.size())))) {
            full = true;
        }
        boolean mutated = !added.isEmpty() || !modified.isEmpty() || !removed.isEmpty();
        if (full || mutated) {
            revision = version;
            activeSnapshot = null;
        }
        var bounds = new AABB(x0,y0,z0,x1,y1,z1);
        lastBounds = bounds;
        QueuedDelta queuedDelta = (!full && mutated)
                ? new QueuedDelta(tick,base,revision,center,radius,List.copyOf(added),List.copyOf(removed),List.copyOf(modified))
                : null;
        FlowPacket unpagedFull = null;
        FlowPacket delta = null;
        drainPendingResyncs(bounds,version);
        for (var player : audience) {
            if (!online(player)) continue;
            var ws = watchers.get(player);
            boolean known = ws!=null;
            double distance = known ? 112 : 96;
            if (bounds.distanceToSqr(player.position())>distance*distance) continue;
            if (ws==null) {
                ws = new WatcherState();
                watchers.put(player,ws);
            }
            ws.seenVersion = version;
            // Skip watchers whose queued resync already started against this exact revision.
            if (ws.resyncedVersion==version) continue;
            if (known && ws.isPaging()) {
                // Always finish the active frozen snapshot before starting any follow-up refresh.
                if (full) {
                    ws.needsRefresh = true;
                    ws.pendingDeltas.clear();
                } else if (queuedDelta!=null && !ws.needsRefresh) {
                    ws.pendingDeltas.addLast(queuedDelta);
                    if (ws.pendingDeltas.size()>MAX_PAGING_DELTAS) {
                        ws.needsRefresh = true;
                        ws.pendingDeltas.clear();
                    }
                }
                sendNextPage(player,ws,id,tick);
            } else if (!known || full || ws.needsRefresh) {
                if (roster.size()<=PAGE_SIZE) {
                    ws.finishPaging(false);
                    if (unpagedFull==null) unpagedFull = buildUnpagedFull(id,version,tick,center,radius);
                    send.accept(player,unpagedFull);
                } else {
                    ws.startPaging(currentSnapshot(tick,center,radius));
                    sendNextPage(player,ws,id,tick);
                }
            } else {
                if (delta==null) delta = new FlowPacket(id,version,tick,base,revision,center,radius,
                        added,removed,modified);
                send.accept(player,delta);
            }
        }
        var watching = watchers.entrySet().iterator();
        while (watching.hasNext()) {
            var entry = watching.next();
            if (entry.getValue().seenVersion==version) continue;
            if (online(entry.getKey())) send.accept(entry.getKey(),FlowPacket.hide(id,++serial,tick));
            watching.remove();
        }
        resyncCooldown.keySet().removeIf(p -> !online(p));
    }

    /** Rate-limited 1 RTT resync handler invoked on FlowPacket.Resync from client.
     *  worldTick is used strictly for cooldown/budget; all emitted packets use authoritative flow clock (this.time). */
    boolean requestResync(ServerPlayer player,UUID structureId,long worldTick) {
        if (world==null || !world.getServer().isSameThread()) return false;
        if (player==null || !online(player) || structure==null || !structure.equals(structureId)
                || roster.isEmpty() || lastCenter==null || lastBounds==null) return false;
        var ws = watchers.get(player);
        double maxDist = ws!=null ? 112.0 : 96.0;
        if (lastBounds.distanceToSqr(player.position())>maxDist*maxDist) return false;
        long nextAllowed = resyncCooldown.getOrDefault(player,Long.MIN_VALUE);
        if (worldTick<nextAllowed) return false;
        resyncCooldown.put(player,worldTick+RESYNC_COOLDOWN_TICKS);
        if (resyncBudgetWorldTick!=worldTick) {
            resyncBudgetWorldTick = worldTick;
            resyncStartedThisTick = 0;
        }
        if (resyncStartedThisTick>=MAX_RESYNCS_PER_TICK) {
            if (!pendingResyncs.contains(player)) pendingResyncs.addLast(player);
            return true;
        }
        resyncStartedThisTick++;
        beginResyncNow(player,0L);
        return true;
    }

    private void drainPendingResyncs(AABB bounds,long publishVersion) {
        while (resyncStartedThisTick<MAX_RESYNCS_PER_TICK && !pendingResyncs.isEmpty()) {
            var p = pendingResyncs.pollFirst();
            if (!online(p)) continue;
            var ws = watchers.get(p);
            double maxDist = ws!=null ? 112.0 : 96.0;
            if (bounds.distanceToSqr(p.position())>maxDist*maxDist) continue;
            resyncStartedThisTick++;
            beginResyncNow(p,publishVersion);
        }
    }

    private void beginResyncNow(ServerPlayer player,long publishVersion) {
        var ws = watchers.computeIfAbsent(player,k -> new WatcherState());
        ws.seenVersion = publishVersion!=0L ? publishVersion : serial;
        ws.resyncedVersion = publishVersion;
        if (roster.size()<=PAGE_SIZE) {
            ws.finishPaging(false);
            send.accept(player,buildUnpagedFull(structure,++serial,time,lastCenter,lastRadius));
        } else {
            ws.startPaging(currentSnapshot(time,lastCenter,lastRadius));
            sendNextPage(player,ws,structure,time);
        }
    }

    private FlowPacket buildUnpagedFull(UUID id,long pktSerial,long flowTick,Vec3 center,double radius) {
        var list = new ArrayList<FlowPath.Unit>(roster.size());
        for (var m : roster.values()) list.add(m.unit);
        return new FlowPacket(id,pktSerial,flowTick,-1,revision,center,radius,list,List.of(),List.of());
    }

    private Snapshot currentSnapshot(long flowTick,Vec3 center,double radius) {
        if (activeSnapshot!=null && activeSnapshot.revision==revision) return activeSnapshot;
        var list = new ArrayList<FlowPath.Unit>(roster.size());
        for (var m : roster.values()) list.add(m.unit);
        int count = Math.max(2,(list.size()+PAGE_SIZE-1)/PAGE_SIZE);
        activeSnapshot = new Snapshot(nextPageId++,revision,flowTick,center,radius,List.copyOf(list),count);
        return activeSnapshot;
    }

    private void sendNextPage(ServerPlayer player,WatcherState ws,UUID id,long flowTick) {
        var snap = ws.snap;
        if (snap==null) return;
        int idx = ws.nextPage++;
        int from = idx*PAGE_SIZE;
        int to = Math.min(snap.units.size(),from+PAGE_SIZE);
        var slice = from<to ? snap.units.subList(from,to) : List.<FlowPath.Unit>of();
        long pageSerial = ++serial;
        send.accept(player,FlowPacket.page(id,pageSerial,Math.max(snap.tick,flowTick),snap.revision,
                snap.center,snap.radius,slice,snap.pageId,idx,snap.pageCount));
        if (ws.nextPage>=snap.pageCount) {
            if (ws.needsRefresh) {
                sendRefreshCatchUp(player,ws,snap,id,flowTick);
            } else {
                if (!ws.pendingDeltas.isEmpty()) {
                    while (!ws.pendingDeltas.isEmpty()) {
                        var d = ws.pendingDeltas.pollFirst();
                        send.accept(player,new FlowPacket(id,++serial,Math.max(d.tick,flowTick),d.base,d.revision,
                                d.center,d.radius,d.added,d.removed,d.updated));
                    }
                } else if (flowTick>snap.tick && lastCenter!=null) {
                    send.accept(player,new FlowPacket(id,++serial,flowTick,snap.revision,snap.revision,
                            lastCenter,lastRadius,List.of(),List.of(),List.of()));
                }
                ws.finishPaging(false);
            }
        }
    }

    private void sendRefreshCatchUp(ServerPlayer player,WatcherState ws,Snapshot snap,UUID id,long flowTick) {
        long emitTick = Math.max(snap.tick,flowTick);
        if (lastCenter==null || revision==0) {
            ws.finishPaging(true);
            return;
        }
        var added = new ArrayList<FlowPath.Unit>();
        var removed = new ArrayList<UUID>();
        var updated = new ArrayList<FlowPath.Unit>();
        var snapIds = new HashSet<UUID>(snap.units.size()*2);
        for (var u : snap.units) {
            snapIds.add(u.id());
            var m = roster.get(u.id());
            if (m==null) removed.add(u.id());
            else if (!m.unit.equals(u)) updated.add(m.unit);
        }
        for (var m : roster.values()) {
            if (!snapIds.contains(m.unit.id())) added.add(m.unit);
        }
        long total = (long)added.size()+removed.size()+updated.size();
        if (total==0) {
            if (snap.revision==revision) {
                if (emitTick>snap.tick) {
                    send.accept(player,new FlowPacket(id,++serial,emitTick,snap.revision,snap.revision,
                            lastCenter,lastRadius,List.of(),List.of(),List.of()));
                }
                ws.finishPaging(false);
            } else {
                send.accept(player,new FlowPacket(id,++serial,emitTick,snap.revision,snap.revision,
                        lastCenter,lastRadius,List.of(),List.of(),List.of()));
                ws.finishPaging(true);
            }
            return;
        }
        if (total<=FlowPacket.LIMIT) {
            send.accept(player,new FlowPacket(id,++serial,emitTick,snap.revision,revision,
                    lastCenter,lastRadius,added,removed,updated));
            ws.finishPaging(false);
            return;
        }
        send.accept(player,FlowPacket.hide(id,++serial,emitTick));
        ws.finishPaging(true);
    }

    int watcherCount() { return watchers.size(); }

    private boolean online(ServerPlayer player) {
        return !player.isRemoved() && !player.hasDisconnected() && player.serverLevel()==world;
    }

    void reset() {
        if (!watchers.isEmpty() && world!=null && structure!=null) {
            var stop = FlowPacket.hide(structure,++serial,time);
            for (var player : watchers.keySet()) if (online(player)) send.accept(player,stop);
            watchers.clear();
        }
        resyncCooldown.clear();
        pendingResyncs.clear();
        roster.clear();
        activeSnapshot = null;
        world = null;
        structure = null;
        lastCenter = null;
        lastBounds = null;
        lastRadius = 0;
        time = revision = 0;
        resyncBudgetWorldTick = Long.MIN_VALUE;
        resyncStartedThisTick = 0;
    }
}
