package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
    static final int RADIUS=24, LIMIT=48, RANGE=192, NEAR=40, FAR=RANGE-RADIUS;
    static final int MANUAL_RADIUS=64, MANUAL_RANGE=576, MANUAL_FAR=MANUAL_RANGE-MANUAL_RADIUS;
    static final double MIN_FORCE=.006, MAX_DELTA=.56;
    private final ServerPlayer owner;
    private final StormHunt lock;
    private final Zone zone;
    private final BlockPos point;
    private final Vec3 center;
    private final UUID stage;
    private final StormScore.Cue cue;
    private final long bond,epoch;
    private final boolean multi;
    private long last;
    private int applications,frames;
    private boolean closed;
    private final ArrayList<Entity> nearby=new ArrayList<>(LIMIT+1);

    /** A chosen focus never moves or enlarges the operator's area. */
    record Zone(Vec3 origin,double radius) {
        Zone {
            require(radius>=StormPolicy.LOW && radius<=RADIUS,"牵引观察半径必须在 8～24 格内");
        }
        boolean covers(Vec3 mid,Vec3 focus) {
            return mid.distanceToSqr(origin)<=radius*radius && mid.distanceToSqr(focus)<=RADIUS*RADIUS;
        }
    }

    /** Per-beam validated pull contribution on one entity before multi-beam superposition. */
    private record BeamContribution(StormDraft draft,int head,long order,Vec3 axis,Vec3 radial,
                                    double width,double powerHere,double power,Vec3 push) {}

    private static final class PendingPull {
        final Entity entity;
        final AABB box;
        final Vec3 mid,prior,moving;
        final ArrayList<BeamContribution> contributions=new ArrayList<>(StormBeam.HEADS);
        final ArrayList<Vec3> pushes=new ArrayList<>(StormBeam.HEADS);

        PendingPull(Entity entity,AABB box,Vec3 mid,Vec3 prior,Vec3 moving) {
            this.entity=entity;
            this.box=box;
            this.mid=mid;
            this.prior=prior;
            this.moving=moving;
        }

        void add(BeamContribution c) {
            contributions.add(c);
            pushes.add(c.push);
        }
    }

    private record PendingExit(StormDraft draft,LivingEntity living,int head,long order,
            AABB box,Vec3 mid,Vec3 prior,Vec3 eye,Vec3 line,double distance) {}

    static StormScore.Cue plan(StormFrame frame,int head,Vector3dc target,long time,long seed) {
        if (head<0 || head>=3) return null;
        var plan=StormAim.plan(frame,head,target,time,seed);
        if (!plan.reachable()) return null;
        double range=StormAim.range(frame.rig(),plan.cue(),target);
        return range>=NEAR && range<=FAR?plan.cue():null;
    }

    static StormDraft observe(ServerPlayer owner,StormPacket state,StormHunt hunt) {
        return observe(owner,state,hunt,false);
    }

    static StormDraft observe(ServerPlayer owner,StormPacket state,StormHunt hunt,boolean multi) {
        var world=owner.serverLevel();
        if (hunt==null || hunt.cue().discharge()) return null;
        int head=hunt.cue().lead();
        var center=hunt.center();
        double radius=StormStage.huntRange(world);
        if (radius<StormPolicy.LOW || radius>RADIUS) return null;
        var order=new StormDraft(owner,state,hunt.aim(),hunt.cue(),hunt,radius,multi);
        if (!order.authorized(world,state)) return null;
        LogUtils.getLogger().info("STORM_PULL_LOCK t={} stage={} h={} subject={} center={} radius={} aim={}",
                state.serverTime(),state.id(),head,hunt.subject().getUUID(),center.toShortString(),radius,hunt.aim().toShortString());
        return order;
    }

    static StormDraft observeSecondary(ServerPlayer owner,StormPacket state,StormHunt hunt,
                                       StormScore.Cue cue,boolean multi) {
        var world=owner.serverLevel();
        if (hunt==null || cue==null || cue.discharge()) return null;
        int head=cue.lead();
        var center=hunt.center();
        double radius=StormStage.huntRange(world);
        if (radius<StormPolicy.LOW || radius>RADIUS) return null;
        var order=new StormDraft(owner,state,hunt.aim(),cue,hunt,radius,multi);
        if (!order.authorized(world,state)) return null;
        LogUtils.getLogger().info("STORM_PULL_LOCK t={} stage={} h={} subject={} center={} radius={} aim={} multi={}",
                state.serverTime(),state.id(),head,hunt.subject().getUUID(),center.toShortString(),radius,hunt.aim().toShortString(),multi);
        return order;
    }

    StormDraft(ServerPlayer actor,StormPacket state,BlockPos focus,StormScore.Cue aim,StormFrame aligned) {
        this(actor,state,focus,aim,null,RADIUS,false);
        var world=owner.serverLevel();
        require(!StormEyeLedger.sample(world,cue.lead()).dark(),"该眼已失能，请修复后重新授权");
        require(authorized(world,state),"仅允许主世界创造管理员在 96 格内授权已激活的 1∶1 牵引区");
        var at=StormPacket.target(point,state.origin(),1);
        double range=aligned.eye(cue.lead()).distance(at);
        require(range>=NEAR && range<=MANUAL_FAR,"牵引试验中心须离眼面 40～512 格");
    }

    private StormDraft(ServerPlayer actor,StormPacket state,BlockPos focus,StormScore.Cue aim,
                       StormHunt hunt,double radius,boolean multi) {
        owner=actor;
        lock=hunt;
        point=focus.immutable();
        center=Vec3.atCenterOf(point);
        zone=lock==null?null:new Zone(Vec3.atCenterOf(lock.center()),radius);
        stage=state.id();
        epoch=state.epoch();
        cue=aim;
        last=state.serverTime();
        bond=StormStage.bondVersion(owner.serverLevel(),stage);
        this.multi=multi;
    }

    private boolean authorized(ServerLevel world,StormPacket state) {
        return state.divisor()==1 && state.mode()==StormPacket.Mode.LIVE && bond>=0
                && cue.beat()==StormScore.Beat.PULL && !cue.discharge() && cue.start()==last
                && allowed(world);
    }

    BlockPos focus() { return point; }
    StormScore.Cue cue() { return cue; }
    UUID lockedSubject() { return lock==null?null:lock.subject().getUUID(); }
    boolean complete(long time) { return time-cue.start()>128; }

    private boolean allowed(ServerLevel world) {
        double opRange=multi?StormRay.MAX:96.;
        return !closed && world.getServer().isSameThread() && !world.noSave && world==world.getServer().overworld()
                && !StormEyeLedger.sample(world,cue.lead()).dark()
                && StormStage.active(world,stage,epoch) && StormStage.bondVersion(world,stage)==bond
                && owner.serverLevel()==world && world.getPlayerByUUID(owner.getUUID())==owner
                && !owner.hasDisconnected() && owner.isAlive() && !owner.isRemoved()
                && owner.mayBuild() && owner.isCreative() && owner.hasPermissions(2)
                && owner.distanceToSqr(center)<=opRange*opRange && TendrilTrace.loaded(world,point)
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
        boolean primary=cue.lead()==state.cue().lead();
        return t>=last && t-last<=1 && !complete(t) && state.serverTime()==t
                && state.id().equals(stage) && state.epoch()==epoch && state.divisor()==1
                && state.mode()==StormPacket.Mode.LIVE
                && state.cue().beat()==StormScore.Beat.PULL && !state.cue().discharge()
                && (!primary || cue.equals(state.cue()) && point.equals(state.focus()))
                && allowed(world);
    }

    private static double ease(double u) {
        if (u<=0) return 0;
        if (u>=1) return 1;
        return u*u*u*(10+u*(6*u-15));
    }

    static double powerOf(StormFrame frame,StormScore.Cue stateCue,StormScore.Cue draftCue,long time) {
        int head=draftCue.lead();
        double nativePower=frame.action().head(head).power();
        if (nativePower>0 || (head==stateCue.lead() && draftCue.equals(stateCue)))
            return nativePower;
        double t=time-draftCue.start();
        if (t<=68 || t>=128) return 0;
        if (t<76) return ease((t-68)/8.);
        return t<=116?1:ease((128-t)/12.);
    }

    /** Verify that a concurrent secondary draft's target is genuinely reachable and receives
     * non-zero force under the actual shared multi-head pose during its active window. */
    static boolean reachableInSharedPose(StormPacket state,StormRig rig,int head,BlockPos focus,
                                         StormScore.Cue draftCue,long startTime) {
        var targetVec=Vec3.atCenterOf(focus);
        var originVec=Vec3.atLowerCornerOf(state.origin());
        for (long age=72;age<=118;age++) {
            long tick=startTime+age;
            var sharedFrame=rig.frame(state.sample(rig,tick));
            double power=powerOf(sharedFrame,state.cue(),draftCue,tick);
            if (power<.35) continue;
            var a=sharedFrame.eye(head);
            var b=sharedFrame.forward(head);
            var eye=originVec.add(a.x,a.y,a.z);
            var axis=new Vec3(b.x,b.y,b.z);
            var line=targetVec.subtract(eye);
            double distance=line.length(),along=line.dot(axis);
            if (!(along>12 && distance<=MANUAL_RANGE && along<StormRay.MAX)) continue;
            var vol=StormLightShape.sample(sharedFrame,head,
                    Math.min(StormRay.MAX,Math.max(4200.,distance+1)),false,1,new Matrix4f(),0,0,0,true);
            if (vol==null) continue;
            double width=.78*(vol.aperture()+vol.spread()*(along/vol.length()));
            double radial=line.subtract(axis.scale(along)).length();
            if (strength(radial/width,power)>=MIN_FORCE) return true;
        }
        return false;
    }

    StormPacket.Light light(ServerLevel world,StormFrame frame,StormPacket state,StormWindow window) {
        long time=state.serverTime();
        if (!valid(world,state)) return null;
        long age=time-(long)cue.start();
        if (age<60 || age>118) return null;
        int head=cue.lead();
        if (StormEyeLedger.sample(world,head).dark()) return null;
        if (!(powerOf(frame,state.cue(),cue,time)>0)) return null;
        var a=frame.eye(head);
        var source=Vec3.atLowerCornerOf(state.origin()).add(a.x,a.y,a.z);
        var b=frame.forward(head);
        var direction=new Vec3(b.x,b.y,b.z);
        double length=Math.min(StormRay.MAX,Math.max(4200.,source.distanceTo(center)+1));
        var ray=StormBeam.cast(world,source,direction,length,frame,head,1,window);
        return ray.length()>1.e-4?new StormPacket.Light(head,ray.length(),false):null;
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

    static Vec3 push(Vec3 current,Vec3 axis,Vec3 radial,double radius,double power) {
        if (!(radius>0 && current.lengthSqr()<=2.25 && Math.abs(axis.lengthSqr()-1)<1.e-6)) return null;
        double k=strength(radial.length()/radius,power);
        if (k<MIN_FORCE) return null;
        var goal=axis.scale(-.86).add(0,.27,0).subtract(radial.scale(.32/radius));
        return goal.subtract(current).scale(.60*k);
    }

    /** Superpose per-beam pushes with a single per-tick total velocity delta cap (0.56). */
    static Vec3 combine(Vec3 current,List<Vec3> pushes) {
        if (pushes==null || pushes.isEmpty() || !(current.lengthSqr()<=2.25)) return null;
        Vec3 total=Vec3.ZERO;
        int validCount=0;
        for (var p:pushes) {
            if (p==null) continue;
            total=total.add(p);
            validCount++;
        }
        if (validCount==0) return null;
        return clampPush(current,total);
    }

    private static Vec3 clampPush(Vec3 current,Vec3 totalPush) {
        if (totalPush==null || !(current.lengthSqr()<=2.25)) return null;
        double length=totalPush.length();
        if (!Double.isFinite(length)) return null;
        if (length>MAX_DELTA) totalPush=totalPush.scale(MAX_DELTA/length);
        return current.add(totalPush);
    }

    // One bounded velocity increment per authoritative tick. Native travel,
    // gravity, collisions, inventory and client input remain in their normal path.
    static Vec3 velocity(Vec3 current,Vec3 axis,Vec3 radial,double radius,double power) {
        var delta=push(current,axis,radial,radius,power);
        return delta==null?null:clampPush(current,delta);
    }

    static boolean candidate(ServerLevel world,UUID stage,Entity e) {
        if (!e.isAlive() || e.isRemoved() || e.noPhysics || e.isSpectator() || e.level()!=world
                || e.isPassenger() || e.isVehicle() || StormStage.protectedByBond(world,stage,e)
                || StageSupply.isEntityProtectedFromSuction(e,world.getGameTime())) return false;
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

    /** Coordinated multi-beam tick: evaluates up to 3 active drafts independently,
     * superposes forces in overlap zones under one 0.56/tick delta cap, and prevents
     * false escape attribution while still captured by another overlapping beam. */
    static void tickAll(StormDraft[] drafts,ServerLevel world,StormPacket state,StormWork work,StormEscape memory) {
        long time=world.getGameTime();
        var pulls=new LinkedHashMap<UUID,PendingPull>();
        var exits=new ArrayList<PendingExit>();
        var activeDrafts=new ArrayList<StormDraft>(StormBeam.HEADS);
        for (var draft:drafts) {
            if (draft==null) continue;
            if (draft.collect(world,state,work,memory,time,pulls,exits)) activeDrafts.add(draft);
        }
        if (activeDrafts.isEmpty()) return;
        var frame=work.frame();
        var applied=new HashSet<UUID>();
        for (var entry:pulls.entrySet()) {
            var p=entry.getValue();
            var e=p.entity;
            // Re-verify per-draft permissions before committing; drop only invalidated drafts.
            var validContribs=p.contributions;
            var validPushes=p.pushes;
            boolean droppedAny=false;
            for (var c:p.contributions) {
                if (!c.draft.allowed(world) || !candidate(world,c.draft.stage,e) || c.draft.closed) {
                    droppedAny=true;
                    break;
                }
            }
            if (droppedAny) {
                validContribs=new ArrayList<>(p.contributions.size());
                validPushes=new ArrayList<>(p.pushes.size());
                for (var c:p.contributions) {
                    if (c.draft.allowed(world) && candidate(world,c.draft.stage,e) && !c.draft.closed) {
                        validContribs.add(c);
                        validPushes.add(c.push);
                    }
                }
                if (validContribs.isEmpty()) continue;
            }
            var next=combine(p.moving,validPushes);
            if (next==null || next.distanceToSqr(p.prior)>(MAX_DELTA+1.e-6)*(MAX_DELTA+1.e-6)) continue;
            if (!free(world,work,state,frame,p.box,next) || !e.getDeltaMovement().equals(p.prior)
                    || !e.getBoundingBox().equals(p.box)) continue;
            e.setDeltaMovement(next);
            if (e instanceof ServerPlayer) e.hurtMarked=true;
            else e.hasImpulse=true;
            applied.add(e.getUUID());
            var actualImpulse=next.subtract(p.moving);
            boolean trackEscape=e instanceof LivingEntity living && world.getEntity(e.getUUID())==e
                    && StormStage.canTarget(world,living);
            for (var c:validContribs) {
                c.draft.applications++;
                if (trackEscape)
                    memory.touch((LivingEntity)e,time,c.order,c.head,
                            new StormEscape.Contact(p.mid,c.axis,c.radial,c.width,c.powerHere,actualImpulse));
                if (Boolean.getBoolean("witherstorm.draftAudit"))
                    LogUtils.getLogger().info("STORM_DRAFT_ECHO t={} head={} id={} mid={} normalized={} before={} after={} known={} gain={}",
                            time,c.head,e.getUUID(),p.mid,c.radial.length()/c.width,p.prior,next,p.moving,c.powerHere/c.power);
            }
        }
        // Only evaluate escape exits for entities NOT actively pulled by any overlapping beam this tick.
        for (var ex:exits) {
            if (applied.contains(ex.living.getUUID())) continue;
            var back=memory.backtrack(ex.living,time,ex.order,ex.head,ex.mid);
            if (back==null || !free(world,work,state,frame,ex.box,back)
                    || !world.noCollision(ex.living,ex.box.expandTowards(back).deflate(1.e-6))) continue;
            var ray=StormBeam.cast(world,ex.eye,ex.line.scale(1/ex.distance),ex.distance,frame,ex.head,1,work.window);
            if (!ray.stopped() && ray.block()==null && ex.draft.allowed(world)
                    && candidate(world,ex.draft.stage,ex.living)
                    && ex.living.getBoundingBox().equals(ex.box) && ex.living.getDeltaMovement().equals(ex.prior)
                    && world.getEntity(ex.living.getUUID())==ex.living && StormStage.canTarget(world,ex.living))
                memory.leave(ex.living,time,ex.order,ex.mid,ex.head);
        }
        for (var draft:activeDrafts) draft.frames++;
    }

    private boolean collect(ServerLevel world,StormPacket state,StormWork work,StormEscape memory,long time,
                            LinkedHashMap<UUID,PendingPull> pulls,ArrayList<PendingExit> exits) {
        if (time==last || !valid(world,state)) return false;
        last=time;
        int head=cue.lead();
        long order=(long)cue.start(); // The grant requires the exact server tick.
        var headLight=state.beam(head);
        if (time-cue.start()<60 || time-cue.start()>118 || !work.current(time) || headLight==null) return false;
        var frame=work.frame();
        double power=powerOf(frame,state.cue(),cue,time);
        if (power<.35) return false;
        var a=frame.eye(head);
        var eye=Vec3.atLowerCornerOf(state.origin()).add(a.x,a.y,a.z);
        var b=frame.forward(head);
        var axis=new Vec3(b.x,b.y,b.z);
        // Sample the renderer-independent optical section, not the bloom halo
        // or a new estimate of the aperture. No camera or client import needed.
        var volume=StormLightShape.sample(frame,head,headLight.length(),false,1,new Matrix4f(),0,0,0,true);
        if (volume==null) return false;
        var mask=StormEyeLedger.sample(world,head);
        if (mask.dark()) return false;
        nearby.clear();
        double searchRadius=lock==null?MANUAL_RADIUS:zone.radius();
        double maxRange=lock==null?MANUAL_RANGE:RANGE;
        double diameter=2*searchRadius;
        var volumeBounds=AABB.ofSize(lock==null?center:zone.origin(),diameter,diameter,diameter);
        if (lock!=null) volumeBounds=volumeBounds.intersect(AABB.ofSize(center,2*RADIUS,2*RADIUS,2*RADIUS));
        world.getEntities(EntityTypeTest.forClass(Entity.class),volumeBounds,
                e->true,nearby,LIMIT+1);
        if (nearby.size()>LIMIT) return false; // Crowded: do not affect a biased subset.
        var seenInBeam=new HashSet<UUID>();
        for (var e:nearby) {
            if (!candidate(world,stage,e) || !seenInBeam.add(e.getUUID())) continue;
            var box=e.getBoundingBox();
            var mid=box.getCenter();
            boolean inside=lock==null?mid.distanceToSqr(center)<=MANUAL_RADIUS*MANUAL_RADIUS:zone.covers(mid,center);
            if (!inside || !TendrilTrace.loaded(world,e.blockPosition())
                    || lock!=null && !world.mayInteract(owner,e.blockPosition())) continue;
            var line=mid.subtract(eye);
            double distance=line.length(),along=line.dot(axis);
            if (!(along>12 && along<headLight.length() && distance<=maxRange)) continue;
            var radial=line.subtract(axis.scale(along));
            // Interior of the measured aperture only. No force on the ambient
            // glow or beyond the actual central stop in this first experiment.
            double width=.78*(volume.aperture()+volume.spread()*(along/volume.length()));
            var prior=e.getDeltaMovement();
            if (!(prior.lengthSqr()<=2.25)) continue;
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
            var delta=push(moving,axis,radial,width,powerHere);
            if (delta==null) {
                // Only a measured outward crossing earns attention. A blocked
                // ray, lost permission, exhausted budget or missed tick cannot.
                if (e instanceof LivingEntity living && powerHere>=.35 && moving.lengthSqr()<=2.25
                        && strength(radial.length()/width,powerHere)<MIN_FORCE)
                    exits.add(new PendingExit(this,living,head,order,box,mid,prior,eye,line,distance));
                continue;
            }
            var ray=StormBeam.cast(world,eye,line.scale(1/distance),distance,frame,head,1,work.window);
            if (ray.stopped() || ray.block()!=null) continue;
            var pending=pulls.computeIfAbsent(e.getUUID(),k->new PendingPull(e,box,mid,prior,moving));
            pending.add(new BeamContribution(this,head,order,axis,radial,width,powerHere,power,delta));
        }
        return true;
    }
}
