package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Experimental, server-thread only. One centre body, two outward chains and one accepted volume. */
final class TwinMotor implements AutoCloseable {
    private static final int MID = 4, COUNT = 9;
    private static final double HALF = (double)TwinPose.REACH/COUNT;
    private final ServerLevel world;
    private final Vec3 pivot;
    private final SubLevelPhysicsSystem system;
    private final BoxPhysicsObject[] bodies = new BoxPhysicsObject[COUNT];
    private final GenericConstraintHandle[] joints = new GenericConstraintHandle[COUNT];
    private int[] mass;
    private TwinPose.Frame accepted, command, pending;
    private TwinPose raw, blockedTarget;
    private PoseSample filtered;
    private ProjectedGrid scene;
    private String obstacle;
    private double error;
    private boolean closed;

    TwinMotor(ServerLevel world, CellGrid cells, Vec3 pivot) {
        this.world = world;
        this.pivot = pivot;
        system = SubLevelContainer.getContainer(world).physicsSystem();
        accepted = command = TwinPose.target(pivot,0,0,0,0).checked();
        scene = new ProjectedGrid(cells,accepted.map);
        String cause = SweepGuard.obstacle(world,scene,scene);
        if (cause != null) throw new IllegalStateException(cause);
        refresh(cells);
    }

    TwinPose.Frame frame() { return accepted; }
    TwinPose measured() { return raw; }
    ProjectedGrid projected() { return scene; }
    String obstacle() { return obstacle; }
    double error() { return error; }

    private static int[] mass(CellGrid cells) {
        var links = Connectivity.analyze(cells,true);
        // Existing material rules and ownership flood, but signed mass bins and both loaded ends.
        for (int x : new int[]{-32,5,6,43})
            if (!links.controlled(new BlockPos(x,0,2)) && !links.controlled(new BlockPos(x,0,3))) return null;
        var weights = new int[COUNT];
        for (var cell : cells.occupied()) if (links.rooted(cell.pos())) {
            int x = cell.pos().getX()-(TwinPose.ROOT-TwinPose.REACH);
            weights[Math.clamp(x*COUNT/(2*TwinPose.REACH),0,COUNT-1)]++;
        }
        for (int n : weights) if (n <= 0) return null;
        return weights;
    }

    private void refresh(CellGrid cells) {
        var next = mass(cells);
        if (scene.cells != cells) scene = new ProjectedGrid(cells,accepted.map);
        if (next != null && Arrays.equals(next,mass)) return;
        release();
        mass = next;
        command = accepted;
        if (mass == null) {
            obstacle = "承重断开";
            return;
        }
        // Pre-align all transient bodies to the accepted rotations. Never reset a repaired deck.
        var q = accepted.pose.chart().controls();
        try {
            attach(MID,0,new Vector3d(pivot.x,pivot.y,pivot.z),q.get(MID),new Quaterniond());
            for (int sign : new int[]{-1,1}) {
                var point = new Vector3d(pivot.x,pivot.y,pivot.z);
                for (int j = 1; j <= MID; j++) {
                    int i = MID+sign*j;
                    var parent = q.get(i-sign);
                    var child = q.get(i);
                    point.add(parent.transform(new Vector3d(sign*HALF,0,0)));
                    point.add(child.transform(new Vector3d(sign*HALF,0,0)));
                    attach(i,sign,point,child,new Quaterniond(parent).conjugate().mul(child));
                }
            }
        } catch (RuntimeException failure) {
            release();
            throw failure;
        }
    }

    private Vector3d parentPoint(int sign) {
        return sign == 0 ? new Vector3d(pivot.x,pivot.y,pivot.z) : new Vector3d(sign*HALF,0,0);
    }

    private void attach(int i, int sign, Vector3d center, Quaterniondc rotation, Quaterniond relative) {
        var pose = new Pose3d();
        pose.position().set(center);
        pose.orientation().set(rotation);
        var body = new BoxPhysicsObject(pose,new Vector3d(.85*HALF,.24,.38),mass[i]);
        system.addObject(body);
        bodies[i] = body;
        var joint = joints[i] = system.getPipeline().addConstraint(sign == 0 ? null : bodies[i-sign],body,
                new GenericConstraintConfiguration(parentPoint(sign),new Vector3d(-sign*HALF,0,0),
                        relative,new Quaterniond(),EnumSet.allOf(ConstraintJointAxis.class)));
        if (sign != 0) joint.setContactsEnabled(false);
    }

    private static TwinPose split(PoseSample sample) {
        var q = sample.controls();
        return new TwinPose(new PoseSample(sample.start(),q.subList(0,MID+1).reversed(),1),
                new PoseSample(sample.start(),q.subList(MID,COUNT),1));
    }

    private TwinPose measure(TwinPose target) {
        var q = target.chart().controls();
        for (int i = 0; i < COUNT; i++) {
            if (!joints[i].isValid() || bodies[i].isRemoved()) throw new IllegalStateException("失去双支约束 "+i);
            int sign = Integer.compare(i,MID);
            var relative = i == MID ? new Quaterniond() : new Quaterniond(q.get(i-sign)).conjugate().mul(q.get(i));
            joints[i].setFrame1(parentPoint(sign),relative);
            bodies[i].wakeUp();
            bodies[i].updatePose();
        }
        var root = bodies[MID].getPose().transformPosition(Vec3.ZERO);
        error = root.distanceTo(pivot);
        var samples = new ArrayList<Quaterniondc>(COUNT);
        for (int i = 0; i < COUNT; i++) {
            var p = bodies[i].getPose();
            samples.add(p.orientation());
            if (i == MID) continue;
            int sign = Integer.compare(i,MID);
            var here = p.transformPosition(new Vec3(-sign*HALF,0,0));
            var parent = bodies[i-sign].getPose().transformPosition(new Vec3(sign*HALF,0,0));
            error = Math.max(error,here.distanceTo(parent));
        }
        if (!(error <= .10)) throw new IllegalStateException("双支枢点误差 "+error);
        var measured = new PoseSample(root,samples,1);
        raw = split(measured);
        filtered = filtered == null ? measured : filtered.interpolate(measured,.35);
        return split(filtered);
    }

    /** One call per server tick. Replay a blocked observation without driving either goal ahead. */
    TwinPose.Frame advance(CellGrid cells, TwinPose target) {
        if (closed) throw new IllegalStateException("Closed twin drive");
        if (!pivot.equals(target.left().start()) || target.left().stretch() != 1 || target.right().stretch() != 1
                || Math.abs(target.left().base().w()) < 1-1e-12)
            throw new IllegalArgumentException("Expected a fixed world anchor and unstretched input");
        if (scene.cells != cells) refresh(cells);
        if (mass == null) return accepted;
        boolean retry = pending != null && target.equals(blockedTarget);
        if (!retry) command = command.toward(target);
        var measured = measure(command.pose);
        var next = retry ? pending : accepted.toward(measured);
        if (next == accepted) {
            obstacle = "形变预算";
            pending = null;
            return accepted;
        }
        var candidate = new ProjectedGrid(cells,next.map);
        obstacle = SweepGuard.obstacle(world,scene,candidate);
        if (obstacle != null) {
            blockedTarget = target;
            pending = next;
            return accepted;
        }
        pending = null;
        blockedTarget = null;
        scene = candidate;
        return accepted = next;
    }

    boolean live() {
        for (var joint : joints) if (joint != null && joint.isValid()) return true;
        for (var body : bodies) if (body != null && !body.isRemoved()) return true;
        return false;
    }

    private void release() {
        for (var joint : joints) if (joint != null && joint.isValid()) joint.remove();
        for (var body : bodies) if (body != null && !body.isRemoved()) system.removeObject(body);
        if (live()) throw new IllegalStateException("双支物理句柄未释放");
        Arrays.fill(joints,null);
        Arrays.fill(bodies,null);
        mass = null;
        raw = blockedTarget = null;
        filtered = null;
        pending = null;
    }

    @Override public void close() {
        closed = true;
        release();
    }
}
