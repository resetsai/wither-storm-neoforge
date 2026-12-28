package io.github.resetsai.witherstorm.flex;

import java.util.Locale;

final class CascadeBench {
    static int delay(double[] shoulder,double[] wrist) {
        double best=Double.POSITIVE_INFINITY;
        int lag=-1;
        for (int d=0;d<=30;d++) {
            double e=0;
            for (int t=36;t<=140;t++) e+=Math.pow(shoulder[t]-wrist[t+d],2);
            if (e<best) { best=e; lag=d; }
        }
        return lag;
    }

    private static void trace(int lag,boolean hold,boolean hurt,boolean moving,boolean blocked) {
        var item=Motion.seat(22,5);
        var motion=new Motion(item,0,true,new Motion.Cadence(14,36,lag,24));
        var limits=new MotionBench.Budgets();
        var last=MotionBench.point(Motion.ZERO,42.5);
        var near=new double[200];
        var far=new double[200];
        int ready=0,release=0,retreat=0,done=0,peakTick=0,windup=0;
        double pre=0,forward=0,speed=0,contact=0,overshoot=0;
        boolean held=false;
        for (int t=1;t<=880;t++) {
            if (moving) {
                double arc=.022*Math.min(t,170);
                item=Motion.seat(12+3*Math.sin(arc),4+2*Math.cos(arc));
            }
            var step=motion.propose(item,0,held);
            if (blocked && t>=97 && t<127) {
                var old=motion.accepted();
                motion.resolve(false);
                if (old!=motion.accepted()) throw new AssertionError("advanced while blocked");
                continue;
            }
            motion.resolve(true);
            var q=motion.accepted();
            if (!blocked) limits.sample(q);
            var pos=MotionBench.point(q,42.5);
            var vel=pos.minus(last);
            last=pos;
            if (t<200) {
                near[t]=q.sine()+q.versine();
                far[t]=q.sine()-q.versine();
            }
            if (ready==0) {
                if (pos.z()>pre) { pre=pos.z(); windup=t; }
                forward=Math.max(forward,-pos.z());
                if (vel.length()>speed) { speed=vel.length(); peakTick=t; }
                if (step.tryGrip()) { ready=t; held=hold; contact=vel.length(); }
            }
            if (hurt && ready!=0 && t==ready+35)
                if (!motion.recoil() || motion.recoil()) throw new AssertionError("hit debounce");
            if (step.release()) { held=false; release=t; }
            if (step.stage()==Motion.Stage.RETURN && retreat==0) retreat=t;
            if (retreat!=0) overshoot=Math.max(overshoot,pos.z());
            if (motion.stage()==Motion.Stage.DONE) { done=t; break; }
        }
        int measured=delay(near,far);
        System.out.printf(Locale.ROOT,"CASCADE lag=%d observed=%d grip=%s hit=%s moving=%s blocked=%s pre=%.3f@%d "
                +"reach=%.3f peak=%.4f@%d touch=%.6f@%d release=%d return=%d overshoot=%.3f done=%d%n",
                lag,measured,hold,hurt,moving,blocked,pre,windup,forward,speed,peakTick,contact,ready,release,retreat,overshoot,done);
        if (pre<.85 || overshoot<.45 || contact>.009 || windup>=peakTick || peakTick>=ready
                || ready>=retreat || retreat>=done || !motion.accepted().equals(Motion.ZERO))
            throw new AssertionError("action timing");
        if (hold && (release<=ready || hurt && release!=ready+36 || !hurt && release!=ready+97))
            throw new AssertionError("cargo timing");
        if (!hold && release!=0) throw new AssertionError("false hold");
    }

    public static void main(String[] args) {
        for (int lag : new int[]{0,6,12,18}) trace(lag,false,false,false,false);
        trace(12,true,false,false,false);
        trace(12,true,true,false,false);
        trace(12,false,false,true,false);
        trace(12,false,false,false,true);
    }
}
