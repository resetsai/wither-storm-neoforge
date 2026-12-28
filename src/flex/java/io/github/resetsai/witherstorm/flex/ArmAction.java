package io.github.resetsai.witherstorm.flex;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Transient input to the existing nine-control motor. Only FlexRig can commit a swept pose. */
interface ArmAction {
    DriveShape propose(FlexRig rig, ServerLevel world, ProjectedGrid scene);
    void resolve(boolean accepted);
    /** Called after free motion and any pre-existing grip have been checked, before network publication. */
    default boolean finished(FlexRig rig, ServerLevel world) { return false; }
    default boolean recoil() { return false; }
    default String status() { return ""; }

    static Motion.Target relative(Vec3 base,Vec3 at) {
        var p = at.subtract(base).subtract(0,.5,3);
        return new Motion.Target(p.x,p.y,p.z);
    }

    static Vec3 absolute(Vec3 base,Motion.Target target) {
        return base.add(target.x(),.5+target.y(),3+target.z());
    }

    static Motion.Target measured(FlexRig rig,ProjectedGrid scene) {
        return relative(rig.base(),scene.map.project(42.5,1.125,2.125));
    }

    static DriveShape drive(Motion.Command q) {
        return new DriveShape(q.yaw(),q.pitch(),q.amplitude(),q.phase(),q.roll());
    }
}
