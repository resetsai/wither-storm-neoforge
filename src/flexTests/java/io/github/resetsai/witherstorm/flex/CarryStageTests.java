package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CarryStageTests {
    private static final class Dual extends StormIntakeTests.Test {
        final UUID stage=UUID.randomUUID();
        final CarryNet net=new CarryNet();
        final boolean modelFirst;
        StageSupply owner=new StageSupply(stage);
        UUID cube,chest;
        Vec3 center;
        CompoundTag inventory;
        boolean visible=true,clear=true,running=true;
        long sequence;

        Dual(GameTestHelper h,int index,boolean modelFirst) {
            super(h,index);
            this.modelFirst=modelFirst;
        }

        private StageHand model() {
            return new StageHand(stage,owner,net,running,(a,b)->visible,p->clear);
        }

        private CarryNet.Intent intent(boolean model,BlockPos face) {
            return new CarryNet.Intent(model?stage:rig.id(),world.getGameTime(),model?cube:chest,
                    ++sequence,face,face==null?null:Direction.UP);
        }

        private boolean dispatch(CarryNet.Intent input) {
            var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
            try {
                CarryNet.Intent.CODEC.encode(b,input);
                var decoded=CarryNet.Intent.CODEC.decode(b);
                h.assertTrue(input.equals(decoded) && !b.isReadable(),"Invalid hand input");
                return net.act(player,decoded,new CarryNet.Route(access(player),ledger,intake),model());
            } finally { b.release(); }
        }

        private void view(CarryNet.View input,int limit) {
            var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
            try {
                CarryNet.View.CODEC.encode(b,input);
                h.assertTrue(b.readableBytes()<=limit,"Unexpected cargo metadata");
                h.assertTrue(input.equals(CarryNet.View.CODEC.decode(b)) && !b.isReadable(),"Hand view mismatch");
            } finally { b.release(); }
        }

        private void launch(VolumeAccess ctx) {
            var donor=source.east(2);
            center=Vec3.atCenterOf(donor);
            world.setBlockAndUpdate(donor,Blocks.GRANITE.defaultBlockState());
            var cut=new TendrilCut(stage,(w,id)->player);
            cut.start(player,3,donor,donor);
            var paid=cut.tick(world,3,List.of(new TendrilCut.Sweep(center.add(0,0,-2),center)));
            cut.stop();
            h.assertTrue(paid.size()==1 && owner.receive(world,paid.getFirst(),center,50),"Missing stage receipt");
            cube=paid.getFirst().id();
            world.setBlockAndUpdate(source,Blocks.CHEST.defaultBlockState());
            var box=(ChestBlockEntity)world.getBlockEntity(source);
            var axe=new ItemStack(Items.DIAMOND_AXE);
            axe.setDamageValue(123);
            box.setItem(14,new ItemStack(Items.AMETHYST_SHARD,31));
            box.setItem(16,axe);
            inventory=BlockCargo.capture(world,source).save();
            look();
            intake.start(ctx,source,source,true);
            chest=intake.target().id();
            view(new CarryNet.View(stage,world.getGameTime(),CarryNet.Mode.FLOW,null,null,null),26);
            view(new CarryNet.View(rig.id(),world.getGameTime(),CarryNet.Mode.FLIGHT,chest,null,intake.target()),66);
        }

        private Vec3 material(boolean model) {
            if (!model) return intake.target().center();
            return FlowPath.position(owner.units().getFirst(),center,50,owner.time());
        }

        private void line(boolean model) {
            var front=material(model);
            var rear=material(!model);
            var eye=front.add(front.subtract(rear).normalize().scale(1.65));
            PlayerFixture.look(player,eye,rear);
            var hit=owner.pick(player);
            double distance=intake.target().distance(player,rig.projected());
            h.assertTrue(hit!=null && Double.isFinite(distance) && CarryNet.nearer(hit,distance)==model,
                    "Expected both candidates on the same live ray");
        }

        private void single(boolean model) {
            var p=material(model);
            PlayerFixture.look(player,p.add(0,0,-3),p);
        }

        private void heldLegacy() {
            var a=owner.carrying(player.getUUID());
            var b=ledger.carrying(player.getUUID());
            h.assertTrue(a==null && b!=null && chest.equals(b.id()) && b.cargo().save().equals(inventory),
                    "Crossed or duplicated cargo");
            view(new CarryNet.View(rig.id(),world.getGameTime(),CarryNet.Mode.HAND,b.id(),b.cargo().state(),null),47);
        }

        private BlockPos target(boolean model) { return model?source.west(4):source.west(4).south(3); }

        private BlockPos aim(boolean model) {
            var p=target(model);
            world.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
            var point=Vec3.atBottomCenterOf(p);
            PlayerFixture.look(player,point.add(0,3.8,0),point);
            return p.below();
        }

        @Override boolean step(VolumeAccess ctx,int t) {
            if (t==0) launch(ctx);
            else {
                intake.tick(rig,world,grid);
                owner.tick(world,center,50);
            }
            if (t==0) {
                line(modelFirst);
                // ADR-012: new empty-hand ring-flow grabs via CarryNet are retired even when in front.
                h.assertTrue(!dispatch(intent(true,null)),"Retired ring-flow CarryNet grab accepted");
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
                h.assertTrue(!dispatch(intent(false,null)),"Nonempty hand");
                player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                var fresh=intent(false,null);
                h.assertTrue(!dispatch(new CarryNet.Intent(fresh.rig(),fresh.tick()-6,fresh.token(),
                        fresh.sequence(),null,null)),"Stale catch");
            }
            if (t==3) {
                line(modelFirst);
                h.assertTrue(!dispatch(intent(true,null)),"Ring-flow CarryNet grab accepted on tick 3");
                h.assertTrue(owner.units().size()==1 && owner.carrying(player.getUUID())==null,
                        "Ring-flow flight altered by retired CarryNet grab");
            }
            if (t==6) {
                line(modelFirst);
                // Legacy FlexRig interception must still succeed even when a ring-flow unit is in front.
                var claim=intent(false,null);
                h.assertTrue(dispatch(claim) && !dispatch(claim),"Missing or replayed legacy FlexRig claim");
                heldLegacy();
            }
            if (t==9) {
                single(true);
                h.assertTrue(!dispatch(intent(true,null)),"Second simultaneous hand via ring-flow");
                heldLegacy();
            }
            if (t==12) {
                clear=false;
                h.assertTrue(!dispatch(intent(false,aim(false))),"Placed inside staged model");
                clear=true;
                heldLegacy();
            }
            if (t==15) {
                var base=aim(false);
                var right=intent(false,base);
                h.assertTrue(!dispatch(new CarryNet.Intent(right.rig(),right.tick(),right.token(),
                        right.sequence(),base,Direction.DOWN)),"Forged face accepted");
                heldLegacy();
            }
            if (t==18) {
                var place=intent(false,aim(false));
                h.assertTrue(dispatch(place) && !dispatch(place),"Missing or replayed legacy placement");
            }
            if (t==21) {
                var again=new StageSupply(stage);
                again.load(world);
                h.assertTrue(again.credited()==1 && again.placed()==0 && again.units().size()==1
                        && again.carrying(player.getUUID())==null && ledger.carrying(player.getUUID())==null
                        && BlockCargo.read(inventory).matches(world,target(false))
                        && displays().isEmpty() && !dispatch(intent(false,aim(false))),"Loss or duplicate");
                LogUtils.getLogger().info("CARRY_STAGE front={} ringGrab=retired legacyPlaced=1 chestNBT=exact replay=denied",
                        modelFirst?"stage":"legacy");
                return true;
            }
            look();
            return false;
        }

        @Override void cleanup() {
            if (source!=null) {
                if (world.getBlockEntity(target(false)) instanceof ChestBlockEntity box) box.clearContent();
                for (boolean model:new boolean[]{false,true}) {
                    world.removeBlock(target(model),false);
                    world.removeBlock(target(model).below(),false);
                }
                world.removeBlock(source.east(2),false);
            }
            super.cleanup();
        }
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void stageInFront(GameTestHelper h) { new Dual(h,454,true).run(460); }

    @GameTest(template="joint",timeoutTicks=520)
    public static void legacyInFront(GameTestHelper h) { new Dual(h,455,false).run(460); }

    @GameTest(template="joint",timeoutTicks=520)
    public static void stageWithoutVolume(GameTestHelper h) {
        new StormIntakeTests.Test(h,453) {
            final UUID id=UUID.randomUUID();
            final StageSupply supply=new StageSupply(id);
            final CarryNet net=new CarryNet();
            UUID token;

            @Override boolean step(VolumeAccess ctx,int t) {
                var point=Vec3.atCenterOf(source);
                if (t==0) {
                    var cut=new TendrilCut(id,(w,key)->player);
                    cut.start(player,3,source,source);
                    var paid=cut.tick(world,3,List.of(new TendrilCut.Sweep(point.add(0,0,-3),point)));
                    cut.stop();
                    h.assertTrue(paid.size()==1 && supply.receive(world,paid.getFirst(),point,50),"Missing stage debit");
                    token=paid.getFirst().id();
                    admin=false;
                    var stopped=new StageHand(id,supply,net,false,(a,b)->true,p->true);
                    var request=new CarryNet.Intent(id,world.getGameTime(),token,1,null,null);
                    h.assertTrue(!net.act(player,request,null,stopped),"Claim while stopped");
                    return false;
                }
                if (t<3) return false;
                PlayerFixture.look(player,point.add(0,0,-4),point);
                var live=new StageHand(id,supply,net,true,(a,b)->true,p->true);
                var request=new CarryNet.Intent(id,world.getGameTime(),token,2,null,null);
                // ADR-012: new empty-hand ring-flow CarryNet grab must be rejected.
                h.assertTrue(!net.act(player,request,null,live),"Retired stage CarryNet grab accepted");
                h.assertTrue(supply.units().size()==1 && supply.carrying(player.getUUID())==null,
                        "Stage flight consumed by retired CarryNet grab");
                // Drain-only compatibility: an already-held pre-ADR-012 parcel can still be placed by its owner.
                h.assertTrue(supply.intercept(player,token,(a,b)->true),"Legacy drain fixture setup failed");
                disconnected=true;
                var restarted=new StageSupply(id);
                var next=new CarryNet();
                var stopped=new StageHand(id,restarted,next,false,(a,b)->true,p->true);
                var place=new CarryNet.Intent(id,world.getGameTime(),token,1,source,Direction.NORTH);
                world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                var thief=PlayerFixture.make(world,"OtherHand");
                thief.setGameMode(GameType.CREATIVE);
                PlayerFixture.look(thief,point.add(0,0,-4),point);
                h.assertTrue(!next.act(thief,place,null,stopped),"Copied another owner's hand");
                var same=PlayerFixture.connect(world,player.getGameProfile());
                same.setGameMode(GameType.CREATIVE);
                PlayerFixture.look(same,point.add(0,0,-4),point);
                h.assertTrue(next.act(same,place,null,stopped) && restarted.placed()==1
                        && world.getBlockState(source.north()).is(Blocks.GRANITE),"Stopped owner legacy drain delivery");
                LogUtils.getLogger().info("CARRY_STAGE noFlexRig=true ringGrab=retired legacyDrain=placed stopped=ok");
                return true;
            }

            @Override void cleanup() {
                if (source!=null) world.removeBlock(source.north(),false);
                super.cleanup();
            }
        }.run(460);
    }
}
