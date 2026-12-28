package io.github.resetsai.witherstorm.flex;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Transient access to one stage. A stopped stage still owns any outstanding private hands. */
record StageHand(UUID id,StageSupply supply,CarryNet net,boolean live,
                 BiPredicate<Vec3,Vec3> visible,Predicate<BlockPos> clear) {
    StageHand {
        Objects.requireNonNull(id);
        Objects.requireNonNull(supply);
        Objects.requireNonNull(net);
        Objects.requireNonNull(visible);
        Objects.requireNonNull(clear);
    }
}
