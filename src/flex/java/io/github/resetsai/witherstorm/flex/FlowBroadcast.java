package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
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

/** Publish only the already accepted end-of-tick positions. An unchanged roster costs one small anchor. */
final class FlowBroadcast {
    static final int BASELINE_INTERVAL = 100;
    static final int DELTA_REPLACE_THRESHOLD = 256;
    private static long serial;
    private final BiConsumer<ServerPlayer,FlowPacket> send;
    private final IdentityHashMap<ServerPlayer,Long> watchers = new IdentityHashMap<>();
    private final LinkedHashMap<UUID,Member> roster = new LinkedHashMap<>();
    private ServerLevel world;
    private UUID structure;
    private long revision, baseline, time;

    private static final class Member {
        final FlowPath.Unit unit;
        long seen;
        Member(FlowPath.Unit unit) { this.unit = unit; }
    }

    FlowBroadcast() { this((player,packet) -> PacketDistributor.sendToPlayer(player,packet)); }

    FlowBroadcast(BiConsumer<ServerPlayer,FlowPacket> send) { this.send = send; }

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
        long version = ++serial;
        long base = revision;
        boolean full = base==0 || tick-baseline>=BASELINE_INTERVAL;
        var added = new ArrayList<FlowPath.Unit>();
        var modified = new ArrayList<FlowPath.Unit>();
        var removed = new ArrayList<UUID>();
        double extent = 1.36*radius+5;
        double x0 = center.x-extent, x1 = center.x+extent, z0 = center.z-extent, z1 = center.z+extent;
        double height=26*FlowPath.thickness(radius);
        double y0 = center.y-height, y1 = center.y+height;
        for (var unit : units) {
            var member = roster.get(unit.id());
            if (unit.born()>tick || member!=null && member.seen==version) {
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
        }
        var entries = roster.values().iterator();
        while (entries.hasNext()) {
            var member = entries.next();
            if (member.seen!=version) {
                removed.add(member.unit.id());
                entries.remove();
            }
        }
        // Intentional boundary contract (deltaReplaceExactBoundary256Vs257): <=256 uses 2-packet delta, >=257 falls back to full snapshot.
        if (!full && !modified.isEmpty()
                && (modified.size()>DELTA_REPLACE_THRESHOLD
                || 2L*modified.size()+added.size()+removed.size()>=roster.size())) {
            full = true;
        }
        boolean twoStepDelta = !full && !modified.isEmpty();
        long dropVersion = version;
        long finalVersion = twoStepDelta ? ++serial : version;
        if (full || !added.isEmpty() || !modified.isEmpty() || !removed.isEmpty()) revision = finalVersion;
        if (full) baseline = tick;
        var bounds = new AABB(x0,y0,z0,x1,y1,z1);
        FlowPacket initial = null, delta = null, dropPacket = null, upsertPacket = null;
        for (var player : audience) {
            if (!online(player)) continue;
            boolean known = watchers.containsKey(player);
            double distance = known ? 112 : 96;
            if (bounds.distanceToSqr(player.position())>distance*distance) continue;
            if (!known || full) {
                if (initial==null) initial = new FlowPacket(id,finalVersion,tick,-1,revision,center,radius,
                        roster.values().stream().map(m -> m.unit).toList(),List.of());
                send.accept(player,initial);
            } else if (twoStepDelta) {
                if (dropPacket==null) {
                    var dropIds = new ArrayList<UUID>(removed.size()+modified.size());
                    dropIds.addAll(removed);
                    for (var u : modified) dropIds.add(u.id());
                    var upsertUnits = new ArrayList<FlowPath.Unit>(added.size()+modified.size());
                    upsertUnits.addAll(added);
                    upsertUnits.addAll(modified);
                    dropPacket = new FlowPacket(id,dropVersion,tick,base,dropVersion,center,radius,List.of(),dropIds);
                    upsertPacket = new FlowPacket(id,finalVersion,tick,dropVersion,revision,center,radius,upsertUnits,List.of());
                }
                send.accept(player,dropPacket);
                send.accept(player,upsertPacket);
            } else {
                if (delta==null) delta = new FlowPacket(id,finalVersion,tick,base,revision,center,radius,added,removed);
                send.accept(player,delta);
            }
            watchers.put(player,finalVersion);
        }
        var watching = watchers.entrySet().iterator();
        while (watching.hasNext()) {
            var entry = watching.next();
            if (entry.getValue()==finalVersion) continue;
            if (online(entry.getKey())) send.accept(entry.getKey(),FlowPacket.hide(id,finalVersion,tick));
            watching.remove();
        }
    }

    private boolean online(ServerPlayer player) {
        return !player.isRemoved() && !player.hasDisconnected() && player.serverLevel()==world;
    }

    void reset() {
        if (!watchers.isEmpty()) {
            var stop = FlowPacket.hide(structure,++serial,time);
            for (var player : watchers.keySet()) if (online(player)) send.accept(player,stop);
            watchers.clear();
        }
        roster.clear();
        world = null;
        structure = null;
        time = revision = baseline = 0;
    }
}
