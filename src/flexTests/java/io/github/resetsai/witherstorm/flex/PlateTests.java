package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class PlateTests {
    private static final BlockPos PLATE = new BlockPos(7,1,3);

    private abstract static class Test extends RigFixture {
        final BlockPos at = origin.offset(PLATE);
        int age;
        ServerPlayer a, b;
        Test(GameTestHelper h,int index) { super(h,index); }

        ServerPlayer player(String name) {
            var p = PlayerFixture.make(world,name);
            p.setNoGravity(true);
            stand(p,6.5,1,3.5);
            world.addNewPlayer(p);
            return p;
        }

        void stand(ServerPlayer p,double x,double y,double z) {
            p.setPos(rig.projected().map.project(x,y,z));
            p.setOnGround(true);
        }

        void install() {
            grid.setBlockAndUpdate(at.east(),Blocks.REDSTONE_LAMP.defaultBlockState());
            grid.setBlockAndUpdate(at,Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
        }

        int strength() { return grid.getSignal(at,Direction.EAST); }
        boolean lit() { return grid.getBlockState(at.east()).getValue(RedstoneLampBlock.LIT); }

        @Override void cleanup() {
            if (a!=null) world.removePlayerImmediately(a,Entity.RemovalReason.DISCARDED);
            if (b!=null) world.removePlayerImmediately(b,Entity.RemovalReason.DISCARDED);
        }
    }

    @GameTest(template = "joint",timeoutTicks = 600)
    public static void plateFootCentre(GameTestHelper h) {
        new Test(h,138) {
            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    install();
                    a = player("PlateEdge");
                }
                // The integrated client stopped at x=7.277. The back edge of its 0.6-wide
                // footprint still rests on x=6 while the centre is well within x=7.
                double x = t < 16 ? 7.03 : t < 64 ? 7.277 : 7.03;
                stand(a,x,1,3.5);
                if (t<=16) h.assertTrue(strength()==0 && !lit(),"Pressed from outside the sensing square");
                if (t==31) rig.setTarget("bend",25);
                if (t>=18 && t<=64)
                    h.assertTrue(strength()==15 && lit(),"Plate under centre ignored at tick "+t);
                if (t<98) return false;
                h.assertTrue(strength()==0 && !lit() && rig.pose().yaw()>20,"Held after centre left");
                LogUtils.getLogger().info("FLEX_PLATE_EDGE x=7.030/7.277/7.030 power=0/15/0 yaw={}",rig.pose().yaw());
                return true;
            }
        }.run(540);
    }

    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void plateContacts(GameTestHelper h) {
        new Test(h,130) {
            double yaw;
            int firstOff;

            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    install();
                    a = player("PlateA");
                    b = player("PlateB");
                    stand(a,7.5,1,3.5);
                    // Entry alone cannot work: no player exists at this address in storage.
                    grid.getBlockState(at).entityInside(grid,at,a);
                    h.assertTrue(strength()==0 && !lit() && grid.players().isEmpty(),"Unbound entry pressed");
                    stand(a,6.5,1,3.5);
                    stand(b,5.5,1,3.5);
                }
                if (t==3) {
                    grid.setBlockAndUpdate(at.above(),Blocks.STONE.defaultBlockState());
                    stand(a,7.5,3,3.5);
                }
                if (t==6) {
                    grid.removeBlock(at.above(),false);
                    stand(a,7.5,1.15,3.5);
                }
                if (t==8) {
                    stand(a,7.5,1,3.5);
                    a.setOnGround(false);
                }
                if (t<=10) h.assertTrue(strength()==0 && !lit(),"Pressed from adjacent, upper deck or air at "+t);
                if (t==10) {
                    rig.setTarget("bend",26);
                    yaw = rig.pose().yaw();
                }
                if (t>=10 && t<20) stand(a,7.5,1,3.5);
                if (t>=20) stand(a,6.5,1,3.5);
                if (t>=16 && t<57) stand(b,7.5,1,3.5);
                if (t>=57) stand(b,5.5,1,3.5);
                if (t>=11 && t<=57) {
                    h.assertTrue(strength()==15 && lit() && grid.hasNeighborSignal(at.east())
                            && grid.getDirectSignal(at,Direction.UP)==15 && grid.players().isEmpty()
                            && world.players().contains(a) && world.players().contains(b),"Lost contact or pulse "+t);
                }
                if (t>57 && strength()==0 && firstOff==0) firstOff = t;
                if (t<83) return false;
                h.assertTrue(firstOff>=69 && firstOff<=72 && !lit() && strength()==0
                        && rig.pose().yaw()-yaw>18,"Vanilla cadence or no motion "+firstOff+" "+rig.pose().yaw());
                LogUtils.getLogger().info("FLEX_PLATE_BEND first=11 overlap=16..19 left=57 off={} yaw={} gridPlayers={}",
                        firstOff,rig.pose().yaw(),grid.players().size());
                return true;
            }
        }.run(900);
    }

    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void plateSleep(GameTestHelper h) {
        new Test(h,131) {
            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    install();
                    a = player("PlateReload");
                    stand(a,7.5,1,3.5);
                }
                if (t==8) {
                    h.assertTrue(strength()==15 && lit(),"No press before sleep");
                    rig.sleep();
                    h.assertTrue(!rig.active() && strength()==0 && !PlateContacts.pressed(grid,at),"Power after sleep");
                    rig.resume();
                }
                if (t==16) {
                    h.assertTrue(strength()==15 && lit(),"No reentry after wake");
                    var data = rig.save(new CompoundTag(),grid.registryAccess());
                    var powered = grid.getBlockState(at);
                    stand(a,6.5,1,3.5);
                    rig.release();
                    h.assertTrue(strength()==0 && !PlateContacts.pressed(grid,at),"Power after release");
                    // Simulate recovery of a previously saved powered block before the next scheduled tick.
                    grid.setBlockAndUpdate(at,powered);
                    h.assertTrue(strength()==15,"Bad interrupted-save fixture");
                    rig = FlexRig.read(data,grid.registryAccess());
                }
                if (t>=17) h.assertTrue(strength()==0,"Stored stale power after restore");
                if (t<42) return false;
                h.assertTrue(!lit(),"Lamp stuck after restore");
                LogUtils.getLogger().info("FLEX_PLATE_SLEEP sleep=0 wake=15 released=0 restored=0 lamp={}",lit());
                return true;
            }
        }.run(920);
    }

    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void plateBuild(GameTestHelper h) {
        new Test(h,132) {
            final ServerPlayer p = PlayerFixture.make(world,"PlateBuilder");
            final ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE);
            int mined;
            boolean act(BlockPos local,boolean mine) {
                var scene = rig.projected();
                boolean underside = mine && local.equals(PLATE.below());
                var target = Vec3.atLowerCornerOf(local).add(.5,underside ? .01 : mine ? .015 : .99,.5);
                var eye = target.add(underside ? 0 : -1.15,underside ? -1.5 : 1.65,0);
                PlayerFixture.look(p,scene.map.project(eye),scene.map.project(target));
                p.setOnGround(true);
                var hit = Aim.pick(p,scene);
                h.assertTrue(hit!=null && hit.pos().equals(local),"Aim "+hit+" expected "+local);
                return rig.actions.handle(access(p),new ActionPacket(rig.id(),rig.version(),rig.revision(),age,
                        mine ? ActionPacket.Kind.MINE : ActionPacket.Kind.USE, InteractionHand.MAIN_HAND,local,hit.face()));
            }

            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    var wood = new ItemStack(Items.OAK_PRESSURE_PLATE);
                    p.setItemInHand(InteractionHand.MAIN_HAND,wood);
                    h.assertTrue(!act(PLATE.below(),false) && wood.getCount()==1 && grid.isEmptyBlock(at),"Unsupported wood");
                }
                if (t==5) {
                    var stone = new ItemStack(Items.STONE_PRESSURE_PLATE,2);
                    p.setItemInHand(InteractionHand.MAIN_HAND,stone);
                    h.assertTrue(act(PLATE.below(),false) && stone.getCount()==1
                            && grid.getBlockState(at).is(Blocks.STONE_PRESSURE_PLATE),"Stone placement");
                    p.setItemInHand(InteractionHand.MAIN_HAND,pick);
                }
                if (t>=8 && t<40) h.assertTrue(!act(PLATE.below(),true) && pick.getDamageValue()==0
                        && grid.getBlockState(at).is(Blocks.STONE_PRESSURE_PLATE),"Removed support first");
                if (t>=40 && mined==0 && act(PLATE,true)) mined = t;
                if (mined==0 && t<90) return false;
                int count = world.getEntitiesOfClass(ItemEntity.class,new AABB(anchor).inflate(20),
                        e -> e.getItem().is(Items.STONE_PRESSURE_PLATE)).stream().mapToInt(e -> e.getItem().getCount()).sum();
                h.assertTrue(mined>40 && grid.isEmptyBlock(at) && grid.getBlockState(at.below()).is(Blocks.DEEPSLATE_TILES)
                        && count==1 && pick.getDamageValue()==1 && grid.getEntitiesOfClass(ItemEntity.class,
                        new AABB(at).inflate(3), e -> e.getItem().is(Items.STONE_PRESSURE_PLATE)).isEmpty(),
                        "Mining result age="+mined+" count="+count+" tool="+pick.getDamageValue());
                LogUtils.getLogger().info("FLEX_PLATE_BUILD placed=1 wood=blocked support=blocked minedTicks={} drops={} damage={}",
                        mined-39,count,pick.getDamageValue());
                return true;
            }
        }.run(920);
    }

    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void plateIsolation(GameTestHelper h) {
        new Test(h,133) {
            final BlockPos ordinary = anchor.offset(-5,1,1);
            boolean installed;
            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    install();
                    a = player("PlateIsolated");
                    stand(a,7.5,1,3.5);
                    h.assertTrue(world.isEmptyBlock(ordinary) && world.isEmptyBlock(ordinary.below()),"World fixture occupied");
                    installed = true;
                    world.setBlockAndUpdate(ordinary.below(),Blocks.STONE.defaultBlockState());
                    world.setBlockAndUpdate(ordinary,Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
                }
                if (t==8) {
                    h.assertTrue(strength()==15 && !PlateContacts.pressed(world,ordinary)
                            && !PlateContacts.pressed(world,at) && !PlateContacts.pressed(grid,at.west()),"Wrong ownership");
                    world.getBlockState(ordinary).entityInside(world,ordinary,a);
                    h.assertTrue(world.getSignal(ordinary,Direction.UP)==0,"False positive in regular level");
                    a.setPos(Vec3.atBottomCenterOf(ordinary));
                }
                if (t==10) {
                    world.getBlockState(ordinary).entityInside(world,ordinary,a);
                    h.assertTrue(world.getSignal(ordinary,Direction.UP)==15 && !PlateContacts.pressed(grid,at),
                            "Ordinary plate failed or stale owner");
                    stand(a,6.5,1,3.5);
                }
                if (t<36) return false;
                h.assertTrue(world.getSignal(ordinary,Direction.UP)==0 && strength()==0 && !lit(),"Signal stuck");
                LogUtils.getLogger().info("FLEX_PLATE_WORLD ordinary=0/15/0 storage=15/0");
                return true;
            }

            @Override void cleanup() {
                super.cleanup();
                if (installed) {
                    world.removeBlock(ordinary,false);
                    world.removeBlock(ordinary.below(),false);
                }
            }
        }.run(920);
    }

    @GameTest(template = "joint",timeoutTicks = 1000)
    public static void plateWalk(GameTestHelper h) {
        new Test(h,134) {
            ProjectedGrid previous;
            int first;
            double drift;

            @Override boolean sample() {
                int t = ++age;
                var view = rig.projected();
                if (t==1) {
                    install();
                    a = player("PlateWalk");
                    rig.setTarget("bend",25);
                    previous = view;
                    return false;
                }
                // Follow the same carry and gravity clipping as a standing player. Apply
                // only the resulting relative motion, with no repositioning at a target.
                FlexBodies.carry(a,previous,view,rig.version());
                var approach = view.map.project(6.5,1,3.5);
                var center = view.map.project(7.5,1,3.5);
                double speed = t>=5 && t<15 ? .1 : t>=47 && t<57 ? -.1 : 0;
                var input = center.subtract(approach).scale(speed).add(0,-.0784,0);
                var move = FlexBodies.collide(a,input,view);
                a.move(net.minecraft.world.entity.MoverType.SELF,move);
                a.setOnGround(move.y>input.y);
                h.assertTrue(a.onGround() && rig.obstacle()==null,"Lost floor "+t);
                if (strength()>0 && first==0) first = t;
                if (t>=17 && t<=46) {
                    drift = Math.max(drift,a.position().distanceTo(center));
                    h.assertTrue(strength()==15 && lit(),"Walk failed to press or hold "+t);
                }
                previous = view;
                if (t<84) return false;
                h.assertTrue(first>=10 && first<=16 && drift<.1 && a.position().distanceTo(approach)<.15
                        && strength()==0 && !lit() && rig.pose().yaw()>20,
                        "Walk enter/leave "+first+" drift="+drift+" returned="+a.position().distanceTo(approach));
                LogUtils.getLogger().info("FLEX_PLATE_WALK enter={} inputs=10/10 drift={} yaw={} end={}",
                        first,drift,rig.pose().yaw(),strength());
                return true;
            }
        }.run(920);
    }
}
