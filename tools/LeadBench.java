package io.github.resetsai.witherstorm.flex;

import java.util.Locale;
import io.github.resetsai.witherstorm.flex.Motion.Target;

/** Slow motion while the item travels on a second surface. No world objects. */
final class LeadBench {
    static Target at(int i,int pattern) {
        double t=Math.max(0,i-180);
        return switch (pattern) {
            case 0 -> Motion.seat(8+4*Math.sin(t*.024),4);
            case 1 -> Motion.seat(-6+2.7*Math.sin(t*.025),2*Math.cos(t*.025));
            case 2 -> Motion.seat(7+Math.min(t*.064,10.),-3+Math.min(t*.025,4.));
            default -> throw new IllegalArgumentException();
        };
    }

    static Target point(Motion.Command q) {
        var axis=MotionBench.point(q,42.5);
        double u=42.5/44;
        double a=Math.toRadians(q.yaw()*u+q.sine()*Math.sin(2*Math.PI*u)+q.versine()*(1-Math.cos(2*Math.PI*u)));
        double b=Math.toRadians(q.pitch()*u),r=Math.toRadians(q.roll()*u);
        double y=.625*Math.cos(r)+.875*Math.sin(r),z=.625*Math.sin(r)-.875*Math.cos(r);
        return new Target(axis.x()-y*Math.sin(b)*Math.cos(a)+z*Math.sin(a),axis.y()+y*Math.cos(b),
                axis.z()+y*Math.sin(b)*Math.sin(a)+z*Math.cos(a));
    }

    private static double trace(boolean lead,int pattern) {
        var motion=new Motion(at(0,pattern),0,lead);
        int n=0,close=0;
        double peak=0,square=0,jerk=0;
        var last=Motion.seat(0,0);
        var v=new Target(0,0,0);
        var a=v;
        var limits=new MotionBench.Budgets();
        for (int tick=0;tick<440;tick++) {
            var item=at(tick,pattern);
            var step=motion.propose(item,0,false);
            motion.resolve(true);
            var q=step.command();
            limits.sample(q);
            var position=point(q);
            var vel=position.minus(last);
            var acc=vel.minus(v);
            var j=acc.minus(a);
            last=position;
            v=vel;
            a=acc;
            if (tick<180) continue;
            jerk=Math.max(jerk,j.length());
            double error=position.minus(item).length();
            if (error<.09) close++;
            peak=Math.max(peak,error);
            square+=error*error;
            n++;
        }
        var rms=Math.sqrt(square/n);
        System.out.printf(Locale.ROOT,"LEAD scenario=%d active=%s rms=%.5f worst=%.5f jerk=%.6f within=.09 %d/%d%n",
                pattern,lead,rms,peak,jerk,close,n);
        return rms;
    }
    private static void rejection() {
        var known=Motion.seat(-9,2);
        var moving=new Motion(known,0,true);
        for (int tick=0;tick<750;tick++) {
            var target=tick<320 ? at(tick,1) : tick<352 ? at(330,1) : tick<408 ? known : null;
            var step=moving.propose(target,0,false);
            var frozen=moving.accepted();
            if (tick>=306 && tick<352) {
                moving.resolve(false);
                if (frozen!=moving.accepted()) throw new AssertionError("reject advanced");
            } else moving.resolve(true);
            if (target==null && step.tryGrip()) throw new AssertionError("stale target");
        }
        if (!moving.accepted().equals(Motion.ZERO)) throw new AssertionError("return to rest");
    }

    public static void main(String[] args) {
        for(int p=0;p<3;p++) {
            double before=trace(false,p),after=trace(true,p);
            if (!(after<.7*before)) throw new AssertionError("no gain "+p);
        }
        rejection();
    }
}
