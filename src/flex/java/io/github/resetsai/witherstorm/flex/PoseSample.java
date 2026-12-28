package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import net.minecraft.nbt.CompoundTag;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Standalone orientations of an adaptively subdivided Sable chain, in root-to-tip order. */
record PoseSample(Vec3 start, List<Quaterniondc> controls, double stretch) {
    PoseSample {
        if (!Double.isFinite(start.lengthSqr()) || !validCount(controls.size())
                || !Double.isFinite(stretch) || stretch <= 0)
            throw new IllegalArgumentException("Invalid control pose");
        var copy = new ArrayList<Quaterniondc>(controls.size());
        for (var input : controls) {
            var q = new Quaterniond(input).normalize();
            if (!q.isFinite()) throw new IllegalArgumentException("Invalid control frame");
            copy.add(q);
        }
        controls = List.copyOf(copy);
    }

    PoseSample(Vec3 start, Quaterniondc base, Quaterniondc middle, Quaterniondc end, double stretch) {
        this(start,List.of(base,middle,end),stretch);
    }

    static boolean validCount(int n) { return n == 3 || n == 5 || n == 9; }
    Quaterniondc base() { return controls.getFirst(); }
    Quaterniondc middle() { return controls.get(controls.size()/2); }
    Quaterniondc end() { return controls.getLast(); }

    // The small padding outside [0,1] continues the nearest arc for growth and model overhang.
    Quaterniond sample(double u) {
        int last = controls.size()-1;
        double index = u*last;
        int i = Math.clamp((int)Math.floor(index),0,last-1);
        return new Quaterniond(controls.get(i)).slerp(controls.get(i+1),index-i);
    }

    boolean straight() {
        for (var q : controls) if (Math.abs(base().dot(q)) <= .99999048) return false;
        return true;
    }

    double yaw() {
        var axis = end().transform(new Vector3d(1, 0, 0));
        return Math.toDegrees(Math.atan2(-axis.z, axis.x));
    }

    /** Local X roll of the measured tip in the root frame (Y-Z-X, |pitch| < 90 degrees). */
    double twist() {
        var relative = new Quaterniond(base()).conjugate().mul(end());
        double up = relative.transform(new Vector3d(0,1,0)).y;
        double side = relative.transform(new Vector3d(0,0,1)).y;
        return Math.toDegrees(Math.atan2(-side,up));
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putDouble("X",start.x);
        tag.putDouble("Y",start.y);
        tag.putDouble("Z",start.z);
        tag.putInt("Frames",controls.size());
        for (int i = 0; i < controls.size(); i++) put(tag,"K"+i,controls.get(i));
        tag.putDouble("Scale",stretch);
        return tag;
    }

    static PoseSample read(CompoundTag tag) {
        var start = new Vec3(tag.getDouble("X"),tag.getDouble("Y"),tag.getDouble("Z"));
        if (!tag.contains("Frames")) // Early three-frame save
            return new PoseSample(start,get(tag,"A"),get(tag,"B"),get(tag,"C"),tag.getDouble("Scale"));
        int n = tag.getInt("Frames");
        if (!validCount(n)) throw new IllegalArgumentException("Invalid stored control count");
        var frames = new ArrayList<Quaterniondc>(n);
        for (int i = 0; i < n; i++) frames.add(get(tag,"K"+i));
        return new PoseSample(start,frames,tag.getDouble("Scale"));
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
        int n = Math.max(controls.size(),other.controls.size());
        var frames = new ArrayList<Quaterniondc>(n);
        for (int i = 0; i < n; i++) {
            double u = (double)i/(n-1);
            frames.add(sample(u).slerp(other.sample(u),alpha));
        }
        return new PoseSample(start.lerp(other.start,alpha), frames, stretch + (other.stretch-stretch)*alpha);
    }
}
