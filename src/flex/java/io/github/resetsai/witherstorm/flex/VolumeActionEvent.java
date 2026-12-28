package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/** Optional protection hook. Fired before a mutation, with addresses in BOTH worlds. */
public final class VolumeActionEvent extends Event implements ICancellableEvent {
    public enum Operation { USE, PLACE, BREAK, OPEN, KEEP_OPEN, ABSORB, INTERCEPT }
    public final Operation operation;
    public final UUID structure;
    public final ServerPlayer player;
    public final ServerLevel storage;
    public final BlockPos address;
    public final Vec3 projectedCenter;

    VolumeActionEvent(Operation operation, UUID structure, ServerPlayer player, ServerLevel storage,
                      BlockPos address, Vec3 projectedCenter) {
        this.operation = operation;
        this.structure = structure;
        this.player = player;
        this.storage = storage;
        this.address = address.immutable();
        this.projectedCenter = projectedCenter;
    }
}
