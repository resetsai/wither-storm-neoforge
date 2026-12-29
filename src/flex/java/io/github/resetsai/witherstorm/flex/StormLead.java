package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDischarge;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** One short observation window during wind-up. Carries neither the living
 * object nor any authority to fire. Only the engage order owns a window. */
final class StormLead {
    static final int CADENCE=4;
    static final int DECIDE=StormScore.INTERRUPT_TICKS;
    private static final int STEPS=DECIDE/CADENCE;
    private final Vec3[] observed=new Vec3[STEPS+1];
    private int count;

    StormLead(Vec3 start) { observed[count++]=start; }

    // Observe only on the existing successful sight checks. A missing
    // observation, passive displacement or repeat invalidates the window.
    void sample(long age,Vec3 point,boolean passive) {
        if (count<=0 || count>STEPS || age!=count*CADENCE || passive
                || !(point.distanceToSqr(observed[count-1])<=4)) {
            count=-1;
            return;
        }
        observed[count++]=point;
    }

    /** Estimate a stationary aim point, not a steerable projectile. Use the
     * measured path, never requested player inputs or future entity state. */
    BlockPos predict(Vec3 center,double radius,double flight) {
        if (count!=STEPS+1 || !(radius>=8 && radius<=24 && flight>=10 && flight<=StormShot.LIMIT)) return null;
        Vec3 first=observed[0], last=observed[STEPS];
        var step=last.subtract(first).scale(1./STEPS);
        // Do not lead a stop, reversal, stutter, or a single change of position.
        for (int i=1;i<=STEPS;i++) {
            var delta=observed[i].subtract(observed[i-1]);
            if (!(delta.distanceToSqr(step)<=.12*.12 && step.dot(delta)>0)) return null;
        }
        double reach=(StormDischarge.RELEASE-DECIDE+flight)/CADENCE;
        var predicted=last.add(step.scale(reach));
        double movement=first.distanceToSqr(predicted);
        if (!(movement>=64 && movement<=400 && last.distanceToSqr(predicted)<=144
                && center.distanceToSqr(predicted)<=radius*radius)) return null;
        var aim=BlockPos.containing(predicted);
        return Vec3.atCenterOf(aim).distanceToSqr(center)<=radius*radius?aim:null;
    }
}
