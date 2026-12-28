package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormFixtureTests {
    @GameTest(template="joint",timeoutTicks=300)
    public static void resolveRealState(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var base=material.window(StormPatch.halo(StormSupport.GRID));
        var farm=new BlockPos(2,-578,990);
        var crop=farm.above();
        var composter=farm.east();
        var soil=Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7);
        var food=Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE,7);
        long a=StormFixtures.encode(farm,soil),b=StormFixtures.encode(crop,food);
        long c=StormFixtures.encode(composter,Blocks.COMPOSTER.defaultBlockState());
        var grid=StormFixtures.read(base,new long[]{b,c,a});
        h.assertTrue(grid!=null && grid.parts.size()==3,"Missing connected cells");
        var version=new StormSupport(UUID.randomUUID(),101,1,BlockPos.ZERO,rig.rest(),grid);
        h.assertTrue(version.realState(farm)==soil && version.realState(crop)==food
                && version.state(crop)>255 && version.group(crop)==13,"Masked state or wrong owner");
        h.assertTrue(soil.getCollisionShape(grid,farm).bounds().maxY==.9375
                && food.getCollisionShape(grid,crop,CollisionContext.empty()).isEmpty()
                && version.realState(composter).getCollisionShape(grid,composter).toAabbs().size()>1,
                "Non-cube physics flattened");
        h.assertTrue(version.corner(farm,2).equals(version.corner(crop,0)),"Gap at attached corner");
        for (long[] bad:new long[][]{{b},{b,b,a},{StormFixtures.encode(farm,Blocks.BARREL.defaultBlockState())},
                {StormFixtures.encode(farm.below(),soil)},{StormFixtures.encode(farm,Blocks.WATER.defaultBlockState())},
                {Long.MAX_VALUE},new long[StormFixtures.LIMIT+1]})
            h.assertTrue(StormFixtures.read(base,bad)==null,"Unknown, detached or duplicate attachment accepted");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void exactHollowAndRestored(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var bounds=StormPatch.halo(StormSupport.GRID);
        var id=UUID.randomUUID();
        for (int step=0;step<3;step++) {
            if (step!=0) for (int z=996;z<=998;z++) for (int y=-583;y<=-580;y++) {
                if (step==1) edits.dig(1,y,z);
                else edits.place(1,y,z,17,13);
            }
            var fitted=StormFixtures.read(edits.window(bounds),new long[0]);
            var base=new StormSupport(id,90+step,step+1,new BlockPos(80,720,160),rig.rest(),fitted);
            var cells=StormFloor.material(base);
            h.assertTrue(cells!=null,"Missing physical chart");
            for (int offset:new int[]{0,1_000_000,-1_000_000,29_990_000,-29_990_000}) {
                var origin=base.origin().offset(offset,0,-offset);
                var sample=new StormSupport(id,base.tick(),base.revision(),origin,rig.rest(),fitted);
                var chart=new StormChart(sample,cells);
                var grid=new ContactGrid<>(cells,chart);
                var movement=new SurfaceMotion(grid);
                var box=new AABB(81.2,137,1162.2,81.8,138.8,1162.8).move(offset,0,-offset);
                var delta=movement.collide(box,new Vec3(0,0,-9),.6,true);
                h.assertTrue(Math.abs(delta.z+(step==1?6.2:3.2))<1e-6,"Incorrect wall distance "+delta+" at "+offset);
                var at=box.move(delta);
                var contact=movement.support(at,.001,.001);
                h.assertTrue((step==1)==(contact!=null),"Missing floor or support through a wall");
                var inside=new Vec3(1.2,-583.64,997.7);
                var p=BlockPos.containing(inside);
                var world=chart.project(inside);
                h.assertTrue(chart.inverseInCell(world,p).distanceTo(inside)<1e-7,"Inverse map drift");
            }
        }
        h.succeed();
    }
}
