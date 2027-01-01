package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormDischarge;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Bounded search around an observed point. The operator is never the target filter. */
record StormHunt(BlockPos center,LivingEntity subject,BlockPos aim,StormScore.Cue cue) {
    private static final int CANDIDATES=64;
    private static final int ATTEMPTS=8;
    enum Use { SHOT, PULL, ENGAGE }

    static boolean eligible(ServerLevel world,BlockPos center,LivingEntity subject) {
        double radius=StormStage.huntRange(world);
        return radius>0 && subject.level()==world && world.getEntity(subject.getUUID())==subject
                && StormStage.canTarget(world,subject)
                && subject.getBoundingBox().getCenter().distanceToSqr(Vec3.atCenterOf(center))<=radius*radius
                && TendrilTrace.loaded(world,subject.blockPosition());
    }

    private record Interest(LivingEntity subject,double score) {}

    private enum Sight {
        CLEAR, OUT_OF_RANGE, OUT_OF_VIEW, EYE_NOT_TICKING, TERRAIN, WORLD_UNCERTAIN, BODY, BODY_UNCERTAIN
    }

    /** Require direct sight from the actual eye on acquisition. The world ray is
     * conservative at non-air and cold boundaries. The source beam starts just
     * outside the emitting plane and accepts only a definite miss. */
    private static Sight sight(ServerLevel world, StormFrame frame, int head, Vec3 eye, Vec3 target) {
        var line=target.subtract(eye);
        double length=line.length();
        if (!(length>0 && length<=768)) return Sight.OUT_OF_RANGE;
        var forward=frame.forward(head);
        if (!(forward.x*line.x+forward.y*line.y+forward.z*line.z>.25*length)) return Sight.OUT_OF_VIEW;
        var terrain=StormRay.cast(world,eye,line.scale(1/length),length,frame);
        if (terrain.block()!=null) return Sight.TERRAIN;
        if (terrain.stopped()) {
            // Refine a refusal only. In particular an eye in empty sky above
            // build height must not need a loaded column on every scan.
            var at=BlockPos.containing(eye);
            if (world.isInWorldBounds(at) && world.getWorldBorder().isWithinBounds(at)
                    && (world.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==null
                        || !world.isPositionEntityTicking(at))) return Sight.EYE_NOT_TICKING;
            return Sight.WORLD_UNCERTAIN;
        }
        var start=frame.eye(head);
        var end=new Vector3d(start).add(line.x,line.y,line.z);
        return switch (StormSpatial.beam(frame,start.fma(1.e-4,forward),end).status()) {
            case HIT -> Sight.BODY;
            case UNKNOWN -> Sight.BODY_UNCERTAIN;
            case MISS -> Sight.CLEAR;
        };
    }

    private static double score(LivingEntity e,Vec3 center,double radius,StormSignals signals,StormEscape memory,long time) {
        var at=e.getBoundingBox().getCenter();
        var velocity=memory!=null && memory.passive(e,time)?Vec3.ZERO:new Vec3(e.getX()-e.xo,e.getY()-e.yo,e.getZ()-e.zo);
        double speed=Math.min(1,velocity.length()/.35);
        double distance=at.distanceTo(center);
        double approach=distance<.1 ? 0 : Math.clamp(velocity.dot(center.subtract(at))/(distance*.24),-1,1);
        int age=e.tickCount-e.getLastHurtMobTimestamp();
        double threat=e.getLastHurtMob()!=null && age>=0 && age<80 ? 1-age/80.:0;
        return .43*(1-distance/radius)+.26*speed+.09*approach
                +(signals==null?.22*threat:signals.weight(e))+(memory==null?0:memory.bonus(e,time));
    }

    boolean clearAhead(ServerLevel world,StormPacket stage,StormFrame frame,BlockPos point) {
        if (!StormEyeLedger.canSee(world,cue.lead())) return false;
        var face=frame.eye(cue.lead());
        var eye=Vec3.atLowerCornerOf(stage.origin()).add(face.x,face.y,face.z);
        return sight(world,frame,cue.lead(),eye,Vec3.atCenterOf(point))==Sight.CLEAR;
    }

    boolean visible(ServerLevel world,StormPacket stage,StormFrame frame) {
        if (!StormEyeLedger.canSee(world,cue.lead())) return false;
        var face=frame.eye(cue.lead());
        var eye=Vec3.atLowerCornerOf(stage.origin()).add(face.x,face.y,face.z);
        var result=sight(world,frame,cue.lead(),eye,subject.getBoundingBox().getCenter());
        if (result!=Sight.CLEAR)
            LogUtils.getLogger().info("STORM_SIGHT_LOST t={} head={} eye={} reason={}",
                    world.getGameTime(),cue.lead(),BlockPos.containing(eye).toShortString(),result);
        return result==Sight.CLEAR;
    }

    static StormHunt search(ServerPlayer owner,StormPacket stage,StormFrame frame,int head,BlockPos center) {
        require(StormEyeLedger.canSee(owner.serverLevel(),head),"这只眼已失能或无法核验，不能主动锁定");
        var sighting=scan(owner,stage,frame,head,center,null,Use.SHOT);
        require(sighting!=null,"当前观察区没有符合名单、可见且能从口中瞄准的目标");
        return sighting;
    }

    /** One candidate, one head, one grant. A preference can only change the
     * order in which already authorised paths are tried. */
    static StormScore.Cue choose(StormFrame frame,int head,Vector3dc at,long time,long seed,
                                 boolean pull,boolean shot,boolean urgent) {
        var cue=shot && urgent?StormDischarge.plan(frame.rig(),head,at,time,seed):null;
        if (cue==null && pull) cue=StormDraft.plan(frame,head,at,time,seed);
        if (cue==null && shot && !urgent) cue=StormDischarge.plan(frame.rig(),head,at,time,seed);
        return cue;
    }

    static StormHunt scan(ServerPlayer owner,StormPacket stage,StormFrame frame,int head,BlockPos center,
                          StormSignals signals,Use use) {
        return scan(owner,stage,frame,head,center,signals,use,Set.of(),false);
    }

    static StormHunt scan(ServerPlayer owner,StormPacket stage,StormFrame frame,int head,BlockPos center,
                          StormSignals signals,Use use,Set<UUID> preferredExclude,boolean multi) {
        var world=owner.serverLevel();
        if (!StormEyeLedger.canSee(world,head)) return null;
        var reference=Vec3.atCenterOf(center);
        var face=frame.eye(head);
        var eye=Vec3.atLowerCornerOf(stage.origin()).add(face.x,face.y,face.z);
        double radius=StormStage.huntRange(world);
        double opRange=multi?StormRay.MAX:96.;
        require(radius>0 && radius<=96 && owner.distanceToSqr(reference)<=opRange*opRange && TendrilTrace.loaded(world,center),
                multi?"请将观察点放在已激活主世界光束射程内":"请将观察点放在附近 96 格内的已激活主世界");
        var seen=new ArrayList<LivingEntity>();
        var region=AABB.ofSize(reference,2*radius,2*radius,2*radius);
        world.getEntities(EntityTypeTest.forClass(LivingEntity.class),region,e->true,seen,CANDIDATES+1);
        if (signals!=null && seen.size()>CANDIDATES) return null;
        require(seen.size()<=CANDIDATES,"区域内生命过多，请缩小观察半径");
        var ranked=new ArrayList<Interest>();
        var memory=StormStage.memory(world,stage.id());
        long time=world.getGameTime();
        for (var subject:seen) {
            if (!eligible(world,center,subject)) continue;
            if (use==Use.PULL && !StormDraft.movable(world,stage.id(),subject)) continue;
            double interest=score(subject,eye,StormDischarge.MAX,signals,memory,time);
            if (Double.isFinite(interest)) ranked.add(new Interest(subject,interest));
        }
        Comparator<Interest> order=Comparator.comparingDouble(Interest::score).reversed()
                .thenComparing(e->e.subject.getUUID());
        if (preferredExclude!=null && !preferredExclude.isEmpty())
            order=Comparator.comparing((Interest e)->preferredExclude.contains(e.subject.getUUID())).thenComparing(order);
        ranked.sort(order);
        for (int i=0;i<Math.min(ATTEMPTS,ranked.size());i++) {
            var subject=ranked.get(i).subject;
            var aim=BlockPos.containing(subject.getBoundingBox().getCenter());
            if (!TendrilTrace.loaded(world,aim) || owner.distanceToSqr(Vec3.atCenterOf(aim))>opRange*opRange
                    || !world.mayInteract(owner,aim) || !StormStage.permittedTarget(world,stage.id(),aim)) continue;
            if (use!=Use.SHOT && world.getBlockEntity(aim)!=null) continue;
            boolean pull=use!=Use.SHOT && Vec3.atCenterOf(aim).distanceToSqr(reference)<=radius*radius
                    && (use==Use.PULL || StormDraft.movable(world,stage.id(),subject));
            boolean shot=use==Use.SHOT || use==Use.ENGAGE && new StormMark(subject,center).allowed(world,owner,stage.id(),aim);
            if (!pull && !shot) continue;
            var at=StormPacket.target(aim,stage.origin(),1);
            long seed=stage.id().getLeastSignificantBits()+time;
            double bonus=memory==null?0:memory.bonus(subject,time);
            boolean danger=use==Use.ENGAGE && signals!=null && signals.recentDamageBy(subject);
            var cue=choose(frame,head,at,time,seed,pull,shot,bonus>0 || danger);
            if (cue==null || sight(world,frame,head,eye,subject.getBoundingBox().getCenter())!=Sight.CLEAR) continue;
            if (use==Use.ENGAGE)
                LogUtils.getLogger().info("STORM_ENGAGE t={} h={} subject={} action={} escaped={} threat={}",
                        time,head,subject.getUUID(),cue.discharge()?"shot":"pull",bonus>0,danger);
            if (bonus>0 && ranked.size()>1) {
                // Raw ranking only. Do not request other eyes, check more
                // rays, or grant a shot to an unexamined candidate for a log.
                double rival=Double.NEGATIVE_INFINITY;
                for (var r:ranked) if (r.subject!=subject)
                    rival=Math.max(rival,r.score-memory.bonus(r.subject,time));
                LogUtils.getLogger().info("STORM_ESCAPE_RANK t={} plain={} bestOther={} finalScore={}",
                        time,ranked.get(i).score-bonus,rival,ranked.get(i).score);
            }
            LogUtils.getLogger().info("STORM_HUNT subject={} type={} eligible={} score={} aim={} evidence={} escape={} drift={}",
                    subject.getUUID(),subject.getType(),ranked.size(),ranked.get(i).score,aim.toShortString(),
                    signals==null?0:signals.weight(subject),bonus,
                    memory!=null && memory.passive(subject,time));
            return new StormHunt(center.immutable(),subject,aim,cue);
        }
        return null;
    }
}
