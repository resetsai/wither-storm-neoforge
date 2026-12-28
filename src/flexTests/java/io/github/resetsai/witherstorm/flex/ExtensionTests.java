package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ExtensionTests {
    @GameTest(template = "joint", timeoutTicks = 600)
    public static void uncoilBeforeStretch(GameTestHelper h) {
        new RigFixture(h,30) {
            private int tick, firstStretch;
            private BlockPos chest, opening;
            private Container original;
            private double initialReach;

            @Override boolean sample() {
                var view = rig.projected();
                int frame = ++tick;
                if (frame == 1) {
                    chest = origin.offset(8,1,4);
                    opening = origin.offset(5,0,2);
                    original = (Container) grid.getBlockEntity(chest);
                    original.setItem(0,new ItemStack(Items.DIAMOND,3));
                    grid.removeBlock(opening,false);
                    rig.growth.protect(opening.subtract(origin));
                    rig.growth.reserve(rig,new BlockPos(8,2,4),new BlockPos(8,3,4));
                    rig.setTarget("bend",24);
                    return false;
                }
                h.assertTrue(rig.connectivity().driveable(),"single hole broke the whole deck");
                h.assertTrue(grid.getBlockEntity(chest) == original && original.countItem(Items.DIAMOND) == 3,
                        "inventory moved or duplicated " + frame);
                h.assertTrue(grid.isEmptyBlock(opening) && grid.isEmptyBlock(chest.above()),"protected space filled");
                h.assertTrue(grid.getBlockState(origin.offset(7,1,1)).is(Blocks.REPEATER),"circuit moved");
                h.assertTrue(view.map.safe(),"invalid stretch");
                var end = view.map.project(12,.5,3);
                double reach = end.distanceTo(rig.pose().start());
                if (frame == 65) {
                    h.assertTrue(rig.pose().yaw() > 19,"not bent before extension");
                    initialReach = reach;
                    rig.setTarget("extend",12);
                }
                if (rig.pose().stretch() > 1.0001 && firstStretch == 0) {
                    firstStretch = tick;
                    h.assertTrue(tick > 80 && Math.abs(rig.pose().yaw()) < 1 && reach > initialReach,"stretched while curled");
                }
                if (frame == 115) {
                    var tag = rig.save(new CompoundTag(),world.registryAccess());
                    var old = rig.id();
                    rig.release();
                    rig = FlexRig.read(tag,world.registryAccess());
                    h.assertTrue(rig.id().equals(old) && rig.growth.save().equals(tag.getCompound("Growth")),
                            "reserved cells lost on restore");
                }
                if (frame == 190) {
                    h.assertTrue(firstStretch > 0 && Math.abs(reach-13.44) < .02,"incorrect extension " + reach);
                    LogUtils.getLogger().info("FLEX_EXTEND tick={} start={} curled={} extended={} scale={} cargo=3 reserved=true",
                            tick,firstStretch,initialReach,reach,rig.pose().stretch());
                    rig.setTarget("bend",-24);
                }
                if (frame == 213)
                    h.assertTrue(rig.pose().stretch() > 1.01 && Math.abs(rig.pose().yaw()) < 1,"turned before retracting");
                if (frame == 300) {
                    h.assertTrue(rig.pose().stretch() == 1 && rig.pose().yaw() < -20,"failed to retract and turn");
                    LogUtils.getLogger().info("FLEX_RETRACT scale={} yaw={} chest={} cargo=3 gap=open",
                            rig.pose().stretch(),rig.pose().yaw(),chest.toShortString());
                    return true;
                }
                return false;
            }
        }.run(580);
    }
}
