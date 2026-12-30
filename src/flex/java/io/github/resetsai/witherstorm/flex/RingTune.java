package io.github.resetsai.witherstorm.flex;

import net.minecraft.world.phys.Vec3;

/**
 * Live art-tuning knobs for the five-tier ring. Defaults match the Phase 2 disk.
 * Out-of-range writes are rejected so a capture session cannot break step or packet bounds.
 */
final class RingTune {
    static final int N_MAX_MIN=16, N_MAX_MAX=1024;
    static final int COOL_MIN=40, COOL_MAX=1200;
    static final int SHRINK_MIN=2, SHRINK_MAX=40;
    static final double TILT_MIN=Math.toRadians(4), TILT_MAX=Math.toRadians(28);
    static final double PRECESS_MIN=2_000, PRECESS_MAX=48_000;
    static final double WAVE_AMP_MIN=0.05, WAVE_AMP_MAX=0.45;
    static final double WAKE_AMP_MIN=0.04, WAKE_AMP_MAX=0.20;
    static final double PARTICLE_MIN=48, PARTICLE_MAX=256;
    static final double SEE_MIN=64, SEE_MAX=4096;

    private static int nMax=256;
    private static int coolTicks=240;
    private static int shrinkTicks=8;
    private static int cooldown=80;
    private static double tilt=Math.toRadians(15);
    private static double precess=12_000;
    private static double waveAmp=0.28;
    private static double wakeAmp=0.18;
    private static double particleDistance=96;
    private static double seeDistance=128;
    private static float shatterScale=0.55f;
    private static final double[] RADIAL={1.00,1.09,1.18,1.27,1.36};
    private static final double[] QUOTA={0.12,0.16,0.20,0.24,0.28};

    static int nMax() { return nMax; }
    static int coolTicks() { return coolTicks; }
    static int shrinkTicks() { return shrinkTicks; }
    static int cooldown() { return cooldown; }
    static double tilt() { return tilt; }
    static double precess() { return precess; }
    static double waveAmp() { return waveAmp; }
    static double wakeAmp() { return wakeAmp; }
    static double particleDistance() { return particleDistance; }
    static float shatterScale() { return shatterScale; }
    static double seeDistance() { return seeDistance; }
    static boolean seeDistance(double value) {
        if (!Double.isFinite(value) || value<SEE_MIN || value>SEE_MAX) return false;
        seeDistance=value;
        return true;
    }
    static double radial(int layer) { return RADIAL[layer]; }
    static double quota(int layer) { return QUOTA[layer]; }

    static boolean nMax(int value) {
        if (value<N_MAX_MIN || value>N_MAX_MAX) return false;
        nMax=value;
        return true;
    }

    static boolean coolTicks(int value) {
        if (value<COOL_MIN || value>COOL_MAX) return false;
        coolTicks=value;
        return true;
    }

    static boolean shrinkTicks(int value) {
        if (value<SHRINK_MIN || value>SHRINK_MAX) return false;
        shrinkTicks=value;
        return true;
    }

    static boolean cooldown(int value) {
        if (value<20 || value>200) return false;
        cooldown=value;
        return true;
    }

    static boolean tilt(double value) {
        if (!Double.isFinite(value) || value<TILT_MIN || value>TILT_MAX) return false;
        double old=tilt;
        tilt=value;
        if (!fullScaleSafe()) { tilt=old; return false; }
        return true;
    }

    static boolean precess(double value) {
        if (!Double.isFinite(value) || value<PRECESS_MIN || value>PRECESS_MAX) return false;
        double old=precess;
        precess=value;
        if (!fullScaleSafe()) { precess=old; return false; }
        return true;
    }

    static boolean waveAmp(double value) {
        if (!Double.isFinite(value) || value<WAVE_AMP_MIN || value>WAVE_AMP_MAX) return false;
        double old=waveAmp;
        waveAmp=value;
        if (!fullScaleSafe()) { waveAmp=old; return false; }
        return true;
    }

    static boolean wakeAmp(double value) {
        if (!Double.isFinite(value) || value<WAKE_AMP_MIN || value>WAKE_AMP_MAX) return false;
        double old=wakeAmp;
        wakeAmp=value;
        if (!fullScaleSafe()) { wakeAmp=old; return false; }
        return true;
    }

    static boolean particleDistance(double value) {
        if (!Double.isFinite(value) || value<PARTICLE_MIN || value>PARTICLE_MAX) return false;
        particleDistance=value;
        return true;
    }

    static boolean shatterScale(float value) {
        if (!Float.isFinite(value) || value<0.25f || value>0.85f) return false;
        shatterScale=value;
        return true;
    }

    static boolean radial(int layer,double value) {
        if (layer<0 || layer>=RADIAL.length || !Double.isFinite(value) || value<0.8 || value>1.8) return false;
        if (layer>0 && value<=RADIAL[layer-1]+0.04) return false;
        if (layer+1<RADIAL.length && value>=RADIAL[layer+1]-0.04) return false;
        double old=RADIAL[layer];
        RADIAL[layer]=value;
        if (!fullScaleSafe()) { RADIAL[layer]=old; return false; }
        return true;
    }

    /** Peak R=4096 step, plus one wake-ramp tick and one seismic tick, must stay strictly below 1. */
    static boolean fullScaleSafe() {
        double wakeStep=wakeAmp*Math.sqrt(1+0.35*0.35)/RingWave.WAKE_RAMP;
        return fullScalePeak()+wakeStep+seismicStep()<1;
    }

    /** Worst-case single-tick seismic displacement change at facing 1 and layer 0. */
    static double seismicStep() {
        double prev=0, best=0;
        for (int age=0;age<=RingWave.LIFE;age++) {
            double u=age/(double)RingWave.LIFE;
            double env=Math.sin(Math.PI*u)*Math.exp(-1.6*u);
            double mag=waveAmp*env*Math.sqrt(1+0.28*0.28);
            best=Math.max(best,Math.abs(mag-prev));
            prev=mag;
        }
        return best;
    }

    static double fullScalePeak() {
        var center=new Vec3(72,1650,120);
        double scale=4096;
        double peak=0;
        int ticks=(int)Math.ceil(precess);
        for (int i=0;i<16;i++) {
            var id=new java.util.UUID(81173L*i+1,17401L*i+3);
            for (int origin=0;origin<2;origin++) {
                var unit=new FlowPath.Unit(id,0,new Vec3(0.5,0.5,0.5),center)
                        .withLook(RingDisk.look(origin,RingDisk.PHASE_ORBIT));
                var prev=RingDisk.position(unit,center,scale,0);
                for (int t=1;t<=ticks;t++) {
                    var now=RingDisk.position(unit,center,scale,t);
                    peak=Math.max(peak,now.distanceTo(prev));
                    prev=now;
                }
            }
        }
        if (!RingWave.snapshot().active()) {
            for (int k=0;k<8;k++) {
                var unit=new FlowPath.Unit(new java.util.UUID(81173L*k+1,17401L*k+3),0,
                        new Vec3(471.5,-38.5,3000.5+k),center);
                int enter=FlowPath.ingress(unit,center,scale);
                var prev=unit.source();
                for (int t=1;t<=enter+70;t++) {
                    var now=FlowPath.position(unit,center,scale,t);
                    peak=Math.max(peak,now.distanceTo(prev));
                    prev=now;
                }
            }
        }
        return peak;
    }

    static boolean quota(double[] weights) {
        if (weights==null || weights.length!=QUOTA.length) return false;
        double sum=0;
        for (double weight : weights) {
            if (!Double.isFinite(weight) || weight<=0) return false;
            sum+=weight;
        }
        if (Math.abs(sum-1)>1e-6) return false;
        System.arraycopy(weights,0,QUOTA,0,QUOTA.length);
        return true;
    }

    static void reset() {
        nMax=256;
        coolTicks=240;
        shrinkTicks=8;
        cooldown=80;
        tilt=Math.toRadians(15);
        precess=12_000;
        waveAmp=0.28;
        wakeAmp=0.18;
        particleDistance=96;
        seeDistance=128;
        shatterScale=0.55f;
        double[] radial={1.00,1.09,1.18,1.27,1.36};
        double[] quota={0.12,0.16,0.20,0.24,0.28};
        System.arraycopy(radial,0,RADIAL,0,RADIAL.length);
        System.arraycopy(quota,0,QUOTA,0,QUOTA.length);
    }

    private RingTune() {}
}
