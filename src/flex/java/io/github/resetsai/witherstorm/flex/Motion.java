package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;

/**
 * One reach on the existing +X arm. All times are accepted server ticks.
 * Only emits drive setpoints. It never writes poses, items, or player state.
 */
final class Motion {
    enum Stage { DELAY, WATCH, LOAD, REACH, BRAKE, CONTACT, CURL, HOLD, RECOIL, RETURN, SETTLE, DONE }

    /** Accepted ticks for warning, shoulder-to-wrist travel and a stationary contact opportunity. */
    record Cadence(int watch,int windup,int lag,int contact) {
        static final Cadence REACH=new Cadence(14,36,12,24);
        Cadence {
            if (watch<1 || watch>30 || windup<26 || windup>56 || lag<0 || lag>18 || contact<8 || contact>50)
                throw new IllegalArgumentException("Invalid action timing");
        }
    }

    /** Desired item centre relative to the measured root (base + (0,.5,3)), in blocks. */
    record Target(double x,double y,double z) {
        Target {
            if (!Double.isFinite(x*x+y*y+z*z)) throw new IllegalArgumentException("Invalid target");
        }
        Target minus(Target other) { return new Target(x-other.x,y-other.y,z-other.z); }
        double dot(Target other) { return x*other.x+y*other.y+z*other.z; }
        double length() { return Math.sqrt(dot(this)); }
    }

    /** Degrees, except for wave phase in radians. Keep the two wave coefficients continuous at zero. */
    record Command(double yaw,double pitch,double sine,double versine,double roll) {
        double amplitude() { return Math.hypot(sine,versine); }
        double phase() { return Math.atan2(versine,sine); }
    }

    record Aim(double yaw,double pitch,double residual) {}
    record Step(Stage stage,Command command,boolean tryGrip,boolean release) {}

    static final Command ZERO = new Command(0,0,0,0,0);
    private static final double REACH = 42.5, SIDE = -.875, UP = .625;
    private static final double RAD = Math.PI/180;
    private static final int TIMEOUT = 480;
    private static final int[] TAPS = {15,11,7};

    private static double sinc(double x) { return Math.abs(x)<1e-7 ? 1-x*x/6 : Math.sin(x)/x; }
    private static double cosc(double x) { return .5*x*sinc(x*.5)*sinc(x*.5); }

    /**
     * Integrate the nominal smooth tangent of DriveShape(yaw,pitch,0,0,0).
     * Offset to the centre of a 1/4-block item at the left lip of the fork.
     * Actual contact still needs both planes of the measured, triangulated grip seat.
     */
    static Target seat(double yaw,double pitch) {
        double a = yaw*RAD*REACH/44, b = pitch*RAD*REACH/44;
        return new Target(
                .5*REACH*(sinc(a+b)+sinc(a-b))-UP*Math.sin(b)*Math.cos(a)+SIDE*Math.sin(a),
                REACH*cosc(b)+UP*Math.cos(b),
                -.5*REACH*(cosc(a+b)+cosc(a-b))+UP*Math.sin(b)*Math.sin(a)+SIDE*Math.cos(a));
    }

    /** Bounded 3D least squares. Two angles cannot realise an arbitrary reach length. */
    static Aim aim(Target item) {
        double y=0, p=0, h=.001;
        for (int i=0;i<5;i++) {
            var a = seat(y,p);
            var u = seat(y+h,p).minus(a);
            var v = seat(y,p+h).minus(a);
            var d = item.minus(a);
            double aa = u.dot(u), ab = u.dot(v), bb = v.dot(v);
            double det = aa*bb-ab*ab;
            y = Math.clamp(y+h*(bb*u.dot(d)-ab*v.dot(d))/det,-27.,27.);
            p = Math.clamp(p+h*(aa*v.dot(d)-ab*u.dot(d))/det,-9.,9.);
        }
        return new Aim(y,p,item.minus(seat(y,p)).length());
    }

    /** Rate-limit the unfiltered command, then convolve it with three unit-gain box filters. */
    private static final class Axis {
        final double rate;
        final double[][] history = new double[TAPS.length][];
        double drive, value;
        Axis(double rate) {
            this.rate = rate;
            for (int i=0;i<TAPS.length;i++) history[i] = new double[TAPS[i]];
        }
        void reset(double x) {
            drive = value = x;
            for (var pass : history) Arrays.fill(pass,x);
        }
        double filter(double goal,double scale,int tick) {
            double limit = rate*scale;
            double x = drive += Math.clamp(goal-drive,-limit,limit);
            for (var pass : history) {
                pass[Math.floorMod(tick,pass.length)] = x;
                double sum = 0;
                for (double z : pass) sum += z;
                x = sum/pass.length;
            }
            return value = x;
        }
    }

    private final Axis yaw = new Axis(.25), pitch = new Axis(.16);
    private final Axis sine = new Axis(.023), versine = new Axis(.011), roll = new Axis(.18);
    private final int delay;
    private final boolean preview;
    private final Cadence cadence;
    private final double[] history;
    private double pulse;
    private Command recoil;
    private Target lastMeasured,nextMeasured;
    private int quiet;
    private final double sign;
    private Stage stage;
    private int age, ticks;
    private Command accepted = ZERO;
    private Step pending;
    private Stage after;
    private Aim lastAim, locked;
    private double bias, nextBias;
    private static final Target STILL=new Target(0,0,0);
    private Target previous,nextTarget,velocity=STILL,nextVelocity,accel=STILL,nextAccel;

    /** Bounded local preview during smooth drift. Discard history after jumps or rejections. */
    private Target forecast(Target item,boolean physical) {
        nextTarget=item;
        nextVelocity=STILL;
        nextAccel=STILL;
        if (previous==null || item==null) return item;
        Target v=item.minus(previous);
        if (v.length()>.065 || v.length()<.0001) return item;
        var residual=v.minus(velocity);
        nextVelocity=v;
        if (residual.length()<.0018 && velocity!=STILL) {
            nextAccel = new Target(.5*(accel.x+residual.x),.5*(accel.y+residual.y),.5*(accel.z+residual.z));
        }
        double t=physical ? 19 : 15;
        // For constant acceleration, invert the first two moments of the 15/11/7-point filter.
        double variance=(15*15+11*11+7*7-3)/12.;
        double m=(t*(t+1)-variance)*.5;
        var lead=new Target(t*v.x+m*nextAccel.x,t*v.y+m*nextAccel.y,t*v.z+m*nextAccel.z);
        double scale=Math.min(1,.75/lead.length());
        return new Target(item.x+scale*lead.x,item.y+scale*lead.y,item.z+scale*lead.z);
    }

    /** Begin from a neutral, retracted arm. A sibling may use a different delay and handedness. */
    Motion(Target initial,int delay) {
        this(initial,delay,false);
    }

    Motion(Target initial,int delay,boolean preview) {
        this(initial,delay,preview,null);
    }

    Motion(Target initial,int delay,boolean preview,Cadence cadence) {
        this.cadence=cadence;
        history=new double[cadence==null?0:cadence.lag];
        this.preview=preview;
        if (delay<0 || delay>40) throw new IllegalArgumentException("Invalid stagger");
        this.delay = delay;
        lastAim = aim(initial);
        sign = Math.copySign(1,lastAim.yaw);
        stage = delay>0 ? Stage.DELAY : initialStage();
    }

    private Stage initialStage() { return cadence==null ? Stage.LOAD : Stage.WATCH; }

    /** A non-critical material hit. The existing safety stop has higher priority. */
    boolean recoil() {
        if (pending!=null) throw new IllegalStateException("Resolve first");
        if (cadence==null || recoil!=null || stage==Stage.DELAY || stage.ordinal()>=Stage.RECOIL.ordinal())
            return false;
        recoil=accepted;
        return true;
    }

    Stage stage() { return stage; }
    Command accepted() { return accepted; }

    /** Lift is the demanded upward clearance in blocks. Null target cancels a reach. */
    Step propose(Target item,double lift,boolean held) {
        return propose(item,lift,held,null);
    }

    /** Optional measured fork centre in the same root frame. Only trim settled vertical sag. */
    Step propose(Target item,double lift,boolean held,Target measured) {
        if (pending!=null || !Double.isFinite(lift) || lift<0)
            throw new IllegalStateException("Unresolved proposal or invalid clearance");
        nextMeasured=measured;
        boolean seeking = stage.ordinal()<=Stage.CONTACT.ordinal();
        nextBias = bias;
        Target plan=forecast(preview && seeking && lift==0 ? item : null,measured!=null);
        if (plan==null) plan=item;
        if (item!=null && seeking) {
            lastAim = aim(new Target(plan.x,plan.y+bias,plan.z));
        }
        int deadline = cadence==null ? TIMEOUT : delay+320;
        boolean cancel = item==null || seeking && (cadence==null || !held) && ticks>=deadline;
        var state = recoil!=null ? Stage.RECOIL : cancel && stage.ordinal()<Stage.RETURN.ordinal() ? Stage.RETURN : stage;
        after = state;
        double y=0,p=0,r=0, scale=1, trail=0;
        boolean attempt=false, release=false;
        switch (state) {
            case DELAY -> { if (age+1>=delay) after = initialStage(); }
            case WATCH -> {
                y = Math.clamp(lastAim.yaw*.12,-1.2,1.2);
                p = Math.clamp(lastAim.pitch*.12,-.6,.6);
                if (age+1>=cadence.watch) after = Stage.LOAD;
            }
            case LOAD -> {
                y = -sign*(cadence==null ? 1.6 : 3.1);
                p = cadence!=null ? 1.75 : lift>0 ? 1 : -.85;
                r = -sign*(cadence==null ? 1.5 : 4.2);
                trail = cadence==null ? 0 : .62;
                int duration = cadence==null ? 20 : cadence.windup;
                if (age+1>=(lift>0 ? Math.max(44,duration) : duration)) after = Stage.REACH;
            }
            case REACH, BRAKE, CONTACT -> {
                y = lastAim.yaw;
                p = lastAim.pitch;
                double distance = Math.hypot(y-accepted.yaw,p-accepted.pitch);
                scale = Math.clamp(.24+distance/7,.24,1.);
                trail = Math.min(1,distance/8);
                if (distance>5) after = Stage.REACH;
                else if (distance>.08 || Math.abs(accepted.roll)>.1 || accepted.amplitude()>.03) after = Stage.BRAKE;
                else if (lift==0 && lastAim.residual<=.35) {
                    if (measured!=null) {
                        var predicted = seat(accepted.yaw,accepted.pitch);
                        double correction = Math.clamp(predicted.y-measured.y,-.35,.35);
                        nextBias += .80*(correction-bias);
                    }
                    boolean slow=cadence==null || quiet>=3 && (measured==null || lastMeasured!=null
                            && measured.minus(lastMeasured).length()<.008);
                    if (slow && (!preview || plan.minus(item).length()<.04)
                            && (measured==null || measured.minus(item).length()<.09)) {
                        after = Stage.CONTACT;
                        attempt = !held;
                    } else after = Stage.BRAKE;
                } else after = Stage.BRAKE;
                if (held) after = Stage.CURL;
                else if (cadence!=null && state==Stage.CONTACT && after==Stage.CONTACT && age+1>=cadence.contact) {
                    attempt=false;
                    after = Stage.RETURN;
                }
            }
            case CURL, HOLD -> {
                // Add a small inwards turn, lift and local roll only after verified two-plane contact.
                y = locked.yaw + sign*2.1;
                p = Math.min(11.5,locked.pitch+2.6);
                r = sign*7;
                if (!held) after = Stage.RETURN;
                else if (state==Stage.CURL && age>=74) after = Stage.HOLD;
                else if (state==Stage.HOLD && age>=20) {
                    release = true;
                    after = Stage.RETURN;
                }
            }
            case RECOIL -> {
                y = Math.clamp(recoil.yaw-sign*2.7,-29.1,29.1);
                p = Math.min(12,recoil.pitch+1.9);
                r = -sign*3;
                trail = .92;
                release = held;
                if (stage==Stage.RECOIL && age>=26) after = Stage.RETURN;
            }
            case RETURN -> {
                y = -sign*(cadence==null ? 1.2 : 1.95);
                p = cadence==null ? .7 : 1.3;
                double distance = Math.hypot(y-accepted.yaw,p-accepted.pitch);
                trail = Math.min(1,distance/8);
                if (distance<.28 && lift==0) after = Stage.SETTLE;
                release = held;
            }
            case SETTLE -> { if (age>=(cadence==null ? 52 : 70) && lift==0) after = Stage.DONE; }
            case DONE -> { }
        }
        if (state!=Stage.DELAY && state!=Stage.DONE && lift>0) {
            p = Math.min(12,p+Math.min(3.5,lift)*3);
            attempt = false;
            if (state==Stage.SETTLE) after = Stage.RETURN;
        }
        int localTick = ticks-delay;
        double q = yaw.filter(y,scale,localTick);
        double b = pitch.filter(p,scale,localTick);
        // Velocity lead at the shoulder and a lagging wrist. Both wave terms vanish at each end.
        double deflection = Math.clamp((yaw.drive-q)*.18,-.75,.75);
        double wave = Math.sin(.095*(ticks-delay)+sign*.7);
        pulse = trail*(deflection+.13*wave);
        double near=pulse, opposed=trail*(.12*wave+.15*deflection);
        if (cadence!=null) {
            // At u=1/4 and 3/4 the ripple equals c+s and -c+s. Delay one component.
            double late = history.length==0 ? pulse : history[ticks%history.length];
            near = .5*(pulse+late);
            opposed = Math.clamp(.5*(pulse-late),-.23,.23);
        }
        double c = sine.filter(near,1,localTick);
        double s = versine.filter(opposed,1,localTick);
        double t = roll.filter(r,1,localTick);
        return pending = new Step(state,new Command(q,b,c,s,t),attempt,release);
    }

    /** Resolve once after the existing measured geometry and whole-volume sweep. Never accumulate rejected time. */
    void resolve(boolean committed) {
        if (pending==null) throw new IllegalStateException("No proposal");
        previous = committed ? nextTarget : null;
        velocity = committed ? nextVelocity : STILL;
        accel = committed ? nextAccel : STILL;
        if (cadence!=null) {
            lastMeasured=committed ? nextMeasured : null;
            var q=pending.command;
            double change=Math.abs(q.yaw-accepted.yaw)+Math.abs(q.pitch-accepted.pitch)
                    +4*(Math.abs(q.sine-accepted.sine)+Math.abs(q.versine-accepted.versine));
            quiet=committed && change<.017 ? quiet+1 : 0;
        }
        if (committed) {
            accepted = pending.command;
            if (history.length>0) history[ticks%history.length]=pulse;
            if (after!=Stage.RECOIL) recoil=null;
            if (after==Stage.CURL && stage!=Stage.CURL) locked = lastAim;
            bias = nextBias;
            age = stage==after ? age+1 : 0;
            stage = after;
            ticks++;
        } else {
            Arrays.fill(history,0);
            yaw.reset(accepted.yaw);
            pitch.reset(accepted.pitch);
            sine.reset(accepted.sine);
            versine.reset(accepted.versine);
            roll.reset(accepted.roll);
        }
        pending = null;
    }
}
