package io.github.resetsai.witherstorm.flex;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;

/** Continuous world-space setpoint of the Sable base. No coordinate in the workshop ever moves. */
final class TravelPlan {
    static final int RANGE = 32;
    static final double SPEED = .085;
    private static final double LEAD = .20;
    private Vec3 base, goal;

    TravelPlan(BlockPos anchor) {
        goal = base = Vec3.atLowerCornerOf(anchor);
    }

    BlockPos anchor() { return nearest(base); }
    Vec3 base() { return base; }
    Vec3 goal() { return goal; }

    private static BlockPos nearest(Vec3 p) { return BlockPos.containing(p.add(.5,.5,.5)); }

    void travel(BlockPos relative, Vec3 held) {
        Vec3 delta = Vec3.atLowerCornerOf(relative);
        if (delta.lengthSqr() > RANGE*RANGE || delta.lengthSqr() == 0)
            throw new IllegalStateException("整座结构每次平移距离须大于零且不超过 " + RANGE + " 格");
        // Retarget relative to progress, never queue distance behind an obstacle.
        if (held != null) sync(held);
        goal = base.add(delta);
    }

    void halt(Vec3 held) {
        if (held != null) sync(held);
        goal = base;
    }

    private void sync(Vec3 held) {
        // The filtered five/nine joint solver may lag its setpoint by several ticks. The old
        // drive target can be inside an obstacle even though the last accepted surface is clear.
        if (base.distanceToSqr(held) <= .30*.30) base = held;
    }

    /** Preview one bounded step. Only FlexRig can commit it, after checking the whole swept volume. */
    Vec3 preview(Vec3 measured) {
        return preview(measured,goal.subtract(base));
    }

    Vec3 preview(Vec3 measured, Vec3 distance) {
        double length = distance.length();
        if (length == 0) return base;
        Vec3 step = base.add(length <= SPEED ? distance : distance.scale(SPEED/length));
        double lead = measured.distanceToSqr(step);
        // Do not race ahead during slow physical convergence, but always allow a retreat.
        return lead <= LEAD*LEAD || lead < measured.distanceToSqr(base) ? step : base;
    }

    void accept(Vec3 next) {
        if (!(base.distanceToSqr(next) <= SPEED*SPEED+1e-8))
            throw new IllegalArgumentException("Invalid drive step");
        base = next;
    }

    String status() {
        return String.format(Locale.ROOT," · 基座 %.2f %.2f %.2f · 剩余 %.2f 格",
                base.x,base.y,base.z,goal.distanceTo(base));
    }

    void save(CompoundTag tag) {
        tag.putLong("Anchor", anchor().asLong());
        var plan = new CompoundTag();
        put(plan,"Base",base);
        put(plan,"Goal",goal);
        tag.put("Travel",plan);
    }

    void read(CompoundTag tag) {
        if (!tag.contains("Travel")) return; // Version 1, fixed anchor.
        var plan = tag.getCompound("Travel");
        var here = get(plan,"Base");
        var there = get(plan,"Goal");
        if (here.distanceToSqr(base) > .751 || !nearest(here).equals(anchor())
                || here.distanceToSqr(there) > RANGE*RANGE + 1e-5)
            throw new IllegalArgumentException("Invalid world travel coordinates");
        base = here;
        goal = there;
    }

    private static void put(CompoundTag plan, String key, Vec3 point) {
        plan.putDouble(key+"X",point.x);
        plan.putDouble(key+"Y",point.y);
        plan.putDouble(key+"Z",point.z);
    }

    private static Vec3 get(CompoundTag plan, String key) {
        for (String axis : new String[]{"X","Y","Z"})
            if (!plan.contains(key+axis,Tag.TAG_DOUBLE) || !Double.isFinite(plan.getDouble(key+axis)))
                throw new IllegalArgumentException("Missing or non-finite " + key + axis);
        return new Vec3(plan.getDouble(key+"X"),plan.getDouble(key+"Y"),plan.getDouble(key+"Z"));
    }
}
