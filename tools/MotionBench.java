package io.github.resetsai.witherstorm.flex;

import java.util.Locale;
import io.github.resetsai.witherstorm.flex.Motion.Command;
import io.github.resetsai.witherstorm.flex.Motion.Target;

/** JDK 21, no other classes required except Motion. Numerical reference, not a physical simulation. */
public final class MotionBench {
    private static void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
    }

    static Target point(Command q,double at) {
        double x=0,y=0,z=0;
        for (int i=0;i<80;i++) {
            double u=at*(i+.5)/(80*44);
            double a=Math.toRadians(q.yaw()*u+q.sine()*Math.sin(2*Math.PI*u)+q.versine()*(1-Math.cos(2*Math.PI*u)));
            double b=Math.toRadians(q.pitch()*u);
            x+=Math.cos(a)*Math.cos(b);
            y+=Math.sin(b);
            z-=Math.sin(a)*Math.cos(b);
        }
        return new Target(x*at/80,y*at/80,z*at/80);
    }

    private static final class Metrics {
        Target prev=point(Motion.ZERO,42.5), v=new Target(0,0,0), a=v;
        double speed,accel,jerk,energy;
        void sample(Command q) {
            var p=point(q,42.5);
            var vel=p.minus(prev);
            var acc=vel.minus(v);
            var impulse=acc.minus(a);
            speed=Math.max(speed,vel.length());
            accel=Math.max(accel,acc.length());
            jerk=Math.max(jerk,impulse.length());
            energy+=impulse.dot(impulse);
            prev=p;
            v=vel;
            a=acc;
        }
        void report(String kind) {
            System.out.printf(Locale.ROOT,"MOTION_%s speed=%.8f accel=%.8f jerk=%.8f integratedJerk2=%.10f%n",
                    kind,speed,accel,jerk,energy);
        }
    }

    static final class Budgets {
        final double[] limits={.25,.16,.023,.011,.18};
        double[] x=new double[5],v=new double[5],a=new double[5];
        void sample(Command q) {
            check(Math.abs(q.yaw())<=29.1000001 && Math.abs(q.pitch())<=12.0000001
                    && Math.abs(q.roll())<=7.0000001 && q.amplitude()<.95,"shape domain");
            double[] now={q.yaw(),q.pitch(),q.sine(),q.versine(),q.roll()};
            for (int i=0;i<5;i++) {
                double d=now[i]-x[i],acc=d-v[i],jerk=acc-a[i];
                check(Math.abs(d)<=limits[i]+1e-10,"rate limit "+i);
                check(Math.abs(acc)<=2*limits[i]/15+1e-10,"accel limit "+i);
                check(Math.abs(jerk)<=4*limits[i]/165+1e-10,"jerk limit "+i);
                x[i]=now[i];
                v[i]=d;
                a[i]=acc;
            }
        }
    }

    private static void reversal() {
        var old=new Metrics();
        var same=new Metrics();
        var next=new Metrics();
        var limits=new Budgets();
        var motion=new Motion(Motion.seat(27,8),0);
        double y=0,p=0,sy=0,sp=0,maxLead=0;
        for (int i=1;i<=360;i++) {
            double goalY=i<60 ? 27 : i<136 ? -21 : 18;
            double goalP=i<60 ? 8 : i<136 ? -7 : 5;
            y+=Math.clamp(goalY-y,-.38,.38);
            p+=Math.clamp(goalP-p,-.35,.35);
            old.sample(new Command(y,p,0,0,0));
            sy+=Math.clamp(goalY-sy,-.25,.25);
            sp+=Math.clamp(goalP-sp,-.16,.16);
            same.sample(new Command(sy,sp,0,0,0));
            var step=motion.propose(Motion.seat(goalY,goalP),0,false);
            var q=step.command();
            motion.resolve(true);
            next.sample(q);
            limits.sample(q);
            maxLead=Math.max(maxLead,Math.abs(q.sine()));
            check(!step.release() && step.stage()!=Motion.Stage.CURL,"false contact");
        }
        old.report("CLAMP");
        same.report("MATCHED_CLAMP");
        next.report("FILTER");
        var expected=Motion.seat(18,5);
        var q=motion.accepted();
        double miss=Motion.seat(q.yaw(),q.pitch()).minus(expected).length();
        check(next.speed<.19 && next.accel<.02 && next.jerk<.004,"motion budget");
        check(next.energy<.02*Math.min(old.energy,same.energy) && maxLead>.35 && miss<.001,"reversal or trajectory");
        System.out.printf(Locale.ROOT,"MOTION_RETARGET ticks=360 miss=%.8f lead=%.5f%n",miss,maxLead);
    }

    private static void phases() {
        var item=Motion.seat(23,6);
        var arm=new Motion(item,0);
        var other=new Motion(item,13);
        var commands=new Command[64];
        int touched=0,released=0,stopped=0,finished=0;
        boolean held=false;
        double curl=0;
        for (int k=1;k<600;k++) {
            var a=arm.propose(item,0,held);
            var b=other.propose(item,0,false);
            other.resolve(true);
            if (k<64) {
                commands[k]=a.command();
                check(b.command().equals(k<=13 ? Motion.ZERO : commands[k-13]),"stagger "+k);
            }
            var prior=arm.accepted();
            if (k>=64 && k<94) {
                arm.resolve(false);
                check(arm.accepted().equals(prior),"blocked time accrued");
                stopped++;
                continue;
            }
            arm.resolve(true);
            if (a.tryGrip() && !held) {
                // A planner input only. Physical contact is checked separately in MotionTests.
                touched=k;
                held=true;
            }
            if (held) curl=Math.max(curl,Math.abs(a.command().roll()));
            if (a.release()) { released=k; held=false; }
            if (arm.stage()==Motion.Stage.DONE) { finished=k; break; }
        }
        check(finished>released && released>touched+90 && touched>100 && stopped==30 && curl>6,"phase count");
        check(arm.accepted().equals(Motion.ZERO),"nonzero rest "+arm.accepted());
        System.out.println("MOTION_CYCLE touch="+touched+" release="+released+" done="+finished+" blocked="+stopped+" stagger=13");
    }

    private static void moving() {
        var a=new Motion(Motion.seat(9,0),0);
        var limits=new Budgets();
        var unseen=new Target(16,0,0);
        int ready=0;
        for (int i=0;i<690;i++) {
            Target item=i<180 ? Motion.seat(9*Math.cos(i*.018),6*Math.sin(i*.012))
                    : i<300 ? Motion.seat(-9,3) : unseen;
            var step=a.propose(item,0,false);
            if (step.tryGrip()) {
                check(i<300,"contact with lost object");
                if (i>=180) ready++;
            }
            limits.sample(step.command());
            a.resolve(true);
        }
        check(ready>20 && a.stage()==Motion.Stage.DONE && a.accepted().equals(Motion.ZERO),"stale reach "+ready);
        var known=Motion.seat(-24,7);
        var lost=new Motion(known,0);
        for (int t=0;t<360;t++) {
            var step=lost.propose(t<80 ? known : null,0,false);
            check(!step.tryGrip() && !step.release(),"null target");
            lost.resolve(true);
        }
        check(lost.stage()==Motion.Stage.DONE && lost.accepted().equals(Motion.ZERO),"unrecovered");
        System.out.println("MOTION_MOVING readyTicks="+ready+" staleTarget=ignored cancellation=rest");
    }

    private static void rejected() {
        var item=Motion.seat(22,5);
        var arm=new Motion(item,31);
        var limits=new Budgets();
        for (int tick=1;tick<=700;tick++) {
            var step=arm.propose(tick<4 ? item : null,0,false);
            arm.resolve(true);
            limits.sample(step.command());
        }
        check(arm.stage()==Motion.Stage.DONE && arm.accepted().equals(Motion.ZERO),"cancel during stagger");
        var bad=new Motion(item,0);
        int attempts=0;
        for (int tick=1;tick<=900;tick++) {
            var step=bad.propose(item,0,false,new Target(-16,0,0));
            if (step.tryGrip()) attempts++;
            bad.resolve(true);
        }
        check(attempts==0 && bad.accepted().equals(Motion.ZERO),"failed feedback contact");
    }

    private static void character() {
        var item=Motion.seat(22,5);
        var arm=new Motion(item,0);
        var limits=new Budgets();
        var last=point(Motion.ZERO,42.5);
        double speed=0,brake=0,overshoot=0,maxShoulder=0,preparation=0;
        int touch=0,peakTick=0,returnTick=0;
        boolean held=false;
        for (int tick=1;tick<=680;tick++) {
            var step=arm.propose(item,0,held);
            arm.resolve(true);
            var q=step.command();
            limits.sample(q);
            var tip=point(q,42.5);
            double distance=tip.minus(last).length();
            if (touch==0) {
                if (distance>speed) {
                    speed=distance;
                    peakTick=tick;
                }
                preparation=Math.max(preparation,tip.z());
                // Remove the linear u*yaw trend. At u=1/4 and 3/4 the ripple difference is 2c.
                maxShoulder=Math.max(maxShoulder,2*q.sine());
                if (step.tryGrip()) {
                    brake=distance;
                    touch=tick;
                    held=true;
                }
            }
            if (step.release()) { held=false; returnTick=tick; }
            if (returnTick!=0) overshoot=Math.max(overshoot,tip.z());
            if (arm.stage()==Motion.Stage.DONE) break;
            last=tip;
        }
        check(touch>peakTick && peakTick>20 && speed>.07 && brake<speed*.10,"contact speed");
        check(preparation>.2 && maxShoulder>.55 && overshoot>.18 && returnTick>0,"motion character");
        System.out.printf(Locale.ROOT,"MOTION_TIMING pre=%.5f peakTick=%d touch=%d speed=%.5f atTouch=%.6f shoulder=%.5f overshoot=%.5f%n",
                preparation,peakTick,touch,speed,brake,maxShoulder,overshoot);
    }

    public static void main(String[] args) {
        double peak=0;
        int n=0;
        for (int y=-27;y<=27;y++) for (int p=-9;p<=9;p++) {
            var target=Motion.seat(y,p);
            var aim=Motion.aim(target);
            peak=Math.max(peak,aim.residual());
            n++;
        }
        check(peak<.000001 && Motion.aim(new Target(20,0,0)).residual()>15,"bounded reach");
        System.out.println("MOTION_AIM samples="+n+" worst="+peak);
        reversal();
        phases();
        moving();
        character();
        rejected();
    }
}
