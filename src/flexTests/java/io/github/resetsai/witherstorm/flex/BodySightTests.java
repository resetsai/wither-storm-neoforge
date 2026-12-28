package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodySightTests {
    @GameTest(template="joint",batch="body_sight")
    public static void opticalAxis(GameTestHelper h) {
        double max=0;
        int n=0;
        for (double yaw:new double[]{-17,-10,0,9,17}) for (double pitch:new double[]{-12,0,12})
            for (double roll:new double[]{-6,0,6}) {
                var root=new Quaterniond().rotationY(.33).rotateX(-.07).rotateZ(.02);
                var pose=new PoseSample(new Vec3(-32535,180,77325),Collections.nCopies(9,root),1,
                        new BodyAngles(yaw,pitch,roll,12,27));
                var map=GridLayout.BODY.map(pose,1);
                var origin=BodySight.mouth(map);
                var axis=BodySight.axis(map);
                for (double length:new double[]{.5,4,22,47.9}) {
                    Vec3 target=origin.add(axis.scale(length));
                    var aim=BodySight.aim(pose,target);
                    max=Math.max(max,Math.max(Math.abs(aim.yaw()-yaw),Math.abs(aim.pitch()-pitch)));
                    n++;
                }
            }
        h.assertTrue(max<1e-7,"off-axis emitter "+max);
        LogUtils.getLogger().info("BODY_SIGHT points={} maxDegrees={}",n,max);
        h.succeed();
    }

    private static ProjectedGrid fixture(PoseSample pose,boolean emit,boolean obstruction) {
        // The extra material in the forbidden aperture is a deliberate malformed snapshot.
        var cells=CellGrid.of(new BlockPos(6,15,-7),new BlockPos(6,18,1),p->(
                emit && p.equals(BodySight.EMITTER) || p.getY()==15 || p.getY()==18
                        || obstruction && p.equals(new BlockPos(6,17,-4))
                ? Blocks.AMETHYST_BLOCK : Blocks.AIR).defaultBlockState());
        return new ProjectedGrid(cells,GridLayout.BODY.map(pose,1));
    }

    @GameTest(template="joint",timeoutTicks=540,batch="body_sight")
    public static void firstMaterial(GameTestHelper h) {
        new RigFixture(h,307,true) {
            final BlockPos stone=anchor.offset(6,17,-23), obstacle=stone.south(13);
            @Override boolean sample() {
                if (!world.isPositionEntityTicking(stone.north(25))) return false;
                var owner=PlayerFixture.make(world,"Optics");
                var pose=new PoseSample(Vec3.atLowerCornerOf(anchor).add(6,.5,3),
                        Collections.nCopies(9,new Quaterniond()),1);
                var area=BoundingBox.fromCorners(stone,stone);
                var grid=fixture(pose,true,false);
                world.setBlock(stone,Blocks.STONE.defaultBlockState(),2);
                var ray=BodySight.trace(world,owner,grid);
                h.assertTrue(ray!=null && ray.sight(area) && ray.hit().getBlockPos().equals(stone)
                                && ray.error(Vec3.atCenterOf(stone))<1e-8 && ray.error(Vec3.atCenterOf(stone.east()))>2
                                && !ray.sight(BoundingBox.fromCorners(stone,stone.east(9)))
                                && !ray.sight(BoundingBox.fromCorners(obstacle,obstacle)),"wrong optical hit "+ray);
                for (var b:new net.minecraft.world.level.block.Block[]{Blocks.WATER,Blocks.GLASS,Blocks.DIRT}) {
                    world.setBlock(obstacle,b.defaultBlockState(),2);
                    var stop=BodySight.trace(world,owner,grid);
                    h.assertTrue(stop.hit().getBlockPos().equals(obstacle) && !stop.sight(area)
                            && stop.eligible()==(b==Blocks.DIRT),"material bypass "+stop);
                }
                var own=BodySight.trace(world,owner,fixture(pose,true,true));
                h.assertTrue(own.hit()==null && !own.sight(area)
                        && own.end().distanceTo(own.mouth())<5,"projected obstruction "+own);
                h.assertTrue(BodySight.trace(world,owner,fixture(pose,false,false))==null,"emitter missing");
                var distant=new PoseSample(pose.start().add(0,0,24000),pose.controls(),1);
                var unloaded=fixture(distant,true,false);
                var chunk=BlockPos.containing(distant.start());
                h.assertTrue(!world.hasChunkAt(chunk) && BodySight.trace(world,owner,unloaded)==null
                        && !world.hasChunkAt(chunk),"unloaded path");
                LogUtils.getLogger().info("BODY_CLIP range={} projected={} fluid=blocked unloaded=closed",
                        ray.end().distanceTo(ray.mouth()),own.end().distanceTo(own.mouth()));
                return true;
            }
            @Override void cleanup() {
                world.setBlock(stone,Blocks.AIR.defaultBlockState(),2);
                world.setBlock(obstacle,Blocks.AIR.defaultBlockState(),2);
            }
        }.run(500);
    }
}
