package io.github.resetsai.witherstorm.flex;

/** Dynamic ring capacity controller preserving overcap-shred headroom below FlowPacket.LIMIT. */
final class RingCapacity {
    static final int SHRED_HEADROOM = 128;
    static final int MAX_CAPACITY = FlowPacket.LIMIT - SHRED_HEADROOM;
    static final int MIN_CAPACITY = 1;
    private static final double REFERENCE_RADIUS = 3000.0;

    private RingCapacity() {}

    static int clamp(int capacity) {
        return Math.clamp(capacity, MIN_CAPACITY, MAX_CAPACITY);
    }

    /**
     * Compute target ring capacity from storm scale divisor and orbital radius.
     * Monotonically increases with radius (smaller divisor => larger capacity),
     * always staying within [MIN_CAPACITY, MAX_CAPACITY] so SHRED_HEADROOM slots
     * remain available below FlowPacket.LIMIT for in-flight OVERCAP_SHRED units.
     */
    static int target(int divisor, double radius) {
        if (divisor <= 0 || !FlowPath.valid(radius)) return MIN_CAPACITY;
        double effectiveRadius = Math.min(radius, REFERENCE_RADIUS / divisor);
        if (!Double.isFinite(effectiveRadius) || effectiveRadius <= 0.0) return MIN_CAPACITY;
        double ratio = Math.clamp(effectiveRadius / REFERENCE_RADIUS, 0.0, 1.0);
        int scaled = (int) Math.round(MAX_CAPACITY * Math.sqrt(ratio));
        return clamp(scaled);
    }

    /**
     * Synchronize StageSupply's ringCapacity only when the target changes,
     * avoiding redundant fsync commits on steady-state ticks.
     */
    static boolean sync(StageSupply supply, int divisor, double radius) {
        if (supply == null || supply.isFailed() || supply.isBusy() || supply.isNoSave()) return false;
        int desired = target(divisor, radius);
        if (supply.ringCapacity() == desired) return false;
        supply.setRingCapacity(desired);
        return true;
    }
}
