package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Two outward samples, one material chart. All rotations describe the increasing local X axis. */
record TwinPose(PoseSample left, PoseSample right) {
    static final int ROOT = 6, REACH = 38;
    static final BlockPos MIN = new BlockPos(-36,-2,0), MAX = new BlockPos(47,8,5);

    TwinPose {
        if (left.controls().size() != 5 || right.controls().size() != 5
                || !left.start().equals(right.start()) || Math.abs(left.base().dot(right.base())) < 1-1e-14
                || left.stretch() < 1 || left.stretch() > 1.12 || right.stretch() < 1 || right.stretch() > 1.12)
            throw new IllegalArgumentException("Expected two five-frame samples sharing an anchor");
    }

    /** Preview driver only. A physical driver supplies the two measured samples directly. */
    static TwinPose target(Vec3 pivot, double leftYaw, double leftPitch, double rightYaw, double rightPitch) {
        return new TwinPose(side(pivot,-leftYaw,-leftPitch),side(pivot,rightYaw,rightPitch));
    }

    private static PoseSample side(Vec3 pivot, double yaw, double pitch) {
        if (!(Math.abs(yaw) <= 32 && Math.abs(pitch) <= 12))
            throw new IllegalArgumentException("Twin preview target outside test range");
        var shape = new DriveShape(yaw,pitch,0,0);
        var frames = new ArrayList<Quaterniondc>(5);
        var q = new Quaterniond();
        for (int i = 0; i < 5; i++) frames.add(new Quaterniond(q.mul(shape.relative(i,5))));
        return new PoseSample(pivot,frames,1);
    }

    /** The shared centre occurs exactly once, with increasing X on both sides. */
    PoseSample chart() {
        var frames = new ArrayList<Quaterniondc>(9);
        for (int i = 4; i > 0; i--) frames.add(left.controls().get(i));
        frames.addAll(right.controls());
        return new PoseSample(right.start(),frames,right.stretch());
    }

    private Lattice build() {
        return new Lattice(chart(),2*REACH,.5,3,MIN,MAX,ROOT-REACH,ROOT,left.stretch());
    }

    Frame checked() { return new Frame(this,Lattice.accept(null,build())); }

    /** This only certifies geometry. The caller must sweep the whole projected volume before commit. */
    static final class Frame {
        final TwinPose pose;
        final Lattice map;

        private Frame(TwinPose pose, Lattice map) {
            this.pose = pose;
            this.map = map;
        }

        Frame toward(TwinPose target) {
            if (target == pose) return this;
            var next = target;
            var grid = next.build();
            if (!grid.safe()) return this;
            for (int i = 0; i < 10 && !map.withinStep(grid,.22); i++) {
                next = new TwinPose(pose.left.interpolate(next.left,.5),pose.right.interpolate(next.right,.5));
                grid = next.build();
            }
            return map.withinStep(grid,.22) && map.safeTo(grid) ? new Frame(next,grid) : this;
        }
    }
}
