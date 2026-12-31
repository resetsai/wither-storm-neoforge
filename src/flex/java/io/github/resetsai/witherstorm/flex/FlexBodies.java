package io.github.resetsai.witherstorm.flex;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Bridge between vanilla entity movement and one material surface. No collidable proxy entities. */
@EventBusSubscriber(modid = "witherstorm")
public final class FlexBodies {
    private static final boolean PROFILE_RIDE = Boolean.getBoolean("witherstorm.profileRide");
    private static ProjectedGrid view(Entity e) {
        if (e.noPhysics || e.isSpectator() || e.level().dimension() != Level.OVERWORLD) return null;
        if (e.level() instanceof ServerLevel world) {
            var rig = FlexRig.find(world);
            return rig == null ? null : rig.projected();
        }
        var copy = Replica.get(e.level());
        return copy == null ? null : copy.grid;
    }

    public static Vec3 collide(Entity e, Vec3 vanilla) {
        if (e instanceof Player p && p.level().isClientSide && p.isLocalPlayer() && Replica.waiting(p.level()))
            return Vec3.ZERO;
        vanilla = StormFloor.collide(e,vanilla);
        if (!(e instanceof Player || e instanceof ItemEntity || e instanceof ExperienceOrb) || vanilla.lengthSqr() == 0)
            return vanilla;
        return collide(e,vanilla,view(e));
    }

    static Vec3 collide(Entity e, Vec3 vanilla, ContactGrid<?> grid) {
        if (grid == null || !grid.bounds.intersects(e.getBoundingBox().expandTowards(vanilla).inflate(.01))) return vanilla;
        var body = e.getBoundingBox();
        var motion = new SurfaceMotion(grid);
        var result = motion.collide(body,vanilla,e.maxUpStep(),e.onGround());
        if (result.equals(vanilla)) return vanilla;
        // A step-up can raise the head into real terrain. Recheck that path without stepping.
        if (result.y > Math.max(0,vanilla.y) && !e.level().noCollision(e,body.expandTowards(result).deflate(1e-5)))
            return motion.collide(body,vanilla,0,e.onGround());
        return result;
    }

    public static boolean ladder(Entity entity) {
        if (StormFloor.ladder(entity)) return true;
        if (!(entity instanceof Player)) return false;
        var grid = view(entity);
        return grid != null && grid.bounds.contains(entity.position()) && new SurfaceMotion(grid).ladder(entity.position());
    }

    public static boolean supported(Entity e, double x, double z, double distance) {
        if (StormFloor.supported(e,x,z,distance)) return true;
        if (!(e instanceof Player)) return false;
        var grid = view(e);
        return grid != null && new SurfaceMotion(grid).support(e.getBoundingBox().move(x,0,z),distance+.001,.025) != null;
    }

    /** Vanilla receives the client's final position. Check it against a small window of actual server poses. */
    public static boolean crossed(ServerPlayer p, AABB from, double x, double y, double z) {
        if (p.noPhysics || p.isSpectator() || p.serverLevel().dimension() != Level.OVERWORLD) return false;
        if (StormFloor.crossed(p,from,x,y,z)) return true;
        var rig = FlexRig.find(p.serverLevel());
        if (rig == null || !rig.active()) return false;
        var delta = new Vec3(x-from.getCenter().x,y-from.minY,z-from.getCenter().z);
        return crossed(p,from,delta,rig.projected(),rig.recent,rig.rides,rig.version());
    }

    static boolean crossed(ServerPlayer p, AABB from, Vec3 delta, ContactGrid<?> now,
                           Iterable<? extends ContactGrid<?>> recent, RideHistory rides, long version) {
        var area = from.expandTowards(delta);
        if (!now.bounds.intersects(area)) return false;
        for (var grid : recent) {
            var space = new SurfaceMotion(grid);
            if (space.intersects(from.deflate(.015))) continue;
            var move = space.collide(from,delta,p.maxUpStep(),p.onGround());
            if (!space.intersects(from.move(delta).deflate(.015)) && move.distanceToSqr(delta) < .035*.035) return false;
        }
        // The packet contains the result of gravity, carry and a possible step, not the original
        // downward input. Even a few micrometres uphill disables stepping in a direct replay.
        for (var grid : recent) if (walkOnContact(grid,from,delta,p.maxUpStep())) return false;
        if (rides.matches(from,delta,p.maxUpStep())) return false;
        // If the server surface moved into the start box, allow a move out of it.
        var current = new SurfaceMotion(now);
        boolean reject = !current.intersects(from.deflate(.015)) || current.intersects(from.move(delta).deflate(.015));
        if (reject) com.mojang.logging.LogUtils.getLogger().debug("FLEX_CORRECT v={} start={} requested={}",
                version,from.getCenter(),delta);
        return reject;
    }

    /** Prove a short walk on one server pose, with no horizontal forgiveness or extra history. */
    static boolean walkOnContact(ContactGrid<?> grid, AABB from, Vec3 delta, double step) {
        final double contact = .001, eps = 1e-6;
        if (!(step > 0 && Math.abs(delta.y) <= contact && delta.horizontalDistanceSqr() > 0
                && delta.horizontalDistanceSqr() <= .25)) return false;
        var space = new SurfaceMotion(grid);
        var to = from.move(delta);
        var start = space.support(from,contact,contact);
        var end = space.support(to,contact,contact);
        if (start == null || end == null) return false;
        // Resolve only the vertical discrepancy between the packet and this pose's real faces.
        var standing = from.move(0,start.point().y-from.minY,0);
        var landed = to.move(0,end.point().y-to.minY,0);
        if (space.intersects(standing.deflate(eps)) || space.intersects(landed.deflate(eps))) return false;
        var replay = space.collide(standing,new Vec3(delta.x,-contact,delta.z),Math.min(step,contact),true);
        return replay.x == delta.x && replay.z == delta.z
                && Math.abs(standing.minY+replay.y-landed.minY) <= eps;
    }

    /** Local players send their resulting movement normally. Applying this on the server as well would double it. */
    @SubscribeEvent
    public static void carry(PlayerTickEvent.Pre event) {
        var p = event.getEntity();
        if (!p.level().isClientSide || !p.isLocalPlayer()) return;
        var now = Replica.get(p.level());
        var previous = Replica.consumePrevious(now);
        if (now != null) carry(p,previous,now.grid,now.version);
    }

    static void carry(Player p, ProjectedGrid previous, ProjectedGrid current, long version) {
        if (p.noPhysics || p.isSpectator() || p.isPassenger()
                || p.getAbilities().flying || p.getDeltaMovement().y > .05) return;
        var box = p.getBoundingBox();
        Vec3 shift = previous != null && p.onGround() ? SurfaceMotion.carry(previous,current,box) : Vec3.ZERO;
        if (shift.lengthSqr() < 1e-16) shift = new Vec3(0,new SurfaceMotion(current).footLift(box),0);
        if (shift.lengthSqr() < 1e-16 && !p.onGround() && p.getDeltaMovement().y <= 0)
            shift = catchLanding(previous,current,box);
        if (PROFILE_RIDE && current.bounds.intersects(box.inflate(.5))) {
            var raw = box.move(shift);
            var mid = raw.getCenter();
            var center = new AABB(mid.x-.00001,raw.minY,mid.z-.00001,mid.x+.00001,raw.maxY,mid.z+.00001);
            var foot = new SurfaceMotion(current).support(center,.35,.35);
            com.mojang.logging.LogUtils.getLogger().info("FLEX_RIDE_DETAIL ver={} previous={} grounded={} feet={} slide={} local={}",
                    version, previous != null, p.onGround(), p.position(), shift,foot == null ? null : foot.local());
        }
        if (shift.lengthSqr() < 1e-16) return;
        var terrain = Entity.collideBoundingBox(p,shift,box,p.level(),p.level().getEntityCollisions(p,box.expandTowards(shift)));
        if (shift.distanceToSqr(terrain) > 1e-10) return;
        p.setPos(p.position().add(shift));
    }

    // A falling player can be above the old deck and below a newer, batched deck. Only
    // follow a top face that rose through the foot rectangle on the same material snapshot.
    private static Vec3 catchLanding(ProjectedGrid previous, ProjectedGrid current, AABB body) {
        if (previous == null || previous == current || previous.cells != current.cells) return Vec3.ZERO;
        var after = new SurfaceMotion(current);
        if (!after.intersects(body.deflate(1e-5))) return Vec3.ZERO;
        var hit = after.support(body,0,1.5);
        if (hit == null) return Vec3.ZERO;
        var prior = previous.map.project(hit.local());
        if (prior.y > body.minY + 1e-5 || prior.distanceToSqr(hit.point()) > 2.25) return Vec3.ZERO;
        // A pitch change can move the highest corner outside the old footprint. Require
        // actual support from this cell under both footprints and sweep the entire body.
        var before = new SurfaceMotion(previous);
        var floor = before.support(body,1.5,1e-5);
        if (floor == null || !floor.cell().equals(hit.cell()) || before.intersects(body.deflate(1e-5)))
            return Vec3.ZERO;
        var lift = new Vec3(0,hit.point().y-body.minY,0);
        if (lift.y < .22 || after.intersects(body.move(lift).deflate(1e-5))
                || SweepGuard.hits(previous,current,body.deflate(.003),lift)) return Vec3.ZERO;
        return lift;
    }

    private FlexBodies() {}
}
