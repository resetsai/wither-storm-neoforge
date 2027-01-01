package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * C1 cubic Hermite repair trajectory and piecewise-C1 glass-deflect bounce (C0 seam at
 * {@link #DEFLECT_SPLIT} on the 0.5-block pose-normal standoff plane, ADR 0003) with a
 * 16*u^2*(1-u)^2 arch envelope. Pure world-space math; core eval/evalTangent/archAxis are zero-allocation.
 */
final class RepairArc {
    static final double DEFLECT_SPLIT = 0.55;
    static final double STANDOFF = WoundFront.GLASS_DEFLECT_STANDOFF;

    private RepairArc() {}

    /** Unit arch normal perpendicular to chord (dx, dy, dz), biased upward for torso clearance. */
    static void archAxis(double dx, double dy, double dz, Vector3d out) {
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (!(lenSq >= 1e-12) || !Double.isFinite(lenSq)) {
            out.set(0.0, 1.0, 0.0);
            return;
        }
        // side = chord x up(0,1,0) = (-dz, 0, dx); fallback to (1,0,0) when nearly vertical.
        double sx = -dz;
        double sy = 0.0;
        double sz = dx;
        if (sx * sx + sz * sz < 1e-10) {
            // chord x (1,0,0) = (0, dz, -dy)
            sx = 0.0;
            sy = dz;
            sz = -dy;
        }
        // arch = side x chord (lies in the vertical plane containing chord, pointing upward)
        double ax = sy * dz - sz * dy;
        double ay = sz * dx - sx * dz;
        double az = sx * dy - sy * dx;
        double aLen = Math.sqrt(ax * ax + ay * ay + az * az);
        if (!(aLen >= 1e-12) || !Double.isFinite(aLen)) {
            out.set(0.0, 1.0, 0.0);
            return;
        }
        if (ay < 0.0) {
            ax = -ax;
            ay = -ay;
            az = -az;
        }
        out.set(ax / aLen, ay / aLen, az / aLen);
    }

    /** Computes the 0.5-block standoff point outside a glass-lined target along unit pose normal. */
    static void standoffPoint(double tx, double ty, double tz, double nx, double ny, double nz, Vector3d out) {
        if (!Double.isFinite(tx) || !Double.isFinite(ty) || !Double.isFinite(tz)) {
            out.set(0.0, STANDOFF, 0.0);
            return;
        }
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (!(nLen >= 1e-12) || !Double.isFinite(nLen)) {
            out.set(tx, ty + STANDOFF, tz);
            return;
        }
        double scale = STANDOFF / nLen;
        out.set(tx + nx * scale, ty + ny * scale, tz + nz * scale);
    }

    static Vec3 standoffPoint(BlockPos target, Direction face) {
        var out = new Vector3d();
        standoffPoint(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5,
                face.getStepX(), face.getStepY(), face.getStepZ(), out);
        return new Vec3(out.x, out.y, out.z);
    }

    /**
     * Evaluates C1 cubic Hermite + 16*u^2*(1-u)^2 * archHeight * archAxis.
     * Endpoint positions equal p0/p1 and endpoint derivatives equal m0/m1 exactly.
     */
    static void eval(
            double p0x, double p0y, double p0z,
            double m0x, double m0y, double m0z,
            double p1x, double p1y, double p1z,
            double m1x, double m1y, double m1z,
            double ax, double ay, double az,
            double archHeight, double u, Vector3d out) {
        double t = Double.isFinite(u) ? Math.clamp(u, 0.0, 1.0) : 0.0;
        double h = Double.isFinite(archHeight) ? archHeight : 0.0;
        double t2 = t * t;
        double t3 = t2 * t;
        double om = 1.0 - t;
        double h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
        double h10 = t3 - 2.0 * t2 + t;
        double h01 = -2.0 * t3 + 3.0 * t2;
        double h11 = t3 - t2;
        double arch = 16.0 * t2 * om * om * h;
        out.set(
                h00 * p0x + h10 * m0x + h01 * p1x + h11 * m1x + arch * ax,
                h00 * p0y + h10 * m0y + h01 * p1y + h11 * m1y + arch * ay,
                h00 * p0z + h10 * m0z + h01 * p1z + h11 * m1z + arch * az);
    }

    /** Exact first derivative dP/du of {@link #eval}. */
    static void evalTangent(
            double p0x, double p0y, double p0z,
            double m0x, double m0y, double m0z,
            double p1x, double p1y, double p1z,
            double m1x, double m1y, double m1z,
            double ax, double ay, double az,
            double archHeight, double u, Vector3d out) {
        double t = Double.isFinite(u) ? Math.clamp(u, 0.0, 1.0) : 0.0;
        double h = Double.isFinite(archHeight) ? archHeight : 0.0;
        double t2 = t * t;
        double d00 = 6.0 * t2 - 6.0 * t;
        double d10 = 3.0 * t2 - 4.0 * t + 1.0;
        double d01 = -6.0 * t2 + 6.0 * t;
        double d11 = 3.0 * t2 - 2.0 * t;
        double dArch = 32.0 * t * (1.0 - t) * (1.0 - 2.0 * t) * h;
        out.set(
                d00 * p0x + d10 * m0x + d01 * p1x + d11 * m1x + dArch * ax,
                d00 * p0y + d10 * m0y + d01 * p1y + d11 * m1y + dArch * ay,
                d00 * p0z + d10 * m0z + d01 * p1z + d11 * m1z + dArch * az);
    }

    /**
     * Evaluates a repair or glass-deflect arc from orbital launch state to target cell.
     * In {@link FlowPath.Target#MODE_DEFLECT}, approaches {@code pStop = target + 0.5*n} during
     * {@code u <= DEFLECT_SPLIT} and rebounds smoothly back toward {@code pReentry} afterwards.
     */
    static Vec3 sample(
            Vec3 launchPos, Vec3 launchTangent,
            Vec3 targetCenter, Vec3 faceNormal,
            Vec3 reentryPos, boolean deflect, double u) {
        if (launchPos == null || targetCenter == null || faceNormal == null || launchTangent == null
                || (deflect && reentryPos == null)
                || !FlowPath.valid(launchPos) || !FlowPath.valid(targetCenter)) {
            return launchPos != null && FlowPath.valid(launchPos) ? launchPos : Vec3.ZERO;
        }
        double t = Double.isFinite(u) ? Math.clamp(u, 0.0, 1.0) : 0.0;
        var axis = new Vector3d();
        var out = new Vector3d();
        if (!deflect) {
            double dx = targetCenter.x - launchPos.x;
            double dy = targetCenter.y - launchPos.y;
            double dz = targetCenter.z - launchPos.z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double archHeight = Math.clamp(dist * 0.16, 1.5, 42.0);
            archAxis(dx, dy, dz, axis);
            double approach = Math.clamp(dist * 0.35, 2.0, 36.0);
            eval(launchPos.x, launchPos.y, launchPos.z,
                    launchTangent.x, launchTangent.y, launchTangent.z,
                    targetCenter.x, targetCenter.y, targetCenter.z,
                    -faceNormal.x * approach, -faceNormal.y * approach, -faceNormal.z * approach,
                    axis.x, axis.y, axis.z, archHeight, t, out);
            return new Vec3(out.x, out.y, out.z);
        }
        var stop = new Vector3d();
        standoffPoint(targetCenter.x, targetCenter.y, targetCenter.z,
                faceNormal.x, faceNormal.y, faceNormal.z, stop);
        double nLen = Math.sqrt(faceNormal.x * faceNormal.x + faceNormal.y * faceNormal.y + faceNormal.z * faceNormal.z);
        double nx = nLen > 1e-12 ? faceNormal.x / nLen : 0.0;
        double ny = nLen > 1e-12 ? faceNormal.y / nLen : 1.0;
        double nz = nLen > 1e-12 ? faceNormal.z / nLen : 0.0;
        if (t <= DEFLECT_SPLIT) {
            double s = t / DEFLECT_SPLIT;
            double dx = stop.x - launchPos.x;
            double dy = stop.y - launchPos.y;
            double dz = stop.z - launchPos.z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double archHeight = Math.clamp(dist * 0.14, 1.0, 32.0);
            archAxis(dx, dy, dz, axis);
            double approach = Math.clamp(dist * 0.30, 1.5, 28.0);
            eval(launchPos.x, launchPos.y, launchPos.z,
                    launchTangent.x * DEFLECT_SPLIT, launchTangent.y * DEFLECT_SPLIT, launchTangent.z * DEFLECT_SPLIT,
                    stop.x, stop.y, stop.z,
                    -nx * approach, -ny * approach, -nz * approach,
                    axis.x, axis.y, axis.z, archHeight, s, out);
            return new Vec3(out.x, out.y, out.z);
        }
        double s = (t - DEFLECT_SPLIT) / (1.0 - DEFLECT_SPLIT);
        double dx = reentryPos.x - stop.x;
        double dy = reentryPos.y - stop.y;
        double dz = reentryPos.z - stop.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double archHeight = Math.clamp(dist * 0.12, 0.8, 24.0);
        archAxis(dx, dy, dz, axis);
        double bounce = Math.clamp(dist * 0.40, 2.5, 30.0);
        eval(stop.x, stop.y, stop.z,
                nx * bounce, ny * bounce, nz * bounce,
                reentryPos.x, reentryPos.y, reentryPos.z,
                launchTangent.x * 0.35, launchTangent.y * 0.35, launchTangent.z * 0.35,
                axis.x, axis.y, axis.z, archHeight, s, out);
        return new Vec3(out.x, out.y, out.z);
    }
}
