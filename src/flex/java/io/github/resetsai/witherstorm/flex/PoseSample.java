package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.Vec3;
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

    double yaw() {
        var axis = end.transform(new Vector3d(1, 0, 0));
        return Math.toDegrees(Math.atan2(-axis.z, axis.x));
    }

    PoseSample interpolate(PoseSample other, double alpha) {
        return new PoseSample(start.lerp(other.start, alpha),
                new Quaterniond(base).slerp(other.base, alpha),
                new Quaterniond(middle).slerp(other.middle, alpha),
                new Quaterniond(end).slerp(other.end, alpha),
                stretch + (other.stretch - stretch) * alpha);
    }
}
