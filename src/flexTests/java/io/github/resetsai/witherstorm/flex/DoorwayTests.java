package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class DoorwayTests {
    private static final BlockPos DOOR = new BlockPos(8,1,3);
    private static final BlockPos PAD = DOOR.west();

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void ironCrossing(GameTestHelper h) { new Crossing(h,true,true).run(950); }

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void woodCrossing(GameTestHelper h) { new Crossing(h,false,false).run(950); }

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void woodPlateCrossing(GameTestHelper h) { new Crossing(h,false,true).run(950); }

    /** Safe-side and hinge contacts, real neighbour changes, reactivation and an ordinary control. */
    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void gateEdges(GameTestHelper h) {
        new RigFixture(h,152) {
            final BlockPos at = origin.offset(DOOR), ordinary = anchor.offset(-5,1,1);
            final ServerPlayer p = PlayerFixture.make(world,"DoorEdges");
            int age;
            boolean installed;

            void stand(double x,double z) {
                p.setPos(rig.projected().map.project(x,1,z));
                p.setOnGround(true);
            }

            void check(boolean open,boolean power) {
                var state = grid.getBlockState(at);
                h.assertTrue(grid.hasNeighborSignal(at)==power && state.is(Blocks.IRON_DOOR)
                        && state.getValue(DoorBlock.OPEN)==open && state.getValue(DoorBlock.POWERED)==open
                        && grid.getBlockState(at.above())==state.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),
                        "Wrong edge "+age+" "+state+" wanted "+open+" power "+power);
            }

            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    var lower = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.EAST);
                    var upper = lower.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER);
                    grid.setBlock(at,lower,18);
                    grid.setBlock(at.above(),upper,18);
                    h.assertTrue(world.isEmptyBlock(ordinary.below()) && world.isEmptyBlock(ordinary)
                            && world.isEmptyBlock(ordinary.above()) && world.isEmptyBlock(ordinary.west()),"World fixture");
                    installed = true;
                    world.setBlock(ordinary.below(),Blocks.STONE.defaultBlockState(),18);
                    world.setBlock(ordinary,lower,18);
                    world.setBlock(ordinary.above(),upper,18);
                    p.setNoGravity(true);
                    stand(8.60,3.28);
                    world.addNewPlayer(p);
                }
                if (t==3) {
                    grid.setBlockAndUpdate(at.west(),Blocks.REDSTONE_BLOCK.defaultBlockState());
                    world.setBlockAndUpdate(ordinary.west(),Blocks.REDSTONE_BLOCK.defaultBlockState());
                    h.assertTrue(world.getBlockState(ordinary).getValue(DoorBlock.OPEN),"Overworld opening blocked");
                }
                if (t==3 || t==4) check(false,true);
                if (t==4) {
                    grid.removeBlock(at.west(),false);
                    world.removeBlock(ordinary.west(),false);
                    h.assertTrue(!world.getBlockState(ordinary).getValue(DoorBlock.OPEN),"Overworld closing blocked");
                    stand(9.60,3.58);
                }
                if (t==6) {
                    check(false,false);
                    grid.setBlockAndUpdate(at.west(),Blocks.REDSTONE_BLOCK.defaultBlockState());
                    check(true,true);
                }
                if (t==8 || t==12) {
                    stand(8.15,3.58);
                    grid.removeBlock(at.west(),false);
                    check(true,false);
                }
                if (t==9) {
                    grid.setBlockAndUpdate(at.west(),Blocks.REDSTONE_BLOCK.defaultBlockState());
                    stand(9.60,3.58);
                }
                if (t==11) check(true,true);
                if (t==13) {
                    check(true,false);
                    rig.sleep();
                    rig.resume();
                }
                if (t>=14 && t<=18) check(true,false);
                if (t==18) stand(9.60,3.58);
                if (t<22) return false;
                check(false,false);
                LogUtils.getLogger().info("GATE_EDGES hinge=held reversal=ok wake=held/closed world=open/closed");
                return true;
            }

            @Override void cleanup() {
                world.removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);
                if (installed) for (var pos : new BlockPos[]{ordinary.west(),ordinary.above(),ordinary,ordinary.below()})
                    world.setBlock(pos,Blocks.AIR.defaultBlockState(),18);
            }
        }.run(950);
    }

    public static final class Veto {
        final ServerPlayer p;
        BlockPos forbidden;
        int denied;
        Veto(ServerPlayer p) { this.p = p; }

        @SubscribeEvent public void permit(VolumeActionEvent event) {
            if (event.player==p && event.address.equals(forbidden)) {
                event.setCanceled(true);
                denied++;
            }
        }
    }

    private static final class Crossing extends RigFixture {
        final boolean iron,automatic;
        final BlockPos at = origin.offset(DOOR);
        final ServerPlayer p = PlayerFixture.make(world,"DoorBuilder");
        final Veto veto = new Veto(p);
        final ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE);
        ServerPlayer walker;
        ProjectedGrid previous;
        int age,open,off,closed,held;
        double x = 6.4,entryYaw,exitYaw;

        Crossing(GameTestHelper h,boolean iron,boolean automatic) {
            super(h,iron ? 150 : automatic ? 153 : 151);
            this.iron = iron;
            this.automatic = automatic;
        }

        boolean act(BlockPos local,Vec3 eye,Vec3 aim,boolean mine) {
            var view = rig.projected();
            PlayerFixture.look(p,view.map.project(eye),view.map.project(aim));
            p.setOnGround(true);
            var hit = Aim.pick(p,view);
            h.assertTrue(hit!=null && hit.pos().equals(local),"Aim at "+age+" wanted "+local+" got "+hit);
            return rig.actions.handle(access(p),new ActionPacket(rig.id(),rig.version(),rig.revision(),age,
                    mine ? ActionPacket.Kind.MINE : ActionPacket.Kind.USE, InteractionHand.MAIN_HAND,local,hit.face()));
        }

        boolean place(BlockPos local) {
            return act(local.below(),new Vec3(6.1,2.62,3.55),
                    new Vec3(local.getX()+.5,.996,3.25),false);
        }

        boolean use(boolean opened) {
            return opened ? act(DOOR.above(),new Vec3(8.5,2.62,1.8),new Vec3(8.5,2.38,3.07),false)
                    : act(DOOR,new Vec3(6.1,2.62,3.55),new Vec3(8.1,1.55,3.55),false);
        }

        void walk(boolean advance) {
            var now = rig.projected();
            FlexBodies.carry(walker,previous,now,rig.version());
            var target = now.map.project(x,1,3.60);
            if (advance) x += .09;
            var input = now.map.project(x,1,3.60).subtract(target).add(0,-.0784,0);
            var step = FlexBodies.collide(walker,input,now);
            walker.move(MoverType.SELF,step);
            walker.setOnGround(step.y>input.y);
            var body = walker.getBoundingBox();
            h.assertTrue(walker.onGround() && walker.position().distanceTo(now.map.project(x,1,3.60))<.035
                    && !new SurfaceMotion(now).intersects(body.deflate(.003)) && rig.obstacle()==null,
                    "Clipped or blocked at "+age+" x="+x+" feet="+walker.position()+" target="+target+" "+rig.status());
            previous = now;
        }

        @Override boolean sample() {
            int t = ++age;
            if (t==1) {
                NeoForge.EVENT_BUS.register(veto);
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(iron ? Items.IRON_DOOR : Items.OAK_DOOR,2));
                veto.forbidden = at.above();
                h.assertTrue(!place(DOOR) && p.getMainHandItem().getCount()==2 && veto.denied==1
                        && grid.isEmptyBlock(at) && grid.isEmptyBlock(at.above()),"Upper place veto bypass");
                veto.forbidden = null;
            }
            if (t==5) {
                h.assertTrue(place(DOOR) && p.getMainHandItem().getCount()==1,"Door placement");
                p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
            if (t>=6) {
                var state = grid.getBlockState(at);
                h.assertTrue(state.is(iron ? Blocks.IRON_DOOR : Blocks.OAK_DOOR)
                        && state.getValue(DoorBlock.FACING)==Direction.EAST
                        && state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER
                        && grid.getBlockState(at.above())==state.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),
                        "Incomplete door "+state);
                if (state.getValue(DoorBlock.OPEN) && open==0) open = t;
                if (open>0 && !state.getValue(DoorBlock.OPEN) && closed==0) closed = t;
            }
            if (t==9) {
                if (!iron) veto.forbidden = at.above();
                h.assertTrue(!use(false) && !grid.getBlockState(at).getValue(DoorBlock.OPEN)
                        && veto.denied==(iron ? 1 : 2),"Iron manual or upper use veto");
                veto.forbidden = null;
            }
            if (t==13) {
                if (automatic) {
                    var item = new ItemStack(Items.STONE_PRESSURE_PLATE);
                    p.setItemInHand(InteractionHand.MAIN_HAND,item);
                    h.assertTrue(place(PAD) && item.isEmpty(),"Pad placement");
                } else h.assertTrue(use(false),"Manual oak opening");
            }
            if (t==17) {
                walker = PlayerFixture.make(world,"DoorWalker");
                previous = rig.projected();
                walker.setPos(previous.map.project(x,1,3.60));
                walker.setOnGround(true);
                walker.setNoGravity(true);
                world.addNewPlayer(walker);
                entryYaw = rig.pose().yaw();
                rig.setTarget("bend",18);
            }
            if (t>=18 && t<=87) {
                walk(t<=37 || t>=71 && t<=85);
                if (t==37) exitYaw = rig.pose().yaw();
                if (automatic && open>0 && off==0 && !grid.getBlockState(at.west()).getValue(PressurePlateBlock.POWERED))
                    off = t;
                if (t>=38 && t<=70) {
                    h.assertTrue(grid.getBlockState(at).getValue(DoorBlock.OPEN),"Door slammed "+t);
                    if (!automatic || off>0) held++;
                }
                if (t==52 && !iron) h.assertTrue(!use(true),"Closed on another player");
            }
            if (t==88 && !automatic) h.assertTrue(use(true),"Manual close failed after exit");
            if (t==90) {
                h.assertTrue(open>0 && (!automatic || off>open && off<60) && held>10 && closed>70 && closed<=89
                        && !grid.getBlockState(at).getValue(DoorBlock.OPEN) && exitYaw-entryYaw>8,
                        "Bad sequence "+open+"/"+off+"/"+closed+" held="+held+" yaw="+exitYaw);
                world.removePlayerImmediately(walker,Entity.RemovalReason.DISCARDED);
                walker = null;
                p.setItemInHand(InteractionHand.MAIN_HAND,pick);
                veto.forbidden = at;
            }
            if (t>=91 && act(DOOR.above(),new Vec3(6.1,2.62,3.55),new Vec3(8.1,2.5,3.55),true)) {
                var item = iron ? Items.IRON_DOOR : Items.OAK_DOOR;
                int count = world.getEntitiesOfClass(ItemEntity.class,new AABB(anchor).inflate(20),
                        e -> e.getItem().is(item)).stream().mapToInt(e -> e.getItem().getCount()).sum();
                h.assertTrue(veto.forbidden==null && grid.isEmptyBlock(at) && grid.isEmptyBlock(at.above())
                        && count==1 && grid.getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(3),
                        e -> e.getItem().is(item)).isEmpty(),"Break or duplicate drop "+count);
                LogUtils.getLogger().info("GATE_CROSS iron={} plate={} first={} padOff={} held={} closed={} yaw={} veto={} drop={}",
                        iron,automatic,open,off,held,closed,exitYaw-entryYaw,veto.denied,count);
                return true;
            }
            if (t>=91 && veto.forbidden!=null && veto.denied==(iron ? 2 : 3)) {
                h.assertTrue(pick.getDamageValue()==0 && !grid.isEmptyBlock(at),"Break veto consumed tool or door");
                veto.forbidden = null;
            }
            h.assertTrue(t<340,"Door never harvested");
            return false;
        }

        @Override void cleanup() {
            NeoForge.EVENT_BUS.unregister(veto);
            if (walker!=null) world.removePlayerImmediately(walker,Entity.RemovalReason.DISCARDED);
        }
    }
}
