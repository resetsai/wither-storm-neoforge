package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;

/** Time landmarks shared by limbs, torso and heads. No phase grants a hit. */
public record StormRhythm(double notice,double wind,double strike,double settle,double glance,double nod) {
    private static double ease(double u) {
        if (u<=0) return 0;
        if (u>=1) return 1;
        return u*u*u*(10+u*(6*u-15));
    }

    static double arc(double t,double a,double b,double c,double d) {
        if (t<=a || t>=d) return 0;
        if (t<b) return ease((t-a)/(b-a));
        return t<=c ? 1:ease((d-t)/(d-c));
    }

    static double noise(long n) {
        long bits=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        bits=(bits^(bits>>>27))*0x94d049bb133111ebL;
        return ((bits^(bits>>>31))>>>11)*0x1.0p-53;
    }

    public static StormRhythm sample(double clock,Cue cue) {
        if (!Double.isFinite(clock)) throw new IllegalArgumentException("Invalid score time");
        double t=clock-cue.start();
        // Both glances close before the next hash interval, including negative pre-roll.
        long epoch=(long)Math.floor(clock/386);
        double v=clock-epoch*386.-18-61*noise(epoch*17+2);
        double sign=noise(epoch*17+3)>.5 ? 1:-1;
        double inspect=arc(v,0,49,71,146), check=arc(v,154,187,209,272);
        double glance=sign*((.68+.32*noise(epoch*17+4))*inspect-.72*noise(epoch*17+5)*check);
        double nod=(1.68*noise(epoch*17+6)-.95)*arc(v,12,65,84,156)
                -(.18+.55*noise(epoch*17+7))*arc(v,170,213,225,279);
        double notice,wind,strike,settle;
        switch (cue.beat()) {
            case PULL -> {
                notice=arc(t,0,13,22,44); wind=arc(t,0,24,28,55);
                strike=arc(t,51,76,116,132); settle=arc(t,121,149,155,183);
            }
            case SWEEP -> {
                notice=arc(t,0,14,22,57); wind=arc(t,8,51,62,86);
                strike=arc(t,72,95,149,164); settle=arc(t,144,178,184,220);
            }
            case BITE -> {
                notice=arc(t,0,10,18,42); wind=arc(t,2,32,38,61);
                strike=arc(t,48,65,69,76); settle=arc(t,67,86,91,121);
            }
            case HURT -> {
                notice=arc(t,0,7,10,22); wind=arc(t,1,12,15,37);
                strike=arc(t,5,21,24,49); settle=arc(t,31,69,78,120);
            }
            case SEARCH -> {
                notice=arc(t,0,21,33,66); wind=arc(t,13,51,67,106);
                strike=arc(t,78,115,128,165); settle=arc(t,145,174,183,216);
            }
            case GUARD -> {
                notice=arc(t,0,16,24,48); wind=arc(t,6,36,47,81);
                strike=arc(t,19,58,87,116); settle=arc(t,84,113,120,158);
            }
            case MOVE -> {
                notice=arc(t,0,21,32,59); wind=arc(t,9,38,56,94);
                strike=arc(t,35,86,142,182); settle=arc(t,128,176,190,242);
            }
            default -> { notice=wind=strike=settle=0; }
        }
        return new StormRhythm(notice,wind,strike,settle,glance,nod);
    }
}
