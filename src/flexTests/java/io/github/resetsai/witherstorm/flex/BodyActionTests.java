package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyActionTests {
    private enum Case { CLEAR, COVER, LOST, HURT }

    @GameTest(template="joint",batch="body_action")
    public static void actionBurst(GameTestHelper h) { trial(h,280,Case.CLEAR); }
    @GameTest(template="joint",batch="body_action")
    public static void actionCover(GameTestHelper h) { trial(h,281,Case.COVER); }
    @GameTest(template="joint",batch="body_action")
    public static void actionLoss(GameTestHelper h) { trial(h,282,Case.LOST); }
    @GameTest(template="joint",batch="body_action")
    public static void actionHurt(GameTestHelper h) { trial(h,283,Case.HURT); }

    private static double bound(HeadMotion.Pose a,HeadMotion.Pose b) {
        return 9*Math.toRadians(Math.abs(a.yaw()-b.yaw())+Math.abs(a.pitch()-b.pitch())+Math.abs(a.roll()-b.roll())
                +Math.max(Math.abs(a.upper()-b.upper()),Math.abs(a.lower()-b.lower())));
    }

    private static void quiet(GameTestHelper h,HeadMotion.Pose p) {
        h.assertTrue(!p.fire() && p.power()==0,"event escaped resolution");
    }

    private static Vec3 bore(HeadMotion.Pose p) {
        var q=new Quaterniond().rotationY(Math.toRadians(p.yaw())).rotateX(Math.toRadians(p.pitch()))
                .rotateZ(-Math.toRadians(p.roll()));
        var d=q.transform(new Vector3d(0,0,-1));
        return new Vec3(d.x,d.y,d.z);
    }

    private static boolean clear(ServerLevel world,BlockPos target,Vec3 eye,HeadMotion.Pose p) {
        var axis=bore(p);
        var end=eye.add(axis.scale(36));
        double best=Double.POSITIVE_INFINITY;
        BlockPos first=null;
        for (var shape : world.getBlockCollisions(null,new AABB(eye,end).inflate(.01))) {
            var hit=shape.clip(eye,end,BlockPos.ZERO);
            if (hit==null) continue;
            double distance=hit.getLocation().distanceToSqr(eye);
            if (distance<best) {
                best=distance;
                first=BlockPos.containing(hit.getLocation().add(axis.scale(.0001)));
            }
        }
        return target.equals(first);
    }

    /** Real first solid along the accepted line. No fake entities, player access or item drops. */
    private static void trial(GameTestHelper h,int index,Case kind) {
        var world=h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"GameTest only");
        var origin=new BlockPos(1220+96*index,170,69);
        var eye=Vec3.atCenterOf(origin);
        var target=origin.offset(-8,6,-30);
        var cover=origin.offset(-4,3,-15);
        for (int x=-12;x<=12;x+=8) for (int z=-40;z<=0;z+=8) world.getChunk(origin.offset(x,0,z));
        boolean placed=false,occluded=false;
        try {
            h.assertTrue(world.isEmptyBlock(target) && world.setBlockAndUpdate(target,Blocks.STONE.defaultBlockState()),"target");
            placed=true;
            if (kind==Case.COVER) {
                h.assertTrue(world.isEmptyBlock(cover) && world.setBlockAndUpdate(cover,Blocks.OBSIDIAN.defaultBlockState()),"cover");
                occluded=true;
            }
            var actor=new BodyAction();
            h.assertTrue(actor.bind(Vec3.atCenterOf(target)) && !actor.bind(eye),"binding");
            var aim=BodyAction.aim(eye,actor.target());
            h.assertTrue(aim.yaw()>14 && aim.pitch()>10,"bad -Z tracking");
            int shots=0,first=0,pulses=0,contact=0,held=0;
            double peak=0,energy=0,upper=0,lower=0,turn=0;
            boolean response=false;
            Lattice previous=null;
            for (int t=1;t<=560;t++) {
                if (kind==Case.LOST && t==221) {
                    world.removeBlock(target,false);
                    placed=false;
                    actor.cancel();
                }
                var before=actor.head();
                boolean sight=actor.target()!=null && clear(world,target,eye,before);
                boolean hurt=kind==Case.HURT && first!=0 && t==first+3;
                boolean hit=kind==Case.CLEAR && first!=0 && t==first+4;
                var frame=actor.update(t,aim.yaw(),aim.pitch(),sight,hit,hurt,hurt?-1:0);
                if (kind==Case.CLEAR && held==0 && frame.head().phase()==HeadMotion.Phase.FIRE
                        || kind==Case.HURT && hurt) {
                    for (int repeat=0;repeat<6;repeat++) {
                        quiet(h,frame.head());
                        quiet(h,actor.resolve(false));
                        h.assertTrue(actor.head().equals(before),"denied channels changed");
                        held++;
                        frame=actor.update(t,aim.yaw(),aim.pitch(),sight,false,false,0);
                    }
                }
                if (frame.stage()==Motion.Stage.CONTACT && contact==0) contact=t;
                var root=new PoseSample(Vec3.ZERO,frame.controls(),1);
                var map=GridLayout.TWIN.map(root,1);
                h.assertTrue(previous==null || previous.safeTo(map) && previous.withinStep(map,.22),"unsafe arms");
                previous=map;
                quiet(h,frame.head());
                var out=actor.resolve(true);
                if (out.fire()) { shots++; first=t; turn=root.yaw(); }
                if (out.power()>0) {
                    h.assertTrue(sight && clear(world,target,eye,out),"beam off axis");
                    pulses++;
                    energy+=out.power();
                }
                upper=Math.max(upper,out.upper());
                lower=Math.max(lower,out.lower());
                peak=Math.max(peak,bound(before,out));
                response|=out.phase()==switch (kind) {
                    case CLEAR -> HeadMotion.Phase.HIT;
                    case HURT -> HeadMotion.Phase.HURT;
                    default -> HeadMotion.Phase.MISS;
                };
                quiet(h,actor.update(t,-17,-12,false,false,false,0).head());
                quiet(h,actor.resolve(true));
                if (!actor.ready()) continue;
                LogUtils.getLogger().info("BODY_ACTION mode={} contact={} fire={} pulses={} shots={} energy={} "
                        +"radius9={} turn={} upper={} lower={} denials={} ready={}",kind,contact,first,pulses,
                        shots,energy,peak,turn,upper,lower,held,t);
                int active=switch (kind) { case CLEAR -> 20; case HURT -> 3; default -> 0; };
                h.assertTrue(response && pulses==active && shots==(active>0?1:0) && peak<.194
                        && (shots==0 || turn>45 && upper>10.7 && lower>24)
                        && actor.target()==null && actor.head().phase()==HeadMotion.Phase.REST,"incomplete action "+kind);
                if (kind==Case.CLEAR) h.assertTrue(held==6 && first>=contact+6 && Math.abs(energy-16)<.001,"reacquire");
                h.succeed();
                return;
            }
            h.fail("body never returned");
        } finally {
            if (placed && world.getBlockState(target).is(Blocks.STONE)) world.removeBlock(target,false);
            if (occluded && world.getBlockState(cover).is(Blocks.OBSIDIAN)) world.removeBlock(cover,false);
        }
    }

    @GameTest(template="joint",batch="body_action")
    public static void actionRestore(GameTestHelper h) {
        var actor=new BodyAction(.5,.4,17,-12,6,12,27);
        int t=0;
        double peak=0;
        h.assertTrue(actor.head().yaw()==17 && actor.head().lower()==27 && !actor.bind(Vec3.ZERO),"stored action retained");
        while (!actor.ready() && t<160) {
            var before=actor.head();
            actor.update(++t,0,0,true,true,false,0);
            var p=actor.resolve(true);
            quiet(h,p);
            peak=Math.max(peak,bound(before,p));
        }
        h.assertTrue(actor.ready() && actor.head().yaw()==0 && actor.head().lower()==0,"failed restore");
        int recovery=t;
        double y=0,p=0;
        for (int i=0;i<320;i++) {
            var before=actor.head();
            actor.update(++t,Double.NaN,Double.NaN,true,false,false,0);
            var now=actor.resolve(true);
            quiet(h,now);
            y=Math.max(y,Math.abs(now.yaw()));
            p=Math.max(p,now.pitch());
            peak=Math.max(peak,bound(before,now));
        }
        h.assertTrue(y>2 && p>1,"flat idle");
        for (int round=0;round<3;round++) {
            var target=new Vec3(4,-2,-32);
            h.assertTrue(actor.bind(target),"rearm failed");
            int shots=0,active=0;
            for (int step=0;step<550 && !actor.ready();step++) {
                var before=actor.head();
                // Simulate changing bearing as the eye moves, then a point just beyond pitch limits.
                var aim=BodyAction.aim(new Vec3(.55*Math.sin(.036*step),.45*Math.sin(.03*step),0),target);
                actor.update(++t,aim.yaw(),round==1?6.1:aim.pitch(),true,active==3,false,0);
                var now=actor.resolve(true);
                if (now.fire()) shots++;
                if (now.power()>0) active++;
                h.assertTrue(Math.abs(now.yaw())<=8.5 && Math.abs(now.pitch())<=6 && Math.abs(now.roll())<=3
                        && now.upper()<=4.8+1e-8 && now.lower()<=10.8+1e-8,"reduced envelope");
                peak=Math.max(peak,bound(before,now));
            }
            h.assertTrue(actor.ready() && shots==(round==1?0:1),"stale or spurious round "+round);
        }
        LogUtils.getLogger().info("BODY_RESTORE settle={} idleYaw={} idlePitch={} radius9={} total={}",recovery,y,p,peak,t);
        h.assertTrue(peak<.194,"restore jump");
        h.succeed();
    }
}
