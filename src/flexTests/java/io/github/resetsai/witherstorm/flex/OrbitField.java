package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Transient server-side velocity field. No tickets, item copies, replacement entities or saved forces. */
final class OrbitField {
    record Config(double radius, double orbitRadius, double speed, int orbitTicks, int cooldownTicks,
                  int maxItems, int centersPerTick, int samplesPerCenter, boolean deflect) {
        Config {
            if (!(radius>=2 && radius<=8 && orbitRadius>=.65 && orbitRadius<=radius-.6
                    && speed>=.1 && speed<=.35 && orbitTicks>=6 && orbitTicks<=160
                    && cooldownTicks>=10 && cooldownTicks<=400 && maxItems>=1 && maxItems<=24
                    && centersPerTick>=1 && centersPerTick<=4 && samplesPerCenter>=1 && samplesPerCenter<=24))
                throw new IllegalArgumentException("Invalid orbit field bounds");
        }

        static Config defaults() { return new Config(5,1.3,.24,48,80,10,2,8,false); }
        static Config deflectOnly() { return new Config(5,1.3,.24,48,80,10,2,8,true); }
    }

    @FunctionalInterface interface Clearance {
        boolean clear(Vec3 from,Vec3 center,AABB swept);
    }

    record Report(int queries, int sampled, int captured, int active, int orbiting, int released, int healed,
                  int blocked) {}

    private static final class Track {
        final int id, center;
        final long start;
        long near = -1;

        Track(ItemEntity item,int center,long start) {
            id = item.getId();
            this.center = center;
            this.start = start;
        }
    }

    private final Config config;
    private final OrbitIndex index;
    private final Clearance clearance;
    private final LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();
    private final LinkedHashMap<UUID,Long> cooldown = new LinkedHashMap<>();
    private ServerLevel level;
    private long last = Long.MIN_VALUE;
    private int cursor, pass;

    OrbitField(OrbitIndex index) { this(index,Config.defaults()); }
    OrbitField(OrbitIndex index,Config config) { this(index,config,(from,to,swept) -> true); }
    OrbitField(OrbitIndex index,Config config,Clearance clearance) {
        this.index = index;
        this.config = config;
        this.clearance = clearance;
    }

    int active() { return tracks.size(); }

    boolean controls(ItemEntity item) {
        var slot = tracks.get(item.getUUID());
        return slot!=null && item.getId()==slot.id && item.level()==level && item.isAlive();
    }

    void clear() {
        tracks.clear();
        cooldown.clear();
        level = null;
        cursor = pass = 0;
        last = Long.MIN_VALUE;
    }

    Report tick(ServerLevel world,List<Vec3> centers,Predicate<ItemEntity> tryHeal) {
        return tick(world,centers,item -> true,tryHeal);
    }

    /** Stable center indices, in world space. Call once per active server tick, after vanilla movement. */
    Report tick(ServerLevel world,List<Vec3> centers,Predicate<ItemEntity> permitted,Predicate<ItemEntity> tryHeal) {
        if (!world.getServer().isSameThread()) throw new IllegalStateException("Orbit field requires server thread");
        if (!index.available(world)) {
            clear();
            return new Report(0,0,0,0,0,0,0,0);
        }
        if (world!=level) {
            clear();
            level = world;
        }
        long now = world.getGameTime();
        if (last==now) return new Report(0,0,0,active(),0,0,0,0);
        last = now;
        while (!cooldown.isEmpty() && cooldown.firstEntry().getValue()<=now) cooldown.pollFirstEntry();

        // Bound raw results before suitability checks. A crowd of protected items must not cause
        // an unlimited predicate scan. Process the next surface samples even after an empty query.
        int queries = 0, sampled = 0, captured = 0;
        var found = new ArrayList<ItemEntity>(config.samplesPerCenter);
        for (int i=0; i<Math.min(config.centersPerTick,centers.size()) && active()<config.maxItems; i++) {
            if (cursor>=centers.size()) {
                cursor = 0;
                pass++;
            }
            int index = cursor++;
            var center = centers.get(index);
            if (!valid(center)) continue;
            var bounds = new AABB(center,center).inflate(config.radius);
            if (!ticking(world,bounds)) continue;
            found.clear();
            queries++;
            sampled += this.index.collect(bounds,config.samplesPerCenter,found,pass);
            for (var item : found) {
                if (active()>=config.maxItems) break;
                var key = item.getUUID();
                if (tracks.containsKey(key) || cooldown.containsKey(key)
                        || item.getBoundingBox().getCenter().distanceToSqr(center)>config.radius*config.radius
                        || !eligible(item) || !permitted.test(item)) continue;
                tracks.put(key,new Track(item,index,now));
                captured++;
            }
        }

        int orbiting = 0, released = 0, healed = 0, blocked = 0;
        var iterator = tracks.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var slot = entry.getValue();
            var key = entry.getKey();
            var center = slot.center<centers.size() ? centers.get(slot.center) : null;
            boolean keep = false;
            if (valid(center) && world.getEntity(key) instanceof ItemEntity item && item.getId()==slot.id
                    && (slot.start==now || eligible(item) && permitted.test(item)) && clearPath(world,item,center)) {
                Vec3 offset = item.getBoundingBox().getCenter().subtract(center);
                boolean close = offset.horizontalDistance()<=config.orbitRadius+.2 && Math.abs(offset.y)<=.32;
                if (close && slot.near<0) slot.near = now;
                boolean launch = config.deflect || slot.near>=0 && now-slot.near>=config.orbitTicks;
                boolean offer = !launch && close && (now-slot.near)%10==0;
                var position = item.position();
                var velocity = plan(world,item,center,offset,launch);
                if (velocity==null || slot.near<0 && now-slot.start>=80) blocked++;
                else if (offer && tryHeal.test(item)) healed++;
                else if (!offer || item.position().equals(position) && eligible(item) && permitted.test(item)
                        && clearPath(world,item,center) && plan(world,item,center,offset,launch)!=null) {
                    // ItemEntity applies gravity before its normal move. Never move it a second time.
                    item.setDeltaMovement(velocity);
                    item.hasImpulse = true;
                    if (launch) released++;
                    else {
                        keep = true;
                        if (slot.near>=0) orbiting++;
                    }
                } else blocked++;
            } else blocked++;
            if (!keep) {
                iterator.remove();
                cooldown.put(key,now+config.cooldownTicks);
            }
        }
        return new Report(queries,sampled,captured,active(),orbiting,released,healed,blocked);
    }

    private boolean eligible(ItemEntity item) {
        var stack = item.getItem();
        if (item.getClass()!=ItemEntity.class || !item.isAlive() || stack.isEmpty() || !stack.isComponentsPatchEmpty()
                || !index.unchanged(item) || !stack.isStackable()
                || !(stack.getItem().getClass()==BlockItem.class || config.deflect && stack.getItem().getClass()==Item.class)
                || item.getAge()<0 || item.getAge()>=item.lifespan || item.hasPickUpDelay() || item.getTarget()!=null
                || item.noPhysics || item.isPassenger() || item.isVehicle() || item.isNoGravity() || item.isInvulnerable()
                || !item.getMaxHeightFluidType().isAir() || item.isOnFire() || item.hasCustomName()
                || !item.getTags().isEmpty() || item.hasAttachments() || !item.getPersistentData().isEmpty()
                || !(item.getDeltaMovement().lengthSqr()<=.64)) return false;
        // getOwner() silently returns null for an offline thrower. Read the actual stored identifier.
        var data = new CompoundTag();
        item.addAdditionalSaveData(data);
        return !data.hasUUID("Thrower") && data.getShort("Health")==5;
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

    private boolean clearPath(ServerLevel world,ItemEntity item,Vec3 center) {
        var box = item.getBoundingBox();
        var from = box.getCenter();
        if (!(from.distanceToSqr(center)<=config.radius*config.radius)
                || !ticking(world,box.minmax(new AABB(center,center)).inflate(2))) return false;
        // Leave machine intake and minecart transfers alone, including locked hoppers.
        var low = BlockPos.containing(box.minX,box.minY-2,box.minZ);
        var high = BlockPos.containing(box.maxX,box.maxY,box.maxZ);
        for (var p : BlockPos.betweenClosed(low,high))
            if (world.getBlockState(p).is(Blocks.HOPPER) && Hopper.SUCK_AABB.move(p).intersects(box)) return false;
        return !index.cartNearby(box) && world.clip(new ClipContext(from,center,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,item)).getType()==HitResult.Type.MISS;
    }

    private Vec3 plan(ServerLevel world,ItemEntity item,Vec3 center,Vec3 offset,boolean launch) {
        double radius = offset.horizontalDistance();
        var out = radius<1e-6 ? new Vec3(1,0,0) : new Vec3(offset.x/radius,0,offset.z/radius);
        var tangent = new Vec3(-out.z,0,out.x);
        var wanted = launch ? tangent.add(0,.35,0) :
                out.scale(config.orbitRadius-radius).add(tangent.scale(config.speed*.86)).add(0,-offset.y,0);
        var delta = wanted.scale(Math.min(1,config.speed/wanted.length()));
        var swept = item.getBoundingBox().expandTowards(delta).deflate(1e-6);
        if (world.getBlockCollisions(item,swept).iterator().hasNext()
                || !clearance.clear(item.getBoundingBox().getCenter(),center,swept)) return null;
        return delta.add(0,item.getGravity(),0);
    }
}
