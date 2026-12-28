package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MovementValidationTests {
    private static ProjectedGrid scene(CellGrid cells, double slope, double offset) {
        var q = new Quaterniond().rotationZ(slope);
        var pose = new PoseSample(new Vec3(80,118.5+offset,163), q, q, q, 1);
        return new ProjectedGrid(cells,Lattice.workshop(pose,true));
    }

    private static AABB standing(ProjectedGrid grid, double x, double z) {
        var raw = new AABB(x-.3,119,z-.3,x+.3,120.8,z+.3);
        var foot = new SurfaceMotion(grid).support(raw,.02,.02);
        if (foot == null) throw new AssertionError("missing fixture floor");
        return raw.move(0,foot.point().y-raw.minY,0);
    }

    /** Reproduce the original per-pose rejection using the final position, even when grounded. */
    private static boolean direct(ProjectedGrid grid, AABB from, Vec3 delta) {
        var s = new SurfaceMotion(grid);
        return !s.intersects(from.deflate(.015)) && !s.intersects(from.move(delta).deflate(.015))
                && s.collide(from,delta,.6,true).distanceToSqr(delta) < .035*.035;
    }

    @GameTest(template = "grid")
    public static void supportedPacket(GameTestHelper h) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        double slope = -.00005;
        var server = scene(cells,slope,0);
        // Observed X/Z travel and positive final dy. Synthesize the missing poses on a shallow
        // rising deck, choosing a tiny vertical carry that produces that dy on the client.
        double[][] walks = {
                {111.99347593,163.29727214,-.21508762,.03364467,.00000276032},
                {111.65730901,163.39257018,-.18808274,.02884313,.00000509530},
                {99.08714910,162.73049561,-.21642202,-.02494650,.00000259905}
        };
        int oldCorrections = 0;
        for (var w : walks) {
            var from = standing(server,w[0],w[1]);
            var client = scene(cells,slope,w[4]-Math.tan(slope)*w[2]);
            var carry = SurfaceMotion.carry(server,client,from);
            var input = new Vec3(w[2],-.0784000015,w[3]);
            var actual = new SurfaceMotion(client).collide(from.move(carry),input,.6,true);
            var delta = carry.add(actual);
            h.assertTrue(Math.abs(delta.y-w[4]) < 1e-8 && actual.x == w[2] && actual.z == w[3],
                    "client did not walk " + delta);
            boolean direct = false;
            for (int i = 0; i < 4; i++) {
                var history = scene(cells,slope,i*.0000001);
                direct |= direct(history,from,delta);
                h.assertTrue(FlexBodies.walkOnContact(history,from,delta,.6), "legal step rejected " + delta);
            }
            if (!direct) oldCorrections++;
        }
        h.assertTrue(oldCorrections == walks.length,"fixture must reproduce old corrections");
        LogUtils.getLogger().info("FLEX_WALK_VALIDATED traces={} oldRejected={} supported=accepted history=4",
                walks.length,oldCorrections);
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void wavePacket(GameTestHelper h) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        // From a walk at amplitude 16 deg with the nine-point motor. Replay the six final deltas
        // on a short synthetic moving tangent (the old run did not record its quaternions).
        double[][] walks = {
                {-.22912962482,.11698602549,.00077267874},
                {-.20407460941,.11784055407,.00118961692},
                {-.17978931569,.11922154656,.00081078881},
                {-.22705448154,.06395134726,.00106926122},
                {-.20125537655,.05741037560,.00082969798},
                {-.22505562040,.04561012033,.00068583850}
        };
        // The first horizontal axis climbs, then the second descends. A sweep that starts
        // with only the net positive dy hits the high corner between the two axes.
        var q = new Quaterniond().rotationZ(-.030).rotateX(.025);
        var origin = new Vec3(80,118.5,163);
        var from = new ProjectedGrid(cells,Lattice.workshop(new PoseSample(origin,q,q,q,1),true));
        var s = new SurfaceMotion(from);
        AABB rough = new AABB(116.7,118.7,162.7,117.3,120.5,163.3);
        AABB body = rough.move(0,s.support(rough,.9,.9).point().y-rough.minY,0);
        for (var w : walks) {
            var change = new Vec3(w[0],w[2],w[1]);
            var shift = new Vec3(0,w[2]-Math.tan(-.030)*w[0]+Math.tan(.025)/Math.cos(-.030)*(w[1]-.02),.02);
            var next = new ProjectedGrid(cells,Lattice.workshop(new PoseSample(origin.add(shift),q,q,q,1),true));
            Vec3 ride = SurfaceMotion.carry(from,next,body);
            var input = new Vec3(w[0],-.0784000015,w[1]-shift.z);
            Vec3 actual = ride.add(new SurfaceMotion(next).collide(body.move(ride),input,.6,true));
            h.assertTrue(actual.distanceToSqr(change) < 1e-12,"bad walking fixture " + actual);
            h.assertTrue(!direct(from,body,actual) && !direct(next,body,actual)
                    && !FlexBodies.walkOnContact(from,body,actual,.6)
                    && !FlexBodies.walkOnContact(next,body,actual,.6), "old validation did not reject " + actual);
            h.assertTrue(pairedWalk(from,next,body,actual,.6), "false wave correction " + actual);
            h.assertTrue(!pairedWalk(from,next,body.move(0,.01,0),actual,.6)
                    && !pairedWalk(from,next,body,actual.add(0,.004,0),.6)
                    && !pairedWalk(next,from,body,actual,.6),
                    "airborne, wrong contact or reversed carry accepted");
        }
        LogUtils.getLogger().info("FLEX_WALK_WAVE traces={} oldRejected={} carried={} invalid=blocked",
                walks.length,walks.length,walks.length);
        h.succeed();
    }

    private static boolean pairedWalk(ProjectedGrid a, ProjectedGrid b, AABB body, Vec3 change, double step) {
        var replay = new RideHistory();
        replay.accept(a);
        replay.accept(b);
        return replay.matches(body,change,step);
    }

    @GameTest(template = "grid")
    public static void frozenTail(GameTestHelper h) {
        // Recorded failure: five small motions, then the wall waited. The client consumed
        // versions 205..229 in a single tick. An unbroken prefix must end by frame 16.
        var start = RideHistory.Window.first(205);
        var flow = start;
        for (int i = 1; i <= 32; ++i) {
            flow = flow.next(205+i,i <= 5);
            h.assertTrue(flow.follows(start,true), "lost continuous rider at "+i);
        }
        h.assertTrue(!flow.follows(start,false) && !flow.next(238,false).follows(start,true)
                && !start.next(207,false).follows(start,true) && !RideHistory.Window.first(206).follows(start,true)
                && !start.follows(start,true), "accepted changed material, age, lost packet or reopened stream");
        var old = start;
        for (int i = 1; i <= 17; i++) old = old.next(205+i, i == 17 || i == 1);
        h.assertTrue(!old.follows(start,true), "frozen middle extended active deadline");
        var moving = start;
        for (int i = 1; i <= 11; i++) moving = moving.next(205+i,true);
        h.assertTrue(!moving.follows(start,true), "eleven motions bypassed the carry limit");

        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 || p.getZ() == 4 && p.getY() <= 2 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var first = scene(cells,0,0);
        var body = standing(first,102.5,163.5);
        var replay = new RideHistory();
        replay.accept(first);
        var delta = new Vec3(.011,.005,-.19);
        var q = new Quaterniond();
        var last = first;
        for (int i = 1; i <= 5; i++) {
            last = new ProjectedGrid(cells,Lattice.workshop(new PoseSample(
                    first.map.project(0,.5,3).add(delta.scale(i/5.)),q,q,q,1),true));
            replay.accept(last);
        }
        for (int i = 6; i <= 35; i++) replay.accept(last);
        h.assertTrue(replay.matches(body,delta,.6) && !replay.matches(body,delta.add(0,.003,0),.6)
                && !replay.matches(body,delta.add(0,0,.4),.6) && !replay.matches(body,delta,0),
                "incorrect frozen endpoint, false support or wall bypass");
        replay.accept(last);
        h.assertTrue(!replay.matches(body,delta,.6),"accepted an expired starting contact");
        LogUtils.getLogger().info("FLEX_WALK_TAIL motions=5 raw=32 latency=3 lost/age/edit/wall/expired=blocked");
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void burstCarry(GameTestHelper h) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 || p.getZ() == 4 && p.getY() <= 2 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var first = scene(cells,0,0);
        var body = standing(first,120.5,163);
        var delta = new Vec3(-.06992853613246552,.05861017602484253,-.2969162039427431);
        var replay = new RideHistory();
        replay.accept(first);
        var q = new Quaterniond();
        for (int i = 1; i <= 6; i++)
            replay.accept(new ProjectedGrid(cells,Lattice.workshop(new PoseSample(
                    first.map.project(0,.5,3).add(delta.scale(i/6.)),q,q,q,1),true)));
        h.assertTrue(replay.matches(body,delta,.6),"coalesced anchored move rejected");
        h.assertTrue(!replay.matches(body,delta.add(0,0,1.3),.6)
                && !replay.matches(body,delta.add(0,.003,0),.6), "wall or false support accepted");
        // The real wave ride spent 8 ticks awaiting its rider after the last movement.
        // An unchanged projection remains current, but a different, stale one must not.
        var paused = new ProjectedGrid(cells,Lattice.workshop(new PoseSample(
                first.map.project(0,.5,3).add(delta),q,q,q,1),true));
        for (int i = 0; i < 8; i++) replay.accept(paused);
        h.assertTrue(replay.matches(body,delta,.6) && !replay.matches(body,delta.add(0,.003,0),.6),
                "frozen suffix lost contact or accepted wrong altitude");
        var moved = new ProjectedGrid(cells,Lattice.workshop(new PoseSample(
                first.map.project(0,.5,3).add(delta).add(0,.085,0),q,q,q,1),true));
        for (int i = 0; i < 4; i++) replay.accept(moved);
        h.assertTrue(!replay.matches(body,delta,.6),"accepted an obsolete different altitude");
        replay.accept(scene(CellGrid.of(Workshop.MIN,Workshop.ARM_MAX,p -> Blocks.AIR.defaultBlockState()),0,0));
        h.assertTrue(!replay.matches(body,delta,.6),"support replayed across inventory revision");
        LogUtils.getLogger().info("FLEX_WALK_BURST frames=6 paused=8 wall/altitude/edit/stale=blocked");
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void lateFooting(GameTestHelper h) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 && p.getX() >= 12 || p.getY() == 3 && p.getX() == 20
                        ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var before = scene(cells,0,0);
        var next = scene(cells,0,.0670537551);
        var body = standing(before,118.5,163);
        var now = new SurfaceMotion(next);
        var gravity = new Vec3(0,-.0784000015,0);
        h.assertTrue(now.intersects(body.deflate(.003)) && now.collide(body,gravity,.6,false).y < -.07,
                "fixture must reproduce one lost support and sinking");
        double rise = now.footLift(body);
        var corrected = body.move(0,rise,0);
        h.assertTrue(Math.abs(rise-.0670537551)<1e-7 && !now.intersects(corrected.deflate(.003))
                && now.collide(corrected,gravity,.6,false).y == 0, "shallow contact not restored");
        var tooTall = new AABB(100.2,119,162.7,100.8,121.02,163.3);
        h.assertTrue(now.footLift(body.move(0,-.24,0)) == 0 && now.footLift(corrected) == 0
                && now.footLift(body.move(0,.1,0)) == 0 && now.footLift(body.move(-27.5,0,0)) == 0
                && now.footLift(tooTall) == 0, "deep impact, double ride, floating, missing floor or crushed head");
        LogUtils.getLogger().info("FLEX_FOOT_LIFT gap={} once=true deep/air/hole/head=blocked",rise);
        h.succeed();
    }

    @GameTest(template = "grid")
    public static void blockedPacket(GameTestHelper h) {
        var wall = new BlockPos(31,1,2);
        var cells = CellGrid.of(Workshop.MIN,Workshop.ARM_MAX, p ->
                (p.getY() == 0 && p.getX() >= 12 || p.equals(wall) || p.equals(wall.above())
                        ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var grid = scene(cells,0,0);
        var from = standing(grid,112.4,163.25);
        var around = new Vec3(-.22,0,.14);
        var s = new SurfaceMotion(grid);
        h.assertTrue(!s.intersects(from.deflate(1e-6)) && !s.intersects(from.move(around).deflate(1e-6)),
                "both endpoints must be clear");
        h.assertTrue(!direct(grid,from,around) && !FlexBodies.walkOnContact(grid,from,around,.6),
                "crossed a solid corner despite blocked X sweep");
        h.assertTrue(!FlexBodies.walkOnContact(grid,from,new Vec3(-.22,0,0),.6), "entered wall");
        var edge = standing(grid,92,163);
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge,new Vec3(-.4,0,0),.6), "walked on missing floor");
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge.move(0,.01,0),new Vec3(.2,0,0),.6),
                "manufactured contact while airborne");
        h.assertTrue(!FlexBodies.walkOnContact(grid,edge,new Vec3(.2,.05,0),.6), "accepted arbitrary ascent");
        LogUtils.getLogger().info("FLEX_WALK_BLOCKED corner=blocked wall=blocked gap=blocked air=blocked rise=blocked");
        h.succeed();
    }
}
