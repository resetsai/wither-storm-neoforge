package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFootprint;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/** Server-thread only. A surface witness is a hint, never a grant of occupancy. */
final class StormWorkset {
    static final int CAP=4,TTL=40;
    private static final int MAX_PROBES=4;
    static final int COOLDOWN_CAP=256,MISS_COOLDOWN=20;
    private final StormSupport.Source jaw;
    final LinkedHashMap<BlockPos,StormSupport.Source> nearby=new LinkedHashMap<>();
    private final Map<ServerPlayer,StormSupport.Source> previous=StormSupport.actorMap();
    final LinkedHashMap<UUID,Long> cooldown=new LinkedHashMap<>();
    final LinkedHashMap<UUID,Long> edgeCooldown=new LinkedHashMap<>();
    final Visitors pending=new Visitors();
    final Visitors edge=new Visitors();
    private StormFootprint footprint;
    BlockPos origin;
    StormFrame pose;
    private boolean shared;
    private StormPacket.Mode sharedMode;
    private long sharedEpoch;
    boolean joinable;
    private final java.util.IdentityHashMap<StormFixtures,Integer> owners=new java.util.IdentityHashMap<>();

    /** The server can clear onGround without moving the box in the same
     * tick. Keep an observation only until the current work list runs. A
     * live geometric proof is still required before scheduling the fetch. */
    record Visit(WeakReference<Entity> ref,AABB body,StormSupport source) {
        static Visit capture(Entity e,StormSupport candidate) {
            boolean keep=e.onGround() && candidate!=null && candidate.mode()==StormPacket.Mode.LIVE
                    && candidate.cells().site!=null && candidate.tick()+1==e.level().getGameTime();
            return new Visit(new WeakReference<>(e),keep?e.getBoundingBox():null,keep?candidate:null);
        }
        boolean unchanged(Entity e,StormSupport observed) {
            return source!=null && e==ref.get() && observed!=null && observed.sameStream(source)
                    && observed.tick()==source.tick()+1 && observed.tick()==e.level().getGameTime()
                    && body.equals(e.getBoundingBox()) && e.getDeltaMovement().y<=0;
        }
    }

    /** Keep only the next four IDs in cyclic order, independent of entity tick order.
     * The ordering pivot is immutable while a key remains in the tree. */
    static final class Visitors {
        private UUID pivot;
        private final TreeMap<UUID,Visit> next=new TreeMap<>((a,b)->{
            if (pivot!=null) {
                int wrap=Boolean.compare(a.compareTo(pivot)<=0,b.compareTo(pivot)<=0);
                if (wrap!=0) return wrap;
            }
            return a.compareTo(b);
        });
        void submit(Entity actor) { submit(actor,null); }
        void submit(Entity actor,StormSupport source) {
            var id=actor.getUUID();
            if (next.size()>=MAX_PROBES && next.comparator().compare(next.lastKey(),id)<=0) return;
            next.put(id,Visit.capture(actor,source));
            if (next.size()>MAX_PROBES) next.pollLastEntry();
        }
        int size() { return next.size(); }
        Visit take() { return next.pollFirstEntry().getValue(); }
        Entity poll() { return take().ref.get(); }
        void finish(UUID last) {
            next.clear();
            if (last!=null) pivot=last;
        }
    }

    StormWorkset(StormSupport.Source fixed) { jaw=fixed; }

    int queued() { return edge.size()+pending.size(); }

    StormSupport.Source get(BlockPos site) { return site==null?jaw:nearby.get(site); }

    double obstacle(StormFrame pose,Vec3 from,Vec3 to,double radius) {
        double t=jaw.cover.first(jaw.accepted,pose,from,to,radius);
        for (var s:nearby.values()) t=Math.min(t,s.cover.first(s.accepted,pose,from,to,radius));
        return t;
    }

    boolean attachmentsIn(net.minecraft.world.phys.AABB region) {
        if (jaw.attachmentsIn(region)) return true;
        for (var s:nearby.values()) if (s.attachmentsIn(region)) return true;
        return false;
    }

    void invalidate(BlockPos pos) {
        jaw.invalidate(pos);
        for (var s:nearby.values()) s.invalidate(pos);
    }

    void unloaded(LevelChunk chunk) {
        jaw.unloaded(chunk);
        for (var s:nearby.values()) s.unloaded(chunk);
    }

    private static boolean present(StormSupport.Source s,Vec3 at,double distance) {
        return s!=null && s.accepted!=null && s.center.distanceToSqr(at)<=distance*distance;
    }

    // A second verified window in the same address space may answer only
    // after both source identities, endpoint poses and material owners agree.
    private int owner(StormSupport s) {
        var known=owners.get(s.cells());
        if (known!=null) return known;
        int n=-1;
        for(var p:BlockPos.betweenClosed(s.min(),s.max())) {
            if (s.state(p)==0) continue;
            int group=s.group(p);
            if (group<0 || n>=0 && n!=group) { n=-1; break; }
            n=group;
        }
        if (owners.size()>=CAP) owners.clear();
        owners.put(s.cells(),n);
        return n;
    }

    private boolean aligned(StormSupport.Source a,StormSupport.Source b) {
        if (a==null || b==null || a.site==null || b.site==null || a.body!=b.body
                || a.accepted==null || b.accepted==null || !a.id.equals(b.id)) return false;
        var left=a.accepted;
        var right=b.accepted;
        return left.mode()==right.mode() && (left.mode()==StormPacket.Mode.BIND
                || joinable && left.mode()==StormPacket.Mode.LIVE
                    && (left.cells().parts.isEmpty() && right.cells().parts.isEmpty()
                        || StormJoin.overlapMatches(left,right)))
                && left.epoch()==right.epoch() && left.tick()==right.tick()
                && left.origin().equals(right.origin()) && left.frame()==right.frame()
                && owner(left)>=0 && owner(left)==owner(right)
                && overlap(a.grid,b.grid);
    }

    private static boolean interior(StormSupport.Source s,Vec3 at) {
        if (!present(s,at,9)) return false;
        if (s.site==null) return true;
        if (s.accepted.mode()!=StormPacket.Mode.BIND) return s.center.distanceToSqr(at)<16;
        return Math.abs(s.center.x-at.x)<4 && Math.abs(s.center.z-at.z)<4
                && Math.abs(s.center.y-at.y)<6;
    }

    StormSupport.Source nearest(Vec3 at) {
        var best=present(jaw,at,128)?jaw:null;
        double d=best==null?Double.POSITIVE_INFINITY:best.center.distanceToSqr(at);
        for (var s:nearby.values()) {
            if (!present(s,at,24)) continue;
            double e=s.center.distanceToSqr(at);
            // Do not arbitrarily let one of two nearby charts answer for both.
            if (e<12*12 && d<12*12 && !aligned(best,s)) return null;
            if (e<d) { best=s; d=e; }
        }
        return best;
    }

    /** The position in the last movement packet can trail the rising arm.
     * In the shared near region avoid trading an already published stream
     * for a nearly equidistant one and back in consecutive ticks. This only
     * chooses between verified sources; it cannot keep either source alive. */
    static boolean retain(StormSupport sent,StormSupport other,Vec3 at) {
        if (sent==null || other==null || sent.cells().site==null || other.cells().site==null) return false;
        double d=at.distanceTo(sent.center()),candidate=at.distanceTo(other.center());
        return d<12 && candidate<12 && d<=candidate+.5 && StormJoin.paired(sent,other);
    }

    StormSupport.Source selected(Entity e) {
        var at=e.position();
        var answer=nearest(at);
        if (!joinable || answer==null) return answer;
        var sent=previous.get(e);
        if (sent==null || sent==answer || get(sent.site)!=sent || !aligned(sent,answer)
                || sent.sent.getOrDefault(e,-1L)!=sent.accepted.revision()
                || !retain(sent.accepted,answer.accepted,at)) return answer;
        return sent;
    }

    // A late actor position can lie close to the centre of the CURRENT
    // pose even when the last verified foot is already near its edge.
    // This is only a scheduling hint. No inner-body ray fallback, new ticket
    // or transfer without the existing full geometric and ownership checks.
    static boolean frontier(StormSupport sample,BlockPos foot) {
        var site=sample.cells().site;
        if (site==null || foot==null || !sample.includes(foot) || sample.state(foot)<=0) return false;
        var offset=foot.subtract(site);
        return Math.abs(offset.getX())>=4 || Math.abs(offset.getY())>=4 || Math.abs(offset.getZ())>=4;
    }

    void note(Entity e) {
        if (e.level()!=jaw.world || !e.isAlive() || e.noPhysics || e.isSpectator() || e.isPassenger()) return;
        long time=jaw.world.getGameTime();
        Vec3 at=e.position();
        var local=nearest(at);
        if (present(local,at,9)) {
            local.touched=time;
            if (local.accepted.mode()==StormPacket.Mode.BIND || local.site==null) {
                if (interior(local,at)) return;
            } else {
                if (!joinable || !e.onGround()) return;
                // Keep active frontier riders isolated from coarse-footprint background mobs
                // so a crowded world cannot starve an imminent seam transfer past inner().
                if (present(local,at,8)) {
                    if (present(jaw,at,16) || edgeCooldown.getOrDefault(e.getUUID(),Long.MIN_VALUE)>time
                            || jaw.body.getChunkSource().getLoadedChunksCount()==0) return;
                    var foot=StormFloor.recentFoot(e,local.accepted,null);
                    if (foot!=null) {
                        if (!frontier(local.accepted,foot) || nearby.containsKey(foot)) return;
                        if (pose!=null && !near(at)) return;
                        edge.submit(e,local.accepted);
                        return;
                    }
                }
            }
        }
        if (present(jaw,at,16) || cooldown.getOrDefault(e.getUUID(),Long.MIN_VALUE)>time) return;
        if (jaw.body.getChunkSource().getLoadedChunksCount()==0) return;
        if (pose!=null && !near(at)) return;
        pending.submit(e,local==null?null:local.accepted);
    }

    private boolean near(Vec3 at) {
        if (footprint==null) footprint=new StormFootprint(pose);
        else footprint.update(pose);
        return footprint.near(at.x-origin.getX(),at.y-origin.getY(),at.z-origin.getZ(),8);
    }

    private static boolean overlap(Bounds a,Bounds b) {
        return a.x0()<b.x1() && b.x0()<a.x1() && a.y0()<b.y1() && b.y0()<a.y1()
                && a.z0()<b.z1() && b.z0()<a.z1();
    }

    void update(StormPacket stage,StormFrame frame) {
        joinable=stage.mode()==StormPacket.Mode.LIVE && !stage.liveUpdates() && stage.pressure()==null;
        if (shared && (sharedMode!=stage.mode() || sharedEpoch!=stage.epoch()
                || sharedMode!=StormPacket.Mode.BIND && !joinable)) {
            // Different poses can displace an arm by hundreds of cells. Resolve
            // from scratch instead of carrying across an unproven overlap.
            for (var old:nearby.values()) old.invalidate();
            nearby.clear();
            shared=false;
        }
        origin=stage.origin();
        pose=frame;
        jaw.update(stage,frame);
        long now=jaw.world.getGameTime();
        var it=nearby.values().iterator();
        while (it.hasNext()) {
            var s=it.next();
            if (now-s.touched>TTL) {
                s.invalidate();
                it.remove();
                continue;
            }
            s.update(stage,frame);
            if (s.accepted==null) { s.invalidate(); it.remove(); }
        }
        if (drain(edge,edgeCooldown,stage,frame,now)) pending.finish(null);
        else drain(pending,cooldown,stage,frame,now);
    }

    boolean drain(Visitors queue,LinkedHashMap<UUID,Long> throttles,StormPacket stage,
                  StormFrame frame,long now) {
        UUID last=null;
        boolean stopped=false;
        while (queue.size()!=0) {
            var visit=queue.take();
            var candidate=visit.ref.get();
            if (candidate!=null) last=candidate.getUUID();
            if (candidate==null || candidate.level()!=jaw.world || !candidate.isAlive()
                    || candidate.noPhysics || candidate.isSpectator() || candidate.isPassenger()) continue;
            throttles.put(last,now+4);
            if (throttles.size()>COOLDOWN_CAP) throttles.pollFirstEntry();
            var point=candidate.position();
            var active=nearest(point);
            boolean central=interior(active,point);
            if (central) {
                active.touched=now;
                if (!joinable || active.site==null) continue;
            }
            if (nearby.size()>=CAP) continue;
            var local=point.subtract(Vec3.atLowerCornerOf(stage.origin()));
            if (!near(point)) {
                throttles.put(last,now+MISS_COOLDOWN);
                continue;
            }
            // The current pose can already have risen through a delayed packet's
            // foot position. Prefer an exact support witnessed on a recent pose
            // of this same chart. No earlier pose grants motion or a new contact.
            BlockPos hint=joinable && present(active,point,8) && active.site!=null
                    ? StormFloor.recentFoot(candidate,active.accepted,visit) : null;
            BlockPos site;
            if (hint!=null) {
                if (!frontier(active.accepted,hint)) continue;
                site=hint;
            } else {
                if (central) continue;
                var result=StormSpatial.ray(frame,new Vector3d(local.x,local.y+.8,local.z),
                        new Vector3d(local.x,local.y-8,local.z));
                if (result.status()!=StormSpatial.Status.HIT) {
                    throttles.put(last,now+MISS_COOLDOWN);
                    continue;
                }
                var hit=result.hit();
                // Do not materialise a new obstacle around somebody already below a late surface.
                if (hit.inside() || hit.normal().y()<=0 || hit.point().y()>local.y+1e-5) {
                    throttles.put(last,now+MISS_COOLDOWN);
                    continue;
                }
                site=new BlockPos(hit.x(),hit.y(),hit.z());
            }
            var box=StormPatch.halo(StormSupport.area(site));
            if (overlap(jaw.halo,box) || nearby.containsKey(site)) continue;
            boolean sharedCandidate=nearby.values().stream().anyMatch(s->overlap(s.halo,box));
            if (sharedCandidate && (!present(active,point,8) || stage.mode()!=StormPacket.Mode.BIND
                    && (!joinable || !candidate.onGround() && hint==null || active.accepted.state(site)<=0))) continue;
            if (!StormSupport.Source.ready(jaw.body,box)) continue;
            var fresh=new StormSupport.Source(jaw.world,jaw.body,stage,frame,site);
            fresh.update(stage,frame);
            if (fresh.accepted==null) { stopped=true; break; }
            if (sharedCandidate) {
                if (nearby.values().stream().anyMatch(s->overlap(s.halo,box) && !aligned(s,fresh))) { stopped=true; break; }
                if (joinable && !StormJoin.paired(active.accepted,fresh.accepted)) { stopped=true; break; }
                shared=true;
                sharedMode=stage.mode();
                sharedEpoch=stage.epoch();
            }
            fresh.touched=now;
            nearby.put(site,fresh);
            LogUtils.getLogger().info("STORM_PATCH_OPEN t={} group={} site={} loaded={} active={} witness={} queuedFoot={} central={}",
                    now,fresh.accepted.group(site),site.toShortString(),fresh.chunks.length,nearby.size(),
                    hint!=null,hint!=null && !candidate.onGround(),central);
            stopped=true;
            break; // At most one new material snapshot per accepted tick.
        }
        queue.finish(last);
        return stopped;
    }

    void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        var current=selected(player);
        if (current!=null && joinable && Boolean.getBoolean("witherstorm.showcase")) {
            var raw=nearest(player.position());
            if (raw!=null && raw!=current)
                LogUtils.getLogger().debug("STORM_KEEP t={} revision={} alternative={} held={} nearest={}",
                        current.accepted.tick(),current.accepted.revision(),raw.accepted.revision(),
                        current.center.distanceTo(player.position()),raw.center.distanceTo(player.position()));
        }
        StormFloor.expire(player,current==null?null:current.accepted);
        var old=previous.get(player);
        if (old!=null && current!=old) {
            // Deliver both confirmed poses for one transition. A lost old revision
            // never authorises an inferred leg of motion.
            if (joinable && aligned(old,current) && StormJoin.paired(old.accepted,current.accepted)) {
                old.publish(player,stage,false);
                StormFloor.offer(player,old.accepted,current.accepted);
            }
            old.sent.remove(player);
            previous.remove(player);
            if (current==null) PacketDistributor.sendToPlayer(player,new StormSupportPacket(stage,0,null,null));
        }
        if (current==null) return;
        current.publish(player,stage,initial || old!=current);
        previous.put(player,current);
    }
}
