package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.arc;
import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.noise;
import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

/** Independent optical, jaw and inspection tracks. All angles are relative to the authored mounts. */
final class StormHeads {
    private StormHeads() {}

    // The east cheek sits closer to the centre than the west. When they
    // turn towards each other they'll share a glance rather than cross
    // noses. During a task the follower yields to the appointed eye.
    static void coordinate(Head[] heads,Cue cue,double age) {
        Head c=heads[1], e=heads[2];
        double excess=c.yaw()-e.yaw()-10;
        if (excess<=0) return;
        double give=excess-6.5*Math.tanh(excess/6.5);
        double n=duration(cue.beat());
        double lead=cue.lead()==0 || cue.beat()==Beat.IDLE ? 0 : arc(age,0,38,n-37,n);
        double share=mix(.48,cue.lead()==1?0:1,lead);
        heads[1]=turn(c,-give*share);
        heads[2]=turn(e,give*(1-share));
    }

    private static Head turn(Head h,double delta) {
        return new Head(h.yaw()+delta,h.pitch(),h.roll(),h.gape(),h.charge(),h.power());
    }

    static Head sample(int i,double clock,Cue cue,double age,double hand,double accent) {
        boolean centre=i==1, west=i==0;
        double side=i-1;
        double h=clock+i*31, phase=i*2.13;
        double y=3.3*wave(h,187+i*17,phase)+1.4*wave(h,93+i*8,.6);
        double p=2.2*wave(h,153+i*14,1.3)+.88*wave(h,72+i*9,phase);
        double r=1.6*wave(h,161+i*7,1.9)+.8*wave(h,115,phase);
        double jaw=(centre?.37:.125)+.071*wave(h,138+i*13,1)+.035*wave(h,71+i*9,phase);
        double eye=.094+.026*wave(h,92+i*9,.4), power=0;

        // Centre initiates a look. The flank mounts only pick up a fraction
        // of the signal, then make their own decisions on different schedules.
        var pulse=StormRhythm.sample(clock-(centre?0:west?17:31),cue);
        double glance=pulse.glance(), check=pulse.nod();
        y+=(centre?13.9:1.75)*glance;
        p+=(centre?8.7:2.6)*check-(centre?5.9:west?2.4:4.3);
        r-=(centre?5.8:1.6)*glance;
        eye+=.062*glance*glance;

        // The side jaws open after the eyes catch something, then settle
        // before the return glance. Keep a quiet interval at either end of
        // each hash window, even while the sign and amplitude are changing.
        double cycle=west?283:centre?337:379;
        double schedule=clock+(west?39:centre?198:120);
        long step=(long)Math.floor(schedule/cycle);
        long key=step*97+i*23+307;
        double v=(schedule-cycle*step)/cycle-.066*noise(key);
        double sense=(west?-1:1)*(noise(key+1)<.27?-1:1);
        double fix=arc(v,.012,west?.25:.264,west?.312:.379,.574);
        double recheck=arc(v,.486,.675,.712,.92);
        double laden=arc(v,.061,.282,.414,.633);
        double drain=arc(v,.398,.624,.679,.836);
        double size=.79+.21*noise(key+2);
        y+=size*sense*(centre?8.2:west?21.4:20.9)*(fix-(.41+.36*noise(key+3))*recheck);
        p+=size*((west?9.8:centre?-7.7:-11.8)*laden+(west?-11.6:centre?7:10.2)*drain);
        r+=sense*size*(-8.4*laden+5.25*drain);
        double inhale=arc(v,west?.106:.132,.313,.39,.584);
        jaw=mix(jaw,(centre?.68:.82)+.16*noise(key+4),inhale);
        jaw=mix(jaw,.46+.15*noise(key+5),recheck*(centre?.47:.79));
        eye+=.102*fix+.045*recheck;

        boolean lead=i==cue.lead();
        double offset=lead ? 0 : (i+3-cue.lead())%3==1 ? 8 : 15;
        double t=age-offset;
        double aim=Math.clamp(cue.yaw(),-18,18), elevation=Math.clamp(cue.pitch(),-12,12);
        // Followers turn along the lead, so the necks tend to stay in separate lanes.
        double weight=lead ? 1 : (Math.abs(i-cue.lead())==1?.67:.34);
        switch (cue.beat()) {
            case SEARCH -> {
                double near=arc(t,0,34,55,96), far=arc(t,57,112,137,182), settle=arc(t,117,166,171,202);
                y+=hand*accent*weight*(12*near-10*far)+.48*aim*weight*settle;
                p+=weight*(-5*near+4*far+.61*elevation*settle);
                r+=hand*weight*(-4*near+3*far);
                eye+=.21*weight*(near+far); jaw=mix(jaw,.92,.79*weight*far);
            }
            case PULL, SWEEP, BITE -> {
                boolean bite=cue.beat()==Beat.BITE, sweep=cue.beat()==Beat.SWEEP;
                double hold=sweep ? arc(t,0,54,164,206)
                        : bite ? arc(t,0,35,69,106) : arc(t,0,46,132,168);
                double load=sweep ? arc(t,7,47,54,84)
                        : bite ? arc(t,0,29,34,57) : arc(t,0,21,23,48);
                double recoil=sweep ? arc(t,153,176,178,205)
                        : bite ? arc(t,61,78,79,106) : arc(t,131,148,149,168);
                double pan=sweep ? hand*accent*(2*ease((t-73)/94)-1) : 0;
                double gaze=weight*((sweep?.73:1)*aim+9.6*pan);
                // The paid optical interval remains a rock-steady plateau.
                // Followers keep a partial local search and a late counterturn.
                double attention=hold*(lead?1:.53+.42*weight);
                y=mix(y,gaze,attention)+hand*weight*(-3*load+1.8*recoil);
                p=mix(p,elevation*weight,attention)+weight*((bite?6.7:3.4)*load-3.1*recoil);
                r=mix(r,weight*(1.9*pan+hand*.75),attention)+hand*weight*(3.3*load-3*recoil);
                if (!lead) {
                    double turn=arc(t,15,37,43,bite?66:76)-.77*arc(t,55,76,80,bite?106:119);
                    y+=(.42*hand+side)*(4.1*turn+1.7*fix*hold);
                    p-=3.9*weight*turn;
                    r+=side*2.7*turn;
                }
                if (lead) {
                    if (bite) {
                        // Close once along a single C2 arc. Avoid blending the closing
                        // jaw twice, which used to spend its speed before contact.
                        jaw=mix(jaw,.070,arc(t,0,13,16,34));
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
                    double open=bite ? arc(t,26,63,70,102) : sweep ?
                            arc(t,32,89,116,166) : arc(t,36,82,89,140);
                    jaw=mix(jaw,.13,attention*(1-open));
                    jaw=mix(jaw,.57+.48*weight,open);
                    eye+=.28*weight*hold;
                }
            }
            case HURT -> {
                boolean local=cue.affected()/2==5+i;
                double j=age-(local?0:6+4*Math.abs(i-cue.lead()));
                double shock=arc(j,0,15,17,45), rebound=arc(j,26,58,60,102);
                double strength=local?1:lead?.7:.45;
                y-=strength*hand*(10*shock-4.1*rebound);
                p+=strength*(8*shock-5*rebound);
                r+=strength*hand*(7*shock-3*rebound);
                jaw=mix(jaw,.76,strength*shock);
                jaw=mix(jaw,.034,rebound);
                eye*=local ? 1-arc(j,0,9,47,105) : 1-.44*shock;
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
}
