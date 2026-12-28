package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Original model pivot in pixels. The unrotated vanilla chest faces local +Z. */
record LidHinge(BlockPos owner, Direction facing, float modelY, float modelZ) {
    record Rotation(int dx, int dz, double pivotY, double pivotDepth, double sin, double cos) {
        Vec3 apply(Vec3 point) {
            double depth = point.x * dx + point.z * dz - pivotDepth;
            double height = point.y - pivotY;
            double shift = depth * (cos - 1) - height * sin;
            return point.add(dx * shift, depth * sin + height * (cos - 1), dz * shift);
        }
    }

    Rotation turn(LidPacket.Step step, double partial) {
        int dx = facing.getStepX(), dz = facing.getStepZ();
        double depth = (owner.getX() + .5) * dx + (owner.getZ() + .5) * dz + modelZ / 16.0 - .5;
        double angle = step.radians(partial);
        return new Rotation(dx, dz, owner.getY() + modelY / 16.0, depth, Math.sin(angle), Math.cos(angle));
    }
}
