package io.github.resetsai.witherstorm.flex;

/** One accepted ring frame. Unattended frames keep orbiting and never repair. */
record RingControl(boolean attended, boolean beamBusy, RingWoundSink sink) {
    static final RingControl IDLE = new RingControl(false, false, null);
}
