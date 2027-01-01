package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** A short-lived ranking hint. It grants no visibility, ownership or firing authority. */
@EventBusSubscriber(modid="witherstorm")
final class StormSignals {
    // At most one patrol in this server's overworld. The passive hooks never
    // load saved data, worlds or chunks to discover whether a patrol exists.
    private static final ThreadLocal<WeakReference<StormSignals>> ACTIVE=new ThreadLocal<>();
    private static final int CAPACITY=64, BUDGET=128;
    private static final int MERGE=8, SOUND_LIFE=52, THREAT_LIFE=80;
    private static final long NONE=Long.MIN_VALUE/2;
    private final ServerLevel level;
    private final BlockPos[] centers;
    private final Vec3[] origins;
    private final HashMap<LivingEntity,Trace> recent=new HashMap<>();
    private long checked=NONE;
    private int attempts,accepted,merged,dropped;

    private static final class Trace {
        // At most one reference to a sound event until the end of its tick.
        // Another LOWEST subscriber ordered after us can still cancel it.
        VanillaGameEvent pending;
        double pendingWeight,volume;
        long damage=NONE,sound=NONE;

        double noise(long now) { return volume*Math.max(0,1.-(now-sound)/(double)SOUND_LIFE); }
        double threat(long now) { return .22*Math.max(0,1.-(now-damage)/(double)THREAT_LIFE); }
    }

    StormSignals(ServerLevel world,BlockPos center) {
        this(world,new BlockPos[]{center});
    }

    StormSignals(ServerLevel world,BlockPos[] centers) {
        this.level=world;
        var unique=new java.util.LinkedHashSet<BlockPos>();
        for (var pos:centers) if (pos!=null) unique.add(pos.immutable());
        this.centers=unique.toArray(BlockPos[]::new);
        this.origins=new Vec3[this.centers.length];
        for (int i=0;i<this.centers.length;i++) this.origins[i]=Vec3.atCenterOf(this.centers[i]);
        ACTIVE.set(new WeakReference<>(this));
    }

    private boolean inAnyRange(Vec3 source,double maxSq) {
        for (var origin:origins) if (source.distanceToSqr(origin)<=maxSq) return true;
        return false;
    }

    private boolean eligibleAny(LivingEntity entity) {
        for (var center:centers) if (StormHunt.eligible(level,center,entity)) return true;
        return false;
    }

    private static StormSignals active() {
        var ref=ACTIVE.get();
        return ref==null?null:ref.get();
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    static void listen(VanillaGameEvent event) {
        var area=active();
        if (area==null || event.getLevel()!=area.level || !(event.getCause() instanceof LivingEntity actor)) return;
        var kind=event.getVanillaEvent();
        if ((kind.is(GameEvent.HIT_GROUND) || kind.is(GameEvent.SPLASH) || kind.is(GameEvent.ELYTRA_GLIDE)
                || kind.is(GameEvent.STEP) || kind.is(GameEvent.SWIM))
                && StormStage.recentlyPulled(area.level,actor)) return;
        double volume;
        if (kind.is(GameEvent.PROJECTILE_SHOOT) || kind.is(GameEvent.BLOCK_DESTROY)) volume=.16;
        else if (kind.is(GameEvent.BLOCK_PLACE) || kind.is(GameEvent.HIT_GROUND)
                || kind.is(GameEvent.SPLASH) || kind.is(GameEvent.ELYTRA_GLIDE)) volume=.11;
        else if (kind.is(GameEvent.STEP) || kind.is(GameEvent.SWIM)) volume=.06;
        else return;
        var where=event.getEventPosition();
        if (!(actor.getBoundingBox().distanceToSqr(where)<=64)) return;
        var row=area.row(actor,where);
        if (row==null) return;
        if (area.level.getGameTime()-row.sound<MERGE && volume<=row.volume
                || row.pending!=null && volume<=row.pendingWeight) {
            area.merged++;
            return;
        }
        row.pending=event;
        row.pendingWeight=volume;
    }

    @SubscribeEvent
    static void observe(LivingDamageEvent.Post event) {
        var area=active();
        var victim=event.getEntity();
        if (area==null || victim.level()!=area.level || !(event.getNewDamage()>0)
                || !(event.getSource().getEntity() instanceof LivingEntity actor) || actor==victim) return;
        var row=area.row(actor,victim.position());
        if (row!=null) row.damage=area.level.getGameTime();
    }

    private Trace row(LivingEntity entity,Vec3 source) {
        double range=StormStage.huntRange(level);
        if (!(range>0 && range<=96 && inAnyRange(source,range*range))) return null;
        long time=level.getGameTime();
        if (time!=checked) { checked=time; attempts=0; }
        if (attempts++>=BUDGET) { dropped++; return null; }
        if (!eligibleAny(entity) || !TendrilTrace.loaded(level,BlockPos.containing(source)))
            return null;
        if (recent.size()>=CAPACITY && !recent.containsKey(entity)) { dropped++; return null; }
        return recent.computeIfAbsent(entity,key->new Trace());
    }

    void update(long time) {
        var it=recent.entrySet().iterator();
        while (it.hasNext()) {
            var entry=it.next();
            if (!eligibleAny(entry.getKey())) {
                it.remove();
                continue;
            }
            var trace=entry.getValue();
            if (trace.pending!=null) {
                if (!trace.pending.isCanceled() && trace.pending.getCause()==entry.getKey()
                        && trace.pendingWeight>=trace.noise(time)) {
                    trace.sound=time;
                    trace.volume=trace.pendingWeight;
                    accepted++;
                }
                trace.pending=null;
            }
            if (time-trace.sound>=SOUND_LIFE && time-trace.damage>=THREAT_LIFE) it.remove();
        }
    }

    double weight(LivingEntity subject) {
        var trace=recent.get(subject);
        if (trace==null) return 0;
        long now=level.getGameTime();
        return trace.noise(now)+trace.threat(now);
    }

    boolean recentDamageBy(LivingEntity subject) {
        var trace=recent.get(subject);
        return trace!=null && trace.threat(level.getGameTime())>0;
    }

    void forget() { recent.clear(); }

    void close() {
        if (active()==this) ACTIVE.remove();
        forget();
        LogUtils.getLogger().info("STORM_SIGNALS sounds={} merged={} dropped={}",accepted,merged,dropped);
    }
}
