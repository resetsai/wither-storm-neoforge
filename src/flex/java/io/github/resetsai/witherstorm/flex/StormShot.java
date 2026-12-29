package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** One authenticated, transient flight. No chunk tickets and no reload replay. */
final class StormShot {
    enum State { FLYING,HIT,CANCELLED,EXPIRED }
    static final int LIMIT=24;
    static final double SPEED=16;
    private static final double RADIUS=8;
    private final UUID id=UUID.randomUUID(), stage;
    private final long epoch, start;
    private final ServerPlayer owner;
    private final ServerLevel level;
    private final int lead;
    private final Vec3 launch,velocity;
    private final BlockPos target;
    private final BlockState expected;
    private final boolean armed;
    private final StormShotWard ward;
    private State state=State.FLYING;
    private Vec3 position,impact;
    private int age;
    private boolean exploded,resolving;
    private int steps=LIMIT;
    private StormMark mark;
    private StormShotMotion motion;

    UUID id() { return id; }
    int lead() { return lead; }
    Vec3 launch() { return launch; }
    Vec3 position() { return position; }
    Vec3 velocity() { return velocity; }
    double radius() { return RADIUS; }
    Vec3 impact() { return impact; }
    int age() { return age; }
    State state() { return state; }
    boolean exploded() { return exploded; }

    static StormShot launch(ServerPlayer owner,UUID stage,long epoch,Vec3 origin,Vec3 direction,
                            BlockPos target,boolean armed,boolean fire) {
        return launch(owner,stage,epoch,1,origin,direction,target,armed,fire);
    }
    static StormShot launch(ServerPlayer owner,UUID stage,long epoch,int lead,Vec3 origin,Vec3 direction,
                            BlockPos target,boolean armed,boolean fire) {
        if (owner==null || stage==null || origin==null || direction==null || target==null || fire
                || lead<0 || lead>2 || !(Math.abs(direction.lengthSqr()-1)<1e-6)
                || !(origin.distanceToSqr(Vec3.atCenterOf(target))<=400*400)
                || !valid(owner.serverLevel(),owner,target)) return null;
        var shot=new StormShot(owner,stage,epoch,lead,origin,direction,target,armed);
        if (!shot.ward.live()) return null;
        shot.motion=StormShotMotion.capture(shot.level,origin,shot.velocity,RADIUS);
        return shot.motion!=null?shot:null;
    }

    /** Snapshot aim only. Air is a valid aim point. No event, explosion or direct damage. */
    static StormShot launchDry(ServerPlayer owner,UUID stage,long epoch,int lead,Vec3 origin,
                               Vec3 direction,BlockPos aim) {
        var shot=launch(owner,stage,epoch,lead,origin,direction,aim,false,false);
        if (shot==null) return null;
        double distance=Vec3.atCenterOf(aim).subtract(origin).dot(shot.velocity)/SPEED;
        if (!(distance>0 && distance<=LIMIT*SPEED)) return null;
        shot.steps=Math.min(LIMIT,1+(int)Math.floor(distance/SPEED));
        return shot;
    }

    /** Reference stays fixed. Only the original living subject can be hurt. */
    static StormShot launchMarked(ServerPlayer owner,UUID stage,long epoch,int lead,Vec3 origin,
                                  Vec3 direction,BlockPos aim,net.minecraft.world.entity.LivingEntity subject,
                                  BlockPos center) {
        if (center==null || subject==null) return null;
        var shot=launchDry(owner,stage,epoch,lead,origin,direction,aim);
        if (shot==null) return null;
        shot.mark=new StormMark(subject,center);
        return shot.mark.allowed(shot.level,owner,stage,aim) && shot.ward.live()?shot:null;
    }

    private StormShot(ServerPlayer owner,UUID stage,long epoch,int lead,Vec3 origin,Vec3 direction,
                      BlockPos target,boolean armed) {
        this.owner=owner;
        this.level=owner.serverLevel();
        this.stage=stage;
        this.epoch=epoch;
        this.lead=lead;
        this.start=level.getGameTime();
        this.target=target.immutable();
        this.ward=new StormShotWard(level,stage,epoch,this.target);
        this.expected=level.getBlockState(target);
        this.position=this.launch=origin;
        this.velocity=direction.normalize().scale(SPEED);
        this.armed=armed;
    }

    void cancel() {
        if (state==State.FLYING || resolving) {
            state=State.CANCELLED;
            impact=null;
            motion=null;
        }
    }

    private static boolean valid(ServerLevel level,ServerPlayer owner,BlockPos target) {
        return authorized(level,owner,target) && level.mayInteract(owner,target);
    }

    private static boolean authorized(ServerLevel level,ServerPlayer owner,BlockPos target) {
        return level.dimension()==Level.OVERWORLD && level.getServer().isSameThread()
                && owner.serverLevel()==level && owner.isAlive() && owner.isCreative() && owner.mayBuild()
                && owner.hasPermissions(2) && level.getPlayerByUUID(owner.getUUID())==owner
                && owner.distanceToSqr(Vec3.atCenterOf(target))<=96*96
                && level.isInWorldBounds(target) && level.getWorldBorder().isWithinBounds(target)
                && level.hasChunkAt(target);
    }
    private long last=Long.MIN_VALUE;

    boolean tick(ServerLevel world,UUID stage,long epoch) {
        if (state!=State.FLYING) return false;
        long now=world.getGameTime();
        if (world!=level || !this.stage.equals(stage) || this.epoch!=epoch
                || !ward.live() || !valid(world,owner,target) || armed && level.getBlockState(target)!=expected
                || (age==0 ? now<start || now>start+1 : now<last || now>last+1)) {
            cancel();
            return false;
        }
        if (mark!=null && (!mark.allowed(world,owner,stage,target) || !ward.live())) {
            cancel();
            return false;
        }
        if (last==now) return true;
        last=now;
        age++;
        var contact=scan(position);
        if (contact==StormShotSweep.UNKNOWN) {
            cancel();
            return false;
        }
        var previous=position;
        position=position.add(velocity.scale(contact.fraction()));
        if (contact==StormShotSweep.CLEAR) {
            if (age>=steps) {
                motion=null;
                state=State.EXPIRED;
            } else {
                motion=StormShotMotion.capture(level,position,velocity,RADIUS);
                if (motion==null) cancel();
            }
            return state==State.FLYING;
        }
        state=State.HIT;
        var hit=contact.hit();
        impact=hit.getLocation();
        String reason=contact.passive()?"intercepted":"rehearsal";
        if (!contact.passive() && (armed || mark!=null)) {
            resolving=true;
            try {
                reason=mark==null?resolve(contact,previous):strike(contact,previous);
            } finally {
                resolving=false;
            }
        }
        motion=null;
        LogUtils.getLogger().info("STORM_SHOT_HIT id={} head={} age={} center={} impact={} target={} result={}",
                id,lead,age,position,impact,target.toShortString(),reason);
        return false;
    }

    private StormShotSweep.Contact scan(Vec3 from) {
        var contact=StormShotSweep.scan(level,from,velocity,RADIUS,target,ward,mark);
        return motion==null?StormShotSweep.UNKNOWN:motion.review(level,from,velocity,RADIUS,target,ward,mark,contact);
    }

    private String strike(StormShotSweep.Contact contact,Vec3 previous) {
        if (contact.fraction()<=0 || !(contact.hit() instanceof EntityHitResult hit)
                || hit.getEntity()!=mark.subject()) return "blocked";
        return mark.hit(level,hit,velocity,()->{
            if (state!=State.HIT || level.getGameTime()!=last || !valid(level,owner,target)
                    || !mark.allowed(level,owner,stage,target) || !ward.clearSingle(hit)) return false;
            var check=scan(previous);
            return !check.passive() && check.fraction()==contact.fraction() && check.hit() instanceof EntityHitResult e
                    && e.getEntity()==mark.subject() && hit.getLocation().equals(e.getLocation())
                    && state==State.HIT && ward.live() && !ward.protectedContact(e.getEntity());
        });
    }

    private String resolve(StormShotSweep.Contact contact,Vec3 previous) {
        var hit=contact.hit();
        if (hit instanceof EntityHitResult e && ward.protectedContact(e.getEntity())) return "bonded";
        if (!ward.clearContact(hit)) return "protected";
        var projectile=StormImpact.contact(level,owner,hit,velocity);
        if (projectile==null || state!=State.HIT || !ward.clearContact(hit)) return "cancelled";
        if (contact.fraction()<=0 || !(hit instanceof BlockHitResult block)
                || !target.equals(block.getBlockPos()) || contact.state()!=expected) return "blocked";
        int outcome=StormImpact.apply(level,owner,block,expected,projectile,ward,()->{
            if (state!=State.HIT || !valid(level,owner,target) || level.getBlockState(target)!=expected) return false;
            var check=scan(previous);
            return !check.passive() && check.fraction()==contact.fraction() && check.hit() instanceof BlockHitResult again
                    && again.getBlockPos().equals(target) && check.state()==expected;
        },()->state==State.HIT && authorized(level,owner,target));
        exploded=outcome>0;
        return "removed="+outcome;
    }
}
