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
public final class SupportTests {
    private static AABB player(Vec3 p) {
        return new AABB(p.x-.3,p.y,p.z-.3,p.x+.3,p.y+1.8,p.z+.3);
    }

    private static ProjectedGrid scene(double yaw, double pitch, double shift, boolean gap) {
        var cells = CellGrid.of(Workshop.MIN,Workshop.MAX, p -> {
            boolean inside = p.getX() >= 0 && p.getX() < 12;
            boolean hole = gap && p.equals(new BlockPos(6,0,2));
            return (inside && !hole && (p.getY() == 0 || p.getY() == 4 || p.getX() == 0 && p.getY() > 0 && p.getY() < 4)
                    ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        });
        var q = new Quaterniond().rotationY(Math.toRadians(yaw)).rotateZ(Math.toRadians(pitch));
        var pose = new PoseSample(new Vec3(0,.5,3+shift),new Quaterniond(),new Quaterniond().slerp(q,.5),q,1);
        return new ProjectedGrid(cells,Lattice.accept(null,Lattice.workshop(pose)));
    }

    @GameTest(template = "joint")
    public static void restoreOnlyRealFooting(GameTestHelper h) {
        var id = java.util.UUID.randomUUID();
        var from = scene(0,0,0,false);
        var feet = new Vec3(6.5,1,2.5);
        var body = player(feet);
        var old = Footing.capture(id,from,feet,body);
        h.assertTrue(old != null,"missed player at logout");
        var copy = Footing.read(old.save(),id,feet);
        h.assertTrue(old.equals(copy),"lost local contact");
        var next = scene(22,4,1,false);
        var restored = copy.landing(next,body);
        h.assertTrue(restored != null && new SurfaceMotion(next).support(player(restored),.001,.001) != null,"invalid landing");
        h.assertTrue(copy.landing(scene(22,4,1,true),body) == null,"relocated to a destroyed cell");
        h.assertTrue(Footing.read(old.save(),id,feet.add(1,0,0)) == null,"relocated a different player position");
        h.assertTrue(Footing.read(old.save(),java.util.UUID.randomUUID(),feet) == null,"bound to a different assembly");
        h.assertTrue(Footing.capture(id,from,feet.add(0,1,0),body.move(0,1,0)) == null,"bound while airborne");
        LogUtils.getLogger().info("FLEX_FOOTING feet={} restored={} rejected=hole,position,uuid,air",feet,restored);
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void surfaceSweep(GameTestHelper h) {
        var flat = scene(0,0,0,false);
        var space = new SurfaceMotion(flat);
        var on = player(new Vec3(6.5,1,2.5));
        h.assertTrue(space.axis(on,1,-20)==0,"missed ground on high-speed fall");
        h.assertTrue(Math.abs(space.axis(on,1,20)-1.2)<1e-6,"missed ceiling");
        h.assertTrue(Math.abs(space.axis(on,0,-20)+5.2)<1e-6,"missed wall");
        h.assertTrue(space.support(on,.01,.01) != null && !space.intersects(on.deflate(1e-4)),"floor overlap");
        h.assertTrue(space.support(on.move(0,0,-2.78),.01,.01) != null,"narrow edge not supported");
        h.assertTrue(space.support(on.move(0,0,-2.82),.01,.01) == null,"walked on air beyond edge");
        h.assertTrue(space.collide(on,new Vec3(0,.42,0),.6,true).y == .42,"jump clamped");
        var hole = scene(0,0,0,true);
        h.assertTrue(new SurfaceMotion(hole).axis(on,1,-3)==-3,"hidden floor over a hole");
        h.assertTrue(SurfaceMotion.carry(flat,hole,on).equals(Vec3.ZERO),"missing support carried the player");
        var translated = scene(0,0,.05,false);
        var shift = SurfaceMotion.carry(flat,translated,on);
        h.assertTrue(shift.distanceTo(new Vec3(0,0,.05)) < 1e-6,"bad carry distance " + shift);
        var moving = on;
        var last = flat;
        double maxStep = 0;
        for (int i = 1; i <= 80; i++) {
            double t = Math.sin(i*Math.PI/40);
            var next = scene(18*t,5*t,t,false);
            var delta = SurfaceMotion.carry(last,next,moving);
            maxStep = Math.max(maxStep,delta.length());
            moving = moving.move(delta);
            var now = new SurfaceMotion(next);
            var support = now.support(moving,.0001,.0001);
            h.assertTrue(support != null && !now.intersects(moving.deflate(1e-4)),"lost moving floor at " + i);
            last = next;
        }
        var error = moving.getCenter().distanceTo(on.getCenter());
        h.assertTrue(error < .0001,"orbit drift " + error);
        LogUtils.getLogger().info("FLEX_SWEEP_OK steps=80 wall=5.2 ceiling=1.2 hole=fall carry={} maxStep={} drift={}",shift,maxStep,error);
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void obstacleBetweenSafeEnds(GameTestHelper h) {
        var old = scene(0,0,0,false);
        var next = scene(0,0,2.4,false);
        var wall = new AABB(.25,1.1,6.2,.75,2,6.4);
        // Use a single narrow upright: both end poses are clear of the obstacle.
        var one = CellGrid.of(Workshop.MIN,Workshop.MAX, p -> (p.equals(new BlockPos(0,1,5))
                ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        var a = new ProjectedGrid(one,old.map);
        var b = new ProjectedGrid(one,next.map);
        h.assertTrue(!new SurfaceMotion(a).intersects(wall) && !new SurfaceMotion(b).intersects(wall),
                "endpoints must be clear");
        h.assertTrue(SweepGuard.hits(a,b,wall,Vec3.ZERO),"missed body crossing between frames");
        h.assertTrue(!SweepGuard.hits(a,b,wall,new Vec3(0,0,2.4)),"co-moving target blocked");
        h.assertTrue(!SweepGuard.hits(a,b,wall.move(1,0,0),Vec3.ZERO),"obstacle outside sweep");
        h.assertTrue(a.map.safeTo(b.map),"translation rejected");
        h.assertTrue(!scene(-32,0,0,false).map.safeTo(scene(32,0,0,false).map),"unsafe shortcut");
        LogUtils.getLogger().info("FLEX_CONTINUOUS_OK endpoints=clear between=blocked coMotion=clear shortcut=blocked");
        h.succeed();
    }
}
