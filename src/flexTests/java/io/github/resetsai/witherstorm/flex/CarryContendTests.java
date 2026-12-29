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

/** Two creative players claiming the same in-flight workshop material. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CarryContendTests {
    @GameTest(template="joint",timeoutTicks=520)
    public static void interceptContend(GameTestHelper h) {
        new StormIntakeTests.Test(h,533) {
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
                var first=PlayerFixture.make(world,"ContendA");
                var second=PlayerFixture.make(world,"ContendB");
                first.setGameMode(GameType.CREATIVE);
                second.setGameMode(GameType.CREATIVE);
                PlayerFixture.look(first,eye,point);
                PlayerFixture.look(second,eye,point);
                var survival=PlayerFixture.make(world,"ContendSurvival");
                PlayerFixture.look(survival,eye,point);
                h.assertTrue(!intake.intercept(access(survival),id) && intake.target()!=null
                        && ledger.stock().size()==0 && ledger.carrying(survival.getUUID())==null,
                        "Survival player claimed the flight");
                first.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
                h.assertTrue(!intake.intercept(access(first),id) && intake.target()!=null,
                        "Occupied hand claimed the flight");
                first.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                PlayerFixture.look(first,point.add(10,0,0),point);
                h.assertTrue(!intake.intercept(access(first),id) && intake.target()!=null,"Far claim accepted");
                PlayerFixture.look(first,eye,point);
                var wall=BlockPos.containing(point.add(1.45,0,0));
                h.assertTrue(world.isEmptyBlock(wall),"Obstruction fixture not clear");
                world.setBlockAndUpdate(wall,Blocks.GLASS.defaultBlockState());
                h.assertTrue(!intake.intercept(access(first),id) && intake.target()!=null,"Covered claim accepted");
                world.removeBlock(wall,false);
                h.assertTrue(!intake.intercept(access(first),UUID.randomUUID()) && intake.target()!=null,
                        "Wrong item accepted");
                PlayerFixture.look(first,eye,point);
                PlayerFixture.look(second,eye,point);
                h.assertTrue(intake.intercept(access(first),id) && intake.target()==null && displays().isEmpty(),
                        "Winner did not catch authentic flight");
                h.assertTrue(!intake.intercept(access(second),id) && !intake.intercept(access(first),id)
                        && ledger.carrying(first.getUUID())!=null && ledger.carrying(second.getUUID())==null
                        && ledger.stock().size()==0,"Loser or replay duplicated the claim");
                var held=ledger.carrying(first.getUUID());
                h.assertTrue(held!=null && held.id().equals(id) && held.cargo().save().equals(original),
                        "Winner lost original cargo");
                var backup=ledger.save();
                h.assertTrue(!backup.contains("Cargo") && ledger.stock().size()==0
                        && backup.getString("Stage").equals("CARRIED"),"More than one owner");
                var target=source.south(3);
                var base=target.below();
                h.assertTrue(world.isEmptyBlock(base) && world.isEmptyBlock(target),"Test space not free");
                world.setBlockAndUpdate(base,Blocks.STONE.defaultBlockState());
                try {
                    var face=Vec3.atBottomCenterOf(target);
                    PlayerFixture.look(first,face.add(0,3.8,0),face);
                    h.assertTrue(!ledger.placeCarried(access(second),id,base,Direction.UP)
                            && ledger.carrying(first.getUUID())!=null,"Loser placed the winner's cargo");
                    PlayerFixture.look(first,face.add(0,3.8,0),face);
                    h.assertTrue(ledger.placeCarried(access(first),id,base,Direction.UP)
                            && ledger.carrying(first.getUUID())==null
                            && !ledger.placeCarried(access(first),id,base,Direction.UP)
                            && BlockCargo.read(original).matches(world,target),"Loss, replay or missing transfer");
                    h.assertTrue(displays().isEmpty() && ledger.stock().size()==0
                            && ledger.carrying(second.getUUID())==null,"Contents scattered or warehouse grew");
                    BlockCargo.capture(world,target).remove(world,target);
                    LogUtils.getLogger().info(
                            "CARRY_CONTEND winner=ContendA loser=ContendB replay=0 warehouse=0 survival=blocked occupiedHand=blocked far=blocked covered=blocked landed=1");
                    return true;
                } finally { world.removeBlock(base,false); }
            }
        }.run(465);
    }
}
