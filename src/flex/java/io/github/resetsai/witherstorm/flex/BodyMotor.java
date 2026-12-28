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
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Server-thread solver handles for a single volume. The owner checks and commits the whole sweep. */
final class BodyMotor implements AutoCloseable {
    private static final int MID = 4, COUNT = 9;
    private static final double HALF = (double) GridLayout.REACH / COUNT;
    private final SubLevelPhysicsSystem system;
    private final BoxPhysicsObject[] bodies = new BoxPhysicsObject[COUNT];
    private final GenericConstraintHandle[] joints = new GenericConstraintHandle[COUNT];
    private int[] weights;
    private PoseSample command, filtered;
    private Vec3 anchor;
    private double error;
    private boolean closed;

    BodyMotor(ServerLevel world, CellGrid cells, Connectivity links, PoseSample accepted) {
        system = SubLevelContainer.getContainer(world).physicsSystem();
        refresh(cells,links,accepted);
    }

    static boolean driveable(Connectivity links) {
        if (!links.driveable()) return false;
        int root = GridLayout.ROOT, reach = GridLayout.REACH;
        for (int x : new int[]{root-reach,root-1,root,root+reach-1})
            if (!links.controlled(new BlockPos(x,0,2)) && !links.controlled(new BlockPos(x,0,3))) return false;
        return true;
    }

    // Use occupied cell centres for symmetric bins. Overhangs still load the outer controls.
    private static int[] mass(CellGrid cells, Connectivity links) {
        if (!driveable(links)) return null;
        var result = new int[COUNT];
        for (var cell : cells.occupied()) if (links.rooted(cell.pos())) {
            int x = cell.pos().getX() - GridLayout.ROOT + GridLayout.REACH;
            int bin = (2*x+1)*COUNT/(4*GridLayout.REACH);
            result[Math.clamp(bin,0,COUNT-1)]++;
        }
        for (int n : result) if (n == 0) return null;
        return result;
    }

    /** Pass the same material snapshot that produced links. Disconnected volumes keep no handles. */
    boolean refresh(CellGrid cells, Connectivity links, PoseSample accepted) {
        requireOpen();
        checkFrame(accepted);
        var next = mass(cells,links);
        if (next == null) {
            reset(accepted);
            weights = null;
            return false;
        }
        if (Arrays.equals(next,weights)) return true;
        // A live edit samples the last solver step before removal, even on consecutive edits.
        PoseSample seed = bodies[MID] == null ? accepted : read();
        if (command == null || weights == null) command = filtered = accepted;
        release();
        weights = next;
        start(seed);
        return true;
    }

    /** Reject the last proposal, discard momentum and leave rebuilding until the next attempt. */
    void reset(PoseSample accepted) {
        requireOpen();
        checkFrame(accepted);
        release();
        filtered = command = accepted;
        error = 0;
    }

    private static void checkFrame(PoseSample pose) {
        if (pose.controls().size() != COUNT || pose.stretch() != 1)
            throw new IllegalArgumentException("Expected nine body frames without stretch");
    }

    private void start(PoseSample seed) {
        anchor = seed.start();
        var q = seed.controls();
        try {
            attach(MID,0,point(anchor),q.get(MID),new Quaterniond());
            for (int sign : new int[]{-1,1}) {
                var center = point(anchor);
                for (int j = 1; j <= MID; j++) {
                    int i = MID+sign*j;
                    var parent = q.get(i-sign);
                    var child = q.get(i);
                    center.add(parent.transform(offset(sign))).add(child.transform(offset(sign)));
                    attach(i,sign,center,child,new Quaterniond(parent).conjugate().mul(child));
                }
            }
        } catch (RuntimeException failure) {
            release();
            throw failure;
        }
    }

    private static Vector3d point(Vec3 p) { return new Vector3d(p.x,p.y,p.z); }
    private static Vector3d offset(int sign) { return new Vector3d(sign*HALF,0,0); }

    private void attach(int i, int sign, Vector3d center, Quaterniondc angle, Quaterniond relative) {
        var pose = new Pose3d();
        pose.position().set(center);
        pose.orientation().set(angle);
        var body = new BoxPhysicsObject(pose,new Vector3d(.85*HALF,.24,.38),weights[i]);
        system.addObject(body);
        bodies[i] = body;
        var joint = joints[i] = system.getPipeline().addConstraint(sign == 0 ? null : bodies[i-sign],body,
                new GenericConstraintConfiguration(sign == 0 ? point(anchor) : offset(sign),offset(-sign),
                        relative,new Quaterniond(),EnumSet.allOf(ConstraintJointAxis.class)));
        if (sign != 0) joint.setContactsEnabled(false);
    }

    /** One proposal per server tick. The base is the material origin. Only the measured start is the hub. */
    PoseSample advance(Vec3 nextBase, List<Quaterniondc> target) {
        requireOpen();
        if (weights == null) throw new IllegalStateException("双支承重断开");
        var goal = new PoseSample(nextBase.add(GridLayout.ROOT,.5,3),target,1);
        checkFrame(goal);
        if (Math.abs(goal.middle().w()) < 1-1e-12)
            throw new IllegalArgumentException("The centre drive is world anchored");
        if (bodies[MID] == null) start(filtered);
        // This is the response to the PREVIOUS goal. Moving the anchor before sampling would
        // conflate a legal translation with solver drift. Never publish command as measured pose.
        var measured = read();
        var next = bounded(goal);
        var q = next.controls();
        anchor = next.start();
        for (int i = 0; i < COUNT; i++) {
            int sign = Integer.compare(i,MID);
            var relative = i == MID ? new Quaterniond() : new Quaterniond(q.get(i-sign)).conjugate().mul(q.get(i));
            joints[i].setFrame1(i == MID ? point(anchor) : offset(sign),relative);
            bodies[i].wakeUp();
        }
        command = next;
        return filtered = filtered.interpolate(measured,.35);
    }

    // A resumed gesture may be far from the saved bend. Slew the whole target by a common
    // fraction, to avoid a sudden torque or a kink at one joint. Sweep checks remain mandatory.
    private PoseSample bounded(PoseSample goal) {
        double fraction = 1;
        for (int i = 0; i < COUNT; i++) {
            double dot = Math.abs(command.controls().get(i).dot(goal.controls().get(i)));
            double angle = 2*Math.acos(Math.min(1,dot));
            double limit = Math.toRadians(.05+.1*Math.abs(i-MID));
            if (angle > limit) fraction = Math.min(fraction,limit/angle);
        }
        double distance = anchor.distanceTo(goal.start());
        var base = distance > TravelPlan.SPEED ? anchor.lerp(goal.start(),TravelPlan.SPEED/distance) : goal.start();
        var q = fraction < 1 ? command.interpolate(goal,fraction).controls() : goal.controls();
        return new PoseSample(base,q,1);
    }

    private PoseSample read() {
        for (int i = 0; i < COUNT; i++) {
            if (!joints[i].isValid() || bodies[i].isRemoved()) throw new IllegalStateException("失去双支约束 "+i);
            bodies[i].updatePose();
        }
        var root = bodies[MID].getPose().transformPosition(Vec3.ZERO);
        error = root.distanceTo(anchor);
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
        return new PoseSample(root,samples,1);
    }

    int count() { return bodies[MID] == null ? 0 : COUNT; }
    double error() { return error; }
    double mass(int i) { return bodies[i].getMass(); }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Closed body drive");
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
    }

    @Override public void close() {
        closed = true;
        release();
    }
}
