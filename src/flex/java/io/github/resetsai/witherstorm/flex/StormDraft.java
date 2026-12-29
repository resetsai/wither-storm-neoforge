package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** A single operator-authorised aperture and a fixed volume. The coordinate
 * never follows an entity. Passive contact does not enter the targeting list. */
final class StormDraft implements StormPatrol.Order {
    static final int RADIUS=24, LIMIT=48, RANGE=192;
    static final double MIN_FORCE=.006;
    private final ServerPlayer owner;
    private final StormHunt lock;
    private final Zone zone;
    private final BlockPos point;
    private final Vec3 center;
    private final UUID stage;
    private final StormScore.Cue cue;
    private final long bond,epoch;
    private long last;
    private int applications,frames;
    private boolean closed;
    private final ArrayList<Entity> nearby=new ArrayList<>(LIMIT+1);
    private final HashSet<UUID> moved=new HashSet<>();

    /** A chosen focus never moves or enlarges the operator's area. */
    record Zone(Vec3 origin,double radius) {
        Zone {
            require(radius>=StormPolicy.LOW && radius<=RADIUS,"牵引观察半径必须在 8～24 格内");
        }
        boolean covers(Vec3 mid,Vec3 focus) {
            return mid.distanceToSqr(origin)<=radius*radius && mid.distanceToSqr(focus)<=RADIUS*RADIUS;
        }
    }

    static StormScore.Cue plan(StormFrame frame,int head,Vector3dc target,long time,long seed) {
        if (head<0 || head>=3) return null;
        var plan=StormAim.plan(frame,head,target,time,seed);
        if (!plan.reachable()) return null;
        var rig=frame.rig();
        var aligned=rig.frame(StormScore.sample(time+94,StormAim.track(rig,time+94,plan.cue(),target)));
        double range=aligned.eye(head).distance(target);
        return range>=40 && range<=RANGE-RADIUS?plan.cue():null;
    }

    static StormDraft observe(ServerPlayer owner,StormPacket state,StormFrame frame,int head,BlockPos center,
                              StormSignals signals) {
        var world=owner.serverLevel();
        var hunt=StormHunt.scan(owner,state,frame,head,center,signals,StormHunt.Use.PULL);
        if (hunt==null) return null;
        double radius=StormStage.huntRange(world);
        if (radius<StormPolicy.LOW || radius>RADIUS) return null;
        var order=new StormDraft(owner,state,hunt.aim(),hunt.cue(),hunt,radius);
        if (!order.authorized(world,state)) return null;
        LogUtils.getLogger().info("STORM_PULL_LOCK t={} stage={} h={} subject={} center={} radius={} aim={}",
                state.serverTime(),state.id(),head,hunt.subject().getUUID(),center.toShortString(),radius,hunt.aim().toShortString());
        return order;
    }

    StormDraft(ServerPlayer actor,StormPacket state,BlockPos focus,StormScore.Cue aim,StormFrame aligned) {
        this(actor,state,focus,aim,null,RADIUS);
        var world=owner.serverLevel();
        require(!StormEyeLedger.sample(world,cue.lead()).dark(),"该眼已失能，请修复后重新授权");
        require(authorized(world,state),"仅允许主世界创造管理员在 96 格内授权已激活的 1∶1 牵引区");
        var at=StormPacket.target(point,state.origin(),1);
        double range=aligned.eye(cue.lead()).distance(at);
        require(range>=40 && range<=RANGE-RADIUS,"牵引试验中心须离眼面 40～168 格");
    }

    private StormDraft(ServerPlayer actor,StormPacket state,BlockPos focus,StormScore.Cue aim,StormHunt hunt,double radius) {
        owner=actor;
        lock=hunt;
        point=focus.immutable();
        center=Vec3.atCenterOf(point);
        zone=new Zone(lock==null?center:Vec3.atCenterOf(lock.center()),radius);
        stage=state.id();
        epoch=state.epoch();
        cue=aim;
        last=state.serverTime();
        bond=StormStage.bondVersion(owner.serverLevel(),stage);
    }

    private boolean authorized(ServerLevel world,StormPacket state) {
        return state.divisor()==1 && state.mode()==StormPacket.Mode.LIVE && bond>=0
                && cue.beat()==StormScore.Beat.PULL && !cue.discharge() && cue.start()==last
                && allowed(world);
    }

    BlockPos focus() { return point; }
    StormScore.Cue cue() { return cue; }
    boolean complete(long time) { return time-cue.start()>128; }

    private boolean allowed(ServerLevel world) {
        return !closed && world.getServer().isSameThread() && !world.noSave && world==world.getServer().overworld()
                && !StormEyeLedger.sample(world,cue.lead()).dark()
                && StormStage.active(world,stage,epoch) && StormStage.bondVersion(world,stage)==bond
                && owner.serverLevel()==world && world.getPlayerByUUID(owner.getUUID())==owner
                && !owner.hasDisconnected() && owner.isAlive() && !owner.isRemoved()
                && owner.mayBuild() && owner.isCreative() && owner.hasPermissions(2)
                && owner.distanceToSqr(center)<=96.*96 && TendrilTrace.loaded(world,point)
                && world.mayInteract(owner,point) && StormStage.permittedTarget(world,stage,point)
                && (lock==null || hasLock(world));
    }

    private boolean hasLock(ServerLevel world) {
        var subject=lock.subject();
        return StormEyeLedger.canSee(world,cue.lead()) && StormStage.huntRange(world)==zone.radius()
                && StormHunt.eligible(world,lock.center(),subject) && movable(world,stage,subject)
                && zone.covers(subject.getBoundingBox().getCenter(),center)
                && world.mayInteract(owner,subject.blockPosition());
    }

    boolean visible(ServerLevel world,StormPacket state,StormWork work) {
        if (lock==null) return true;
        long tick=state.serverTime(),age=tick-(long)cue.start();
        // Keep the lock through the wind-up and verify sight before every
        // active step. Individual bodies still require independent ray tests.
        if (age>118 || age<60 && age%4!=0) return true;
        return work.current(tick) && lock.visible(world,state,work.frame());
    }

    boolean valid(ServerLevel world,StormPacket state) {
        long t=world.getGameTime();
        return t>=last && t-last<=1 && !complete(t) && state.serverTime()==t
                && state.id().equals(stage) && state.epoch()==epoch && state.divisor()==1
                && state.mode()==StormPacket.Mode.LIVE && cue.equals(state.cue())
                && point.equals(state.focus()) && allowed(world);
    }

    String status() {
        return "仅牵引 · "+cue.lead()+" 号头 · 瞄点 "+point.toShortString()+" · 已施力 "+applications+" 次";
    }

    void end() {
        LogUtils.getLogger().info("STORM_DRAFT_END head={} frames={} applications={} age={}",
                cue.lead(),frames,applications,last-cue.start());
        closed=true;
    }

    static double strength(double fraction,double power) {
        if (!(fraction>=0 && fraction<1 && power>0 && power<=1)) return 0;
        double pressure=Math.clamp((1-fraction)/.74,0,1);
        double falloff=pressure*pressure*(3-2*pressure);
        return power*falloff*falloff*falloff;
    }

    // One bounded velocity increment per authoritative tick. Native travel,
    // gravity, collisions, inventory and client input remain in their normal path.
    static Vec3 velocity(Vec3 current,Vec3 axis,Vec3 radial,double radius,double power) {
        if (!(radius>0 && current.lengthSqr()<=2.25 && Math.abs(axis.lengthSqr()-1)<1.e-6)) return null;
        double k=strength(radial.length()/radius,power);
        if (k<MIN_FORCE) return null;
        var goal=axis.scale(-.86).add(0,.27,0).subtract(radial.scale(.32/radius));
        var push=goal.subtract(current).scale(.60*k);
        double length=push.length();
        if (length> .56) push=push.scale(.56/length);
        return current.add(push);
    }

    private static boolean candidate(ServerLevel world,UUID stage,Entity e) {
        if (!e.isAlive() || e.isRemoved() || e.noPhysics || e.isSpectator() || e.level()!=world
                || e.isPassenger() || e.isVehicle() || StormStage.protectedByBond(world,stage,e)) return false;
        // Narrow effect grant. Never steer ordnance, arbitrary mod transports,
        // or a never-pickable material owned by a different collection order.
        return e instanceof LivingEntity || e instanceof FallingBlockEntity
                || e instanceof ItemEntity item && !item.hasPickUpDelay();
    }

    static boolean movable(ServerLevel world,UUID stage,LivingEntity e) {
        var box=e.getBoundingBox();
        return box.getXsize()<=4 && box.getYsize()<=5 && box.getZsize()<=4 && candidate(world,stage,e);
    }

    static boolean free(ServerLevel world,StormWork work,StormPacket state,StormFrame frame,AABB box,Vec3 next) {
        if (box.getXsize()>4 || box.getYsize()>5 || box.getZsize()>4) return false;
        var sweep=box.expandTowards(next);
        for (int i=0;i<8;i++) {
            var p=BlockPos.containing((i&1)==0?sweep.minX:sweep.maxX,(i&2)==0?sweep.minY:sweep.maxY,
                    (i&4)==0?sweep.minZ:sweep.maxZ);
            if (!TendrilTrace.loaded(world,p)) return false;
        }
        if (TendrilTrace.occupied(world,sweep) || StormSupport.attachmentsIn(world,sweep)) return false;
        var p=state.origin();
        return work.window.box(frame,new Vector3d(sweep.minX-p.getX(),sweep.minY-p.getY(),sweep.minZ-p.getZ()),
                new Vector3d(sweep.maxX-p.getX(),sweep.maxY-p.getY(),sweep.maxZ-p.getZ())).clear();
    }

    void tick(ServerLevel world,StormPacket state,StormWork work,StormEscape memory) {
        long time=world.getGameTime();
        if (time==last || !valid(world,state)) return;
        last=time;
        int head=cue.lead();
        long order=(long)cue.start(); // The grant requires the exact server tick.
        if (time-cue.start()<60 || time-cue.start()>118 || !work.current(time)
                || state.beam()==null || state.beam().head()!=head) return;
        var frame=work.frame();
        var attitude=frame.action().head(head);
        double power=attitude.power();
        if (power<.35) return;
        var a=frame.eye(head);
        var eye=Vec3.atLowerCornerOf(state.origin()).add(a.x,a.y,a.z);
        var b=frame.forward(head);
        var axis=new Vec3(b.x,b.y,b.z);
        // Sample the renderer-independent optical section, not the bloom halo
        // or a new estimate of the aperture. No camera or client import needed.
        var volume=StormLightShape.sample(frame,head,state.beam().length(),false,1,new Matrix4f(),0,0,0,true);
        if (volume==null) return;
        var mask=StormEyeLedger.sample(world,head);
        if (mask.dark()) return;
        nearby.clear();
        moved.clear();
        double diameter=2*zone.radius();
        var volumeBounds=AABB.ofSize(zone.origin(),diameter,diameter,diameter);
        if (lock!=null) volumeBounds=volumeBounds.intersect(AABB.ofSize(center,2*RADIUS,2*RADIUS,2*RADIUS));
        world.getEntities(EntityTypeTest.forClass(Entity.class),volumeBounds,
                e->true,nearby,LIMIT+1);
        if (nearby.size()>LIMIT) return; // Crowded: do not affect a biased subset.
        int count=0;
        for (var e:nearby) {
            if (!candidate(world,stage,e)) continue;
            var box=e.getBoundingBox();
            var mid=box.getCenter();
            if (!zone.covers(mid,center) || !TendrilTrace.loaded(world,e.blockPosition())
                    || lock!=null && !world.mayInteract(owner,e.blockPosition())) continue;
            var line=mid.subtract(eye);
            double distance=line.length(),along=line.dot(axis);
            if (!(along>12 && along<state.beam().length() && distance<=RANGE)) continue;
            var radial=line.subtract(axis.scale(along));
            // Interior of the measured aperture only. No force on the ambient
            // glow or beyond the actual central stop in this first experiment.
            double width=.78*(volume.aperture()+volume.spread()*(along/volume.length()));
            var prior=e.getDeltaMovement();
            // The most recently accepted displacement includes local input;
            // a player's server-side delta alone only remembers our last impulse.
            var moving=e.getKnownMovement();
            double powerHere=power;
            if (mask.count()>0) {
                // The visible eye face maps onto the pressure-bearing
                // interior. Project in head space, including roll, never camera space.
                var m=volume.modelView();
                double k=volume.aperture()/(.8*width);
                powerHere*=mask.gain(k*(m.m00()*radial.x+m.m01()*radial.y+m.m02()*radial.z),
                        k*(m.m10()*radial.x+m.m11()*radial.y+m.m12()*radial.z));
            }
            var next=velocity(moving,axis,radial,width,powerHere);
            if (!(prior.lengthSqr()<=2.25)) continue;
            if (next==null) {
                // Only a measured outward crossing earns attention. A blocked
                // ray, lost permission, exhausted budget or missed tick cannot.
                if (!(e instanceof LivingEntity living) || !(powerHere>=.35 && moving.lengthSqr()<=2.25)
                        || strength(radial.length()/width,powerHere)>=MIN_FORCE) continue;
                var back=memory.backtrack(living,time,order,mid);
                if (back==null || !free(world,work,state,frame,box,back)
                        || !world.noCollision(e,box.expandTowards(back).deflate(1.e-6))) continue;
                var ray=StormBeam.cast(world,eye,line.scale(1/distance),distance,frame,head,1,work.window);
                if (!ray.stopped() && ray.block()==null && allowed(world) && candidate(world,stage,living)
                        && e.getBoundingBox().equals(box) && e.getDeltaMovement().equals(prior)
                        && world.getEntity(e.getUUID())==e && StormStage.canTarget(world,living))
                    memory.leave(living,time,order,mid,head);
                continue;
            }
            if (next.distanceToSqr(prior)>.560001*.560001) continue;
            var ray=StormBeam.cast(world,eye,line.scale(1/distance),distance,frame,head,1,work.window);
            if (ray.stopped() || ray.block()!=null || !free(world,work,state,frame,box,next)
                    || !allowed(world) || !candidate(world,stage,e) || closed || !e.getDeltaMovement().equals(prior)
                    || !e.getBoundingBox().equals(box) || !moved.add(e.getUUID())) continue;
            e.setDeltaMovement(next);
            if (e instanceof ServerPlayer) e.hurtMarked=true;
            else e.hasImpulse=true;
            if (e instanceof LivingEntity living && world.getEntity(e.getUUID())==e && StormStage.canTarget(world,living))
                memory.touch(living,time,order,new StormEscape.Contact(mid,axis,radial,width,powerHere,next.subtract(moving)));
            if (Boolean.getBoolean("witherstorm.draftAudit"))
                LogUtils.getLogger().info("STORM_DRAFT_ECHO t={} id={} mid={} normalized={} before={} after={} known={} gain={}",
                        time,e.getUUID(),mid,radial.length()/width,prior,next,moving,powerHere/power);
            count++;
        }
        frames++;
        applications+=count;
    }
}
