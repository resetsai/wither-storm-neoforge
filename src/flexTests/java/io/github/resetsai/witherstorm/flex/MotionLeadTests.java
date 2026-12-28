package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MotionLeadTests {
    private static Motion.Target goal(int i,int pattern) {
        double t=Math.max(0,i-180);
        return switch (pattern) {
            case 0 -> Motion.seat(8+4*Math.sin(t*.024),4);
            case 1 -> Motion.seat(-6+2.7*Math.sin(t*.025),2*Math.cos(t*.025));
            case 2 -> Motion.seat(7+Math.min(t*.064,10.),-3+Math.min(t*.025,4.));
            default -> throw new IllegalArgumentException();
        };
    }

    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadSwingBefore(GameTestHelper h) { track(h,0,false); }
    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadSwingAfter(GameTestHelper h) { track(h,0,true); }
    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadOrbitBefore(GameTestHelper h) { track(h,1,false); }
    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadOrbitAfter(GameTestHelper h) { track(h,1,true); }
    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadStopBefore(GameTestHelper h) { track(h,2,false); }
    @GameTest(template="joint",timeoutTicks=1050)
    public static void leadStopAfter(GameTestHelper h) { track(h,2,true); }

    private static void track(GameTestHelper h,int pattern,boolean preview) {
        new RigFixture(h,176+pattern*2+(preview?1:0),true) {
            final MotionTests.Trial trial=new MotionTests.Trial();
            int age=-1,near,ready;
            double peak,square,jerk;
            Vec3 last,v=Vec3.ZERO,a=Vec3.ZERO;
            MotionRider rider;

            @Override boolean sample() {
                int t=age++;
                var surface=rig.projected();
                var tip=surface.map.project(42.5,1.125,2.125);
                h.assertTrue(rig.obstacle()==null && surface.map.safe(),"blocked "+rig.obstacle());
                if (t<0) {
                    rig.begin(trial);
                    trial.motion=new Motion(goal(0,pattern),0,preview);
                    rider=new MotionRider(surface);
                } else {
                    rider.advance(surface);
                    var vel=tip.subtract(last);
                    var acc=vel.subtract(v);
                    if (t>=180) {
                        var goal=trial.motionGoal;
                        var expected=rig.base().add(goal.x(),goal.y()+.5,goal.z()+3);
                        double miss=tip.distanceTo(expected);
                        jerk=Math.max(jerk,acc.subtract(a).length());
                        square+=miss*miss;
                        peak=Math.max(peak,miss);
                        if (miss<.09) near++;
                        if (trial.motionStep.tryGrip()) ready++;
                    }
                    a=acc;
                    v=vel;
                }
                last=tip;
                if (age==440) {
                    double rms=Math.sqrt(square/260);
                    LogUtils.getLogger().info("MOTION_LEAD pattern={} preview={} rms={} peak={} jerk={} near={} ready={} drift={} carry={}",
                            pattern,preview,rms,peak,jerk,near,ready,rider.drift,rider.speed);
                    h.assertTrue(!preview || rms<.21 && near>130,"prediction poor "+rms+" "+near);
                    h.assertTrue(rider.drift<.04 && rider.speed<.22,"rider slipped");
                    return true;
                }
                trial.motionGoal=goal(age,pattern);
                return false;
            }
        }.run(1020);
    }
}

/** Replays an upright 0.6 x 1.8 player on every accepted frame. No artificial player or packet. */
final class MotionRider {
    private static final Vec3 HOME=new Vec3(42.5,1,3);
    private ProjectedGrid previous;
    private AABB box;
    double drift,speed;

    MotionRider(ProjectedGrid first) {
        previous=first;
        box=AABB.ofSize(first.map.project(HOME).add(0,.9,0),.6,1.8,.6);
        var hit=new SurfaceMotion(first).support(box,.2,.2);
        if (hit==null) throw new AssertionError("no rider support");
        box=box.move(0,hit.point().y-box.minY,0);
    }

    void advance(ProjectedGrid next) {
        var deck=new SurfaceMotion(next);
        var carry=SurfaceMotion.carry(previous,next,box);
        speed=Math.max(speed,carry.length());
        if (SweepGuard.hits(previous,next,box.deflate(.003),carry)) throw new AssertionError("swept rider");
        box=box.move(carry);
        var fall=deck.collide(box,new Vec3(0,-.0784,0),.6,true);
        box=box.move(fall);
        if (fall.y<=-.0784 || deck.intersects(box.deflate(1e-5))) throw new AssertionError("lost rider");
        drift=Math.max(drift,next.map.project(HOME).subtract(box.getCenter()).horizontalDistance());
        previous=next;
    }
}
