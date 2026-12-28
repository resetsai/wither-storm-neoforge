package io.github.resetsai.witherstorm.flex;

import java.util.Locale;
import io.github.resetsai.witherstorm.flex.HeadMotion.Phase;
import io.github.resetsai.witherstorm.flex.HeadMotion.Pose;
import io.github.resetsai.witherstorm.flex.HeadMotion.Tuning;
import io.github.resetsai.witherstorm.flex.Motion.Stage;

/** Java 21. Use four numeric tuning arguments to write one complete CSV performance on stdout. */
public final class HeadBench {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static double bound(Pose a,Pose b) {
        double angles=Math.abs(a.yaw()-b.yaw())+Math.abs(a.pitch()-b.pitch())+Math.abs(a.roll()-b.roll())
                +Math.max(Math.abs(a.upper()-b.upper()),Math.abs(a.lower()-b.lower()));
        return 9*Math.toRadians(angles);
    }

    private static void limits(Pose a,Pose b) {
        check(Math.abs(b.yaw())<=26 && Math.abs(b.pitch())<=12 && Math.abs(b.roll())<=6
                && b.upper()>=0 && b.upper()<=11 && b.lower()>=0 && b.lower()<=28,"angle envelope");
        check(b.glow()>=0 && b.glow()<=1 && b.power()>=0 && b.power()<=1,"light or power");
        check(bound(a,b)<.194,"nine-block step "+bound(a,b));
    }

    private static void quiet(Pose p) { check(!p.fire() && p.power()==0,"repeated output"); }

    private static void sequence(Tuning cfg,boolean csv) {
        var head=new HeadMotion(cfg);
        var item=Motion.seat(22,5);
        var arm=new Motion(item,0,true,Motion.Cadence.REACH);
        int start=0,beam=0,reaction=0,contact=0,shots=0;
        double peak=0,maxGlow=0,open=0,energy=0,first=0,last=0;
        if (csv) System.out.println("tick,arm,phase,yaw,pitch,roll,upper,lower,glow,aligned,fire,power,stepBound");
        for (int tick=1;tick<=520;tick++) {
            var step=arm.propose(item,0,false);
            arm.resolve(true);
            var prior=head.pose();
            boolean aligned=step.tryGrip() && Math.abs(prior.yaw()-22)<.8 && Math.abs(prior.pitch()-5)<.5;
            if (step.stage()==Stage.CONTACT && contact==0) contact=tick;
            var p=head.step(tick,step.stage(),22,5,aligned,false,false,start>0 && tick==start+3);
            limits(prior,p);
            peak=Math.max(peak,bound(prior,p));
            maxGlow=Math.max(maxGlow,p.glow());
            open=Math.max(open,p.upper()+p.lower());
            if (p.fire()) {
                check(aligned && p.phase()==Phase.FIRE && p.power()>0 && p.upper()>9 && p.lower()>24,"false edge");
                shots++;
                start=tick;
            }
            if (p.power()>0) {
                if (beam==0) first=p.power();
                last=p.power();
                beam++;
                energy+=p.power();
            }
            if (p.phase()==Phase.HIT && reaction==0) reaction=tick;
            quiet(head.pose());
            quiet(head.step(tick,step.stage(),22,5,aligned,false,false,false));
            if (csv) System.out.printf(Locale.ROOT,"%d,%s,%s,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%s,%s,%.6f,%.6f%n",
                    tick,step.stage(),p.phase(),p.yaw(),p.pitch(),p.roll(),p.upper(),p.lower(),p.glow(),
                    aligned,p.fire(),p.power(),bound(prior,p));
        }
        check(shots<=1 && beam<=cfg.sustainTicks(),"duplicate shot");
        if (cfg.equals(Tuning.DEFAULT)) check(shots==1 && beam==20 && start-contact==3 && reaction==start+20
                && first<.3 && last<.2 && open>38 && maxGlow>.98,"default timing");
        check(head.pose().phase()==Phase.REST,"head did not rest");
        System.err.printf(Locale.ROOT,"HEAD_TRACK contact=%d fire=%d shots=%d active=%d hit=%d energy=%.5f "
                +"maxOpen=%.3f glow=%.4f radius9=%.6f%n",contact,start,shots,beam,reaction,energy,open,maxGlow,peak);
    }

    private static HeadMotion primed() {
        var head=new HeadMotion();
        for (int t=1;t<=120;t++) quiet(head.step(t,Stage.BRAKE,18,4,true,false,false,false));
        return head;
    }

    private static void edges() {
        var head=primed();
        for (int t=121;t<=123;t++) quiet(head.step(t,Stage.CONTACT,18,4,true,false,false,false));
        var still=head.pose();
        for (int i=0;i<60;i++) check(head.step(123,Stage.CONTACT,18,4,true,true,false,false)==still,"blocked");
        for (int t=124;t<127;t++) quiet(head.step(t,Stage.CONTACT,18,4,true,false,false,false));
        var fire=head.step(127,Stage.CONTACT,18,4,true,false,false,false);
        check(fire.fire(),"no restart");
        still=head.pose();
        for (int i=0;i<60;i++) {
            check(head.step(127,Stage.CONTACT,18,4,true,true,false,false)==still,"active freeze");
            quiet(head.step(126,Stage.CONTACT,18,4,true,false,true,false));
        }
        var resume=head.step(128,Stage.CONTACT,18,4,true,false,false,false);
        check(!resume.fire() && resume.power()>fire.power(),"resumed beam");
        quiet(head.step(129,Stage.CONTACT,18,4,false,false,false,false));
        check(head.pose().phase()==Phase.MISS,"lost target not interrupted");
        for (int t=130;t<300;t++) quiet(head.step(t,Stage.CONTACT,18,4,true,false,false,false));
        for (int mode=0;mode<7;mode++) {
            head=primed();
            for (int t=121;t<=230;t++) {
                var stage=mode==4 ? Stage.HOLD : Stage.CONTACT;
                double yaw=mode==1 ? 30 : mode==2 ? Double.NaN : mode==3 ? (t%2==0?18:-18) : 18;
                quiet(head.step(mode==5 ? 2L*t : t,stage,yaw,4,mode!=0,false,mode==6,false));
            }
        }
        head=primed();
        for (int t=121;t<=124;t++) head.step(t,Stage.CONTACT,18,4,true,false,false,false);
        quiet(head.step(124,Stage.CONTACT,18,4,true,true,true,false));
        var hurt=head.step(125,Stage.CONTACT,18,4,true,false,false,true);
        check(hurt.phase()==Phase.HURT && !hurt.fire() && hurt.power()==0,"hurt priority");
        for (int t=126;t<300;t++) quiet(head.step(t,Stage.CONTACT,18,4,true,false,false,false));
        System.err.println("HEAD_GATES blocked=120 duplicates=ignored stale=ignored lost=miss hurt=cancelled invalid=quiet");
    }

    private static void extremes() {
        double peak=0;
        for (int i=0;i<120;i++) {
            var head=new HeadMotion();
            for (int t=1;t<=400;t++) {
                double d=((t/(5+i%61))%2==0)?1:-1;
                var stage=t<16 ? Stage.WATCH : t<64 ? Stage.LOAD : t<126 ? Stage.REACH :
                        t<236 ? Stage.BRAKE : t<274 ? Stage.CONTACT : Stage.RETURN;
                var prior=head.pose();
                var p=head.step(t,stage,d*26,-d*12,true,t%37==0,t==200+i,false);
                limits(prior,p);
                peak=Math.max(peak,bound(prior,p));
            }
        }
        System.err.printf(Locale.ROOT,"HEAD_STRESS samples=48000 radius9=%.6f limit=.22%n",peak);
    }

    public static void main(String[] args) {
        if (args.length!=0 && args.length!=4)
            throw new IllegalArgumentException("Expected chargeTicks stableTicks sustainTicks hitWindow");
        Tuning cfg=args.length==0 ? Tuning.DEFAULT : new Tuning(Integer.parseInt(args[0]),Integer.parseInt(args[1]),
                Integer.parseInt(args[2]),Integer.parseInt(args[3]));
        sequence(cfg,args.length>0);
        edges();
        extremes();
    }
}
