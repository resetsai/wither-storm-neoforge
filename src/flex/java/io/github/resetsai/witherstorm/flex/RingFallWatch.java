package io.github.resetsai.witherstorm.flex;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;

/** Records the exact place or drop that ended a tagged ring falling block. */
public final class RingFallWatch {
    record Outcome(BlockPos pos,boolean placed) {}

    private static final Map<UUID,Outcome> DONE=new ConcurrentHashMap<>();

    static Outcome outcome(UUID fall) { return fall==null?null:DONE.get(fall); }

    static void forget(UUID fall) {
        if (fall!=null) DONE.remove(fall);
    }

    /** Called after {@code FallingBlockEntity.tick}. Vanilla writes with {@code level.setBlock}. */
    public static void observe(FallingBlockEntity entity) {
        if (entity==null || entity.level().isClientSide || !entity.isRemoved()) return;
        if (entity.getRemovalReason()!=Entity.RemovalReason.DISCARDED) return;
        var id=RingGuard.fallId(entity);
        if (id==null || DONE.containsKey(id)) return;
        var pos=entity.blockPosition();
        var state=entity.getBlockState();
        boolean placed=state!=null && !state.isAir() && entity.level().getBlockState(pos).is(state.getBlock());
        DONE.put(id,new Outcome(pos.immutable(),placed));
        var stage=RingGuard.stageOf(entity);
        if (stage!=null && entity.level() instanceof net.minecraft.server.level.ServerLevel world)
            StageSupply.recordFall(world,stage,id,pos);
    }

    private RingFallWatch() {}
}
