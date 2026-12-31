package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.arc;

import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;

/** Absolute translation (model units) and Y/-X/Z angles (degrees). No integrated state or hit authority. */
record StormBody(double dx,double dy,double dz,double yaw,double pitch,double roll) {
    // Equal-volume centroid of the authored material, from StormBodyAudit. Keep the pivot
    // fixed under local edits, posture changes and LOD transitions.
    static final double CX=-9.806329,CY=469.555004,CZ=-88.978974;

    private static double wave(double t,double period,double phase) {
        return Math.sin(t*(2*Math.PI/period)+phase);
    }

    private static double limit(double x,double free,double stop) {
        if (Math.abs(x)<=free) return x;
        double width=stop-free;
        return Math.copySign(free+width*Math.tanh((Math.abs(x)-free)/width),x);
    }

    /** Rotate around the heavy upper mass. StormFrame still rotates around zero, so add C-RC. */
    private static StormBody pivot(double x,double y,double z,double yaw,double pitch,double roll) {
        yaw=limit(yaw,6.6,8.4);
        double a=Math.toRadians(yaw), b=Math.toRadians(-pitch), r=Math.toRadians(roll);
        double u=CX*Math.cos(r)-CY*Math.sin(r), v=CX*Math.sin(r)+CY*Math.cos(r);
        double w=v*Math.sin(b)+CZ*Math.cos(b);
        return new StormBody(x+CX-u*Math.cos(a)-w*Math.sin(a),y+CY-v*Math.cos(b)+CZ*Math.sin(b),
                limit(z+CZ+u*Math.sin(a)-w*Math.cos(a),186,215),yaw,pitch,roll);
    }

    static final int LOCK_FIRST=49,LOCK_LAST=130;

    // The eye follows a translating mount during the entire steady pull.
    // This exact translation is shared by body animation and the inverse planner.
    static StormBody steadyPull(double age,double hand) {
        return new StormBody(4*hand+.72*wave(age,97,.2),-8+1.3*wave(age,127,1),
                39+2.1*wave(age,149,2),0,0,0);
    }

    static StormBody sample(double clock,Cue cue,double hand,double accent) {
        double t=clock-cue.start();
        var beat=StormRhythm.sample(clock,cue);
        // A shorter inhalation, a long release. The other axes lag independently.
        double phase=clock*(2*Math.PI/211)+.8+.04*wave(clock,677,.9);
        double breath=Math.sin(phase)+.04*Math.sin(2*phase-.23);
        double drift=wave(clock,317,2.4);
        double west=wave(clock,737,2*Math.PI*.19);
        double east=wave(clock,863,2*Math.PI*.647);
        var track=StormRhythm.sample(clock-17,cue);
        double x=26*wave(clock,317,0)+8*wave(clock,151,1.9)+2*track.glance();
        double y=44*breath+13.5*drift+2.0*track.nod();
        double z=19*wave(clock,227,1.2)+6*wave(clock,139,.3)+1.6*(west+east);
        double a=1.58*wave(clock,317,.56)+.54*wave(clock,163,2.2)+.21*track.glance()+.045*(east-west);
        double b=1.16*Math.sin(phase-1.10)+.40*wave(clock,229,1.5)+.10*track.nod();
        double r=-1.52*wave(clock,317,-.4)+.41*wave(clock,191,1.2)+.06*(east-west)-.088*track.glance();
        // A watch shifts the weight under the neck some time after the
        // eyes turn. The back pressure changes sign at an exchange.
        var watch=StormAttention.at(clock-28);
        double incline=watch.focus()*switch (watch.act()) {
            case REST -> .05;
            case HORIZON -> .53;
            case SHELTER -> -.29;
            default -> 1;
        };
        double swivel=watch.side()*(incline-.80*watch.reply());
        x+=3.8*swivel;
        a+=.29*swivel;
        b-=.13*incline;
        r-=.19*swivel;
        // Retain the established hover path. Pivot only the added gesture about
        // the airborne centroid so the rotation itself cannot push the mass.
        var resting=pivot(0,0,0,a,b,r);
        x-=resting.dx; y-=resting.dy; z-=resting.dz;
        double side=hand*accent;
        switch (cue.beat()) {
            case SEARCH -> {
                // A head has already picked something out before the torso follows.
                double turn=arc(t,11,61,73,125)-.84*arc(t,81,143,156,218);
                double lean=arc(t,21,76,81,136)-.71*arc(t,98,157,164,218);
                x+=side*47*lean; y+=14*beat.settle()-22*beat.wind();
                z+=28*arc(t,22,82,117,185)-11*beat.settle();
                a+=side*4.85*turn; b+=1.38*beat.strike()-2.27*beat.wind(); r-=side*2.7*lean;
            }
            case PULL -> {
                // Settle, raise the face and catch the load. Only the optical lock
                // has an invariant basis. Breathing continues on the global clock.
                double lift=arc(t,9,29,30,55), haul=arc(t,131,155,158,184);
                x-=side*(14*haul+6*beat.wind());
                y+=29*lift-17*beat.notice()+19*haul;
                z-=34*beat.wind()+16*haul;
                a-=side*.92*beat.wind(); b+=1.84*lift-.78*beat.notice()+1.13*haul;
                r+=side*(.92*lift-1.42*haul);
                var moving=pivot(x,y,z,a,b,r);
                double steady=arc(t,19,LOCK_FIRST,LOCK_LAST,161), free=1-steady;
                var locked=steadyPull(t,hand);
                // The reaction reaches the shoulders after the muzzle has cleared.
                double recoil=cue.discharge()?arc(t,82,96,98,126):0;
                return new StormBody(moving.dx*free+steady*locked.dx,
                        moving.dy*free+steady*locked.dy,
                        moving.dz*free+steady*locked.dz-24*recoil,
                        moving.yaw*free,moving.pitch*free,moving.roll*free);
            }
            case SWEEP -> {
                // Wind the striking side back. Turn the shoulder before committing
                // the mass, check the roll first and let translation run through.
                double turn=arc(t,70,152,154,222)-arc(t,1,55,64,146);
                double lean=arc(t,82,163,164,222)-arc(t,9,68,77,164);
                double brake=arc(t,148,177,179,219);
                x+=side*(97*lean-14*brake);
                y+=16*beat.wind()-53*arc(t,58,112,123,181)+11*brake;
                z+=85*arc(t,44,106,141,207)-13*beat.wind();
                a+=side*(6.34*turn-.94*brake);
                b+=1.11*beat.wind()-2.23*arc(t,66,119,122,168)+.76*brake;
                r+=side*(3.46*arc(t,3,56,66,140)-4.07*arc(t,71,142,146,209)+1.08*brake);
            }
            case BITE -> {
                // Start the shoulder drive while the jaws are still opening.
                // Catch the pitch before the body reaches its forward limit.
                double cock=arc(t,0,29,30,62), snap=arc(t,29,62,64,101);
                double lunge=arc(t,34,67,70,113), rebound=arc(t,65,88,89,122);
                x+=side*(23*snap-12*cock-9*rebound);
                y+=31*cock-48*lunge+15*rebound;
                z+=106*lunge-46*cock-17*rebound;
                a+=side*(1.85*snap-.93*cock-.65*rebound);
                b+=2.05*cock-2.56*snap+1.01*rebound;
                r+=side*(1.36*cock-1.83*lunge+.78*rebound);
            }
            case HURT -> {
                // Tilt away from the injured side before the centroid recoils.
                double kick=arc(t,0,21,24,61);
                double fall=arc(t,3,28,30,70), echo=arc(t,41,77,80,120);
                x-=side*(41*fall-17*echo); y-=27*fall-12*echo;
                z-=accent*(49*fall-14*echo);
                a-=side*(2.08*kick-.97*beat.settle());
                b+=1.87*kick-1.06*echo; r+=side*(2.48*kick-1.2*echo);
            }
            case GUARD -> {
                double brace=arc(t,3,44,100,158);
                x-=side*(22*brace-12*beat.settle());
                y-=41*brace-12*beat.settle(); z-=29*brace-15*beat.settle();
                a+=side*2.18*brace; b+=.8*beat.wind()-2.35*brace;
                r+=side*(1.72*brace-.92*beat.settle());
            }
            case MOVE -> {
                double shift=arc(t,0,83,151,244), coast=arc(t,106,171,178,234);
                double turn=Math.clamp(cue.yaw()/18.,-1,1);
                x+=turn*(118*shift+24*coast); y+=64*shift-58*coast-18*beat.wind();
                z+=184*shift+13*coast;
                a+=turn*(6.28*arc(t,0,74,134,230)-1.04*coast);
                b+=-3.23*shift+3.51*coast;
                r+=turn*(-4.61*arc(t,0,74,119,215)+1.85*coast);
            }
            default -> { }
        }
        return pivot(x,y,z,a,b,r);
    }
}
