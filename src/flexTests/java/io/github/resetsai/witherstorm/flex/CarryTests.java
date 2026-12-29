package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CarryTests {
    @GameTest(template="joint",timeoutTicks=520)
    public static void catchAndReturn(GameTestHelper h) {
        new StormIntakeTests.Test(h,310) {
            CompoundTag original;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.WEST);
                    world.setBlockAndUpdate(source,chest);
                    var box=(ChestBlockEntity)world.getBlockEntity(source);
                    box.setItem(14,new ItemStack(Items.AMETHYST_SHARD,31));
                    var axe=new ItemStack(Items.DIAMOND_AXE);
                    axe.setDamageValue(123);
                    box.setItem(16,axe);
                    original=BlockCargo.capture(world,source).save();
                    intake.start(ctx,source,source,true);
                    return false;
                }
                if (frame<8) {
                    intake.tick(rig,world,grid);
                    return false;
                }
                var visible=intake.target();
                h.assertTrue(visible!=null && world.isEmptyBlock(source),"Not airborne");
                var id=visible.id();
                var point=visible.center();
                var eye=point.add(3.2,0,0);
                PlayerFixture.look(player,point.add(10,0,0),point);
                h.assertTrue(!intake.intercept(ctx,id),"Caught outside reach");
                PlayerFixture.look(player,eye,point);
                var wall=BlockPos.containing(point.add(1.45,0,0));
                h.assertTrue(world.isEmptyBlock(wall),"Obstruction fixture not clear");
                world.setBlockAndUpdate(wall,Blocks.GLASS.defaultBlockState());
                h.assertTrue(!intake.intercept(ctx,id),"Caught through glass");
                world.removeBlock(wall,false);
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
                h.assertTrue(!intake.intercept(ctx,id),"Hand not empty");
                player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                h.assertTrue(!intake.intercept(ctx,UUID.randomUUID()),"Wrong item accepted");
                h.assertTrue(!intake.intercept(ctx,id) && intake.target()!=null && ledger.carrying(player.getUUID())==null
                        && ledger.stock().size()==0,"Bare-hand grab still claimed authentic flight");
                var other=PlayerFixture.make(world,"OtherCatcher");
                other.setGameMode(GameType.CREATIVE);
                PlayerFixture.look(other,eye,point);
                h.assertTrue(!intake.intercept(access(other),id) && !intake.intercept(ctx,id)
                        && intake.target().id().equals(id),"Two claims");
                h.assertTrue(original!=null && intake.target()!=null && world.isEmptyBlock(source)
                        && ledger.stock().size()==0,"Grab rejection dropped or stored the chest");
                LogUtils.getLogger().info("CARRY_TEST grab=blocked flight=kept stock=0 far=blocked covered=blocked occupiedHand=blocked");
                return true;
            }
        }.run(465);
    }
}
