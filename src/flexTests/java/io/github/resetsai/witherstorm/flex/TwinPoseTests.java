package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TwinPoseTests {
    private static Vec3 tip(Lattice map, boolean left) {
        return map.project(left ? -32 : 44,.5,3);
    }

    private static void seam(GameTestHelper h, Lattice map, Vec3 root) {
        for (int y = -2; y <= 8; y++) for (int z = 0; z < 6; z++) {
            var local = new Vec3(6,y+.37,z+.63);
            var point = map.project(local);
            h.assertTrue(point.distanceTo(root.add(0,local.y-.5,local.z-3)) < 1e-8,"Root plane shifted");
            for (int x : new int[]{5,6}) {
                var back = map.inverseInCell(point,new BlockPos(x,y,z));
                h.assertTrue(back != null && back.distanceTo(local) < 1e-7,"Split face "+local);
            }
        }
    }

    @GameTest(template = "joint")
    public static void twinGeometry(GameTestHelper h) {
        var root = new Vec3(80,140,160);
        var idle = TwinPose.target(root,0,0,0,0);
        var flat = idle.checked().map;
        var both = TwinPose.target(root,32,12,32,12).checked();
        var only = TwinPose.target(root,0,0,32,12).checked();
        var left = tip(both.map,true).subtract(root);
        var right = tip(both.map,false).subtract(root);
        h.assertTrue(left.y > 3 && right.y > 3 && left.z < -8 && right.z < -8
                && Math.abs(left.x+right.x) < 1e-7 && Math.abs(left.y-right.y) < 1e-7
                && Math.abs(left.z-right.z) < 1e-7,"Same-side command mirrored the wrong axis");
        for (int x = -36; x <= 6; x++) for (int y : new int[]{-2,9}) for (int z : new int[]{0,6})
            h.assertTrue(flat.project(x,y,z).equals(only.map.project(x,y,z)),"Right motion leaked left");
        var longer = new PoseSample(root,idle.left().controls(),1.12);
        var mixed = new TwinPose(longer,only.pose.right()).checked();
        h.assertTrue(Math.abs(tip(mixed.map,true).distanceTo(root)-38*1.12) < 1e-7
                && tip(mixed.map,false).equals(tip(only.map,false)),"Independent scale lost");
        var reverse = TwinPose.target(root,-32,-12,32,12);
        var end = reverse.checked();
        h.assertTrue(tip(end.map,true).z > root.z+8 && tip(end.map,true).y < root.y-3
                && tip(end.map,false).z < root.z-8 && tip(end.map,false).y > root.y+3,
                "Branches cannot turn independently");
        double minDot = 1;
        for (var test : List.of(both,only,mixed,end)) {
            var chart = test.pose.chart();
            var before = chart.sample(.5-1e-8).transform(new Vector3d(1,0,0));
            var after = chart.sample(.5+1e-8).transform(new Vector3d(1,0,0));
            h.assertTrue(before.distance(after) < 1e-7,"Split tangent at centre");
            var l = root.subtract(test.map.project(5,.5,3)).normalize();
            var r = test.map.project(7,.5,3).subtract(root).normalize();
            minDot = Math.min(minDot,l.dot(r));
        }
        h.assertTrue(minDot > .9997,"Excessive chord turn");
        h.assertTrue(!both.map.safeTo(end.map),"Unsafe direct interpolation accepted");
        seam(h,both.map,root);
        seam(h,mixed.map,root);
        double det = Double.MAX_VALUE;
        int n = 0;
        var frame = both;
        while (frame.pose != reverse && n++ < 250) {
            var next = frame.toward(reverse);
            h.assertTrue(next != frame && next.map.safe() && next.map.minDet() > 0
                    && frame.map.withinStep(next.map,.22) && frame.map.safeTo(next.map),"Unsafe twin step "+n);
            if (n%10 == 0) seam(h,frame.map.between(next.map,.42),root);
            det = Math.min(det,next.map.minDet());
            frame = next;
        }
        h.assertTrue(frame.pose == reverse,"Failed to converge");
        h.assertTrue(frame.toward(TwinPose.target(root.add(10000,0,0),0,0,0,0)) == frame,
                "Exceeded step budget after subdivision limit");
        var unfit = new ArrayList<Quaterniondc>(idle.left().controls());
        unfit.set(4,new Quaterniond().rotationY(Math.PI));
        h.assertTrue(frame.toward(new TwinPose(new PoseSample(root,unfit,1),idle.right())) == frame,
                "Unsafe external control accepted");
        try {
            new TwinPose(new PoseSample(root.add(.01,0,0),idle.left().controls(),1),idle.right());
            h.fail("Accepted two distinct roots");
        } catch (IllegalArgumentException expected) { }
        LogUtils.getLogger().info("FLEX_TWIN_GEOMETRY left={} right={} minDet={} reverseSteps={} scale=1.12 seam=both chordDot={}",
                left,right,det,n,minDot);
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 600)
    public static void twinWorkshop(GameTestHelper h) {
        new RigFixture(h,128) {
            final List<ChunkPos> extra = new ArrayList<>();
            final List<BlockPos> placed = new ArrayList<>();
            final Vec3 pivot = Vec3.atLowerCornerOf(anchor).add(6,.5,3);
            final TwinPose goal = TwinPose.target(pivot,24,12,24,12);
            TwinPose.Frame old = TwinPose.target(pivot,0,0,0,0).checked();
            Container chest;
            int ticks, switched;

            private CellGrid snapshot() {
                return CellGrid.of(TwinPose.MIN,TwinPose.MAX,p -> grid.getBlockState(origin.offset(p)));
            }

            private void build() {
                // A plain extension of the test deck. Leave the original room and its machines intact.
                for (int x = -32; x < 44; x++) if (x < 0 || x >= 12) for (int z = 2; z <= 3; z++) {
                    var p = origin.offset(x,0,z);
                    h.assertTrue(grid.isEmptyBlock(p) && grid.setBlockAndUpdate(p,Blocks.STONE.defaultBlockState()),
                            "Occupied test site "+p);
                    placed.add(p);
                }
                var lever = origin.offset(3,1,1);
                grid.setBlockAndUpdate(lever,grid.getBlockState(lever).setValue(LeverBlock.POWERED,true));
                chest = (Container) grid.getBlockEntity(origin.offset(8,1,4));
                ((Container) grid.getBlockEntity(origin.offset(3,1,4))).setItem(0,new ItemStack(Items.DIAMOND,2));
            }

            private void checkTip(ProjectedGrid scene, int x, boolean open) {
                var start = scene.map.project(x+.5,1.8,2.5);
                var end = scene.map.project(x+.5,-.4,2.5);
                var hit = scene.pick(start,end);
                h.assertTrue(open ? hit == null : hit != null && hit.pos().equals(new BlockPos(x,0,2)),
                        "Tip pick mismatch "+x+" "+hit);
                var target = AABB.ofSize(scene.map.project(x+.5,.5,2.5),.1,.1,.1);
                h.assertTrue(SweepGuard.hits(scene,scene,target,Vec3.ZERO) != open,"Tip collision mismatch "+x);
            }

            @Override boolean sample() {
                if (placed.isEmpty()) {
                    int z = origin.getZ()>>4;
                    if (extra.isEmpty()) for (int x = (origin.getX()-36)>>4; x <= (origin.getX()+47)>>4; x++)
                        if (grid.setChunkForced(x,z,true)) extra.add(new ChunkPos(x,z));
                    for (var c : extra) if (!grid.isPositionEntityTicking(c.getMiddleBlockPosition(176))) return false;
                    build();
                }
                ticks++;
                if (old.pose != goal) {
                    var next = old.toward(goal);
                    h.assertTrue(next != old,"Stalled geometric proposal");
                    old = next;
                }
                if (ticks < 110 || old.pose != goal) return false;
                h.assertTrue(grid.getBlockEntity(origin.offset(8,1,4)) == chest && chest.countItem(Items.DIAMOND) == 2,
                        "Cross-root hopper line failed");
                var lamp = origin.offset(8,1,1);
                if (switched == 0) {
                    var scene = new ProjectedGrid(snapshot(),old.map);
                    var box = scene.pick(old.map.project(5.5,2.62,2.45),old.map.project(8.5,1.52,4.15));
                    var lever = scene.pick(old.map.project(6.5,2.62,2.6),old.map.project(3.5,1.2,1.5));
                    h.assertTrue(box != null && box.pos().equals(new BlockPos(8,1,4))
                            && grid.getBlockEntity(origin.offset(box.pos())) == chest,"Chest beyond centre "+box);
                    h.assertTrue(lever != null && lever.pos().equals(new BlockPos(3,1,1))
                            && grid.getBlockState(lamp).getValue(RedstoneLampBlock.LIT),"Lever beyond centre "+lever);
                    var address = origin.offset(lever.pos());
                    grid.setBlockAndUpdate(address,grid.getBlockState(address).setValue(LeverBlock.POWERED,false));
                    switched = ticks;
                    return false;
                }
                if (ticks < switched + 20) return false;
                h.assertTrue(!grid.getBlockState(lamp).getValue(RedstoneLampBlock.LIT),"Signal stuck at the seam");
                var a = old.map.project(3,1,4).subtract(old.map.project(3,1,3));
                var b = old.map.project(8,1,4).subtract(old.map.project(8,1,3));
                h.assertTrue(a.distanceTo(b) > .04,"Room stayed rigid");
                var solid = new ProjectedGrid(snapshot(),old.map);
                checkTip(solid,-32,false);
                checkTip(solid,43,false);
                var cut = origin.offset(-32,0,2);
                h.assertTrue(grid.removeBlock(cut,false),"Left cut denied");
                var open = new ProjectedGrid(snapshot(),old.map);
                checkTip(open,-32,true);
                checkTip(open,43,false);
                h.assertTrue(grid.setBlockAndUpdate(cut,Blocks.STONE.defaultBlockState()),"Left patch denied");
                checkTip(new ProjectedGrid(snapshot(),old.map),-32,false);
                LogUtils.getLogger().info("FLEX_TWIN_WORKSHOP ticks={} across=3..8 basisDelta={} chest=2 lamp=on/off rays=2 "
                        + "left=solid/air/solid right=solid",ticks,a.distanceTo(b));
                return true;
            }

            @Override void cleanup() {
                for (var p : placed) if (grid.getBlockState(p).is(Blocks.STONE)) grid.removeBlock(p,false);
                for (var c : extra) grid.setChunkForced(c.x,c.z,false);
            }
        }.run(550);
    }
}
