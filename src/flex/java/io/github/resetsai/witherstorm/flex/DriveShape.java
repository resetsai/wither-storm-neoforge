package io.github.resetsai.witherstorm.flex;

import org.joml.Quaterniond;

/** Target tangents for the physical chain. Measured orientations drive the surface. */
record DriveShape(double yaw, double pitch, double amplitude, double phase, double twist) {
    // Includes margin for an upright player on the two-wide corridor, including the growth reserve.
    static final int MAX_TWIST = 36, TWIST_YAW = 32, TWIST_PITCH = 12;

    DriveShape(double yaw, double pitch, double amplitude, double phase) {
        this(yaw,pitch,amplitude,phase,0);
    }

    int resolution(boolean arm, boolean gripping, int previous) {
        if (!arm) return 3;
        // The extra controls resolve curvature and both sides of the contact at the tip.
        // Hysteresis avoids repeatedly allocating the solver at the transition.
        double turn = Math.hypot(yaw,pitch);
        if (gripping || amplitude > 0 || turn >= (previous == 9 ? 70 : 82)) return 9;
        if (twist != 0 || turn >= (previous >= 5 ? 24 : 32)) return 5;
        return 3;
    }

    private Quaterniond orientation(double u) {
        // A travelling change in yaw. Both the root and tip keep a stable reference heading.
        double ripple = amplitude*(Math.sin(2*Math.PI*u-phase)+Math.sin(phase));
        var frame = new Quaterniond().rotationY(Math.toRadians(yaw*u+ripple)).rotateZ(Math.toRadians(pitch*u));
        // Right multiplication rotates each cross-section around its own tangent. Root stays fixed.
        return twist == 0 ? frame : frame.rotateX(Math.toRadians(twist*u));
    }

    Quaterniond relative(int i,int n) {
        if (i == 0) return new Quaterniond();
        return orientation((double)(i-1)/(n-1)).conjugate().mul(orientation((double)i/(n-1)));
    }
}
