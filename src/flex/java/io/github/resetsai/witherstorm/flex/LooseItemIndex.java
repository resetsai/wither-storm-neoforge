package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.vehicle.MinecartHopper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Server-thread ID index. No item stacks, entity references, tickets, world scans or saved state. */
@EventBusSubscriber(modid="witherstorm")
public final class LooseItemIndex {
    private static final int CAP = 32768;
    private static final IdentityHashMap<ServerLevel,LooseItemIndex> LEVELS = new IdentityHashMap<>();
    private final HashMap<UUID,Entry> entries = new HashMap<>();
    private final HashMap<Long,LinkedHashSet<Entry>> drops = new HashMap<>();
    private final HashMap<Long,Integer> carts = new HashMap<>();
    private final HashMap<UUID,Entry> lines = new HashMap<>();
    private boolean full;

    private LooseItemIndex() {}

    static final class Entry {
        final UUID id;
        final int number;
        private final boolean cart;
        private long section;
        private int hooks;
        private Object driver;
        private long lastForce = Long.MIN_VALUE, cooldown = -1;

        private Entry(Entity entity) {
            id = entity.getUUID();
            number = entity.getId();
            cart = entity instanceof MinecartHopper;
        }

        boolean free(Object owner,long now) {
            return hooks==0 && now>=cooldown && (driver==null || driver==owner || now-lastForce>1);
        }

        boolean driven(Object owner) { return driver==owner; }

        private boolean protectedPickup(long now) {
            return lastForce!=Long.MIN_VALUE && (hooks>0 || now<cooldown || now-lastForce<=40);
        }

        void drive(Object owner,long now) {
            driver = owner;
            lastForce = now;
        }

        void release(Object owner,long now) {
            if (driven(owner)) rest(now);
        }

        private void rest(long now) {
            driver = null;
            cooldown = Math.max(cooldown,now+40);
        }
    }

    static LooseItemIndex get(ServerLevel world) {
        return world.dimension()==Level.OVERWORLD ? LEVELS.get(world) : null;
    }

    boolean available() { return !full; }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel world) LEVELS.remove(world);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        var entity = event.getEntity();
        enter(entity,SectionPos.asLong(entity.blockPosition()));
    }

    @SubscribeEvent public static void move(EntityEvent.EnteringSection event) {
        enter(event.getEntity(),event.getPackedNewPos());
    }

    private static void enter(Entity entity,long section) {
        if (entity.getClass()!=ItemEntity.class && !(entity instanceof MinecartHopper)) return;
        if (!(entity.level() instanceof ServerLevel world) || world.dimension()!=Level.OVERWORLD
                || !world.getServer().isSameThread()) return;
        var index = LEVELS.computeIfAbsent(world,k -> new LooseItemIndex());
        if (index.full) return;
        var entry = index.entries.get(entity.getUUID());
        if (entry!=null) {
            if (entry.number!=entity.getId() || entry.section==section) return;
            index.unlink(entry);
        } else {
            if (index.entries.size()>=CAP) {
                // Extra drops remain vanilla. A missing cart would make already indexed steering unsafe.
                if (entity instanceof MinecartHopper) index.full = true;
                return;
            }
            entry = new Entry(entity);
            index.entries.put(entry.id,entry);
        }
        entry.section = section;
        if (entry.cart) index.carts.merge(section,1,Integer::sum);
        else index.drops.computeIfAbsent(section,k -> new LinkedHashSet<>()).add(entry);
    }

    private void unlink(Entry entry) {
        if (entry.cart) carts.computeIfPresent(entry.section,(k,n) -> n==1 ? null : n-1);
        else {
            var bucket = drops.get(entry.section);
            bucket.remove(entry);
            if (bucket.isEmpty()) drops.remove(entry.section);
        }
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        var entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel world) || !world.getServer().isSameThread()) return;
        var index = get(world);
        if (index==null) return;
        if (entity instanceof FishingHook) {
            var item = index.lines.remove(entity.getUUID());
            if (item!=null) {
                item.hooks--;
                item.rest(world.getGameTime()); // Keep the actual vanilla retrieval impulse.
            }
            return;
        }
        var entry = index.entries.get(entity.getUUID());
        if (entry!=null && entry.number==entity.getId()) {
            index.unlink(entry);
            index.entries.remove(entry.id);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void hook(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof FishingHook rod)
                || !(rod.level() instanceof ServerLevel world) || !world.getServer().isSameThread()
                || !rod.isAddedToLevel() || !(event.getRayTraceResult() instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof ItemEntity item)) return;
        var index = get(world);
        if (index==null) return;
        var entry = index.entries.get(item.getUUID());
        if (entry==null || entry.number!=item.getId()) return;
        if (index.lines.size()>=CAP) {
            index.full = true;
            return;
        }
        if (index.lines.putIfAbsent(rod.getUUID(),entry)==null) {
            entry.hooks++;
            entry.rest(world.getGameTime());
        }
    }

    // Inventory.add in creative deletes any remainder after filling the available slots.
    // Veto only that lossy pickup, and let vanilla handle the complete stack when it fits.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void pickup(ItemEntityPickupEvent.Pre event) {
        var item = event.getItemEntity();
        if (!(item.level() instanceof ServerLevel world) || !world.getServer().isSameThread()
                || !event.getPlayer().hasInfiniteMaterials() || event.canPickup().isFalse()) return;
        var index = get(world);
        if (index==null) return;
        var entry = index.entries.get(item.getUUID());
        if (entry!=null && entry.number==item.getId() && entry.protectedPickup(world.getGameTime())
                && !fits(event.getPlayer().getInventory(),item.getItem())) event.setCanPickup(TriState.FALSE);
    }

    private static boolean fits(Inventory inv,ItemStack stack) {
        if (stack.isDamaged()) return inv.getFreeSlot()>=0;
        int need = stack.getCount();
        for (int i=0;i<=inv.items.size() && need>0;i++) {
            boolean offhand = i==inv.items.size();
            var present = offhand ? inv.getItem(40) : inv.items.get(i);
            if (!offhand && present.isEmpty()) need -= inv.getMaxStackSize(stack);
            else if (!present.isEmpty() && present.isStackable() && ItemStack.isSameItemSameComponents(present,stack))
                need -= Math.max(0,inv.getMaxStackSize(present)-present.getCount());
        }
        return need<=0;
    }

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

    // Every examined ID costs a sample, even stale or outside the sphere. Rotate both sections and IDs.
    void collect(AABB box,int limit,List<Entry> output,int pass) {
        var low = BlockPos.containing(box.minX,box.minY-.25,box.minZ);
        var high = BlockPos.containing(box.maxX,box.maxY,box.maxZ);
        var buckets = new ArrayList<LinkedHashSet<Entry>>(8);
        for (int x=low.getX()>>4; x<=high.getX()>>4; x++)
            for (int y=low.getY()>>4; y<=high.getY()>>4; y++)
                for (int z=low.getZ()>>4; z<=high.getZ()>>4; z++) {
                    var bucket = drops.get(SectionPos.asLong(x,y,z));
                    if (bucket!=null) buckets.add(bucket);
                }
        int n = buckets.size();
        if (n==0) return;
        int start = Math.floorMod(pass,n);
        for (int round=0; output.size()<limit; round++) {
            int before = output.size();
            for (int i=0; i<n && output.size()<limit; i++) {
                var bucket = buckets.get((start+i)%n);
                if (round>=bucket.size()) continue;
                var entry = bucket.getFirst();
                bucket.addLast(entry);
                output.add(entry);
            }
            if (output.size()==before) break;
        }
    }
}
