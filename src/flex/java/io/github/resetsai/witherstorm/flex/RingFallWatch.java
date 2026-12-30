package io.github.resetsai.witherstorm.flex;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Records the actual place outcome of a tagged ring falling block. */
@EventBusSubscriber(modid="witherstorm")
final class RingFallWatch {
    private static final Map<UUID,BlockPos> PLACED=new ConcurrentHashMap<>();
    private static final Map<UUID,BlockState> SEEN=new ConcurrentHashMap<>();
    private static final Map<UUID,BlockPos> AT=new ConcurrentHashMap<>();

    static void track(UUID fall,BlockPos pos,BlockState state) {
        if (fall==null || pos==null) return;
        AT.put(fall,pos.immutable());
        SEEN.put(fall,state);
    }

    static BlockPos placed(UUID fall) { return fall==null?null:PLACED.get(fall); }
    static BlockState seen(UUID fall) { return fall==null?null:SEEN.get(fall); }

    static void forget(UUID fall) {
        if (fall==null) return;
        PLACED.remove(fall);
        SEEN.remove(fall);
        AT.remove(fall);
    }

    @SubscribeEvent
    public static void place(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof FallingBlockEntity falling)) return;
        var id=RingGuard.fallId(falling);
        if (id==null) return;
        PLACED.put(id,event.getPos().immutable());
    }

    private RingFallWatch() {}
}
