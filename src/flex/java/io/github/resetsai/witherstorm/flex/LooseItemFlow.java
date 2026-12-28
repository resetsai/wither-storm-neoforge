package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Per-structure, explicitly driven, non-owning velocity field for ordinary dropped items. */
final class LooseItemFlow {
    private static final double RADIUS = 5, ORBIT = 1.3, SPEED = .24;
    private static final int CAP = 10, SAMPLES = 8, CENTERS = 2;

    @FunctionalInterface interface Clearance {
        boolean clear(Vec3 from,Vec3 center,AABB swept);
    }

    record Report(int queries,int sampled,int captured,int active,int orbiting,int released,int blocked) {}

    private static final class Track {
        final LooseItemIndex.Entry entry;
        final int center, count;
        final Item type;
        final long start;
        long near = -1;

        Track(LooseItemIndex.Entry entry,int center,ItemEntity item,long now) {
            this.entry = entry;
            this.center = center;
            start = now;
            type = item.getItem().getItem();
            count = item.getItem().getCount();
        }
    }

    private final Object driver = new Object();
    private final LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();
    private ServerLevel level;
    private long last = Long.MIN_VALUE;
    private int cursor, pass;

    int active() { return tracks.size(); }

    boolean controls(ItemEntity item) {
        var slot = tracks.get(item.getUUID());
        return slot!=null && item.getId()==slot.entry.number && item.level()==level
                && item.isAlive() && slot.entry.driven(driver);
    }

    void clear() {
        for (var slot : tracks.values()) slot.entry.release(driver,last);
        tracks.clear();
        level = null;
        cursor = pass = 0;
        last = Long.MIN_VALUE;
    }

    /** Stable world-space indices, after vanilla movement. Both permission callbacks are read-only. */
    Report tick(ServerLevel world,List<Vec3> centers,Predicate<ItemEntity> permitted,Clearance clearance) {
        if (!world.getServer().isSameThread()) throw new IllegalStateException("Server thread required");
        var index = LooseItemIndex.get(world);
        long now = world.getGameTime();
        if (index==null || !index.available() || centers.isEmpty()) {
            clear();
            return new Report(0,0,0,0,0,0,0);
        }
        if (world!=level || now<last || now-last>1) {
            clear();
            level = world;
        }
        if (last==now) return new Report(0,0,0,active(),0,0,0);
        last = now;

        int queries = 0, sampled = 0, captured = 0;
        var found = new ArrayList<LooseItemIndex.Entry>(SAMPLES);
        for (int i=0;i<Math.min(CENTERS,centers.size()) && active()<CAP;i++) {
            if (cursor>=centers.size()) {
                cursor = 0;
                pass++;
            }
            int position = cursor++;
            var center = centers.get(position);
            if (!valid(center)) continue;
            var bounds = new AABB(center,center).inflate(RADIUS);
            if (!ticking(world,bounds)) continue;
            found.clear();
            queries++;
            index.collect(bounds,SAMPLES,found,pass);
            sampled += found.size();
            for (var entry : found) {
                if (active()>=CAP) break;
                if (tracks.containsKey(entry.id) || !entry.free(driver,now)
                        || !(world.getEntity(entry.id) instanceof ItemEntity item) || item.getId()!=entry.number
                        || item.getBoundingBox().getCenter().distanceToSqr(center)>RADIUS*RADIUS
                        || !eligible(item) || !permitted.test(item)) continue;
                tracks.put(entry.id,new Track(entry,position,item,now));
            }
        }

        int orbiting = 0, released = 0, blocked = 0;
        var iterator = tracks.values().iterator();
        while (iterator.hasNext()) {
            var slot = iterator.next();
            var center = slot.center<centers.size() ? centers.get(slot.center) : null;
            var entry = slot.entry;
            if (valid(center) && entry.free(driver,now) && world.getEntity(entry.id) instanceof ItemEntity item
                    && item.getId()==entry.number && item.getItem().is(slot.type) && item.getItem().getCount()==slot.count
                    && (slot.start==now || eligible(item) && permitted.test(item)) && clearPath(world,index,item,center)) {
                Vec3 offset = item.getBoundingBox().getCenter().subtract(center);
                if (slot.near<0 && offset.horizontalDistance()<=ORBIT+.2 && Math.abs(offset.y)<=.32) slot.near = now;
                boolean launch = slot.near>=0 && now-slot.near>=48;
                var velocity = plan(world,item,center,offset,launch,clearance);
                if (velocity!=null && (slot.near>=0 || now-slot.start<80)) {
                    // ItemEntity applies gravity before its normal move. No second move or inventory transfer.
                    item.setDeltaMovement(velocity);
                    item.hasImpulse = true;
                    entry.drive(driver,now);
                    if (slot.start==now) captured++;
                    if (!launch) {
                        if (slot.near>=0) orbiting++;
                        continue;
                    }
                    released++;
                    entry.release(driver,now);
                    iterator.remove();
                    continue;
                }
            }
            blocked++;
            entry.release(driver,now);
            iterator.remove();
        }
        return new Report(queries,sampled,captured,active(),orbiting,released,blocked);
    }

    private static boolean eligible(ItemEntity item) {
        return item.getClass()==ItemEntity.class && item.isAlive() && !item.getItem().isEmpty()
                && item.getAge()>=0 && item.getAge()<item.lifespan && !item.hasPickUpDelay()
                && !item.noPhysics && !item.isPassenger() && !item.isVehicle() && !item.isNoGravity()
                && !item.isInvulnerable() && item.getMaxHeightFluidType().isAir() && !item.isOnFire()
                && !item.hasCustomName() && item.getTags().isEmpty() && !item.hasAttachments()
                && item.getPersistentData().isEmpty() && item.getDeltaMovement().lengthSqr()<=.64;
    }

    private static boolean valid(Vec3 v) {
        return v!=null && Double.isFinite(v.lengthSqr());
    }

    private static boolean ticking(ServerLevel world,AABB bounds) {
        var min = BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ);
        var max = BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ);
        var border = world.getWorldBorder();
        if (!border.isWithinBounds(min) || !border.isWithinBounds(max)
                || !world.isInWorldBounds(min) || !world.isInWorldBounds(max)) return false;
        for (int x=min.getX()>>4; x<=max.getX()>>4; x++) for (int z=min.getZ()>>4; z<=max.getZ()>>4; z++)
            if (!world.hasChunk(x,z) || !world.isPositionEntityTicking(new BlockPos(x<<4,min.getY(),z<<4))) return false;
        return true;
    }

    private boolean clearPath(ServerLevel world,LooseItemIndex index,ItemEntity item,Vec3 center) {
        var box = item.getBoundingBox();
        var from = box.getCenter();
        if (!(from.distanceToSqr(center)<=RADIUS*RADIUS)
                || !ticking(world,box.minmax(new AABB(center,center)).inflate(2))) return false;
        // Leave machine intake and minecart transfers alone, including locked hoppers.
        var low = BlockPos.containing(box.minX,box.minY-2,box.minZ);
        var high = BlockPos.containing(box.maxX,box.maxY,box.maxZ);
        for (var p : BlockPos.betweenClosed(low,high))
            if (world.getBlockState(p).is(Blocks.HOPPER) && Hopper.SUCK_AABB.move(p).intersects(box)) return false;
        return !index.cartNearby(box) && world.clip(new ClipContext(from,center,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,item)).getType()==HitResult.Type.MISS;
    }

    private Vec3 plan(ServerLevel world,ItemEntity item,Vec3 center,Vec3 offset,boolean launch,Clearance clearance) {
        double radius = offset.horizontalDistance();
        var out = radius<1e-6 ? new Vec3(1,0,0) : new Vec3(offset.x/radius,0,offset.z/radius);
        var tangent = new Vec3(-out.z,0,out.x);
        var wanted = launch ? tangent.add(0,.35,0) :
                out.scale(ORBIT-radius).add(tangent.scale(SPEED*.86)).add(0,-offset.y,0);
        var delta = wanted.scale(Math.min(1,SPEED/wanted.length()));
        var swept = item.getBoundingBox().expandTowards(delta).deflate(1e-6);
        if (world.getBlockCollisions(item,swept).iterator().hasNext()
                || !clearance.clear(item.getBoundingBox().getCenter(),center,swept)) return null;
        return delta.add(0,item.getGravity(),0);
    }
}
