package io.github.resetsai.witherstorm.flex;

import java.util.Objects;

/** Server-owned channels for one reach, with no geometry, entity lookup, packet or world writes. */
final class HeadMotion {
    enum Phase { REST, TRACK, LOAD, REACH, CHARGE, AIM, FIRE, FOLLOW, GRIP, HIT, MISS, HURT, SETTLE }

    /** +X forward. Positive yaw turns towards -Z. Apply +upper and -lower about separate Z hinges. */
    record Pose(double yaw,double pitch,double roll,double upper,double lower,
                double glow,boolean fire,double power,Phase phase) {}

    record Tuning(int chargeTicks,int stableTicks,int sustainTicks,int hitWindow,
                  double yaw,double pitch,double roll,double upper,double lower) {
        static final Tuning DEFAULT=new Tuning(24,4,20,28);
        Tuning(int chargeTicks,int stableTicks,int sustainTicks,int hitWindow) {
            this(chargeTicks,stableTicks,sustainTicks,hitWindow,26,12,6,11,28);
        }
        Tuning {
            if (chargeTicks<8 || chargeTicks>60 || stableTicks<4 || stableTicks>12
                    || sustainTicks<18 || sustainTicks>24 || hitWindow<sustainTicks || hitWindow>48
                    || !(yaw>0 && yaw<=26 && pitch>0 && pitch<=12 && roll>=0 && roll<=6
                    && upper>0 && upper<=12 && lower>0 && lower<=28))
                throw new IllegalArgumentException("Invalid head motion timing or envelope");
        }
    }

    /** A rate-limited input followed by two positive, unit-gain filters. */
    private static final class Axis {
        final double rate,blend;
        double drive,first,value,speed;
        Axis(double rate,double blend) { this.rate=rate; this.blend=blend; }
        void seed(double angle) { drive=first=value=angle; speed=0; }
        void copy(Axis src) { drive=src.drive; first=src.first; value=src.value; speed=src.speed; }
        double move(double goal) {
            drive+=Math.clamp(goal-drive,-rate,rate);
            first+=blend*(drive-first);
            double previous=value;
            value+=blend*(first-value);
            if (Math.abs(value-goal)<1e-7 && Math.abs(first-goal)<1e-7 && Math.abs(drive-goal)<1e-7)
                value=first=drive=goal;
            speed=value-previous;
            return value;
        }
    }

    // One point belongs to at most one jaw. At most 1.23 degrees/tick around axes of radius <=9.
    private final Axis yaw=new Axis(.43,.48),pitch=new Axis(.25,.48),roll=new Axis(.15,.46);
    private final Axis upper=new Axis(.18,.57),lower=new Axis(.40,.57),glow=new Axis(.14,.66);
    private final Tuning cfg;
    private Pose pose=new Pose(0,0,0,0,0,0,false,0,Phase.REST);
    private long last=-1;
    private int charge,alignedTicks,flight,age;
    private boolean started,fired,gripped,confirmed,injured;
    private Phase reaction;
    private double anchorYaw,anchorPitch,side=1;

    HeadMotion() { this(Tuning.DEFAULT); }
    HeadMotion(Tuning tuning) { cfg=Objects.requireNonNull(tuning); }
    /** Presentation state only. Fire and power are one-use tokens returned by fresh step calls. */
    Pose pose() { return pose; }

    /** Independent proposal. A rejected whole-body sweep must not consume any channel time. */
    HeadMotion fork() {
        var next=new HeadMotion(cfg);
        next.yaw.copy(yaw); next.pitch.copy(pitch); next.roll.copy(roll);
        next.upper.copy(upper); next.lower.copy(lower); next.glow.copy(glow);
        next.pose=pose; next.last=last;
        next.charge=charge; next.alignedTicks=alignedTicks; next.flight=flight; next.age=age;
        next.started=started; next.fired=fired; next.gripped=gripped;
        next.confirmed=confirmed; next.injured=injured; next.reaction=reaction;
        next.anchorYaw=anchorYaw; next.anchorPitch=anchorPitch; next.side=side;
        return next;
    }

    void loseSight() { alignedTicks=0; }

    /** Restore angles only, never a charged or firing state. */
    static HeadMotion settling(Tuning cfg,double y,double p,double r,double u,double l) {
        var head=new HeadMotion(cfg);
        head.yaw.seed(y); head.pitch.seed(p); head.roll.seed(r);
        head.upper.seed(u); head.lower.seed(l);
        head.pose=new Pose(y,p,r,u,l,0,false,0,Phase.SETTLE);
        head.react(Phase.SETTLE);
        return head;
    }

    /** Use the attack axes for idle too, so acquisition starts with the current velocity. */
    Pose idle(long tick,long clock) {
        if (started || reaction!=null) throw new IllegalStateException("Head has not settled");
        last=tick;
        double breath=Math.sin(clock*.039);
        double turn=.29*Math.sin(clock*.024)+.085*Math.sin(clock*.052+.4);
        double lift=.21+.135*breath+.055*Math.sin(clock*.016+.8);
        double lean=.24*Math.sin(clock*.024-.9);
        double gape=.026+.014*breath;
        return pose=new Pose(yaw.move(cfg.yaw*turn),pitch.move(cfg.pitch*lift),roll.move(cfg.roll*lean),
                upper.move(cfg.upper*gape),lower.move(cfg.lower*gape),glow.move(.065+.025*breath),
                false,0,Phase.REST);
    }

    private void react(Phase kind) {
        reaction=kind;
        anchorYaw=yaw.value;
        anchorPitch=pitch.value;
        age=0;
        alignedTicks=0;
    }

    private static double ease(double x) {
        x=Math.clamp(x,0.,1.);
        return x*x*(3-2*x);
    }

    /**
     * aligned must include the current target and a clear, measured line of fire. hit confirms this shot.
     * Call once after the arm safety decision. Denied or duplicate ticks never repeat damage or fire.
     */
    Pose step(long acceptedTick,Motion.Stage stage,double targetYaw,double targetPitch,
              boolean aligned,boolean blocked,boolean hurt,boolean hit) {
        if (acceptedTick<0 || acceptedTick<last) return pose;
        if ((hurt || stage==Motion.Stage.RECOIL) && !injured) {
            injured=true;
            react(Phase.HURT);
        }
        if (hit && fired && flight<cfg.hitWindow && reaction==null) confirmed=true;
        if (blocked || !aligned) alignedTicks=0;
        if (blocked || acceptedTick==last) return pose;
        if (last>=0 && acceptedTick!=last+1) alignedTicks=0;
        last=acceptedTick;
        if (stage==null) stage=Motion.Stage.DONE;
        boolean finite=Double.isFinite(targetYaw) && Double.isFinite(targetPitch);
        if (!finite) targetYaw=targetPitch=0;
        targetYaw=Math.IEEEremainder(targetYaw,360);
        boolean reachable=finite && Math.abs(targetYaw)<=cfg.yaw && Math.abs(targetPitch)<=cfg.pitch;
        double y=Math.clamp(targetYaw,-cfg.yaw,cfg.yaw);
        double p=Math.clamp(targetPitch,-cfg.pitch,cfg.pitch);
        if (!started && stage!=Motion.Stage.DELAY && stage!=Motion.Stage.DONE) {
            started=true;
            side=Math.copySign(1,y);
        }
        boolean grip=stage==Motion.Stage.CURL || stage==Motion.Stage.HOLD;
        boolean aiming=stage==Motion.Stage.BRAKE || stage==Motion.Stage.CONTACT;
        if (grip) gripped=true;
        if (aiming && !gripped && !fired && reaction==null) charge=Math.min(cfg.chargeTicks,charge+1);
        else charge=Math.max(0,charge-2);
        double progress=(double)charge/cfg.chargeTicks;
        boolean onTarget=aligned && reachable && Math.abs(yaw.value-y)<.9 && Math.abs(pitch.value-p)<.65;
        boolean ready=stage==Motion.Stage.CONTACT && onTarget && !gripped && !fired
                && reaction==null && charge==cfg.chargeTicks
                && upper.value>=.90*cfg.upper && lower.value>=.90*cfg.lower
                && Math.abs(yaw.speed)<.16 && Math.abs(pitch.speed)<.13;
        alignedTicks=ready ? alignedTicks+1 : 0;
        boolean fire=alignedTicks==cfg.stableTicks;
        if (fire) {
            fired=true;
            anchorYaw=yaw.value;
            anchorPitch=pitch.value;
            flight=0;
        }
        if (reaction==null) {
            if (fired) {
                if (flight>=cfg.sustainTicks && confirmed) react(Phase.HIT);
                else if (flight>=cfg.hitWindow || !onTarget || !aiming || gripped)
                    react(confirmed ? Phase.HIT : Phase.MISS);
            } else if (stage==Motion.Stage.RETURN || stage==Motion.Stage.SETTLE || stage==Motion.Stage.DONE) {
                react(started && !gripped && stage==Motion.Stage.RETURN ? Phase.MISS : Phase.SETTLE);
            }
        }

        Phase phase;
        double tilt=0,open=0,light=0,power=0;
        if (reaction!=null) {
            phase=reaction;
            y=anchorYaw;
            p=anchorPitch;
            switch (reaction) {
                case HURT -> {
                    y-=side*8;
                    p+=5;
                    tilt=-side*6;
                    if (++age>=28) reaction=Phase.SETTLE;
                }
                case HIT -> {
                    y-=side*2.5;
                    p+=4;
                    tilt=side*3.5;
                    light=.44*(1-age/20.);
                    if (++age>=20) reaction=Phase.SETTLE;
                }
                case MISS -> {
                    y+=side*3.5;
                    p-=4;
                    tilt=-side*2.7;
                    open=.21;
                    light=.12;
                    if (++age>=20) reaction=Phase.SETTLE;
                }
                default -> {
                    y=p=0;
                    if (yaw.value==0 && pitch.value==0 && roll.value==0 && upper.value==0
                            && lower.value==0 && glow.value==0) phase=Phase.REST;
                }
            }
        } else if (fired) {
            y=anchorYaw;
            p=anchorPitch;
            if (flight<cfg.sustainTicks) {
                phase=Phase.FIRE;
                open=light=1;
                power=ease((flight+1)/4.)*ease((cfg.sustainTicks-flight)/6.);
            } else {
                phase=Phase.FOLLOW;
                open=.68;
                light=.45;
            }
            flight++;
        } else if (gripped) {
            phase=Phase.GRIP;
            open=.22;
            light=.20;
            tilt=side*2;
        } else if (aiming) {
            phase=progress<1 ? Phase.CHARGE : Phase.AIM;
            open=.5+.5*progress;
            light=.30+.62*progress*progress;
            tilt=side*1.5*(1-progress);
        } else if (stage==Motion.Stage.REACH) {
            phase=Phase.REACH;
            tilt=side*2;
            open=.50;
            light=.30;
        } else if (stage==Motion.Stage.LOAD) {
            phase=Phase.LOAD;
            y-=side*3;
            p+=1.7;
            tilt=-side*4;
            open=.08;
            light=.19;
        } else if (stage==Motion.Stage.WATCH) {
            phase=Phase.TRACK;
            light=.08;
            tilt=side*.9;
        } else {
            phase=Phase.REST;
            y=p=0;
        }
        pose=new Pose(yaw.move(Math.clamp(y,-cfg.yaw,cfg.yaw)),
                pitch.move(Math.clamp(p,-cfg.pitch,cfg.pitch)),roll.move(Math.clamp(tilt,-cfg.roll,cfg.roll)),
                upper.move(open*cfg.upper),lower.move(open*cfg.lower),glow.move(light),false,0,phase);
        return power==0 ? pose : new Pose(pose.yaw,pose.pitch,pose.roll,pose.upper,pose.lower,pose.glow,fire,power,phase);
    }
}
