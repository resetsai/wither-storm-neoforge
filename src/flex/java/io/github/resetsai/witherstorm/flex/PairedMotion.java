package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** One gesture clock for the two outward spans. No geometry, collision or solver ownership. */
final class PairedMotion {
    static final double MAX_YAW=56;
    static final int STAGGER=17;

    /** Two positive filters after a rate-limited command. A denied sweep discards all pending speed. */
    private record Axis(double drive,double first,double value) {
        private static final Axis ZERO=new Axis(0,0,0);
        Axis toward(double goal,double rate) {
            double next=drive+Math.clamp(goal-drive,-rate,rate);
            double f=first+.24*(next-first);
            return new Axis(next,f,value+.24*(f-value));
        }
        Axis stopped() { return new Axis(value,value,value); }
    }

    private record Side(Axis turn,Axis lift,Axis roll,Axis bow,Axis ripple,int injury) {
        private static final Side REST=new Side(Axis.ZERO,Axis.ZERO,Axis.ZERO,Axis.ZERO,Axis.ZERO,0);
        Side stopped() {
            return new Side(turn.stopped(),lift.stopped(),roll.stopped(),bow.stopped(),ripple.stopped(),injury);
        }
        /** Orientations always describe increasing material X, even along the negative-X branch. */
        Quaterniondc frame(int sign,int joint) {
            double u=joint*.25;
            double y=turn.value*u+bow.value*Math.sin(Math.PI*u)+ripple.value*Math.sin(2*Math.PI*u);
            return new Quaterniond().rotationY(Math.toRadians(sign*y))
                    .rotateZ(Math.toRadians(sign*lift.value*u)).rotateX(Math.toRadians(sign*roll.value*u));
        }
    }

    private record Sample(long tick,Motion.Stage stage,int lead,int hit,Side left,Side right) {}
    private final Motion.Stage[] delay;
    private final double limit;
    private Sample previous=new Sample(-1,Motion.Stage.DONE,-1,0,Side.REST,Side.REST),pending;
    private long clock;

    PairedMotion() { this(MAX_YAW,STAGGER); }
    PairedMotion(double limit,int stagger) {
        if (!(limit>=12 && limit<=60) || stagger<0 || stagger>40)
            throw new IllegalArgumentException("Invalid span envelope");
        this.limit=limit;
        delay=new Motion.Stage[stagger];
        java.util.Arrays.fill(delay,Motion.Stage.DONE);
    }

    private static boolean idle(Motion.Stage stage) {
        return stage==Motion.Stage.DELAY || stage==Motion.Stage.SETTLE || stage==Motion.Stage.DONE;
    }

    private Side advance(Side before,int sign,Motion.Stage phase,double aim,boolean hit) {
        double w=clock*.022+sign*1.12;
        double drift=Math.sin(w),breath=Math.sin(clock*.036+sign*.85);
        double turn=9+6*drift+1.6*Math.sin(2.4*w);
        double lift=2+3.5*breath;
        double roll=2.8*Math.sin(.71*w);
        double bow=1.5*Math.cos(w);
        double facing=Math.clamp(-sign*aim/26,-1.,1.);
        int injury=hit ? 82 : Math.max(0,before.injury-1);
        switch (phase) {
            case WATCH -> { turn=11+4*facing; lift=3; }
            case LOAD -> { turn=-4; lift=7; roll=-3.5; bow=-1.2; }
            case REACH, BRAKE -> {
                turn=limit-3+3*facing;
                lift=6.5+2.5*facing;
                roll=3.0;
                bow=1.1;
            }
            case CONTACT, CURL, HOLD -> {
                turn=limit-1+facing;
                lift=9.5+1.2*breath;
                roll=-3;
                bow=2.3;
            }
            case RETURN -> { turn=-2; lift=4; roll=-2.5; bow=-1.3; }
            default -> { }
        }
        if (injury>0) {
            // Fold towards the hub by increasing curvature. Never shorten the material grid.
            turn=limit;
            lift=11;
            roll=-4;
            bow=4;
        }
        var y=before.turn.toward(Math.clamp(turn,-limit,limit),.325);
        double wake=Math.clamp((y.drive-y.value)*.26,-.64,.64)+.11*Math.sin(w*2.7);
        return new Side(y,before.lift.toward(lift,.125),before.roll.toward(roll,.12),
                before.bow.toward(bow,.033),before.ripple.toward(wake,.014),injury);
    }

    /** Propose once, then call resolve with the outcome of the whole measured-volume sweep.
     * Positive head yaw points left from -Z. hitSide is -1 left, +1 right or 0 for no side event. */
    List<Quaterniondc> update(long acceptedTick,Motion.Stage attackStage,double aimYaw,int hitSide) {
        if (pending!=null) throw new IllegalStateException("Unresolved paired proposal");
        if (acceptedTick<0 || hitSide < -1 || hitSide>1 || !Double.isFinite(aimYaw))
            throw new IllegalArgumentException("Invalid paired input");
        var stage=Objects.requireNonNullElse(attackStage,Motion.Stage.DONE);
        if (acceptedTick<=previous.tick) pending=previous;
        else {
            int lead=idle(previous.stage) && !idle(stage) ? (aimYaw<0?1:-1) : previous.lead;
            var late=delay.length==0 ? stage : delay[(int)(clock%delay.length)];
            boolean both=stage==Motion.Stage.RECOIL && previous.stage!=stage && hitSide==0;
            int edge=hitSide!=previous.hit ? hitSide : 0;
            var left=advance(previous.left,-1,lead<0?stage:late,aimYaw,both || edge<0);
            var right=advance(previous.right,1,lead>0?stage:late,aimYaw,both || edge>0);
            pending=new Sample(acceptedTick,stage,lead,hitSide,left,right);
        }
        var q=new ArrayList<Quaterniondc>(9);
        for (int i=4;i>0;i--) q.add(pending.left.frame(-1,i));
        q.add(new Quaterniond());
        for (int i=1;i<=4;i++) q.add(pending.right.frame(1,i));
        return List.copyOf(q);
    }

    void resolve(boolean accepted) {
        if (pending==null) throw new IllegalStateException("No paired proposal");
        if (pending!=previous) {
            if (accepted) {
                if (delay.length>0) delay[(int)(clock%delay.length)]=pending.stage;
                clock++;
                previous=pending;
            } else {
                previous=new Sample(previous.tick,previous.stage,previous.lead,previous.hit,
                        previous.left.stopped(),previous.right.stopped());
            }
        }
        pending=null;
    }
}
