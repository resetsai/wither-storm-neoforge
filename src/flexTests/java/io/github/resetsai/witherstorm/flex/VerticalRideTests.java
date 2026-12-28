package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Full projected poses with deterministic vertical travel. No client replica or global rig installed. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class VerticalRideTests {
    private static final Vec3 FEET = new Vec3(923.5,124,40.5);
    private static final Vec3 HOME = new Vec3(6.5,1,3);
    private static final double SPEED = .085;
    private static final Vec3 GRAVITY = new Vec3(0,-.08*.98,0);

    private static CellGrid floor(boolean hole) {
        return CellGrid.of(Workshop.MIN,Workshop.MAX, p -> (p.getX() >= 0 && p.getX() < 12
                && (p.getY() == -2 || p.getY() == 0 && (!hole || p.getX() != 6))
                ? Blocks.STONE : Blocks.AIR).defaultBlockState());
    }

    private static ProjectedGrid scene(CellGrid floor, double height, double pitch) {
        var q = new Quaterniond().rotationZ(Math.toRadians(pitch));
        var pose = new PoseSample(FEET.add(-6.5,height-.5,0),q,q,q,1);
        return new ProjectedGrid(floor,Lattice.workshop(pose));
    }

    private static void start(ServerPlayer p, double height) {
        p.setPos(FEET.add(0,height,0));
        p.fallDistance = 0;
        p.setOnGround(height == 0);
        p.setDeltaMovement(GRAVITY);
    }

    // Same order as EntityMovement: terrain first, then the projected faces.
    private static Vec3 fall(ServerPlayer p, ProjectedGrid grid) {
        var gravity = p.getDeltaMovement();
        var box = p.getBoundingBox();
        var world = p.level();
        var terrain = Entity.collideBoundingBox(p,gravity,box,world,world.getEntityCollisions(p,box.expandTowards(gravity)));
        return FlexBodies.collide(p,terrain,grid);
    }

    private static boolean seated(ServerPlayer p, ProjectedGrid grid) {
        var surface = new SurfaceMotion(grid);
        var box = p.getBoundingBox();
        return surface.support(box,1e-5,1e-5) != null && !surface.intersects(box.deflate(1e-5))
                && p.getDeltaMovement().y < 0 && fall(p,grid).y == 0;
    }

    private static void ride(GameTestHelper h, ServerPlayer p, CellGrid floor, int gap, int sign, boolean pitch) {
        var previous = scene(floor,0,0);
        var history = new RideHistory();
        history.accept(previous);
        start(p,0);
        for (int tick = 1; tick <= 30; tick++) {
            var next = scene(floor,tick*sign*SPEED,pitch ? sign*tick*.12 : 0);
            history.accept(next);
            if (tick % gap != 0) continue;
            var old = p.getBoundingBox();
            FlexBodies.carry(p,previous,next,tick);
            var change = p.getBoundingBox().getCenter().subtract(old.getCenter());
            h.assertTrue(seated(p,next) && change.y*sign > .08*gap && history.matches(old,change,p.maxUpStep())
                    && next.map.project(HOME).subtract(p.position()).horizontalDistance() < 1e-5,
                    "Lost vertical carry at tick " + tick + " gap=" + gap + " direction=" + sign + " pitch=" + pitch);
            previous = next;
        }
    }

    private static void landing(GameTestHelper h, ServerPlayer p, CellGrid floor, int gap, double pitch) {
        // Time a real fall so the player is still 15 mm above the last received surface
        // just before the new pose arrives. Earlier frames can never carry this airborne player.
        double height = .015, speed = -GRAVITY.y;
        for (int i = 1; i < gap; i++) {
            height += speed;
            speed = (speed + .08)*.98;
        }
        var previous = scene(floor,0,0);
        var next = scene(floor,gap*SPEED,pitch);
        start(p,height);
        for (int i = 1; i < gap; i++) {
            h.assertTrue(fall(p,previous).y == p.getDeltaMovement().y,"Unexpected early landing");
            p.travel(Vec3.ZERO);
        }
        var feet = p.position();
        h.assertTrue(!p.onGround() && Math.abs(feet.y-FEET.y-.015) < 1e-5 && p.getDeltaMovement().y < 0,
                "Invalid fall fixture " + feet);
        var surface = new SurfaceMotion(next);
        if (gap >= 6) h.assertTrue(surface.footLift(p.getBoundingBox()) == 0 && fall(p,next).y < 0,
                "Expected a missed landing with shallow recovery alone");
        FlexBodies.carry(p,previous,next,gap);
        h.assertTrue(seated(p,next) && p.getY() > feet.y && feet.subtract(p.position()).horizontalDistanceSqr() == 0,
                "Passed through rising deck gap=" + gap + " pitch=" + pitch);
        var end = p.position();
        FlexBodies.carry(p,null,next,gap);
        h.assertTrue(p.position().equals(end),"Applied landing twice");
    }

    private static void gap(GameTestHelper h, ServerPlayer p, ProjectedGrid initial, ProjectedGrid hole) {
        start(p,0);
        FlexBodies.carry(p,initial,hole,1);
        h.assertTrue(p.position().equals(FEET) && fall(p,hole).y < 0,"New hole kept player aloft");
        for (int i = 0; i < 12; i++) {
            var clipped = fall(p,hole);
            if (clipped.y > p.getDeltaMovement().y) {
                p.move(MoverType.SELF,clipped);
                h.assertTrue(i >= 5 && seated(p,hole) && Math.abs(p.getY() - FEET.y + 2) < 1e-5,
                        "Did not land on the lower floor");
                return;
            }
            p.travel(Vec3.ZERO);
        }
        h.fail("Missed lower floor");
    }

    private static void ceiling(GameTestHelper h, ServerPlayer p, CellGrid deck) {
        var world = p.serverLevel();
        var roof = BlockPos.containing(FEET).above(2);
        h.assertTrue(world.isEmptyBlock(roof),"Occupied roof fixture");
        start(p,0);
        world.addNewPlayer(p);
        try {
            h.assertTrue(world.players().contains(p) && world.setBlockAndUpdate(roof,Blocks.STONE.defaultBlockState()),
                    "Could not install roof fixture");
            var deck0 = scene(deck,0,0);
            var deck2 = scene(deck,2*SPEED,0);
            var deck3 = scene(deck,3*SPEED,0);
            h.assertTrue(SweepGuard.obstacle(world,deck0,deck2) == null,"Clear lift unexpectedly blocked");
            FlexBodies.carry(p,deck0,deck2,2);
            var limit = p.position();
            h.assertTrue(seated(p,deck2) && "乘员前方受阻".equals(SweepGuard.obstacle(world,deck2,deck3)),
                    "Server did not stop at ceiling");
            FlexBodies.carry(p,deck2,deck3,3);
            h.assertTrue(p.position().equals(limit),"Forced seated player through terrain");
            start(p,.015);
            var airborne = p.position();
            FlexBodies.carry(p,deck0,scene(deck,.85,0),10);
            h.assertTrue(p.position().equals(airborne),"Forced falling player through terrain");
        } finally {
            if (world.getBlockState(roof).is(Blocks.STONE)) world.removeBlock(roof,false);
            world.removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);
        }
    }

    @GameTest(template = "joint")
    public static void lifts(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer && FlexRig.find(world) == null,"Dedicated GameTest only");
        world.getChunk(57,2);
        world.getChunk(58,2);
        var deck = floor(false);
        var p = PlayerFixture.make(world,"LiftProbe");
        for (int gap : new int[]{1,3,6,10}) {
            for (int sign : new int[]{1,-1}) {
                ride(h,p,deck,gap,sign,false);
                ride(h,p,deck,gap,sign,true);
            }
            landing(h,p,deck,gap,0);
            landing(h,p,deck,gap,gap*.12);
            landing(h,p,deck,gap,-gap*.12);
        }
        var initial = scene(deck,0,0);
        var hole = scene(floor(true),0,0);
        gap(h,p,initial,hole);
        start(p,.015);
        var airborne = p.position();
        FlexBodies.carry(p,null,scene(deck,.51,0),6);
        FlexBodies.carry(p,initial,scene(floor(false),.51,0),6);
        FlexBodies.carry(p,hole,scene(hole.cells,.51,0),6);
        FlexBodies.carry(p,initial,scene(deck,1.6,0),10);
        FlexBodies.carry(p,initial,scene(deck,-.51,0),6);
        p.setDeltaMovement(0,.3,0);
        FlexBodies.carry(p,initial,scene(deck,.51,0),6);
        h.assertTrue(p.position().equals(airborne),"Invalid support, distance or ascent accepted");
        start(p,-.3);
        var embedded = p.position();
        FlexBodies.carry(p,initial,scene(deck,.51,0),6);
        h.assertTrue(p.position().equals(embedded),"Extruded a player already inside the old floor");
        ceiling(h,p,deck);
        LogUtils.getLogger().info("FLEX_LIFT speed=0.085 gaps=1/3/6/10 rides=16 landings=12 hole=2 roof=blocked");
        h.succeed();
    }
}
