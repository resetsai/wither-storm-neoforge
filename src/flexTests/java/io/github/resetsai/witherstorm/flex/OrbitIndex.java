package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.MinecartHopper;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;

/** Lab only. Install before the test entities join. No startup or per-tick world enumeration. */
final class OrbitIndex implements AutoCloseable {
    private static final int CAP = 32768;
    private record Source(int id,Item type,int count) {}
    private static final Source RESERVED = new Source(-1,null,0);

    private final ServerLevel world;
    private final HashMap<UUID,Source> sources = new HashMap<>();
    private final HashMap<UUID,Long> locations = new HashMap<>();
    private final HashMap<Long,LinkedHashSet<UUID>> items = new HashMap<>();
    private final HashMap<Long,Integer> carts = new HashMap<>();
    private boolean disabled;

    OrbitIndex(ServerLevel world) {
        this.world = world;
        NeoForge.EVENT_BUS.register(this);
    }

    boolean available(ServerLevel level) { return !disabled && world==level; }

    @Override public void close() {
        NeoForge.EVENT_BUS.unregister(this);
        disabled = true;
        sources.clear();
        locations.clear();
        items.clear();
        carts.clear();
    }

    private boolean track(Entity e) {
        return !disabled && e.level()==world && world.getServer().isSameThread()
                && (e.getClass()==ItemEntity.class || e instanceof MinecartHopper);
    }

    private void enter(Entity e,long section) {
        if (!track(e)) return;
        forget(e);
        if (locations.size()>=CAP) {
            disabled = true;
            return;
        }
        var id = e.getUUID();
        locations.put(id,section);
        if (e instanceof MinecartHopper) carts.merge(section,1,Integer::sum);
        else items.computeIfAbsent(section,k -> new LinkedHashSet<>()).add(id);
    }

    private void forget(Entity e) {
        var id = e.getUUID();
        var section = locations.remove(id);
        if (section==null) return;
        if (e instanceof MinecartHopper) carts.computeIfPresent(section,(k,n) -> n==1 ? null : n-1);
        else {
            var bucket = items.get(section);
            bucket.remove(id);
            if (bucket.isEmpty()) items.remove(section);
        }
    }

    private void source(ItemEntity item,boolean reserved) {
        if (!track(item)) return;
        var id = item.getUUID();
        if (sources.size()>=CAP && !sources.containsKey(id)) {
            disabled = true;
            return;
        }
        var stack = item.getItem();
        if (reserved || stack.isEmpty() || !stack.isComponentsPatchEmpty()) sources.put(id,RESERVED);
        else sources.putIfAbsent(id,new Source(item.getId(),stack.getItem(),stack.getCount()));
    }

    boolean unchanged(ItemEntity item) {
        var source = sources.get(item.getUUID());
        if (source==null || source==RESERVED) return false;
        if (source.id==item.getId() && item.getItem().is(source.type)
                && source.count==item.getItem().getCount()) return true;
        sources.put(item.getUUID(),RESERVED);
        return false;
    }

    // Some GUI tosses and player deaths do not set Thrower. Exclude these even after pickup delay.
    @SubscribeEvent public void toss(ItemTossEvent event) {
        source(event.getEntity(),true);
    }
    @SubscribeEvent public void death(LivingDropsEvent event) {
        if (event.getEntity() instanceof Player) event.getDrops().forEach(item -> source(item,true));
    }
    @SubscribeEvent public void harvest(BlockDropsEvent event) {
        if (event.getBreaker() instanceof Player) event.getDrops().forEach(item -> source(item,true));
    }
    @SubscribeEvent public void join(EntityJoinLevelEvent event) {
        var entity = event.getEntity();
        if (entity instanceof ItemEntity item) source(item,event.loadedFromDisk());
        enter(entity,SectionPos.asLong(entity.blockPosition()));
    }
    @SubscribeEvent public void move(EntityEvent.EnteringSection event) {
        enter(event.getEntity(),event.getPackedNewPos());
    }
    @SubscribeEvent public void leave(EntityLeaveLevelEvent event) {
        var entity = event.getEntity();
        if (track(entity)) {
            forget(entity);
            sources.remove(entity.getUUID());
        }
    }

    // Reject a whole overlapping section rather than query a potentially very dense cart intake.
    boolean cartNearby(AABB bounds) {
        if (carts.isEmpty()) return false;
        var low = BlockPos.containing(bounds.minX-2,bounds.minY-2,bounds.minZ-2);
        var high = BlockPos.containing(bounds.maxX+2,bounds.maxY+2,bounds.maxZ+2);
        for (int x=low.getX()>>4; x<=high.getX()>>4; x++)
            for (int y=low.getY()>>4; y<=high.getY()>>4; y++)
                for (int z=low.getZ()>>4; z<=high.getZ()>>4; z++)
                    if (carts.containsKey(SectionPos.asLong(x,y,z))) return true;
        return false;
    }

    // Charge for every examined ID, even if stale or outside the sphere. Rotate both sections and IDs.
    // The field advances pass once per traversal of all centers, avoiding synchronized starvation
    // when several centers share the same two sections and the sample budget is just one.
    int collect(AABB bounds,int limit,List<ItemEntity> output,int pass) {
        if (disabled) return 0;
        var low = BlockPos.containing(bounds.minX,bounds.minY-.25,bounds.minZ);
        var high = BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ);
        var buckets = new ArrayList<LinkedHashSet<UUID>>(12);
        for (int x=low.getX()>>4; x<=high.getX()>>4; x++)
            for (int y=low.getY()>>4; y<=high.getY()>>4; y++)
                for (int z=low.getZ()>>4; z<=high.getZ()>>4; z++) {
                    var bucket = items.get(SectionPos.asLong(x,y,z));
                    if (bucket!=null) buckets.add(bucket);
                }
        int n = buckets.size();
        if (n==0) return 0;
        int offset = Math.floorMod(pass,n), used = 0;
        for (int round=0; used<limit; round++) {
            int before = used;
            for (int i=0; i<n && used<limit; i++) {
                var bucket = buckets.get((offset+i)%n);
                if (round>=bucket.size()) continue;
                var id = bucket.getFirst();
                bucket.addLast(id);
                used++;
                if (world.getEntity(id) instanceof ItemEntity item && bounds.intersects(item.getBoundingBox()))
                    output.add(item);
            }
            if (used==before) break;
        }
        return used;
    }
}
