package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Owns transient solver handles only. No Plot, player collision, inventory or block copies. */
final class SableMotor implements AutoCloseable {
    private final SubLevelPhysicsSystem system;
    private final BlockPos anchor;
    private final double halfLength;
    private final BoxPhysicsObject[] bodies = new BoxPhysicsObject[3];
    private final GenericConstraintHandle[] joints = new GenericConstraintHandle[3];

    SableMotor(ServerLevel level, BlockPos anchor, double yaw, double pitch, double shift, boolean arm, Connectivity links) {
        halfLength = (arm ? 44.0 : 12.0)/6;
        this.anchor = anchor;
        system = SubLevelContainer.getContainer(level).physicsSystem();
        // Pre-align all pivots on restoration. Never snap a bent assembly through its straight pose.
        Vector3d pivot = home(shift);
        Quaterniond rotation = new Quaterniond();
        try {
            for (int i = 0; i < bodies.length; i++) {
                Quaterniond relative = i == 0 ? new Quaterniond() : halfAngle(yaw, pitch);
                rotation.mul(relative);
                Vector3d half = rotation.transform(new Vector3d(halfLength, 0, 0));
                Pose3d pose = new Pose3d();
                pose.position().set(pivot).add(half);
                pose.orientation().set(rotation);
                var body = new BoxPhysicsObject(pose, new Vector3d(.85 * halfLength, .24, .38), links.sectionMass(i));
                system.addObject(body);
                bodies[i] = body;
                // The first joint ties the base to the world, the other two join adjacent controls.
                var joint = joints[i] = system.getPipeline().addConstraint(i == 0 ? null : bodies[i-1], body,
                        new GenericConstraintConfiguration(i == 0 ? home(shift) : new Vector3d(halfLength, 0, 0),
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

    boolean matches(Connectivity links) {
        for (int i = 0; i < bodies.length; i++) {
            if (!links.joint(i) || bodies[i].getMass() != links.sectionMass(i)) return false;
        }
        return true;
    }

    private Vector3d home(double shift) {
        return new Vector3d(anchor.getX(), anchor.getY() + .5, anchor.getZ() + 3 + shift);
    }

    private static Quaterniond halfAngle(double yaw, double pitch) {
        return new Quaterniond().rotationY(Math.toRadians(yaw * .5)).rotateZ(Math.toRadians(pitch * .5));
    }

    PoseSample advance(double yaw, double pitch, double shift, double stretch) {
        for (int i = 0; i < bodies.length; i++) {
            if (!joints[i].isValid() || bodies[i].isRemoved()) throw new IllegalStateException("失去运动控制点 " + i);
            if (i == 0) joints[i].setFrame1(home(shift), new Quaterniond());
            else joints[i].setFrame1(new Vector3d(halfLength, 0, 0), halfAngle(yaw, pitch));
            bodies[i].wakeUp();
            bodies[i].updatePose();
        }
        var a = bodies[0].getPose();
        var b = bodies[1].getPose();
        var c = bodies[2].getPose();
        var left = new Vec3(-halfLength, 0, 0);
        var right = new Vec3(halfLength, 0, 0);
        if (a.transformPosition(right).distanceTo(b.transformPosition(left)) > .10
                || b.transformPosition(right).distanceTo(c.transformPosition(left)) > .10)
            throw new IllegalStateException("关节轴心偏移过大");
        return new PoseSample(a.transformPosition(left), a.orientation(), b.orientation(), c.orientation(), stretch);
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
