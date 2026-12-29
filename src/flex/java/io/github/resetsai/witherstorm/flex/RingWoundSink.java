package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.Vec3;

/** Repair outlet for one ring tick. Implementations must reuse WoundFront placement. */
interface RingWoundSink {
    int readyWounds();
    Vec3 woundAnchor();
    boolean repair(BlockCargo cargo, Vec3 from);
}
