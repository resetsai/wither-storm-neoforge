package io.github.resetsai.witherstorm.flex.motion;

import java.util.ArrayList;
import java.util.List;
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
        /** A PULL cue addressing its own mandible uses the same steady mount,
         * without asking the eye for a paid beam. No pose grants a world hit. */
        public boolean discharge() { return beat==Beat.PULL && affected==11+2*lead; }
    }

    /** Relative to each individual head's neutral axes. Gape is absolute opening in [0,1]. */
    public record Head(double yaw,double pitch,double roll,double gape,double charge,double power) {}
    /** Rotate a rest tangent once by these angles. Never accumulate the angles along the branch. */
    public record Bend(double yaw,double pitch,double roll,double stretch) {}

    private static final Cue IDLE=new Cue(Beat.IDLE,0,1,0,0,-1,0);
    private static final Bend STRAIGHT=new Bend(0,0,0,1);
    public static Cue idle() { return IDLE; }

    /** Isolated pressure trial. Keep the bind sockets fixed, but retain a
     * live pose for collision, support and rendering of every moving tooth. */
    public static Pose closure(double tick,int head,double gape) {
        if (!Double.isFinite(tick) || head<0 || head>2 || !(gape>=0 && gape<=1))
            throw new IllegalArgumentException("Invalid closure");
        return new Pose(tick,head,gape);
    }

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
        return sample(ticks,cue,List.of());
    }

    public static Pose sample(double ticks,Cue cue,List<Cue> extras) {
        if (!Double.isFinite(ticks)) throw new IllegalArgumentException("Invalid clock");
        if (extras==null) extras=List.of();
        double t=ticks-cue.start;
        boolean primaryActive=t>0 && t<duration(cue.beat);
        boolean anyExtra=false;
        for (var ec:extras) {
            double et=ticks-ec.start;
            if (et>0 && et<duration(ec.beat)) { anyExtra=true; break; }
        }
        if (!primaryActive && !anyExtra) return new Pose(ticks,IDLE,0,List.of());
        return primaryActive ? new Pose(ticks,cue,t,extras) : new Pose(ticks,IDLE,0,extras);
    }

    /** A superseded head loses attack permission immediately. Branches retain their inertia. */
    public static final int INTERRUPT_TICKS=32;
    /** A revoked lock eases away from its release pose. Advancing a cancelled
     * PULL as the previous cue would still visibly aim into the empty spot. */
    public static Cue withdraw(double ticks,int lead) {
        return new Cue(Beat.IDLE,ticks,lead,0,0,11+lead*2,0);
    }

    public static Pose interrupt(double ticks,Cue previous,Cue next) {
        return interruptAt(ticks,0,previous,next,List.of());
    }

    /** Blend smoothly from a revoked primary cue to a promoted surviving cue starting at switchTick,
     * while preserving original cue start timestamps and independent secondary-head cues. */
    public static Pose interruptAt(double ticks,double switchTick,Cue previous,Cue next,List<Cue> extras) {
        if (extras==null) extras=List.of();
        double pivot=switchTick>0 ? switchTick : next.start;
        if (ticks<pivot) return sample(ticks,previous,extras);
        var to=sample(ticks,next,extras);
        if (ticks>=pivot+INTERRUPT_TICKS) return to;
        if (next.beat==Beat.IDLE && previous.beat==Beat.PULL && next.affected==11+2*previous.lead) {
            var hold=interrupt(next.start,IDLE,previous);
            return new Pose(hold,to,ticks-pivot);
        }
        List<Cue> prevExtras=extras;
        if (switchTick>0 && next.beat==Beat.PULL && !next.discharge() && next.lead!=previous.lead) {
            prevExtras=new ArrayList<>(extras.size()+1);
            prevExtras.add(next);
            for (var c:extras) if (c.lead!=previous.lead) prevExtras.add(c);
        }
        return new Pose(sample(ticks,previous,prevExtras),to,ticks-pivot);
    }

    static double ease(double u) {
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

    static double wave(double t,double period,double phase) {
        return Math.sin(t*(2*Math.PI/period)+phase);
    }

    static double mix(double a,double b,double t) { return a+(b-a)*t; }

    // Keep fine movement linear while easing excursions near the stops.
    static double limit(double x,double stop) {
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

    private static double handedness(Cue cue) {
        int lane=cue.beat==Beat.HURT ? side(cue.affected) : cue.lead-1;
        return lane!=0 ? lane : Math.abs(cue.yaw)>1 ? Math.signum(cue.yaw) : (cue.seed&1)==0 ? -1 : 1;
    }

    /** A lead correction keeps the original wind-up, duration, head, shoulder
     * and seed. A different shoulder would move the whole body by eight units. */
    public static boolean sameMount(Cue start,Cue finish) {
        return start.discharge() && finish.discharge() && start.start==finish.start
                && start.lead==finish.lead && start.seed==finish.seed && handedness(start)==handedness(finish)
                && Math.hypot(start.yaw-finish.yaw,start.pitch-finish.pitch)<=4;
    }

    /** Equal-start discharge cues mean two bearings of the same action. The
     * first 32 ticks already blended out the preceding action. Leave eight more
     * ticks for publication, then arrive six ticks before the mouth releases. */
    public static Cue bearing(double tick,Cue start,Cue finish) {
        if (!sameMount(start,finish)) return finish;
        double age=tick-start.start;
        if (age<=40) return start;
        if (age>=66) return finish;
        double u=ease((age-40)/26);
        return new Cue(start.beat,start.start,start.lead,mix(start.yaw,finish.yaw,u),
                mix(start.pitch,finish.pitch,u),start.affected,start.seed);
    }

    public static final class Pose {
        private final double dx,dy,dz,yaw,pitch,roll;
        private final Head[] heads=new Head[3];
        private final Cue cue;
        private final double clock,age,hand,accent;
        private final Pose before,after;
        private final double blend;
        private final boolean fixedArms;

        boolean fixedArms() { return fixedArms; }

        private Pose(double tick,int head,double gape) {
            before=after=null;
            fixedArms=true;
            dx=dy=dz=yaw=pitch=roll=age=hand=accent=blend=0;
            clock=tick;
            cue=IDLE;
            for (int i=0;i<3;i++) heads[i]=new Head(0,0,0,i==head?gape:i==1?1:0,0,0);
        }

        private Pose(Pose a,Pose b,double elapsed) {
            fixedArms=false;
            before=a; after=b; blend=elapsed;
            double t=ease(elapsed/INTERRUPT_TICKS);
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

        private static Cue extraFor(List<Cue> extras,int head) {
            for (var c:extras) if (c.lead()==head) return c;
            return null;
        }

        private Pose(double ticks,Cue action,double t,List<Cue> extras) {
            fixedArms=false;
            before=after=null;
            blend=0;
            clock=ticks; cue=action; age=t;
            hand=handedness(cue);
            accent=.90+.10*((cue.seed>>>1)&255)/255.;
            var body=StormBody.sample(clock,cue,hand,accent);
            dx=body.dx(); dy=body.dy(); dz=body.dz();
            yaw=body.yaw(); pitch=body.pitch(); roll=body.roll();
            for (int i=0;i<3;i++) {
                var ec=extraFor(extras,i);
                if (ec!=null && ec.beat()==Beat.PULL && !ec.discharge()) {
                    double et=clock-ec.start();
                    if (et>0 && et<duration(ec.beat())) {
                        heads[i]=StormHeads.sample(i,clock,ec,et,hand,accent);
                        continue;
                    }
                }
                heads[i]=StormHeads.sample(i,clock,cue,age,hand,accent);
            }
            StormHeads.coordinate(heads,cue,age);
        }

        public double clock() { return clock; }
        /** The envelope can bridge actions even though the old attack authority ends immediately. */
        public StormRhythm rhythm() {
            return rhythm(0);
        }
        StormRhythm rhythm(double lag) {
            if (before==null) {
                var gaze=StormRhythm.sample(clock-lag,cue);
                double left=duration(cue.beat)-age;
                if (lag==0 || cue.beat==Beat.IDLE || left>=72) return gaze;
                // Bring delayed impulses back to the same rest boundary as the
                // leader. The ambient glance keeps its delay across cue changes.
                var pulse=StormRhythm.sample(clock-lag*ease(left/72),cue);
                return new StormRhythm(pulse.notice(),pulse.wind(),pulse.strike(),pulse.settle(),
                        gaze.glance(),gaze.nod());
            }
            var x=before.rhythm(lag);
            var y=after.rhythm(lag);
            double u=ease(blend/22);
            return new StormRhythm(mix(x.notice(),y.notice(),u),mix(x.wind(),y.wind(),u),
                    mix(x.strike(),y.strike(),u),mix(x.settle(),y.settle(),u),x.glance(),x.nod());
        }
        // Keep the travel time down a long arm constant. Compressing a heavy
        // wrist into the end of a short bite would cause a second acceleration.
        double armLoad(double lag) {
            if (before!=null)
                return mix(before.armLoad(lag),after.armLoad(lag),ease(blend/INTERRUPT_TICKS));
            if (cue.beat==Beat.IDLE || age<=lag) return 0;
            var r=StormRhythm.sample(clock-lag,cue);
            double load=.16*r.notice()+.70*r.wind()-.96*r.strike()+.29*r.settle();
            return load*ease((duration(cue.beat)-age)/24);
        }

        public double dx() { return dx; }
        public double dy() { return dy; }
        public double dz() { return dz; }
        public double yaw() { return yaw; }
        public double pitch() { return pitch; }
        public double roll() { return roll; }
        double sanctum(int group,Beat beat) {
            if (before!=null) return mix(before.sanctum(group,beat),after.sanctum(group,beat),
                    ease(blend/(group==cue.affected ? 28 : INTERRUPT_TICKS)));
            if (cue.beat!=beat) return 0;
            double delay=(group*7)%17;
            return arc((age-delay)/(duration(beat)-17),0,.39,.57,1);
        }
        public Head head(int i) { return heads[i]; }

        /** Branch IDs are the zero-based indices of the authored volume groups. */
        public Bend bend(int group,double s) {
            if (!Double.isFinite(s)) throw new IllegalArgumentException("Invalid branch distance");
            if (fixedArms) return STRAIGHT;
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
            double root=ease((s-(inner?.07:.04))/(inner?.61:.28))*((inner?.77:.82)+(inner?.23:.18)*distal);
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
                case 4,7,9 -> 2.75;
                case 5 -> 2.60;
                case 6,8 -> 2.35;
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
