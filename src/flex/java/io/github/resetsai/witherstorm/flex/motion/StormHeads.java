package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.arc;
import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.noise;
import static io.github.resetsai.witherstorm.flex.motion.StormScore.*;

/** Independent optical, jaw and inspection tracks. All angles are relative to the authored mounts. */
final class StormHeads {
    private StormHeads() {}

    // The short eastern socket has less room. Bound the total turn,
    // including tilt, only after the follower has yielded. A convex ball
    // also contains all interpolated command poses and the paid PULL axis.
    static double jointLimit(int i) { return i==0 ? 24.4 : 23.25; }

    private static Head shoulder(Head h,int i) {
        double n=Math.sqrt(h.yaw()*h.yaw()+h.pitch()*h.pitch()+h.roll()*h.roll());
        if (n<=22) return h;
        double width=jointLimit(i)-22;
        double t=(22+width*Math.tanh((n-22)/width))/n;
        return new Head(h.yaw()*t,h.pitch()*t,h.roll()*t,h.gape(),h.charge(),h.power());
    }

    static void coordinate(Head[] heads,Cue cue,double age) {
        glance(heads,cue,age);
        heads[0]=shoulder(heads[0],0);
        heads[2]=shoulder(heads[2],2);
    }

    // The east cheek sits closer to the centre than the west. When they
    // turn towards each other they'll share a glance rather than cross
    // noses. During a task the follower yields to the appointed eye.
    private static void glance(Head[] heads,Cue cue,double age) {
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
        y+=(centre?12.5:1.75)*glance;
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
        y+=size*sense*(centre?7.4:west?16.8:17.2)*(fix-(.41+.36*noise(key+3))*recheck);
        p+=size*((west?8.6:centre?-7.7:-10.4)*laden+(west?-10.7:centre?7:9.2)*drain);
        r+=sense*size*(-8.4*laden+5.25*drain);
        double inhale=arc(v,west?.106:.132,.313,.39,.584);
        jaw=mix(jaw,(centre?.68:.82)+.16*noise(key+4),inhale);
        jaw=mix(jaw,.46+.15*noise(key+5),recheck*(centre?.47:.79));
        // A flank cannot throw its cheek back into the shoulder and
        // yawn at full stretch at the same time. Finish the turn first.
        if (!centre) {
            double back=ease((side*y-5)/10);
            jaw=mix(jaw,.47+.10*noise(key+4),back*inhale);
            jaw=mix(jaw,.94,arc(v,.317,.464,.486,.618)*(.57+.43*back));
            p-=back*(3.3*laden+1.6*jaw);
            y-=side*back*jaw*3.1;
        }
        eye+=.102*fix+.045*recheck;

        // Accept an event immediately on the watching head. A supporting
        // head responds on a delayed copy of the same event, even when
        // the current one has ended. The paid axis takes precedence below.
        double free=cue.beat()==Beat.IDLE ? 1:1-arc(age,0,34,duration(cue.beat())-34,duration(cue.beat()));
        for (int layer=0;layer<2;layer++) {
            var a=StormAttention.at(clock-(layer==0 ? 0 : centre?14:west?21:26));
            boolean primary=i==a.lead();
            if (primary!=(layer==0)) continue;
            boolean close=centre || side==a.side();
            double focus=free*a.focus(), response=free*a.reply();
            double voice=primary ? 1 : close ? .58:.27;
            double focusYaw=a.side()*(primary ? 15.6:close?9.8:4.7);
            double listen=voice*focus;
            double pitch=-9, mouth=.4, lean=-a.side()*5.4;
            switch (a.act()) {
                case REST -> {
                    // Rest the cheek, not the whole rig. A small motion at
                    // each mount lives through a long slow exhalation.
                    listen=focus;
                    focusYaw=side*6.8;
                    pitch=centre?-9:-5;
                    mouth=centre?.34:.13;
                    lean=-side*1.1;
                }
                case INVESTIGATE -> { pitch=-15.3; mouth=primary?.94:.43; }
                case HORIZON -> { pitch=primary?4.8:-2.3; mouth=primary?.32:.19; }
                case RECHECK -> { pitch=-12; mouth=primary?.87:.42; lean=-lean; }
                case HANDOFF -> { pitch=-8.2; mouth=primary?.81:.39; }
                case SHELTER -> {
                    listen=(primary?.48:.78)*focus;
                    focusYaw=side*3.1;
                    pitch=primary?-14:-9;
                    mouth=centre?.31:.11;
                }
            }
            double settle=.75*listen;
            y=mix(y,focusYaw+1.6*wave(h,129,phase),settle);
            p=mix(p,pitch+1.05*wave(h,168,.62),settle);
            r=mix(r,lean,settle);
            // The observing head cocks first and only then opens.
            double open=a.act()==StormAttention.Act.REST ? settle : settle*(.33+.67*ease(a.time()/.34));
            // On a low search, finish opening even after the initial
            // turn has stopped. Independent yawns can still finish as well.
            boolean pause=a.act()==StormAttention.Act.REST || a.act()==StormAttention.Act.SHELTER;
            double retain=(pause?.47:.85)*ease((jaw-mouth)/.13);
            jaw=mix(jaw,mouth,open*(1-retain));
            double answer=response*(primary?.81:close?.56:.35);
            y=mix(y,(a.act()==StormAttention.Act.HANDOFF?-11.6:2.1)*a.side(),answer);
            p=mix(p,primary?-3.2:-11,answer);
            r=mix(r,-lean*.60,answer);
            jaw=mix(jaw,primary?.31:.64,.54*answer);
            eye+=.035*listen;
        }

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
                double gaze=weight*((sweep?.73:bite?.72:1)*aim+9.6*pan);
                // The paid optical interval remains a rock-steady plateau.
                // Followers keep a partial local search and a late counterturn.
                double attention=hold*(lead?1:.53+.42*weight);
                y=mix(y,gaze,attention)+hand*weight*(-3*load+1.8*recoil);
                p=mix(p,elevation*weight*(bite?.52:1),attention)+weight*((bite?4.3:3.4)*load-3.1*recoil);
                r=mix(r,weight*(1.9*pan+hand*.75),attention)+hand*weight*(3.3*load-3*recoil);
                if (!lead) {
                    double turn=arc(t,15,37,43,bite?66:76)-.77*arc(t,55,76,80,bite?106:119);
                    y+=(.42*hand+side)*(4.1*turn+1.7*fix*hold);
                    p-=3.9*weight*turn;
                    r+=side*2.7*turn;
                }
                if (sweep) {
                    // Open a fan from the shoulders. The low eye trails the bank
                    // while the leading side looks out across the direction of
                    // travel. No camera state or frame history enters a pose.
                    double fan=arc(age,0,35,188,222);
                    if (centre) {
                        y=mix(y,lead?9.2*pan:-hand*1.6-5.8*pan,fan);
                        p=mix(p,-16.2-1.2*load+1.4*recoil+.09*elevation,fan);
                    } else {
                        double reach=lead ? 8.8+2.7*side*pan : -2.9-5*side*pan;
                        y=mix(y,side*reach+.18*aim,fan);
                        p=mix(p,(lead?-9:-6.6)+1.9*load-2.7*recoil+.18*elevation,fan);
                    }
                }
                if (lead) {
                    if (bite) {
                        // The side teeth project onto each other well before
                        // physical contact. Keep a little dark space on closure.
                        double stop=centre?.012:.075;
                        // Close once along a single C2 arc. Avoid blending the closing
                        // jaw twice, which used to spend its speed before contact.
                        double windup=west?13:centre?15:16;
                        jaw=mix(jaw,.115,arc(t,0,windup,windup+3,34));
                        if (t<=51) jaw=mix(jaw,1,ease((t-windup)/(west?25:centre?31:34)));
                        else if (t<65) jaw=mix(1,stop,ease((t-51)/14));
                        else jaw=mix(jaw,stop,arc(t,51,65,79,114));
                        // A late secondary lift and a smaller settling bite.
                        double snap=arc(t,33,61,65,84), lift=arc(t,63,86,88,114);
                        y+=hand*(5*load-6.8*snap+3.9*lift);
                        p+=1.2*load-(centre?9:5)*snap+2.5*lift;
                        r+=hand*(2*load-3.1*snap);
                        jaw=mix(jaw,centre?.34:.44,arc(t,centre?74:68,west?88:97,99,118));
                        eye+=.34*arc(t,14,44,53,79);
                        power=arc(t,60,65,69,75);
                    } else if (cue.discharge()) {
                        // Set the jaw, then spread it before release. Lock the roll
                        // so the off-axis muzzle and the target lie in a known plane.
                        jaw=mix(jaw,.14,arc(t,2,21,24,44));
                        jaw=mix(jaw,.99,arc(t,23,57,83,115));
                        jaw=mix(jaw,.27,arc(t,90,113,126,161));
                        r=mix(r,0,arc(t,6,52,84,124));
                        eye*=1-arc(t,3,32,115,157);
                        power=arc(t,61,72,73,86);
                        double lift=arc(t,82,92,94,120), settle=arc(t,93,110,111,135);
                        p+=(4.2*lift-1.6*settle)*(1-Math.max(0,elevation)/18);
                        y+=.95*hand*(settle-lift);
                    } else {
                        double charge=sweep ? arc(t,27,73,151,190) : arc(t,19,60,118,149);
                        jaw=mix(jaw,.96,sweep ? arc(t,10,66,158,207) : arc(t,11,60,128,171));
                        eye=mix(eye,1,charge);
                        power=sweep ? arc(t,83,95,149,161) : arc(t,68,76,116,128);
                    }
                } else {
                    double open=bite ? arc(t,26,63,70,102) : sweep ?
                            arc(t,32,89,116,166) : arc(t,36,82,89,140);
                    // The non-biting centre checks the lunge and holds a dark
                    // gap between its teeth, especially when viewed obliquely.
                    if (bite) {
                        double follow=arc(t,0,26,32,63);
                        p-=follow*(centre?6.6:3);
                        y+=follow*(centre?-hand*5.7:side*6.3);
                        jaw=mix(jaw,centre?.48:.24,follow);
                    } else jaw=mix(jaw,centre?.31:.16,attention*(1-open));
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
        // The paid PULL interval is the only one with an externally
        // prescribed axis. Reserve its exact range throughout the lock.
        double aimLock=cue.beat()==Beat.PULL && lead ? arc(t,0,41,134,173) : 0;
        double up=(centre?7.2:8)-3*jaw;
        double locked=Math.abs(y)<=18 ? y : Math.copySign(18+3*Math.tanh((Math.abs(y)-18)/3),y);
        double yaw=mix(limit(y,19.5),locked,aimLock);
        double pitch=mix(p>0?up*Math.tanh(p/up):limit(p,16.9),limit(p,17),aimLock);
        return new Head(yaw,pitch,limit(r,8.7),jaw,eye,power);
    }
}
