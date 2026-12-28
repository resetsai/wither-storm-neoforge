package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TwinMotorTests {
    // Same pair of nonlinear nine-frame columns used by ColumnView, without client classes.
    private static Lattice bentColumn(int polarity) {
        var q = new ArrayList<Quaterniondc>();
        for (int i = 0; i < 9; i++) {
            double a = (i-4)*Math.PI/4;
            q.add(new Quaterniond().rotationZ(Math.PI/2+.35*Math.sin(a)+polarity*.23*Math.cos(a))
                    .rotateY(.16*Math.sin(2*a)).rotateX(.24*Math.sin(a)+polarity*.14*Math.cos(a)));
        }
        return new Lattice(new PoseSample(Vec3.ZERO,q,1),3000,.5,.5,
                new BlockPos(0,-1,-1),new BlockPos(2999,1,1));
    }

    @GameTest(template = "joint")
    public static void originalColumnAnchor(GameTestHelper h) {
        var q = new ArrayList<Quaterniondc>();
        for (int i = 0; i < 9; i++) q.add(new Quaterniond().rotationZ(Math.PI/2));
        var pose = new PoseSample(new Vec3(80,140,160),q,1);
        var map = new Lattice(pose,3000,.5,.5,new BlockPos(0,-1,-1),new BlockPos(2999,1,1));
        double error = 0;
        for (int i = 0; i <= 3000; i++) {
            var p = map.project(i,1,1);
            error = Math.max(error,p.distanceTo(pose.start().add(-.5,i,.5)));
        }
        h.assertTrue(map.safe() && error < 1e-8,"Zero-based column changed");
        var a = bentColumn(1);
        var b = bentColumn(-1);
        h.assertTrue(a.safe() && b.safe() && a.safeTo(b) && b.safeTo(a),"Unsafe column transition");
        double inverse = 0;
        for (var m : new Lattice[]{a,a.between(b,.5),b}) for (int x = 0; x < 3000; x++) {
            var cell = new BlockPos(x,x%3-1,(x/3)%3-1);
            var p = Vec3.atLowerCornerOf(cell).add(.77,.35,.63);
            var recovered = m.inverseInCell(m.project(p),cell);
            h.assertTrue(recovered != null,"Missing inverse "+cell);
            inverse = Math.max(inverse,p.distanceTo(recovered));
        }
        h.assertTrue(inverse < 1e-7,"Changed curved column inverse");
        LogUtils.getLogger().info("FLEX_TWIN_COLUMN sections=3001 verticalError={} inverse9000={}",error,inverse);
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 1250)
    public static void twinPhysicalDrive(GameTestHelper h) {
        var run = new Trial(h);
        for (int i = 1; i <= 1190; i++) h.runAfterDelay(i,run::tick);
    }

    private record Ticket(ServerLevel level, ChunkPos chunk) {}

    /** One real room, one physical assembly, no second FlexRig at this position. */
    private static final class Trial {
        final GameTestHelper h;
        final ServerLevel world, grid;
        final BlockPos base = new BlockPos(1220+96*135,153,69);
        final BlockPos origin = new BlockPos(2044+96*135,176,80);
        final Vec3 pivot = Vec3.atLowerCornerOf(base).add(6,.5,3);
        final BlockPos wall = base.offset(-30,0,0);
        final List<Ticket> tickets = new ArrayList<>();
        boolean done, placed, obstruction;
        int age, t, held;
        TwinMotor motor;
        CellGrid cells;
        TwinPose.Frame before, stopped;
        TwinPose goal = TwinPose.target(pivot,24,8,24,8);
        Container chest;
        Vec3 left;
        double drift, rootError, peak, jointError, firstLeft, firstRight, reverseRight;

        Trial(GameTestHelper h) {
            this.h = h;
            world = h.getLevel();
            h.assertTrue(world.getServer() instanceof GameTestServer,"Dedicated GameTest only");
            grid = world.getServer().getLevel(Level.END);
        }

        void load(ServerLevel level, BlockPos low, BlockPos high) {
            for (int x = low.getX()>>4; x <= high.getX()>>4; x++)
                for (int z = low.getZ()>>4; z <= high.getZ()>>4; z++)
                    if (level.setChunkForced(x,z,true)) tickets.add(new Ticket(level,new ChunkPos(x,z)));
        }

        void build() {
            for (var p : BlockPos.betweenClosed(origin.offset(TwinPose.MIN),origin.offset(TwinPose.MAX)))
                h.assertTrue(grid.isEmptyBlock(p) && grid.getBlockEntity(p) == null,"Occupied test site "+p);
            placed = true;
            Workshop.install(grid,origin,false);
            for (int x = -32; x < 44; x++) if (x < 0 || x >= 12)
                for (int z = 2; z <= 3; z++) grid.setBlockAndUpdate(origin.offset(x,0,z),Blocks.STONE.defaultBlockState());
            var lever = origin.offset(3,1,1);
            grid.setBlockAndUpdate(lever,grid.getBlockState(lever).setValue(LeverBlock.POWERED,true));
            chest = (Container) grid.getBlockEntity(origin.offset(8,1,4));
            ((Container) grid.getBlockEntity(origin.offset(3,1,4))).setItem(0,new ItemStack(Items.DIAMOND,2));
            cells = snapshot();
            motor = new TwinMotor(world,cells,pivot);
            before = motor.frame();
            h.assertTrue(world.isEmptyBlock(wall) && world.setBlockAndUpdate(wall,Blocks.OBSIDIAN.defaultBlockState()),
                    "Could not place a left-only obstacle");
            obstruction = true;
        }

        CellGrid snapshot() {
            return CellGrid.of(TwinPose.MIN,TwinPose.MAX,p -> grid.getBlockState(origin.offset(p)));
        }

        void tick() {
            if (done) return;
            try {
                h.assertTrue(++age < 1190,"Twin trial timeout "+t);
                if (age == 1) {
                    load(world,base.offset(-38,-2,-17),base.offset(50,9,23));
                    load(grid,origin.offset(TwinPose.MIN),origin.offset(TwinPose.MAX));
                }
                if (!placed) {
                    for (var ticket : tickets)
                        if (!ticket.level.isPositionEntityTicking(ticket.chunk.getMiddleBlockPosition(150))) return;
                    build();
                }
                if (step()) {
                    finish();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                if (!done) finish();
                throw failure;
            }
        }

        boolean step() {
            t++;
            if (t == 450 || t == 470) {
                for (int z = 2; z <= 3; z++) grid.setBlockAndUpdate(origin.offset(-32,0,z),
                        (t == 450 ? Blocks.AIR : Blocks.STONE).defaultBlockState());
                var lever = origin.offset(3,1,1);
                grid.setBlockAndUpdate(lever,grid.getBlockState(lever).setValue(LeverBlock.POWERED,t == 470));
            }
            if (t <= 25 || t >= 450 && t <= 490) cells = snapshot();
            if (t == 469) h.assertTrue(!grid.getBlockState(origin.offset(8,1,1))
                    .getValue(RedstoneLampBlock.LIT),"Stopped motor froze workshop logic");
            var current = motor.advance(cells,goal);
            h.assertTrue(current.map.safe() && before.map.safeTo(current.map) && before.map.withinStep(current.map,.22),
                    "Unsafe frame "+t);
            for (int x : new int[]{-36,-32,6,44,48})
                peak = Math.max(peak,current.map.project(x,.5,3).distanceTo(before.map.project(x,.5,3)));
            var surface = new SurfaceMotion(motor.projected());
            for (double x : new double[]{4.5,6,7.5}) {
                var box = AABB.ofSize(current.map.project(x,1,3).add(0,.95,0),.6,1.8,.6);
                h.assertTrue(!surface.intersects(box) && surface.support(box,.09,.01) != null,
                        "Root passage lost clearance or floor "+x+" t="+t);
            }
            if (t >= 449 && t <= 470) {
                var tip = motor.projected().pick(current.map.project(-31.5,1.8,2.5),current.map.project(-31.5,-.4,2.5));
                h.assertTrue(t > 449 && t < 470 ? tip == null : tip != null && tip.pos().equals(new BlockPos(-32,0,2)),
                        "Tip geometry stale "+t);
            }
            if (t >= 450 && t < 470) {
                h.assertTrue("承重断开".equals(motor.obstacle()) && !motor.live() && current == before,
                        "Severed support drove a branch");
                return false;
            }
            var raw = motor.measured();
            h.assertTrue(motor.live() && raw != null && raw.left().start().equals(raw.right().start()),"Split anchor");
            if (t == 1) h.assertTrue(Math.abs(raw.right().yaw()) < .01,"Measured pose jumped to input");
            rootError = Math.max(rootError,raw.left().start().distanceTo(pivot));
            jointError = Math.max(jointError,motor.error());
            if (motor.obstacle() != null) {
                h.assertTrue(obstruction && motor.obstacle().startsWith("地形"),"Wrong obstacle "+motor.obstacle()+" "+t);
                if (stopped == null) stopped = before;
                h.assertTrue(current == stopped && world.getBlockState(wall).is(Blocks.OBSIDIAN),
                        "One branch advanced through a blocked sweep");
                if (++held == 30) {
                    world.removeBlock(wall,false);
                    obstruction = false;
                }
            }
            if (t == 240) {
                firstLeft = raw.left().yaw();
                firstRight = raw.right().yaw();
                left = current.map.project(-32,.5,3);
                h.assertTrue(held == 30 && Math.abs(firstLeft+24) < .75 && Math.abs(firstRight-24) < .75
                        && left.z < pivot.z-6 && current.map.project(44,.5,3).z < pivot.z-6,
                        "No coordinated recovery held="+held+" raw="+firstLeft+"/"+firstRight);
                goal = TwinPose.target(pivot,24,8,-20,-6);
            }
            if (t > 240 && t <= 449) drift = Math.max(drift,left.distanceTo(current.map.project(-32,.5,3)));
            if (t == 449) {
                h.assertTrue(grid.getBlockState(origin.offset(8,1,1)).getValue(RedstoneLampBlock.LIT),
                        "Workshop lamp was never activated");
                reverseRight = raw.right().yaw();
                h.assertTrue(Math.abs(reverseRight+20) < .8 && drift < .25 && current.map.project(44,.5,3).z > pivot.z+5,
                        "Coupled branch drift="+drift+" raw="+reverseRight);
                goal = TwinPose.target(pivot,-16,10,14,-4);
            }
            before = current;
            if (t < 720) return false;
            h.assertTrue(rootError < .10 && jointError < .10 && Math.abs(raw.left().yaw()-16) < .8
                    && Math.abs(raw.right().yaw()-14) < .8 && grid.getBlockEntity(origin.offset(8,1,4)) == chest
                    && chest.countItem(Items.DIAMOND) == 2 && grid.getBlockState(origin.offset(8,1,1))
                    .getValue(RedstoneLampBlock.LIT),"Bad final state "+rootError+"/"+jointError
                    +" raw="+raw.left().yaw()+"/"+raw.right().yaw());
            LogUtils.getLogger().info("FLEX_TWIN_MOTOR ticks={} root={} joint={} hold={} raw={}/{} reverse={} "
                    +"leftDrift={} peak={} cut=20 restored={}/{} chest=2 lamp=on/off/on clear=2160",
                    t,rootError,jointError,held,firstLeft,firstRight,reverseRight,drift,peak,
                    raw.left().yaw(),raw.right().yaw());
            return true;
        }

        void finish() {
            done = true;
            if (motor != null) motor.close();
            if (obstruction && world.getBlockState(wall).is(Blocks.OBSIDIAN)) world.removeBlock(wall,false);
            if (placed) for (var p : BlockPos.betweenClosed(origin.offset(TwinPose.MIN),origin.offset(TwinPose.MAX))) {
                if (grid.getBlockEntity(p) instanceof Container chest) chest.clearContent();
                grid.setBlock(p.immutable(),Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
            }
            for (var ticket : tickets) ticket.level.setChunkForced(ticket.chunk.x,ticket.chunk.z,false);
            h.assertTrue(motor == null || !motor.live(),"Leaked physics handles");
        }
    }
}
