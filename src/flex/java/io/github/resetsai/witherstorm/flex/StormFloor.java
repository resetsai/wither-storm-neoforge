package io.github.resetsai.witherstorm.flex;

import java.lang.ref.WeakReference;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.WeakHashMap;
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
        Patches(Level level) { this.level=new WeakReference<>(level); }
        History forSample(Level level,StormSupport sample) {
            var h=histories.computeIfAbsent(sample.cells().grid,k->new History(level));
            if (histories.size()>StormWorkset.CAP+1) histories.pollFirstEntry();
            return h;
        }
    }

    private record Contact(AABB body,ContactGrid<?> grid,long tick,boolean grounded) {}

    /** A history belongs to one level on its own simulation thread. Neither snapshots nor
     * contacts retain entities or the world. In particular a reconnect starts from scratch. */
    static final class History {
        final WeakReference<Level> level;
        final ArrayDeque<ContactGrid<?>> recent=new ArrayDeque<>();
        final RideHistory rides=new RideHistory();
        final WeakHashMap<Entity,Contact> feet=new WeakHashMap<>();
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

        private boolean walked(ServerPlayer p,AABB shifted,SurfaceMotion after,Vec3 walk) {
            if (walk.horizontalDistanceSqr()>.25 || Math.abs(walk.y)>.08) return false;
            var replay=after.collide(shifted,new Vec3(walk.x,-.08,walk.z),Math.min(p.maxUpStep(),.08),true);
            if (replay.distanceToSqr(walk)>EPS*EPS) return false;
            var level=p.serverLevel();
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
                var chart=cells==null?null:new StormChart(sample,cells);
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
    static CellGrid material(StormSupport sample) {
        int owner=-1;
        for (var p:BlockPos.betweenClosed(sample.min(),sample.max())) {
            if (sample.state(p)==0) continue;
            int group=sample.group(p);
            if (group<0 || owner>=0 && owner!=group) return null;
            owner=group;
        }
        var grid=CellGrid.of(sample.min(),sample.max(),sample::realState);
        for (var cell:grid.occupied()) if (!cell.overhang().isEmpty()) return null;
        return grid;
    }

    private static History history(Entity e,AABB bounds) {
        var level=e.level();
        if (level.dimension()!=Level.OVERWORLD) return null;
        var sample=StormSupport.at(level,e.position());
        if (sample==null) return null;
        var patches=CURRENT.get();
        if (patches==null || patches.level.get()!=level) CURRENT.set(patches=new Patches(level));
        var h=patches.forSample(level,sample);
        if (bounds!=null && !h.nearby(sample,bounds)) return null;
        h.accept(sample);
        return h;
    }

    private static boolean physical(Entity e) {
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

    /** Additional server-side rejection only. Never turns a vanilla rejection into acceptance. */
    static boolean crossed(ServerPlayer p,AABB from,double x,double y,double z) {
        var h=history(p,from.minmax(from.move(x-from.getCenter().x,y-from.minY,z-from.getCenter().z)));
        if (h==null || h.grid==null || p.isPassenger()) return false;
        var delta=new Vec3(x-from.getCenter().x,y-from.minY,z-from.getCenter().z);
        return !h.matches(p,from,delta) && FlexBodies.crossed(p,from,delta,h.grid,h.recent,h.rides,h.source.tick());
    }

    /** End-of-tick floor witness. Airborne actors are tracked near a moving floor only
     * so it can intercept them from below. They never inherit a foot carrier. */
    @SubscribeEvent
    public static void after(EntityTickEvent.Post event) {
        remember(event.getEntity());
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
        if (motion.support(body,distance,grounded ? .025 : EPS)!=null && !motion.intersects(body.deflate(EPS))) {
            h.feet.put(e,new Contact(body,h.grid,h.source.tick(),grounded));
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
        History h=null;
        Contact previous=null;
        for (var candidate:patches.histories.values()) {
            var step=candidate.feet.remove(e);
            if (step!=null) { h=candidate; previous=step; }
        }
        if (previous==null || !physical(e) || !ownsMotion(e)
                || previous.grounded()!=e.onGround()
                || previous.grounded() && e.getDeltaMovement().y>.05) return;
        h.accept(StormSupport.continuing(e.level(),h.source));
        if (h.grid==previous.grid()) return;
        var box=e.getBoundingBox();
        if (!box.equals(previous.body())) return;
        if (h.grid!=null && previous.grid().cells==h.grid.cells && h.source.tick()>previous.tick()
                && h.source.tick()-previous.tick()<=RideHistory.MAX_BATCH) {
            var step=h.travel(e,previous.grid(),box,h.grid,previous.grounded());
            if (step!=null && step.lengthSqr()>1e-14) {
                if (h.source.cells().site!=null && h.source.mode()==StormPacket.Mode.LIVE) {
                    var selected=StormSupport.at(e.level(),e.position());
                    if (selected==null) return;
                    if (!selected.sameStream(h.source)) {
                        if (!h.overlap.test(h.source,h.grid,selected,box.move(step))) return;
                        if (Boolean.getBoolean("witherstorm.showcase"))
                            com.mojang.logging.LogUtils.getLogger().debug(
                                    "STORM_FOOT_TRANSFER side={} tick={} from={} to={} token={}",
                                    e.level().isClientSide?"client":"server",selected.tick(),
                                    h.source.cells().site.toShortString(),selected.cells().site.toShortString(),
                                    e.getId());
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

    private StormFloor() {}
}
