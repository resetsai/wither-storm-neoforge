package io.github.resetsai.witherstorm.flex;

/** Accepted degrees in the hub frame. Both jaw openings are positive. */
record BodyAngles(double yaw,double pitch,double roll,double upper,double lower) {
    static final BodyAngles REST = new BodyAngles(0,0,0,0,0);

    BodyAngles {
        if (!(Math.abs(yaw)<=17 && Math.abs(pitch)<=12 && Math.abs(roll)<=6
                && upper>=0 && upper<=12 && lower>=0 && lower<=27))
            throw new IllegalArgumentException("Invalid body angles");
    }

    static BodyAngles of(HeadMotion.Pose p) {
        return new BodyAngles(p.yaw(),p.pitch(),p.roll(),p.upper(),p.lower());
    }
}
