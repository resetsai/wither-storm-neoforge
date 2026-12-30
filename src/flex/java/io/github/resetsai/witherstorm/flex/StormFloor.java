package io.github.resetsai.witherstorm.flex;

import java.lang.ref.WeakReference;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Local full-resolution material windows in the Overworld. No entity is added to either level. */
@EventBusSubscriber(modid="witherstorm")
public final class StormFloor {
    private static final double EPS=1e-5;
    private static final ThreadLocal<Patches> CURRENT=new ThreadLocal<>();
    private static final class Patches {
        final WeakReference<Level> level;
        final LinkedHashMap<Bounds,History> histories=new LinkedHashMap<>(8,.75f,true);
        final Map<ServerPlayer,Endpoint> offers=StormSupport.actorMap();
        final Map<Entity,JointFoot> rechecks=StormSupport.actorMap();
        final Map<ServerPlayer,Arrival> arrivals=StormSupport.actorMap();
        Patches(Level level) { this.level=new WeakReference<>(level); }
        History forSample(Level level,StormSupport sample) {
            var h=histories.computeIfAbsent(sample.cells().grid,k->new History(level));
            if (histories.size()>StormWorkset.CAP+1) histories.pollFirstEntry();
            return h;
        }
    }

    private record Contact(AABB body,ContactGrid<?> grid,long tick,boolean grounded,long exactAt,JointFoot joint) {}

    /** A history belongs to one level on its own simulation thread. Neither snapshots nor
     * contacts retain entities or the world. In particular a reconnect starts from scratch. */
    static final class History {
        final WeakReference<Level> level;
        final ArrayDeque<ContactGrid<?>> recent=new ArrayDeque<>();
        final RideHistory rides=new RideHistory();
        final Map<Entity,Contact> feet=StormSupport.actorMap();
        final StormJoin.Landing overlap=new StormJoin.Landing();
        StormSupport source, broadSample;
        long lastStep=Long.MIN_VALUE;
        AABB broad;

        // Broad phase only. Contact requires the occupied, verified chart.
        boolean nearby(StormSupport sample,AABB box) {
            if (sample!=broadSample) {
                broadSample=sample;
                broad=AABB.ofSize(sample.center(),96,96,96);
            }
            return broad.intersects(box);
        }
        ContactGrid<StormChart> grid;
        final ArrayDeque<StormPassage> transitions=new ArrayDeque<>();

        /** Replay only genuine adjacent support movements, ending no more than three
         * accepted poses behind. No free flight, duration allowance or arbitrary direction. */
        Vec3 travel(Entity e,ContactGrid<?> first,AABB box,ContactGrid<?> last) {
            return travel(e,first,box,last,true);
        }

        Vec3 travel(Entity e,ContactGrid<?> first,AABB box,ContactGrid<?> last,boolean grounded) {
            var step=Vec3.ZERO;
            var at=first;
            int count=0;
            for (var leg:transitions) {
                if (leg.from!=at) continue;
                if (++count>RideHistory.MAX_BATCH) return null;
                var moved=grounded ? leg.move(e,box.move(step)) : leg.lift(e,box.move(step),leg.to!=last);
                if (moved==null) return null;
                step=step.add(moved);
                if (step.lengthSqr()>100) return null;
                at=leg.to;
                if (at==last) return step;
            }
            return null;
        }

        boolean matches(ServerPlayer p,AABB box,Vec3 delta) {
            if (transitions.isEmpty() || delta.lengthSqr()>100 || p.getAbilities().flying) return false;
            var end=box.move(delta);
            for (var next:recent) {
                var after=new SurfaceMotion(next);
                if (after.support(end,EPS,EPS)==null || after.intersects(end.deflate(EPS))) continue;
                // A simulation tick may reuse the preceding accepted frame.
                // Prove both foot contacts and the precise downhill/uphill walk on
                // that single pose. No additional history or lateral allowance.
                if (delta.horizontalDistanceSqr()>0 && after.support(box,EPS,EPS)!=null
                        && !after.intersects(box.deflate(EPS)) && walked(p,box,after,delta)) return true;
                for (var leg:transitions) {
                    if (leg.from==next || leg.from==leg.to) continue;
                    var before=new SurfaceMotion(leg.from);
                    if (before.support(box,EPS,EPS)==null || before.intersects(box.deflate(EPS))) continue;
                    Vec3 carry=travel(p,leg.from,box,next);
                    if (carry!=null && walked(p,box.move(carry),after,delta.subtract(carry))) return true;
                }
            }
            return false;
        }

        private boolean walked(Entity p,AABB shifted,SurfaceMotion after,Vec3 walk) {
            if (walk.horizontalDistanceSqr()>.25 || Math.abs(walk.y)>.08) return false;
            var replay=after.collide(shifted,new Vec3(walk.x,-.08,walk.z),Math.min(p.maxUpStep(),.08),true);
            if (replay.distanceToSqr(walk)>EPS*EPS) return false;
            var level=p.level();
            var sweep=shifted.expandTowards(walk);
            if (!level.getWorldBorder().isWithinBounds(sweep) || !level.hasChunksAt(
                    BlockPos.containing(sweep.minX,sweep.minY,sweep.minZ),
                    BlockPos.containing(sweep.maxX,sweep.maxY,sweep.maxZ))) return false;
            var world=Entity.collideBoundingBox(p,walk,shifted,level,level.getEntityCollisions(p,sweep));
            return world.distanceToSqr(walk)<=EPS*EPS;
        }

        History(Level level) { this.level=new WeakReference<>(level); }

        void accept(StormSupport sample) {
            if (source==sample) return;
            var world=level.get();
            if (world!=null && world.isClientSide && sample!=null && sample.sameStream(source)
                    && sample.frame().action()!=null) {
                if (source.tick()>=sample.tick()) return; // A confirmed batch must not rewind.
                long time=world.getGameTime();
                // Several collision requests within one simulation tick must
                // see one consistent foot pose.
                if (time==lastStep && sample.tick()-source.tick()<=3) return;
                lastStep=time;
                sample=StormSupport.advance(world,source,sample);
            }
            if (sample!=null && source!=null && sample.tick()>source.tick()+1)
                StormSupport.preceding(level.get(),source,sample,this::record);
            record(sample);
        }

        private void record(StormSupport sample) {
            boolean same=sample!=null && sample.sameStream(source) && sample.tick()==source.tick()+1;
            var before=grid;
            long oldTick=source==null ? -1 : source.tick();
            boolean fixed=same && source.frame().action()==null && sample.frame().action()==null;
            source=sample;
            if (!same || sample.tick()!=oldTick+1) {
                recent.clear();
                rides.clear();
                transitions.clear();
            }
            if (sample==null) { grid=null; return; }
            if (!fixed) {
                var cells=same ? before.cells : material(sample);
                var chart=cells==null?null:new StormChart(sample,cells,same?before.map:null);
                if (chart!=null && sample.cells().site!=null
                        && !(same?before.map:chart).positive(cells,chart)) chart=null;
                grid=chart==null?null:new ContactGrid<>(cells,chart);
            }
            if (grid==null) { source=null; return; }
            if (before!=grid && same && sample.tick()==oldTick+1) {
                var transfer=new StormPassage(before,grid);
                if (transfer.safe()) {
                    transitions.addLast(transfer);
                    while (transitions.size()>RideHistory.MAX_BATCH+3) transitions.removeFirst();
                } else {
                    transitions.clear();
                    rides.clear();
                    recent.clear();
                }
            }
            recent.addLast(grid);
            while (recent.size()>4) recent.removeFirst();
            rides.accept(grid);
        }
    }

    /** Only one continuous chart can share corner indices. Never fill absent cells or use
     * approximations when a material spans a second deformation chart. */
    static boolean joinedWindow(StormSupport sample) {
        var min=sample.min();
        var max=sample.max();
        int w=max.getX()-min.getX()+2;
        int h=max.getY()-min.getY()+2;
        int d=max.getZ()-min.getZ()+2;
        int[] cornerMask=new int[w*h*d];
        boolean solid=false;
        for (var p:BlockPos.betweenClosed(min,max)) {
            if (sample.state(p)==0) continue;
            int group=sample.group(p);
            if (group<0) return false;
            solid=true;
            int bx=p.getX()-min.getX(),by=p.getY()-min.getY(),bz=p.getZ()-min.getZ();
            for (int mask=0;mask<8;mask++) {
                int idx=((bz+(mask>>2))*h+(by+(mask>>1&1)))*w+(bx+(mask&1));
                if (!io.github.resetsai.witherstorm.flex.motion.StormRig.joinedMask(cornerMask[idx],group))
                    return false;
                cornerMask[idx]|=1<<group;
            }
        }
        return solid;
    }

    static CellGrid material(StormSupport sample) {
        if (!joinedWindow(sample)) return null;
        var grid=CellGrid.of(sample.min(),sample.max(),sample::realState);
        boolean hasOverhang=false;
        for (var cell:grid.occupied()) if (!cell.overhang().isEmpty()) { hasOverhang=true; break; }
        if (!hasOverhang) return grid;
        var min=sample.min();
        var max=sample.max();
        int w=max.getX()-min.getX()+2;
        int h=max.getY()-min.getY()+2;
        int d=max.getZ()-min.getZ()+2;
        int[] cornerMask=new int[w*h*d];
        for (var cell:grid.occupied()) {
            var p=cell.pos();
            int group=sample.group(p);
            if (group<0) return null;
            int bx=p.getX()-min.getX(),by=p.getY()-min.getY(),bz=p.getZ()-min.getZ();
            for (int mask=0;mask<8;mask++) {
                int idx=((bz+(mask>>2))*h+(by+(mask>>1&1)))*w+(bx+(mask&1));
                cornerMask[idx]|=1<<group;
            }
        }
        for (var cell:grid.occupied()) {
            if (cell.overhang().isEmpty()) continue;
            int owner=sample.group(cell.pos());
            if (owner<0) return null;
            for (var over:cell.overhang()) {
                if (!sample.includes(over)) return null;
                int bx=over.getX()-min.getX(),by=over.getY()-min.getY(),bz=over.getZ()-min.getZ();
                for (int mask=0;mask<8;mask++) {
                    int idx=((bz+(mask>>2))*h+(by+(mask>>1&1)))*w+(bx+(mask&1));
                    if ((cornerMask[idx]&~(1<<owner))!=0) return null;
                }
            }
        }
        return grid;
    }

    /** Local footprint on one completed handoff. Preserve the actual joint
     * box, not the location reached several walking steps later. A new
     * window can already carry the sole beyond the old one's inner edge. */
    record JointFoot(StormSupport old,StormSupport next,AABB joint,AABB at,long tick) {
        JointFoot follow(History current,Entity e,long local,AABB box) {
            if (tick+1!=local || current==null || current.source!=next || current.grid==null
                    || Math.abs(box.getXsize()-at.getXsize())>EPS
                    || Math.abs(box.getYsize()-at.getYsize())>EPS
                    || Math.abs(box.getZsize()-at.getZsize())>EPS) return null;
            var motion=new SurfaceMotion(current.grid);
            var walk=box.getCenter().subtract(at.getCenter());
            if (!current.walked(e,at,motion,walk) || motion.support(box,EPS,EPS)==null
                    || motion.intersects(box.deflate(EPS))) return null;
            return new JointFoot(old,next,joint,box,local);
        }

        boolean confirms(StormJoin.Pending pair,History prior,History current,AABB box,long local) {
            return pair!=null && pair.endpoint()==old && pair.arrival()==next && tick==local-1
                    && prior!=null && prior.source==old && current!=null && current.source==next
                    && current.grid!=null && box.equals(at)
                    && prior.overlap.test(old,prior.grid,next,joint);
        }
    }

    // The old proof is only useful for one more local collision tick.
    // Never expose it as a new pose to interactions or to the server.
    private static History rechecked(Entity e,Patches patches) {
        if (!e.level().isClientSide || patches==null || patches.level.get()!=e.level()) return null;
        var foot=patches.rechecks.get(e);
        if (foot==null || !e.onGround() || e.getDeltaMovement().y>.05 || !physical(e) || !ownsMotion(e)) return null;
        var pair=StormSupport.recheck(e.level());
        if (pair==null || pair.arrival()!=foot.next() || foot.tick()+1!=e.level().getGameTime()) return null;
        var now=patches.histories.get(pair.arrival().cells().grid);
        if (now==null || now.source!=foot.next() || now.grid==null) return null;
        if (foot.at().equals(e.getBoundingBox())) return now;
        return foot.follow(now,e,e.level().getGameTime(),e.getBoundingBox())!=null ? now : null;
    }

    static History history(Entity e,AABB bounds) {
        var level=e.level();
        if (level.dimension()!=Level.OVERWORLD) return null;
        var sample=StormSupport.at(e);
        var patches=CURRENT.get();
        if (sample==null) return rechecked(e,patches);
        if (patches==null || patches.level.get()!=level) CURRENT.set(patches=new Patches(level));
        var h=patches.forSample(level,sample);
        if (bounds!=null && !h.nearby(sample,bounds)) return null;
        h.accept(sample);
        return h;
    }

    static boolean physical(Entity e) {
        return !e.noPhysics && !e.isSpectator() && !e.isPassenger() && e.isAlive();
    }

    // The local client owns its predicted actor. The server verifies movement packets
    // separately, including when a client controls the root vehicle.
    private static boolean ownsMotion(Entity e) {
        if (e.level().isClientSide()) return e.isControlledByLocalInstance();
        if (e.level().getPlayerByUUID(e.getUUID())==e) return false;
        return e.getControllingPassenger()==null || e.isControlledByLocalInstance();
    }

    static Vec3 collide(Entity e,Vec3 vanilla) {
        if (vanilla.lengthSqr()==0 || !physical(e)) return vanilla;
        var h=history(e,e.getBoundingBox().expandTowards(vanilla));
        return h==null ? vanilla : FlexBodies.collide(e,vanilla,h.grid);
    }

    static boolean supported(Entity e,double x,double z,double distance) {
        if (!physical(e)) return false;
        var h=history(e,e.getBoundingBox().move(x,0,z).expandTowards(0,-distance,0));
        return h!=null && h.grid!=null && new SurfaceMotion(h.grid)
                .support(e.getBoundingBox().move(x,0,z),distance+.001,.025)!=null;
    }

    /** A player packet can be the last confirmed displacement on the old
     * chart plus a walk on the new chart at the common endpoint. Both sides
     * must have been sent together. Replaying the new chart backwards, or
     * accepting a move solely because it ends on the current surface, would
     * skip the old swept volume. */
    record Endpoint(StormSupport old,StormSupport arrival,AABB start,ContactGrid<?> witness,int steps) {
        Endpoint(StormSupport old,StormSupport arrival,AABB start) {
            this(old,arrival,start,null,0);
        }

        private boolean available(History history,ServerPlayer player,AABB from,Vec3 delta,
                                  StormSupport observed,StormSupport previous) {
            if (!start.equals(from) || !physical(player) || player.getAbilities().flying || !(delta.lengthSqr()<=100)
                    || !arrival.sameStream(observed) || !old.sameStream(previous)
                    || previous.tick()!=observed.tick() || previous.frame()!=observed.frame()
                    || history==null || !old.sameStream(history.source)
                    || !StormJoin.paired(old,arrival)) return false;
            long age=observed.tick()-arrival.tick();
            return age>=0 && age<3 && history.source.tick()>=old.tick()
                    && history.source.tick()<=observed.tick();
        }

        boolean matches(History history,ServerPlayer player,AABB from,Vec3 delta,
                        StormSupport observed,StormSupport previous) {
            if (!available(history,player,from,delta,observed,previous)) return false;
            long age=observed.tick()-arrival.tick();
            var past=history.recent.descendingIterator();
            for (long t=history.source.tick(); t>old.tick() && past.hasNext(); t--) past.next();
            if (!past.hasNext()) return false;
            var last=past.next();
            var deck=new SurfaceMotion(last);
            // The starting foot, not just the last step, must still be
            // within the original three-tick validation budget.
            while (past.hasNext() && ++age<=3) {
                var first=past.next();
                if (witness!=null && first!=witness) continue;
                var early=new SurfaceMotion(first);
                if (early.support(from,EPS,EPS)==null || early.intersects(from.deflate(EPS))) continue;
                var carry=history.travel(player,first,from,last);
                if (carry==null) continue;
                var edge=from.move(carry);
                if (history.overlap.test(old,last,arrival,edge)
                        && history.overlap.test(old,last,arrival,from.move(delta))
                        && history.walked(player,edge,deck,delta.subtract(carry))) return true;
            }
            return false;
        }

        /** Two movement packets can have left the client on the old surface
         * before the switch even arrived. Prove an old step and the remaining
         * swept route to the common endpoint before carrying a single offer
         * forward. Neither the published tick nor its deadline ever changes. */
        Endpoint preceding(History history,ServerPlayer player,AABB from,Vec3 target,
                           StormSupport observed,StormSupport previous) {
            if (steps>=2) return null;
            var delta=new Vec3(target.x-from.getCenter().x,target.y-from.minY,target.z-from.getCenter().z);
            if (delta.lengthSqr()<=EPS*EPS || !available(history,player,from,delta,observed,previous)) return null;
            // The next call must start at the exact box vanilla builds for the
            // submitted position. A rejected move, resize or correction breaks it.
            var end=player.getDimensions(player.getPose()).makeBoundingBox(target);
            var translated=from.move(delta);
            if (translated.getCenter().distanceToSqr(end.getCenter())>EPS*EPS
                    || Math.abs(from.getXsize()-end.getXsize())>EPS
                    || Math.abs(from.getYsize()-end.getYsize())>EPS
                    || Math.abs(from.getZsize()-end.getZsize())>EPS) return null;
            var past=history.recent.descendingIterator();
            for (long t=history.source.tick(); t>old.tick() && past.hasNext(); t--) past.next();
            if (!past.hasNext()) return null;
            var joint=past.next();
            ContactGrid<?> after=null;
            long age=observed.tick()-arrival.tick();
            while (past.hasNext() && ++age<=3) {
                var first=past.next();
                // Only one already proven frame may repeat, and only once.
                var next=witness==first?first:after;
                after=first;
                if (next==null || witness!=null && witness!=first) continue;
                var begin=new SurfaceMotion(first);
                if (begin.support(from,EPS,EPS)==null || begin.intersects(from.deflate(EPS))) continue;
                var surface=new SurfaceMotion(next);
                if (surface.support(end,EPS,EPS)==null || surface.intersects(end.deflate(EPS))) continue;
                var carry=next==first?Vec3.ZERO:history.travel(player,first,from,next);
                if (carry==null || !history.walked(player,from.move(carry),surface,delta.subtract(carry))) continue;
                var remaining=history.travel(player,next,end,joint);
                if (remaining!=null && history.overlap.test(old,joint,arrival,end.move(remaining)))
                    return new Endpoint(old,arrival,end,next,steps+1);
            }
            return null;
        }
    }

    /** A verified seam can suggest a new observation centre, never a
     * movement. Only consume after vanilla has accepted the position. */
    record Arrival(Endpoint crossing,StormSupport sent,Vec3 target,Vec3 following) {
        Arrival(Endpoint crossing,StormSupport sent,Vec3 target) {
            this(crossing,sent,target,null);
        }

        /** Only observe a single immediately following packet already
         * accepted by the standard swept-foot validator on the new chart.
         * This does not decide movement. A second packet ends eligibility. */
        Arrival observe(ServerPlayer player,History next,AABB from,Vec3 end) {
            if (sent.tick()==crossing.arrival.tick()) return this; // Preserve the first-pose walk guard.
            if (following!=null || next==null || sent!=next.source
                    || !from.equals(player.getDimensions(player.getPose()).makeBoundingBox(target))) return null;
            return new Arrival(crossing,sent,target,end);
        }

        /** A submitted endpoint can still be refused by vanilla. Check
         * the actual final position, then independently replay exactly
         * the first adjacent leg from the paired endpoint and its walk. */
        private boolean followed(ServerPlayer player,AABB at,History next,long age) {
            if (following==null || !following.equals(player.position()) || next==null
                    || next.source!=sent || next.grid==null || age<1 || age>2
                    || next.recent.size()<=age || next.recent.getLast()!=next.grid) return false;
            var it=next.recent.descendingIterator();
            if (age==2) it.next();
            var finish=it.next();
            var begin=it.next();
            var body=player.getBoundingBox();
            if (!body.equals(player.getDimensions(player.getPose()).makeBoundingBox(following))) return false;
            var surface=new SurfaceMotion(finish);
            var foot=surface.support(body,EPS,EPS);
            if (foot==null || surface.intersects(body.deflate(EPS))
                    || !sent.includes(foot.cell().offset(-1,-1,-1)) || !sent.includes(foot.cell().offset(1,1,1)))
                return false;
            var carry=next.travel(player,begin,at,finish);
            if (carry==null || !next.walked(player,at.move(carry),surface,following.subtract(target).subtract(carry))) return false;
            if (Boolean.getBoolean("witherstorm.showcase"))
                com.mojang.logging.LogUtils.getLogger().debug("STORM_LEASE_STEP actor={} joint={} foot={} checked={}",
                        player.getId(),crossing.arrival.tick(),crossing.arrival.tick()+1,sent.tick());
            return true;
        }

        /** A second movement can arrive on the first pose of the new
         * chart. There is no motion history there yet. Verify an exact
         * same-pose walk from the accepted endpoint, on both real faces. */
        boolean repeat(ServerPlayer player,AABB from,Vec3 step,History next,History old,StormSupport prior) {
            if (sent!=crossing.arrival || next==null || next.source!=sent || next.grid==null
                    || !next.transitions.isEmpty() || next.recent.size()!=1 || next.recent.getFirst()!=next.grid
                    || old==null || old.source!=crossing.old || prior!=old.source
                    || !physical(player) || player.getAbilities().flying || !(step.horizontalDistanceSqr()>0)
                    || !from.equals(player.getDimensions(player.getPose()).makeBoundingBox(target))) return false;
            return old.overlap.test(prior,old.grid,sent,from)
                    && old.overlap.test(prior,old.grid,sent,from.move(step))
                    && next.walked(player,from,new SurfaceMotion(next.grid),step);
        }

        boolean confirmed(ServerPlayer player,History history,StormSupport current,StormSupport old) {
            return confirmed(player,history,current,old,null);
        }

        boolean confirmed(ServerPlayer player,History history,StormSupport current,StormSupport old,History next) {
            if (sent!=current || old==null || current==null || history==null
                    || current.tick()!=old.tick() || current.frame()!=old.frame()
                    || !crossing.arrival.sameStream(current) || !crossing.old.sameStream(old)
                    || !old.sameStream(history.source) || history.source.tick()>old.tick()
                    || !physical(player) || player.getAbilities().flying) return false;
            long age=current.tick()-crossing.arrival.tick();
            long offset=history.source.tick()-crossing.arrival.tick();
            if (age<0 || age+1>3 || offset<0) return false;
            var it=history.recent.descendingIterator();
            for (int i=0;i<offset && it.hasNext();i++) it.next();
            if (!it.hasNext()) return false;
            var joint=it.next();
            var body=player.getBoundingBox();
            var at=player.getDimensions(player.getPose()).makeBoundingBox(target);
            if (Math.abs(body.getXsize()-crossing.start.getXsize())>EPS
                    || Math.abs(body.getYsize()-crossing.start.getYsize())>EPS
                    || Math.abs(body.getZsize()-crossing.start.getZsize())>EPS
                    || !history.overlap.test(crossing.old,joint,crossing.arrival,at)) return false;
            if (!history.overlap.test(crossing.old,joint,crossing.arrival,body))
                return followed(player,at,next,age);
            // Additional same-pose walking can arrive in the same batch.
            // Recheck the actual box and the entire short displacement.
            return body.equals(at) || history.walked(player,at,new SurfaceMotion(joint),player.position().subtract(target));
        }
    }

    /** Check the actual source instances, not only the revision number.
     * A reloaded column can contain the same states but has no receipt. */
    static boolean resident(StormSupport.Source source,StormSupport pose) {
        if (source==null || pose==null || source.dirty || source.accepted!=pose
                || source.valid!=pose.cells() || source.revision!=pose.revision()) return false;
        for (int i=0;i<source.chunks.length;i++) {
            int x=(source.halo.x0()>>4)+i%source.countX;
            int z=(source.halo.z0()>>4)+i/source.countX;
            if (source.chunks[i]==null || source.body.getChunkSource().getChunkNow(x,z)!=source.chunks[i])
                return false;
        }
        return true;
    }

    /** Consumed once, before the next material publication. */
    static Arrival takeArrival(ServerPlayer p) {
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=p.level()) return null;
        var proof=patches.arrivals.remove(p);
        if (proof==null) return null;
        var active=StormSupport.at(p);
        if (proof.sent!=active || active.tick()+1!=p.level().getGameTime()) return null;
        var source=StormSupport.nativeSource(p.serverLevel(),active);
        if (!resident(source,active) || source.sent.getOrDefault(p,-1L)!=active.revision()) return null;
        var old=proof.crossing.old;
        var history=patches.histories.get(old.cells().grid);
        var latest=StormSupport.continuing(p.level(),old);
        if (!resident(StormSupport.nativeSource(p.serverLevel(),latest),latest)) return null;
        return proof.confirmed(p,history,active,latest,
                patches.histories.get(active.cells().grid))?proof:null;
    }

    static void offer(ServerPlayer player,StormSupport old,StormSupport next) {
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=player.level()) return;
        var h=patches.histories.get(old.cells().grid);
        if (h==null || !old.sameStream(h.source)) return;
        h.accept(old);
        if (h.grid==null || h.source!=old) return;
        patches.offers.put(player,new Endpoint(old,next,player.getBoundingBox()));
    }

    static void expire(ServerPlayer player,StormSupport current) {
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=player.level()) return;
        patches.arrivals.remove(player);
        var proposal=patches.offers.get(player);
        if (proposal!=null && (!proposal.arrival.sameStream(current)
                || current.tick()-proposal.arrival.tick()>=3)) patches.offers.remove(player);
    }

    private static boolean crossing(ServerPlayer player,AABB from,Vec3 delta,History h,double x,double y,double z) {
        var patches=CURRENT.get();
        var previous=patches.offers.remove(player);
        if (previous==null || !previous.arrival.sameStream(h.source)) return false;
        var old=patches.histories.get(previous.old.cells().grid);
        var confirmed=StormSupport.continuing(player.level(),previous.old);
        boolean match=previous.matches(old,player,from,delta,h.source,confirmed);
        if (match) patches.arrivals.put(player,new Arrival(previous,h.source,new Vec3(x,y,z)));
        else {
            var next=previous.preceding(old,player,from,new Vec3(x,y,z),h.source,confirmed);
            if (next!=null) {
                patches.offers.put(player,next);
                if (Boolean.getBoolean("witherstorm.showcase")) com.mojang.logging.LogUtils.getLogger().debug(
                        "STORM_CROSS_BEFORE end={} now={} replay={} shift={}",
                        next.arrival.tick(),h.source.tick(),next.steps,delta);
                return true;
            }
        }
        if (Boolean.getBoolean("witherstorm.showcase")) com.mojang.logging.LogUtils.getLogger().debug(
                "STORM_CROSS_CHECK from={} now={} sameBox={} verified={} shift={}",
                previous.arrival.tick(),h.source.tick(),from.equals(previous.start),match,delta);
        return match;
    }

    private static boolean repeat(ServerPlayer player,AABB from,Vec3 delta,History h) {
        var patches=CURRENT.get();
        var proof=patches.arrivals.get(player);
        if (proof==null || proof.sent!=h.source) return false;
        var old=proof.crossing.old;
        if (!proof.repeat(player,from,delta,h,patches.histories.get(old.cells().grid),
                StormSupport.continuing(player.level(),old))) return false;
        if (Boolean.getBoolean("witherstorm.showcase"))
            com.mojang.logging.LogUtils.getLogger().debug("STORM_CROSS_STEP t={} shift={}",h.source.tick(),delta);
        return true;
    }

    /** Additional server-side rejection only. Never turns a vanilla rejection into acceptance. */
    static boolean crossed(ServerPlayer p,AABB from,double x,double y,double z) {
        var h=history(p,from.minmax(from.move(x-from.getCenter().x,y-from.minY,z-from.getCenter().z)));
        if (h==null || h.grid==null || p.isPassenger()) return false;
        var delta=new Vec3(x-from.getCenter().x,y-from.minY,z-from.getCenter().z);
        if (crossing(p,from,delta,h,x,y,z)) return false;
        if (h.matches(p,from,delta)) {
            var pending=CURRENT.get().arrivals;
            var proof=pending.remove(p);
            if (proof!=null) {
                var step=proof.observe(p,h,from,new Vec3(x,y,z));
                if (step!=null) pending.put(p,step);
            }
            return false;
        }
        if (repeat(p,from,delta,h)) return false;
        boolean rejected=FlexBodies.crossed(p,from,delta,h.grid,h.recent,h.rides,h.source.tick());
        if (rejected) CURRENT.get().arrivals.remove(p);
        return rejected;
    }

    /** End-of-tick floor witness. Airborne actors are tracked near a moving floor only
     * so it can intercept them from below. They never inherit a foot carrier. */
    @SubscribeEvent
    public static void after(EntityTickEvent.Post event) {
        var e=event.getEntity();
        var patches=CURRENT.get();
        try {
            remember(e);
        } finally {
            if (patches!=null && e.level().isClientSide && !patches.rechecks.isEmpty())
                patches.rechecks.remove(e);
        }
    }

    /** Only a scheduling hint for an already loaded overlapping window. In
     * particular this never permits a transit, a movement or a world write. */
    static BlockPos recentFoot(Entity actor,StormSupport observed,StormWorkset.Visit visit) {
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=actor.level() || !physical(actor)
                || !actor.onGround() && (visit==null || !visit.unchanged(actor,observed)))
            return null;
        return recentFoot(actor.getBoundingBox(),observed,patches.histories.get(observed.cells().grid));
    }

    static BlockPos recentFoot(AABB box,StormSupport observed,History h) {
        if (h==null || !observed.sameStream(h.source) || observed.cells().site==null
                || observed.mode()!=StormPacket.Mode.LIVE) return null;
        var poses=h.recent.descendingIterator();
        long age=observed.tick()-h.source.tick();
        if (age<0) return null;
        while (poses.hasNext() && age++<=3) {
            var surface=new SurfaceMotion(poses.next());
            var foot=surface.support(box,EPS,EPS);
            if (foot!=null && !surface.intersects(box.deflate(EPS))) return foot.cell();
        }
        return null;
    }

    static void remember(Entity e) {
        if (!physical(e)) return;
        var h=history(e,e.getBoundingBox());
        if (h==null || h.grid==null || !ownsMotion(e)) return;
        var body=e.getBoundingBox();
        boolean grounded=e.onGround();
        if (!grounded && (e.isVehicle() || h.source.frame().action()==null)) return;
        double distance=grounded ? .025 : StormPassage.MAX_REACH;
        if (!h.grid.bounds.intersects(body.expandTowards(0,-distance,0).inflate(.03))) return;
        var motion=new SurfaceMotion(h.grid);
        var foot=motion.support(body,distance,grounded ? .025 : EPS);
        if (foot!=null && !motion.intersects(body.deflate(EPS))) {
            long exact=grounded && e.level().isClientSide && Math.abs(foot.point().y-body.minY)<=EPS
                    ? e.level().getGameTime() : Long.MIN_VALUE;
            var trail=exact==Long.MIN_VALUE || CURRENT.get().rechecks.isEmpty() ? null : CURRENT.get().rechecks.get(e);
            var joint=trail==null ? null : trail.follow(h,e,exact,body);
            h.feet.put(e,new Contact(body,h.grid,h.source.tick(),grounded,exact,joint));
            if (grounded && e.level().isClientSide) StormFootPhase.remember(e,h.source);
        }
    }

    /** Per simulation tick, independent of how often the actor calls move (including zero). */
    @SubscribeEvent
    public static void before(EntityTickEvent.Pre event) {
        StormSupport.note(event.getEntity());
        carry(event.getEntity());
    }

    static void carry(Entity e) {
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=e.level()) return;
        if (e.level().isClientSide && !patches.rechecks.isEmpty()) patches.rechecks.remove(e);
        History h=null;
        Contact previous=null;
        for (var candidate:patches.histories.values()) {
            var step=candidate.feet.remove(e);
            if (step!=null) { h=candidate; previous=step; }
        }
        if (previous==null || !physical(e) || !ownsMotion(e)
                || previous.grounded()!=e.onGround()
                || previous.grounded() && e.getDeltaMovement().y>.05) return;
        var box=e.getBoundingBox();
        boolean sameBox=box.equals(previous.body());
        boolean held=sameBox && previous.grounded() && h.grid==previous.grid() && e.level().isClientSide;
        var next=held?StormSupport.rider(e.level(),h.source,previous.exactAt()):StormSupport.continuing(e.level(),h.source);
        if (held && previous.joint()!=null && previous.exactAt()==e.level().getGameTime()-1) {
            var pair=StormSupport.recheck(e.level());
            var foot=previous.joint();
            if (next==foot.next()) {
                patches.rechecks.put(e,foot);
            } else if (next==null && pair!=null) {
                var old=patches.histories.get(pair.endpoint().cells().grid);
                if (foot.confirms(pair,old,h,box,e.level().getGameTime())) {
                    patches.rechecks.put(e,foot);
                    if (Boolean.getBoolean("witherstorm.showcase"))
                        com.mojang.logging.LogUtils.getLogger().debug(
                                "STORM_RECHECK local={} joint={} token={}",foot.tick()+1,h.source.tick(),e.getId());
                    return;
                }
            }
        }
        // The old final pose can reach the client one frame before its
        // paired incoming material. No carry remains. Keep the old history
        // separate and prove the same occupied box before recording a join.
        if (held && next!=null && h.source!=null && h.source.tick()==next.tick()
                && !next.sameStream(h.source) && h.overlap.test(h.source,h.grid,next,box)) {
            transfer(e,h.source,next,box);
            return;
        }
        h.accept(next);
        if (!sameBox || h.grid==previous.grid()) return;
        if (h.grid!=null && previous.grid().cells==h.grid.cells && h.source.tick()>previous.tick()
                && h.source.tick()-previous.tick()<=RideHistory.MAX_BATCH) {
            var step=h.travel(e,previous.grid(),box,h.grid,previous.grounded());
            if (step!=null && step.lengthSqr()>1e-14) {
                if (h.source.cells().site!=null && h.source.mode()==StormPacket.Mode.LIVE) {
                    var selected=StormSupport.at(e);
                    if (selected==null) return;
                    if (!selected.sameStream(h.source)) {
                        if (!h.overlap.test(h.source,h.grid,selected,box.move(step))) return;
                        transfer(e,h.source,selected,box.move(step));
                    }
                }
                e.setPos(e.position().add(step));
                e.hasImpulse=true;
                return;
            }
        }
        if (!previous.grounded()) return;
        // Sleeping entities may skip movement while onGround. Wake them on loss of this
        // specific contact only, and never detach them from an ordinary solid floor.
        if (h.grid!=null && new SurfaceMotion(h.grid).support(box,.025,.025)!=null) return;
        if (e.level().noCollision(e,box.move(0,-EPS*2,0))) e.setOnGround(false);
    }

    private static void transfer(Entity e,StormSupport old,StormSupport next,AABB joint) {
        if (e.level().isClientSide)
            CURRENT.get().rechecks.put(e,new JointFoot(old,next,joint,joint,e.level().getGameTime()-1));
        if (Boolean.getBoolean("witherstorm.showcase"))
            com.mojang.logging.LogUtils.getLogger().debug(
                    "STORM_FOOT_TRANSFER side={} tick={} from={} to={} token={}",
                    e.level().isClientSide?"client":"server",next.tick(),
                    old.cells().site.toShortString(),next.cells().site.toShortString(),e.getId());
    }

    private StormFloor() {}
}
