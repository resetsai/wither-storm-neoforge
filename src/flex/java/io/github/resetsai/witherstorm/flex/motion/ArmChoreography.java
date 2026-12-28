package io.github.resetsai.witherstorm.flex.motion;

/**
 * Independent large-arm motion on the original curved tangents. Input time is accepted
 * game ticks, including partials. Angles are absolute offsets at each arc fraction.
 */
public final class ArmChoreography {
    private ArmChoreography() {}

    private static double ease(double u) {
        u=Math.clamp(u,0,1);
        return u*u*u*(10+u*(6*u-15));
    }

    private static double arc(double t,double a,double b,double c,double d) {
        return t<b ? ease((t-a)/(b-a)):ease((d-t)/(d-c));
    }

    private static double wave(double t,double period,double phase) {
        return Math.sin(t*(2*Math.PI/period)+phase);
    }

    private static double soft(double t,double stop) {
        double x=Math.abs(t)/stop;
        return x<.70 ? t : Math.copySign(stop*(.70+.30*Math.tanh((x-.70)/.30)),t);
    }

    public static StormScore.Bend bend(int group,double s,double clock,double age,
                                       StormScore.Cue cue,double hand,double accent) {
        if (group!=2 && group!=3) throw new IllegalArgumentException("Expected a large arm");
        boolean west=group==2;
        double side=west ? -1:1;
        // Keep the socket and its thick first turn quiet. The broad excursion starts
        // before the midpoint and travels into the returning hook.
        double support=ease((s-.108)/.227);
        double rise=ease((s-(west?.39:.43))/(west?.36:.29));
        double distal=ease((s-.57)/.40);
        double lag=s*s*(2-s);
        double time=clock-(west?84:103)*lag;
        double q=time/(west?353:421)+(west?.76:.21)
                +.058*wave(time,west?617:733,west?1.1:4.7);
        q-=Math.floor(q);
        // Long, held changes of weight ride over independent search and breathing rhythms.
        double sweep=2*arc(q,.028,.41,.53,.962)-1;
        double cast=sweep*(.62+.15*wave(time,619,side*1.6))
                +.29*wave(time,west?211:259,west?2.16:4.3);
        double fan=.74*wave(time,west?281:337,west?3.2:.26)
                +.24*wave(clock,west?513:637,1.3);
        double lift=.76*wave(time,west?407:379,west?.2:2.1)
                +.22*wave(time,177,1.25);
        double curl=.70*wave(time-(west?54:69)*lag,west?173:219,west?.7:-1.6)
                +.25*wave(time,131,side);
        if (cue.beat()!=StormScore.Beat.IDLE) {
            boolean hit=cue.beat()==StormScore.Beat.HURT && cue.affected()==group;
            boolean lead=hand==side;
            double offset=lead?0:8;
            double travel=west?27:33;
            // A blow travels back to the socket. Voluntary work leads from the socket.
            // End every delayed phrase before the cue is released into the idle score.
            double elapsed=age-(hit ? (1-lag)*13 : offset+travel*lag);
            double t=elapsed/(StormScore.duration(cue.beat())-(hit ? 13:travel+9));
            double wind=arc(t,0,.25,.26,.62);
            double drive=arc(t,.13,.55,.56,.95);
            double gather=arc(t,.30,.64,.65,.99);
            double settle=arc(t,.53,.76,.77,1);
            double scale=accent*(lead?1:.73);
            double cover=1-.53*scale*arc(t,0,.35,.65,1);
            cast*=cover; fan*=cover; lift*=cover; curl*=cover;
            switch (cue.beat()) {
                case SEARCH -> {
                    cast+=scale*(lead ? 1:-1)*(.78*wind-.74*gather+.4*settle);
                    fan+=scale*(.48*drive-.51*settle);
                    lift+=.79*gather-.54*wind;
                }
                case PULL -> {
                    cast+=scale*(1.15*drive-.62*wind-.34*settle);
                    fan+=scale*(.7*wind-.63*gather+.48*settle);
                    lift+=scale*(-.62*drive+.95*gather);
                    curl+=scale*(1.38*gather-.45*wind);
                }
                case SWEEP -> {
                    cast+=scale*(-.89*wind+1.24*drive-.32*settle);
                    fan+=west ? (lead?1:-.7)*(.76*wind-.93*drive+.58*settle)
                            : hand*(.84*wind-.94*gather+.52*settle);
                    lift+=scale*(.69*wind-.85*drive+.42*settle);
                    curl+=scale*(-.45*drive+1.46*gather);
                }
                case BITE -> {
                    cast+=scale*(.63*drive-.37*wind-.21*settle);
                    lift+=.51*wind-.50*gather;
                    fan+=scale*(-.42*wind+.50*drive);
                    curl+=.81*gather;
                }
                case HURT -> {
                    double shock=arc(t,0,.39,.42,.76)-.35*arc(t,.46,.75,.77,1);
                    double strength=hit?.89:lead?.53:.39;
                    cast-=.58*strength*shock;
                    fan+=(west?1.02:.72)*strength*shock;
                    lift+=(west?-1.1:.67)*strength*shock;
                    curl-=1.28*strength*shock;
                }
                case GUARD -> {
                    double shield=arc(t,0,.39,.61,1);
                    cast+=scale*.93*shield;
                    fan-=scale*.61*shield;
                    lift+=scale*.85*shield;
                    curl+=.93*gather;
                }
                case MOVE -> {
                    double stream=arc(t,0,.43,.54,.91);
                    cast+=scale*(-1.09*stream+.46*settle);
                    fan+=.72*stream-.63*settle;
                    lift+=.48*wind-.61*gather;
                    curl+=.86*wind-.77*gather;
                }
                default -> { }
            }
        }
        // The west arm climbs steeply, then doubles back in X. The east arm first
        // runs forward, then returns in Z. Redistribute the rotation across those
        // turns so the upper and lower portions don't cancel one another.
        double yaw,pitch,roll;
        if (west) {
            yaw=(23-40*rise)*cast+4*fan-8*distal*curl;
            pitch=-(9+14*rise)*cast+7*lift+7*distal*curl;
            roll=1+8*rise+17*fan-11*cast-5*lift+9*distal*curl;
            // Carry the high hook outboard as it sweeps behind the shell.
            double floor=(1+18*ease((.88-cast)/1.56)-13*ease((cast-.05)/.91))*(.64+.36*rise);
            roll=(roll+floor+Math.hypot(roll-floor,9))*.5;
        } else {
            yaw=8-19*rise-16*cast+10*fan*(1-2*rise)+8*distal*curl;
            pitch=2-10*rise-13*cast+15*lift*(1-1.9*rise)-9*distal*curl;
            roll=-4-5*rise+6*cast-10*fan+8*lift-8*distal*curl;
            // Keep the returning elbow to the east of the upper shelves.
            double ceil=1-12*rise;
            roll=(roll+ceil-Math.hypot(roll-ceil,6))*.5;
        }
        return new StormScore.Bend(soft(yaw*support,30),soft(pitch*support,30),soft(roll*support,34),1);
    }
}
