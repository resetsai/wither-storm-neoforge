package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.Vec3;
import net.minecraft.nbt.CompoundTag;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** A snapshot of the three measured control frames. Never retain a live Sable pose. */
record PoseSample(Vec3 start, Quaterniondc base, Quaterniondc middle, Quaterniondc end, double stretch) {
    PoseSample {
        base = new Quaterniond(base).normalize();
        middle = new Quaterniond(middle).normalize();
        end = new Quaterniond(end).normalize();
        if (!Double.isFinite(start.lengthSqr()) || !base.isFinite() || !middle.isFinite()
                || !end.isFinite() || !Double.isFinite(stretch) || stretch <= 0)
            throw new IllegalArgumentException("Invalid control pose");
    }

    boolean straight() {
        // Absolute dot identifies equivalent q and -q. Allow half a degree of solver deflection.
        return Math.abs(base.dot(middle)) > .99999048 && Math.abs(base.dot(end)) > .99999048;
    }

    double yaw() {
        var axis = end.transform(new Vector3d(1, 0, 0));
        return Math.toDegrees(Math.atan2(-axis.z, axis.x));
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putDouble("X",start.x);
        tag.putDouble("Y",start.y);
        tag.putDouble("Z",start.z);
        put(tag,"A",base);
        put(tag,"B",middle);
        put(tag,"C",end);
        tag.putDouble("Scale",stretch);
        return tag;
    }

    static PoseSample read(CompoundTag tag) {
        return new PoseSample(new Vec3(tag.getDouble("X"),tag.getDouble("Y"),tag.getDouble("Z")),
                get(tag,"A"),get(tag,"B"),get(tag,"C"),tag.getDouble("Scale"));
    }

    private static void put(CompoundTag tag, String prefix, Quaterniondc q) {
        tag.putDouble(prefix+"x",q.x());
        tag.putDouble(prefix+"y",q.y());
        tag.putDouble(prefix+"z",q.z());
        tag.putDouble(prefix+"w",q.w());
    }

    private static Quaterniondc get(CompoundTag tag, String prefix) {
        return new Quaterniond(tag.getDouble(prefix+"x"),tag.getDouble(prefix+"y"),
                tag.getDouble(prefix+"z"),tag.getDouble(prefix+"w"));
    }

    PoseSample interpolate(PoseSample other, double alpha) {
        return new PoseSample(start.lerp(other.start, alpha),
                new Quaterniond(base).slerp(other.base, alpha),
                new Quaterniond(middle).slerp(other.middle, alpha),
                new Quaterniond(end).slerp(other.end, alpha),
                stretch + (other.stretch - stretch) * alpha);
    }
}
