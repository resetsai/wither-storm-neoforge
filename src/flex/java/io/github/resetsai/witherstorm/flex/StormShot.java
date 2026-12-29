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
    private static final double RADIUS=8, SPEED=16;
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
        return shot.ward.live()?shot:null;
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
        if (last==now) return true;
        last=now;
        age++;
        var contact=StormShotSweep.scan(level,position,velocity,RADIUS,target,ward);
        if (contact==StormShotSweep.UNKNOWN) {
            cancel();
            return false;
        }
        var previous=position;
        position=position.add(velocity.scale(contact.fraction()));
        if (contact==StormShotSweep.CLEAR) {
            if (age>=steps) state=State.EXPIRED;
            return state==State.FLYING;
        }
        state=State.HIT;
        var hit=contact.hit();
        impact=hit.getLocation();
        String reason="rehearsal";
        if (armed) {
            resolving=true;
            try {
                reason=resolve(contact,previous);
            } finally {
                resolving=false;
            }
        }
        LogUtils.getLogger().info("STORM_SHOT_HIT id={} head={} age={} center={} impact={} target={} result={}",
                id,lead,age,position,impact,target.toShortString(),reason);
        return false;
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
            var check=StormShotSweep.scan(level,previous,velocity,RADIUS,target,ward);
            return check.fraction()==contact.fraction() && check.hit() instanceof BlockHitResult again
                    && again.getBlockPos().equals(target) && check.state()==expected;
        },()->state==State.HIT && authorized(level,owner,target));
        exploded=outcome>0;
        return "removed="+outcome;
    }
}
