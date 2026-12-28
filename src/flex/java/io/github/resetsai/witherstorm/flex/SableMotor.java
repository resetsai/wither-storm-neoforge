package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.EnumSet;
import org.joml.Quaterniondc;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Owns transient solver handles only. No Plot, player collision, inventory or block copies. */
final class SableMotor implements AutoCloseable {
    private final SubLevelPhysicsSystem system;
    private final double halfLength;
    private final BoxPhysicsObject[] bodies;
    private final GenericConstraintHandle[] joints;
    private PoseSample filtered;

    SableMotor(ServerLevel level, Vec3 base, DriveShape target, double shift, boolean arm, int n,
               Connectivity links, PoseSample reweigh) {
        if (!PoseSample.validCount(n) || !arm && n != 3 || !links.driveable())
            throw new IllegalArgumentException("Invalid control layout");
        bodies = new BoxPhysicsObject[n];
        joints = new GenericConstraintHandle[n];
        halfLength = (arm ? 44.0 : 12.0)/(2*n);
        system = SubLevelContainer.getContainer(level).physicsSystem();
        // Pre-align all pivots on restoration. Never snap a bent assembly through its straight pose.
        // A live mass edit retains the measured deflection under gravity. Recreating the
        // unloaded target shape can otherwise push a settled deck into a stationary player.
        Vector3d pivot = reweigh == null ? home(base,shift)
                : new Vector3d(reweigh.start().x,reweigh.start().y,reweigh.start().z);
        Quaterniond rotation = new Quaterniond();
        try {
            for (int i = 0; i < bodies.length; i++) {
                Quaterniond relative = target.relative(i,n);
                if (reweigh == null) rotation.mul(relative);
                else rotation.set(reweigh.controls().get(i));
                Vector3d half = rotation.transform(new Vector3d(halfLength, 0, 0));
                Pose3d pose = new Pose3d();
                pose.position().set(pivot).add(half);
                pose.orientation().set(rotation);
                var body = new BoxPhysicsObject(pose, new Vector3d(.85 * halfLength, .24, .38), links.controlMass(bodies.length,i));
                system.addObject(body);
                bodies[i] = body;
                // The first joint ties the base to the world, all others join adjacent controls.
                var joint = joints[i] = system.getPipeline().addConstraint(i == 0 ? null : bodies[i-1], body,
                        new GenericConstraintConfiguration(i == 0 ? home(base,shift) : new Vector3d(halfLength, 0, 0),
                                new Vector3d(-halfLength, 0, 0), relative, new Quaterniond(),
                                EnumSet.allOf(ConstraintJointAxis.class)));
                if (i > 0) joint.setContactsEnabled(false);
                pivot.add(half).add(half);
            }
        } catch (RuntimeException ex) {
            close();
            throw ex;
        }
    }

    int count() { return bodies.length; }

    boolean matches(Connectivity links) {
        for (int i = 0; i < bodies.length; i++) {
            if (!links.driveable() || bodies[i].getMass() != links.controlMass(bodies.length,i)) return false;
        }
        return true;
    }

    private static Vector3d home(Vec3 base, double shift) {
        return new Vector3d(base.x, base.y + .5, base.z + 3 + shift);
    }

    PoseSample advance(Vec3 base, DriveShape target, double shift, double stretch) {
        for (int i = 0; i < bodies.length; i++) {
            if (!joints[i].isValid() || bodies[i].isRemoved()) throw new IllegalStateException("失去运动控制点 " + i);
            if (i == 0) joints[i].setFrame1(home(base,shift), new Quaterniond());
            else joints[i].setFrame1(new Vector3d(halfLength, 0, 0), target.relative(i,bodies.length));
            bodies[i].wakeUp();
        }
        return measured(stretch);
    }

    // Read the solver step before disposing the old bodies. Reusing the last published pose
    // alone would discard all motor progress when the mass changes on consecutive ticks.
    PoseSample measured(double stretch) {
        var frames = new ArrayList<Quaterniondc>(bodies.length);
        var left = new Vec3(-halfLength, 0, 0);
        var right = new Vec3(halfLength, 0, 0);
        Vec3 pivot = null;
        for (var body : bodies) {
            body.updatePose();
            var pose = body.getPose();
            if (pivot != null && pivot.distanceTo(pose.transformPosition(left)) > .10)
                throw new IllegalStateException("关节轴心偏移过大");
            frames.add(pose.orientation());
            pivot = pose.transformPosition(right);
        }
        var measured = new PoseSample(bodies[0].getPose().transformPosition(left),frames,stretch);
        // Long chains momentarily ring under gravity when the constraint layout changes.
        // Filter measured transforms, never substitute target angles for the physical trajectory.
        if (bodies.length == 3) return measured;
        filtered = filtered == null ? measured : filtered.interpolate(measured,bodies.length == 9 ? .22 : .35);
        return new PoseSample(filtered.start(),filtered.controls(),stretch);
    }

    @Override public void close() {
        for (int i = joints.length - 1; i >= 0; i--)
            if (joints[i] != null && joints[i].isValid()) joints[i].remove();
        for (int i = bodies.length - 1; i >= 0; i--)
            if (bodies[i] != null && !bodies[i].isRemoved()) system.removeObject(bodies[i]);
    }

    boolean live() {
        for (var joint : joints) if (joint != null && joint.isValid()) return true;
        for (var body : bodies) if (body != null && !body.isRemoved()) return true;
        return false;
    }
}
