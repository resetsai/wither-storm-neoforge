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
        if (!(e instanceof Player || e instanceof ItemEntity || e instanceof ExperienceOrb) || vanilla.lengthSqr() == 0)
            return vanilla;
        var grid = view(e);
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
        if (!(entity instanceof Player)) return false;
        var grid = view(entity);
        return grid != null && grid.bounds.contains(entity.position()) && new SurfaceMotion(grid).ladder(entity.position());
    }

    public static boolean supported(Entity e, double x, double z, double distance) {
        if (!(e instanceof Player)) return false;
        var grid = view(e);
        return grid != null && new SurfaceMotion(grid).support(e.getBoundingBox().move(x,0,z),distance+.001,.025) != null;
    }

    /** Vanilla receives the client's final position. Check it against a small window of actual server poses. */
    public static boolean crossed(ServerPlayer p, AABB from, double x, double y, double z) {
        if (p.noPhysics || p.isSpectator() || p.serverLevel().dimension() != Level.OVERWORLD) return false;
        var rig = FlexRig.find(p.serverLevel());
        if (rig == null || !rig.active()) return false;
        var delta = new Vec3(x-from.getCenter().x,y-from.minY,z-from.getCenter().z);
        var area = from.expandTowards(delta);
        if (!rig.projected().bounds.intersects(area)) return false;
        for (var grid : rig.recent) {
            var space = new SurfaceMotion(grid);
            if (space.intersects(from.deflate(.015))) continue;
            var move = space.collide(from,delta,p.maxUpStep(),p.onGround());
            if (!space.intersects(from.move(delta).deflate(.015)) && move.distanceToSqr(delta) < .035*.035) return false;
        }
        // If the server surface moved into the start box, allow a move out of it.
        var current = new SurfaceMotion(rig.projected());
        boolean reject = !current.intersects(from.deflate(.015)) || current.intersects(from.move(delta).deflate(.015));
        if (reject) com.mojang.logging.LogUtils.getLogger().debug("FLEX_CORRECT v={} start={} requested={}",
                rig.version(),from.getCenter(),delta);
        return reject;
    }

    /** Local players send their resulting movement normally. Applying this on the server as well would double it. */
    @SubscribeEvent
    public static void carry(PlayerTickEvent.Pre event) {
        var p = event.getEntity();
        if (!p.level().isClientSide || !p.isLocalPlayer()) return;
        var now = Replica.get(p.level());
        var previous = Replica.consumePrevious(now);
        if (previous == null || !p.onGround() || p.noPhysics || p.isSpectator() || p.isPassenger()
                || p.getAbilities().flying || p.getDeltaMovement().y > .05) return;
        var box = p.getBoundingBox();
        Vec3 shift = SurfaceMotion.carry(previous,now.grid,box);
        if (shift.lengthSqr() < 1e-16) return;
        var terrain = Entity.collideBoundingBox(p,shift,box,p.level(),p.level().getEntityCollisions(p,box.expandTowards(shift)));
        if (shift.distanceToSqr(terrain) > 1e-10) return;
        p.setPos(p.position().add(shift));
    }

    private FlexBodies() {}
}
