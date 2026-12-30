package io.github.resetsai.witherstorm.flex;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;

/** Short anti-resuction window after a knocked-down ring block lands. */
final class RingGuard {
    static final String FALL="witherstorm_ring_fall";
    private static final Map<Key,Long> HOLD=new LinkedHashMap<>();

    private record Key(UUID stage,long pos) {}

    static void protect(UUID stage,BlockPos pos,long until) {
        if (stage==null || pos==null) return;
        HOLD.put(new Key(stage,pos.asLong()),until);
        HOLD.put(new Key(stage,pos.above().asLong()),until);
        HOLD.put(new Key(stage,pos.below().asLong()),until);
    }

    static boolean blocked(ServerLevel world,UUID stage,BlockPos pos) {
        if (world==null || stage==null || pos==null) return false;
        expire(world.getGameTime());
        Long until=HOLD.get(new Key(stage,pos.asLong()));
        return until!=null && world.getGameTime()<until;
    }

    static boolean blocked(Entity entity) {
        if (entity==null) return false;
        var tag=entity.getPersistentData();
        if (tag.hasUUID(FALL)) return true;
        if (entity instanceof FallingBlockEntity || entity instanceof ItemEntity)
            return entity.level() instanceof ServerLevel world
                    && blocked(world,stageOf(entity),entity.blockPosition());
        return false;
    }

    static UUID stageOf(Entity entity) {
        var tag=entity.getPersistentData();
        return tag.hasUUID("witherstorm_ring_stage")?tag.getUUID("witherstorm_ring_stage"):null;
    }

    static UUID fallId(Entity entity) {
        var tag=entity.getPersistentData();
        return tag.hasUUID(FALL)?tag.getUUID(FALL):null;
    }

    static void expire(long now) {
        Iterator<Map.Entry<Key,Long>> it=HOLD.entrySet().iterator();
        while (it.hasNext()) if (it.next().getValue()<=now) it.remove();
    }

    static void clear() { HOLD.clear(); }

    private RingGuard() {}
}
