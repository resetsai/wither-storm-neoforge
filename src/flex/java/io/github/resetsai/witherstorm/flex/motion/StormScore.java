package io.github.resetsai.witherstorm.flex.motion;

import java.util.Objects;

/**
 * Deterministic additive performance for a +Z model. Time is accepted game ticks, including
 * render partials. Angles are degrees about +Y, -X, +Z. This track has no authority over hits.
 */
public final class StormScore {
    private StormScore() {}

    public enum Beat { IDLE, SEARCH, PULL, SWEEP, BITE, HURT, GUARD, MOVE }

    public record Cue(Beat beat,double start,int lead,double yaw,double pitch,int affected,long seed) {
        public Cue {
            Objects.requireNonNull(beat);
            if (!Double.isFinite(start) || !Double.isFinite(yaw) || !Double.isFinite(pitch)
                    || lead<0 || lead>2 || affected< -1 || affected>20)
                throw new IllegalArgumentException("Invalid body cue");
        }
    }

    /** Relative to each individual head's neutral axes. Gape is absolute opening in [0,1]. */
    public record Head(double yaw,double pitch,double roll,double gape,double charge,double power) {}
    /** Rotate a rest tangent once by these angles. Never accumulate the angles along the branch. */
    public record Bend(double yaw,double pitch,double roll,double stretch) {}

    private static final Cue IDLE=new Cue(Beat.IDLE,0,1,0,0,-1,0);
    private static final Bend STRAIGHT=new Bend(0,0,0,1);
    public static Cue idle() { return IDLE; }

    public static int duration(Beat beat) {
        return switch (beat) {
            case IDLE -> 0;
            case SEARCH -> 218;
            case PULL -> 184;
            case SWEEP -> 222;
            case BITE -> 122;
            case HURT -> 120;
            case GUARD -> 158;
            case MOVE -> 244;
        };
    }

    public static Pose sample(double ticks,Cue cue) {
        if (!Double.isFinite(ticks)) throw new IllegalArgumentException("Invalid clock");
        double t=ticks-cue.start;
        if (!(t>0 && t<duration(cue.beat))) return new Pose(ticks,IDLE,0);
        return new Pose(ticks,cue,t);
    }

    /** A superseded head loses attack permission immediately. Branches retain their inertia. */
    public static final int INTERRUPT_TICKS=32;
    public static Pose interrupt(double ticks,Cue previous,Cue next) {
        if (ticks<next.start) return sample(ticks,previous);
        var to=sample(ticks,next);
        if (ticks>=next.start+INTERRUPT_TICKS) return to;
        return new Pose(sample(ticks,previous),to,ticks-next.start);
    }

    private static double ease(double u) {
        if (u<=0) return 0;
        if (u>=1) return 1;
        return u*u*u*(10+u*(6*u-15));
    }

    /** Quintic with zero first and second derivatives at the joins. */
    private static double arc(double t,double a,double b,double c,double d) {
        if (t<=a || t>=d) return 0;
        if (t<b) return ease((t-a)/(b-a));
        return t<=c ? 1 : ease((d-t)/(d-c));
    }

    private static double wave(double t,double period,double phase) {
        return Math.sin(t*(2*Math.PI/period)+phase);
    }

    private static double mix(double a,double b,double t) { return a+(b-a)*t; }

    // Keep fine movement linear while easing excursions near the stops.
    private static double limit(double x,double stop) {
        double free=stop*.8;
        if (Math.abs(x)<=free) return x;
        double width=stop-free;
        return Math.copySign(free+width*Math.tanh((Math.abs(x)-free)/width),x);
    }

    private static int side(int group) {
        return switch (group) {
            case 2,4,5,6,10,11,16,18 -> -1;
            case 3,7,8,9,14,15,17,19,20 -> 1;
            default -> 0;
        };
    }

    public static final class Pose {
        private final double dx,dy,dz,yaw,pitch,roll;
        private final Head[] heads=new Head[3];
        private final Cue cue;
        private final double clock,age,hand,accent;
        private final Pose before,after;
        private final double blend;

        private Pose(Pose a,Pose b,double elapsed) {
            before=a; after=b; blend=elapsed;
            double t=ease(elapsed/22);
            cue=b.cue; clock=b.clock; age=b.age; hand=b.hand; accent=b.accent;
            dx=mix(a.dx,b.dx,t); dy=mix(a.dy,b.dy,t); dz=mix(a.dz,b.dz,t);
            yaw=mix(a.yaw,b.yaw,t); pitch=mix(a.pitch,b.pitch,t); roll=mix(a.roll,b.roll,t);
            for (int i=0;i<3;i++) {
                Head x=a.heads[i],y=b.heads[i];
                t=ease(elapsed/(cue.affected/2==5+i?14:19));
                heads[i]=new Head(mix(x.yaw,y.yaw,t),mix(x.pitch,y.pitch,t),mix(x.roll,y.roll,t),
                        mix(x.gape,y.gape,t),mix(x.charge,y.charge,t),y.power);
            }
        }

        private Pose(double ticks,Cue action,double t) {
            before=after=null;
            blend=0;
            clock=ticks; cue=action; age=t;
            int lane=cue.beat==Beat.HURT ? side(cue.affected) : cue.lead-1;
            hand=lane!=0 ? lane : Math.abs(cue.yaw)>1 ? Math.signum(cue.yaw) : (cue.seed&1)==0 ? -1 : 1;
            accent=.90+.10*((cue.seed>>>1)&255)/255.;
            // The body floats continuously, even between two cues with unrelated seeds.
            double x=26*wave(clock,317,0)+8*wave(clock,151,1.9);
            double y=39*wave(clock,211,.8)+12*wave(clock,317,2.4);
            double z=19*wave(clock,227,1.2)+6*wave(clock,139,.3);
            double a=1.38*wave(clock,317,.56)+.48*wave(clock,163,2.2);
            double b=1.07*wave(clock,211,-.3)+.37*wave(clock,229,1.5);
            double r=-1.42*wave(clock,317,-.4)+.38*wave(clock,191,1.2);
            switch (cue.beat) {
                case SEARCH -> {
                    double turn=arc(t,5,62,69,117)-.78*arc(t,80,140,155,218);
                    x+=43*hand*turn; a+=4.2*hand*turn; r-=2.55*hand*turn;
                    b-=2.25*arc(t,21,81,119,198);
                }
                case PULL -> {
                    // Advance before the brightest interval. Hold the optical platform still
                    // while the branches continue to pull, then let its weight settle backwards.
                    double draw=arc(t,0,23,24,51), steady=arc(t,19,49,130,161), haul=arc(t,129,157,158,184);
                    x=mix(x-9*hand*haul,4*hand+.72*wave(t,97,.2),steady);
                    y=mix(y+16*draw+18*haul,-8+1.3*wave(t,127,1),steady);
                    z=mix(z-31*draw-15*haul,39+2.1*wave(t,149,2),steady);
                    a=(a-.57*hand*draw)*(1-steady); b=(b+1.05*draw+.74*haul)*(1-steady);
                    r=(r-.68*hand*draw)*(1-steady);
                }
                case SWEEP -> {
                    double turn=-arc(t,0,61,73,141)+arc(t,90,160,169,222);
                    x+=hand*82*turn; a+=hand*6.6*turn; r-=hand*3.84*turn;
                    y-=46*arc(t,62,115,126,180); z+=79*arc(t,48,105,143,206);
                }
                case BITE -> {
                    double cock=arc(t,0,32,34,65), snap=arc(t,33,67,70,111);
                    y+=28*cock-43*snap; z+=-52*cock+109*snap;
                    b+=2.05*cock-2.65*snap; r+=hand*(.96*cock-1.51*snap);
                    a+=hand*1.72*snap;
                }
                case HURT -> {
                    double jolt=arc(t,0,23,26,65)-.39*arc(t,38,77,80,120);
                    x-=hand*35*jolt; y-=25*jolt; z-=43*jolt;
                    a-=hand*1.45*jolt; b+=1.5*jolt; r+=hand*2.1*jolt;
                }
                case GUARD -> {
                    double brace=arc(t,3,44,100,158);
                    y-=27*brace; z-=19*brace; b-=1.4*brace; r+=hand*.73*brace;
                }
                case MOVE -> {
                    double shift=arc(t,0,85,146,244), coast=arc(t,103,169,178,236);
                    double turn=Math.clamp(cue.yaw/18.,-1,1);
                    x+=turn*116*shift; y+=64*shift-48*coast; z+=191*shift;
                    a+=turn*6.35*shift; b+=-3.1*shift+2.6*coast; r-=turn*4.3*shift;
                }
                default -> { }
            }
            dx=x; dy=y; dz=z; yaw=a; pitch=b; roll=r;
            for (int i=0;i<3;i++) heads[i]=perform(i);
        }

        public double clock() { return clock; }
        public double dx() { return dx; }
        public double dy() { return dy; }
        public double dz() { return dz; }
        public double yaw() { return yaw; }
        public double pitch() { return pitch; }
        public double roll() { return roll; }
        double sanctum(int group,Beat beat) {
            if (before!=null) return mix(before.sanctum(group,beat),after.sanctum(group,beat),
                    ease(blend/(group==cue.affected ? 17 : 19)));
            if (cue.beat!=beat) return 0;
            double delay=(group*7)%17;
            return arc((age-delay)/(duration(beat)-17),0,.39,.57,1);
        }
        public Head head(int i) { return heads[i]; }

        private Head perform(int i) {
            // Different periods, breath phases and attention shifts for the three head mounts.
            double h=clock+i*31, phase=i*2.13;
            double y=3.3*wave(h,187+i*17,phase)+1.4*wave(h,93+i*8,.6);
            double p=2.2*wave(h,153+i*14,1.3)+.88*wave(h,72+i*9,phase);
            double r=1.6*wave(h,161+i*7,1.9)+.8*wave(h,115,phase);
            double jaw=(i==1?.48:.164)+.086*wave(h,138+i*13,1)+.038*wave(h,71+i*9,phase);
            double eye=.08+.026*wave(h,92+i*9,.4), power=0;
            // A glancing fix, a pause and a smaller check on return. Idle attention is not
            // keyed to a cue seed, so changing the seed between actions never resets the eyes.
            double q=(clock+123*i)/(251+i*47.);
            double u=q-Math.floor(q);
            double glance=arc(u,.04,.16,.24,.39), check=arc(u,.30,.42,.46,.60);
            double glanceSide=i==0?-1:1;
            y+=glanceSide*(5.2*glance-3.1*check);
            p+=i==1 ? -2.7*glance+1.6*check : 2.4*glance-1.6*check;
            r-=glanceSide*(1.9*glance-.8*check);
            eye+=.105*glance+.05*check;
            jaw+=.125*check+.054*glance;
            boolean lead=i==cue.lead;
            double offset=lead ? 0 : (i+3-cue.lead)%3==1 ? 8 : 15;
            double t=age-offset;
            double aim=Math.clamp(cue.yaw,-18,18), elevation=Math.clamp(cue.pitch,-12,12);
            // Followers turn along the lead, so the necks tend to stay in separate lanes.
            double weight=lead ? 1 : (Math.abs(i-cue.lead)==1?.67:.34);
            switch (cue.beat) {
                case SEARCH -> {
                    double near=arc(t,0,34,55,96), far=arc(t,57,112,137,182), settle=arc(t,117,166,171,202);
                    y+=hand*accent*weight*(12*near-10*far)+.48*aim*weight*settle;
                    p+=weight*(-5*near+4*far+.61*elevation*settle);
                    r+=hand*weight*(-4*near+3*far);
                    eye+=.21*weight*(near+far); jaw+=.14*weight*far;
                }
                case PULL, SWEEP, BITE -> {
                    boolean bite=cue.beat==Beat.BITE, sweep=cue.beat==Beat.SWEEP;
                    double hold=sweep ? arc(t,0,54,164,206)
                            : bite ? arc(t,0,35,69,106) : arc(t,0,46,132,168);
                    double load=sweep ? arc(t,7,47,54,84)
                            : bite ? arc(t,0,29,34,57) : arc(t,0,21,23,48);
                    double recoil=sweep ? arc(t,153,176,178,205)
                            : bite ? arc(t,61,78,79,106) : arc(t,131,148,149,168);
                    double pan=sweep ? hand*accent*(2*ease((t-73)/94)-1) : 0;
                    double gaze=weight*((sweep?.73:1)*aim+9.6*pan);
                    y=mix(y,gaze,hold)+hand*weight*(-3*load+1.8*recoil);
                    if (!lead) y+=glanceSide*(3.3*glance-2.1*check)*hold;
                    p=mix(p,elevation*weight,hold)+weight*((bite?6.7:3.4)*load-3.1*recoil);
                    r=mix(r,weight*(1.9*pan+hand*.75),hold)+hand*weight*(3.3*load-3*recoil);
                    if (lead) {
                        if (bite) {
                            // Close once along a single C2 arc. Avoid blending the closing
                            // jaw twice, which used to spend its speed before contact.
                            if (t<=51) jaw=mix(jaw,1,ease((t-13)/31));
                            else if (t<65) jaw=mix(1,.012,ease((t-51)/14));
                            else jaw=mix(jaw,.012,arc(t,51,65,79,114));
                            eye+=.34*arc(t,14,44,53,79);
                            power=arc(t,60,65,69,75);
                        } else {
                            double charge=sweep ? arc(t,27,73,151,190) : arc(t,19,60,118,149);
                            jaw=mix(jaw,.96,sweep ? arc(t,10,66,158,207) : arc(t,11,60,128,171));
                            eye=mix(eye,1,charge);
                            power=sweep ? arc(t,83,95,149,161) : arc(t,68,76,116,128);
                        }
                    } else {
                        jaw=mix(jaw,.16+.22*weight,hold);
                        eye+=.28*weight*hold;
                    }
                }
                case HURT -> {
                    boolean local=cue.affected/2==5+i;
                    double j=age-(local?0:6+4*Math.abs(i-cue.lead));
                    double shock=arc(j,0,15,17,45), rebound=arc(j,26,58,60,102);
                    double strength=local?1:lead?.7:.45;
                    y-=strength*hand*(10*shock-4.1*rebound);
                    p+=strength*(8*shock-5*rebound);
                    r+=strength*hand*(7*shock-3*rebound);
                    jaw=mix(jaw,.76,strength*shock);
                    jaw=mix(jaw,.034,rebound);
                    eye*=1-.85*shock;
                }
                case GUARD -> {
                    double close=arc(t,0,39,86,142);
                    y=mix(y,(i-1)*5.5+aim*.42,close);
                    p=mix(p,-7+elevation*.32,close);
                    r=mix(r,(1-i)*3.25,close);
                    jaw=mix(jaw,.055,close); eye+=close*.31;
                }
                case MOVE -> {
                    double watch=arc(t,0,57,139,220);
                    y=mix(y,aim*weight*.82,watch); p=mix(p,elevation*.58+2,watch);
                    r+=weight*(2.1*wave(t,149,1.2)-1.9*hand)*watch;
                    jaw=mix(jaw,.22,watch);
                }
                default -> { }
            }
            return new Head(limit(y,24),limit(p,17),limit(r,11),jaw,eye,power);
        }

        /** Branch IDs are the zero-based indices of the authored volume groups. */
        public Bend bend(int group,double s) {
            if (!Double.isFinite(s)) throw new IllegalArgumentException("Invalid branch distance");
            boolean inner=group>=16 && group<=20;
            if (s<=0 || !inner && (group<2 || group>9)) return STRAIGHT;
            s=Math.min(s,1);
            if (before!=null) {
                var a=before.bend(group,s);
                var b=after.bend(group,s);
                double span=group<4 ? 32 : group==cue.affected ? 17 : inner ? 19 : 26;
                double t=ease(blend/span);
                return new Bend(mix(a.yaw,b.yaw,t),mix(a.pitch,b.pitch,t),
                        mix(a.roll,b.roll,t),mix(a.stretch,b.stretch,t));
            }
            if (group==2 || group==3) return ArmChoreography.bend(group,s,clock,age,cue,hand,accent);
            int side=side(group);
            double distal=ease((s-.46)/.54);
            double root=ease((s-.07)/(inner?.61:.56))*(.77+.23*distal);
            double lag=s*s*(2-s);
            double period=switch (group) {
                case 4 -> 167;
                case 5 -> 207;
                case 6 -> 143;
                case 7 -> 194;
                case 8 -> 156;
                case 9 -> 181;
                case 16 -> 107;
                case 17 -> 137;
                case 18 -> 121;
                case 19 -> 99;
                default -> 149;
            };
            // Each branch carries a slow twist and a shorter reflected wave toward the tip.
            double phase=group*2.39996323;
            double swing=wave(clock,period,phase-3.1*lag);
            double flutter=wave(clock,period*.49,phase*.63-5.8*lag);
            double breath=wave(clock,169,.8-1.6*lag);
            // Give the six belly arms different jobs even during idle. The pair behind the
            // massive roots mostly fans out sideways. The three front tips reach farther.
            double gain=switch (group) {
                case 4,7,9 -> 2.45;
                case 5 -> 2.25;
                case 6,8 -> 1.94;
                case 16,20 -> 1.51;
                default -> 1.29;
            };
            double a=gain*(4.9*swing+1.6*flutter+side*1.1*breath);
            double b=gain*(4.6*wave(clock,period*1.13,phase-.8-3.4*lag)-1.2*breath+1.4*distal*flutter);
            double r=gain*(4.1*wave(clock,period*.91,phase+.7-3.9*lag)-1.8*flutter);
            // A second time scale gives the middle of a whip its own weight. The last
            // third counters that motion before following through. Keep the rear pair low.
            if (!inner) {
                double carry=wave(clock,period*1.72,phase+.8-2.85*lag);
                double fling=wave(clock,period*.76,phase-4.9*lag);
                double base=(group==6 || group==8) ? .56:1;
                r+=side*base*(8.1*carry+distal*6.4*fling);
                b+=base*(6.1*carry-4.8*distal*fling);
                a+=base*side*distal*4.4*fling;
            }
            double strain=.004*breath+.003*flutter;
            // Unassigned tips search, pause and curl. Offset both the start and the interval
            // independently, so neighbouring tips do not meet on a shared beat every cycle.
            double cycle=period*1.67+group*3;
            double q=(clock+79*group-(inner?14:35)*lag)/cycle;
            double u=q-Math.floor(q);
            double seek=arc(u,.03,.24,.31,.52), hook=arc(u,.26,.45,.5,.72);
            double probe=inner ? 1.12 : group==6 || group==8 ? 1.63 : 2.06;
            a-=side*probe*(6.4*seek-2.6*hook);
            b+=probe*(inner?-1:1)*(5.1*seek-3.4*hook);
            r+=side*probe*distal*(8.1*hook-3.1*seek);
            strain+=probe*(.005*seek-.006*hook);

            if (cue.beat!=Beat.IDLE) {
                boolean wounded=cue.beat==Beat.HURT && cue.affected==group;
                double order=group==7 ? .95 : ((group*7+3)%11)/11.;
                double distance=inner ? 12 : 23;
                double start=(side==hand?0:6)+order*5;
                // A direct blow propagates toward the root. Voluntary work travels to the free end.
                double delay=wounded ? (1-lag)*9 : start+distance*lag;
                double t=(age-delay)/(duration(cue.beat)-(inner?23:34));
                double wind=arc(t,0,.19,.22,.44);
                double push=arc(t,.19,.45,.56,.81);
                double fold=arc(t,.36,.60,.66,.92);
                double settle=arc(t,.61,.8,.82,1);
                double recoil=push-.51*wind-.36*settle;
                if (inner) {
                    // Raked inwards at different depths above the core, then returned in sequence.
                    int row=group<=17 ? 1 : -1;
                    double brace=switch (cue.beat) {
                        case GUARD -> 1;
                        case HURT -> cue.affected==1 || cue.affected>=16 ? .87 : .39;
                        case BITE -> .35;
                        case PULL -> .29;
                        case SWEEP -> .24;
                        case MOVE -> .19;
                        default -> .12;
                    };
                    double lock=arc(t,.025,.32,.61,.97);
                    double turn=brace*(16*lock-4*wind+7*distal*fold);
                    a-=row*side*turn*.62;
                    b+=row*brace*(8*lock-3.5*settle);
                    r+=side*turn;
                    strain-=.013*brace*lock;
                    if (wounded) {
                        double sting=arc(t,0,.15,.16,.47);
                        a+=side*15*sting; r-=side*25*sting; strain-=.017*sting;
                    }
                } else {
                    // The rear whips have an upward rest tangent near the tip. Reverse pitch
                    // through the rise, so a forward cast does not pull the upper half backwards.
                    double rise=switch (group) {
                        case 6,8 -> ease((s-.5)/.42);
                        default -> 0;
                    };
                    double effort=accent*(side==hand ? 1 : .79);
                    double turn=0, reach=0, lift=0, curl=0;
                    switch (cue.beat) {
                        case SEARCH -> {
                            turn=hand*(4.9*wind-5.6*fold);
                            lift=3*recoil;
                            curl=3.3*settle;
                        }
                        case PULL -> {
                            reach=effort*(15*recoil+6*fold);
                            lift=effort*(-5*wind+6*push+3*settle);
                            curl=effort*(19*fold-6*wind-3.2*settle);
                            strain+=effort*(.018*push-.017*fold-.006*wind);
                        }
                        case SWEEP -> {
                            double lash=arc(t,.16,.54,.60,.89);
                            turn=hand*(11*wind-13*lash+4.3*settle);
                            reach=effort*(9*push-4*wind);
                            lift=-hand*side*(7*lash-5*wind);
                            curl=effort*(13*fold-6*settle);
                            strain+=.012*recoil;
                        }
                        case BITE -> {
                            reach=effort*(8.5*push-5*wind-2.7*settle);
                            curl=effort*(13*fold-4*wind);
                            lift=effort*4.2*recoil;
                            strain+=effort*(.013*push-.016*fold);
                        }
                        case HURT -> {
                            double shock=arc(t,0,.28,.31,.64)-.39*arc(t,.47,.73,.75,1);
                            double f=wounded ? .84 : (side==hand?.45:.25);
                            reach=-12*f*shock;
                            lift=-8*f*shock;
                            curl=19*f*shock;
                            strain-=.027*f*shock;
                        }
                        case GUARD -> {
                            double shield=arc(t,0,.38,.61,.98);
                            reach=effort*8*shield;
                            lift=7.6*shield;
                            curl=16*shield+3*fold;
                            strain-=.009*shield;
                        }
                        case MOVE -> {
                            double drag=arc(t,0,.32,.43,.78);
                            reach=-11*drag+6*settle;
                            turn=-5*hand*drag;
                            lift=-3*recoil;
                            curl=7*wind-5*fold;
                            strain+=.012*drag-.006*settle;
                        }
                        default -> { }
                    }
                    double scale=group==6 || group==8 ? 1.06 : 1.46;
                    a+=scale*(turn-side*reach*(.96-.42*rise)+side*.36*distal*curl);
                    b+=scale*(reach*(1-2*rise)+.33*turn+distal*.47*curl);
                    r+=scale*side*(lift+distal*curl);
                }
            }
            return new Bend(limit(a*root,30),limit(b*root,30),limit(r*root,34),
                    inner ? 1 : 1+limit(strain*root,.04));
        }
    }
}
