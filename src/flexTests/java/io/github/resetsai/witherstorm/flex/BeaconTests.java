package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeaconTests {
    @GameTest(template = "joint",timeoutTicks = 400)
    public static void beaconInterlocks(GameTestHelper h) {
        new RigFixture(h,114,true) {
            final BlockPos barrier = anchor.offset(46,0,3);
            int step;
            ServerPlayer holder;
            Vec3 stopped;
            boolean placed;

            @Override boolean sample() {
                int t = ++step;
                if (t == 1) {
                    var clock = new BeaconGuide();
                    clock.start();
                    // Timeout is a steering-tick count, including ticks without a holder.
                    for (int n=0; n<1199; n++) clock.steer(world,rig.projected());
                    h.assertTrue(clock.active(),"Early timeout");
                    h.assertTrue(clock.steer(world,rig.projected()).equals(Vec3.ZERO) && !clock.active(),"No timeout");
                    holder = PlayerFixture.make(world,"MainGuide");
                    holder.setPos(rig.projected().map.project(44,1,3).add(5.5,0,0));
                    holder.setNoGravity(true);
                    world.addNewPlayer(holder);
                    holder.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.ECHO_SHARD));
                    rig.setCore(true);
                    rig.follow(true);
                }
                if (t == 12) {
                    h.assertTrue(rig.base().equals(Vec3.atLowerCornerOf(anchor))
                            && rig.guide.status().contains("已接近"),"Moved inside stand-off range");
                    holder.setPos(rig.projected().map.project(44,1,3).add(15,0,0));
                    h.assertTrue(world.isEmptyBlock(barrier),"Occupied terrain fixture");
                    placed = world.setBlockAndUpdate(barrier,Blocks.GOLD_BLOCK.defaultBlockState());
                    h.assertTrue(placed,"Failed to place test barrier");
                }
                if (t == 72 || t == 95) {
                    h.assertTrue(rig.guide.active() && rig.obstacle()!=null && rig.obstacle().startsWith("地形")
                            && world.getBlockState(barrier).is(Blocks.GOLD_BLOCK)
                            && rig.projected().bounds.maxX < barrier.getX()+1e-4,"Passed through terrain");
                    if (stopped == null) stopped = rig.base();
                    else h.assertTrue(stopped.equals(rig.base()),"Blocked trip built up motion");
                }
                if (t == 96) {
                    rig.follow(false);
                    world.removeBlock(barrier,false);
                    placed = false;
                    stopped = rig.base();
                }
                if (t == 114) {
                    h.assertTrue(!rig.guide.active() && rig.base().equals(stopped),"Restarted after explicit stop");
                    rig.follow(true);
                }
                if (t == 140) {
                    h.assertTrue(rig.base().x > stopped.x+1,"Did not resume after clearance");
                    grid.removeBlock(origin.offset(PulseCore.SOCKET),false);
                    stopped = rig.base();
                }
                if (t == 144) {
                    h.assertTrue(!rig.guide.active() && rig.base().equals(stopped) && rig.controlCount()==0,
                            "Missing core did not stop follow");
                    boolean denied = false;
                    try { rig.follow(true); } catch (IllegalStateException expected) { denied = true; }
                    h.assertTrue(denied,"Started without required core");
                    grid.setBlockAndUpdate(origin.offset(PulseCore.SOCKET),ShellBlocks.NODE.get().defaultBlockState());
                }
                if (t < 165) return false;
                h.assertTrue(!rig.guide.active() && rig.controlCount()>0 && rig.base().equals(stopped)
                        && rig.goal().equals(stopped),"Core repair rearmed pursuit");
                LogUtils.getLogger().info("FLEX_BEACON_STOP ticks=1200 gap=hold barrier=held stop=idle core=off/repaired");
                return true;
            }

            @Override void cleanup() {
                if (placed && world.getBlockState(barrier).is(Blocks.GOLD_BLOCK)) world.removeBlock(barrier,false);
                if (holder!=null) world.removePlayerImmediately(holder,Entity.RemovalReason.DISCARDED);
            }
        }.run(380);
    }

    @GameTest(template = "joint",timeoutTicks = 750)
    public static void followItem(GameTestHelper h) {
        new RigFixture(h,110,true) {
            final Vec3 start = Vec3.atLowerCornerOf(anchor);
            int tick;
            ServerPlayer a, b;
            Vec3 last, held, turned;
            double distance;
            ServerPlayer observer(String name, Vec3 point) {
                var player = PlayerFixture.make(world,name);
                player.setPos(point);
                player.setNoGravity(true);
                world.addNewPlayer(player);
                return player;
            }
            void hold(ServerPlayer p, boolean on) {
                p.setItemInHand(InteractionHand.OFF_HAND, on ? new ItemStack(Items.ECHO_SHARD) : ItemStack.EMPTY);
            }
            @Override boolean sample() {
                int t = ++tick;
                Vec3 now = rig.base();
                if (last != null) {
                    var step = last.distanceTo(now);
                    h.assertTrue(step <= TravelPlan.SPEED + 1e-6, "Beacon jumped at " + t);
                    distance += step;
                }
                last = now;
                h.assertTrue(rig.goal().equals(now),"Transient pursuit leaked into saved travel");
                if (t == 1) {
                    a = observer("FirstBeacon",start.add(57,1,3));
                    b = observer("OtherBeacon",start.add(44,1,21));
                    hold(a,true);
                }
                if (t == 8) {
                    h.assertTrue(now.equals(start) && !rig.guide.active(),"Pursuit by default");
                    rig.follow(true);
                }
                if (t == 46) {
                    h.assertTrue(now.x > start.x+2 && Math.abs(now.z-start.z) < .02,"Did not move to holder");
                    var reload = FlexRig.read(rig.save(new CompoundTag(), world.registryAccess()),world.registryAccess());
                    h.assertTrue(!reload.guide.active() && reload.base().equals(now) && reload.goal().equals(now),
                            "Reactivated stale holder after restart");
                    held = now;
                    hold(b,true);
                }
                if (t == 61) {
                    h.assertTrue(now.equals(held),"Ambiguous holders moved base");
                    hold(a,false);
                }
                if (t == 100) {
                    h.assertTrue(now.z > held.z+2 && now.x < held.x,"Beacon handoff ignored");
                    turned = now;
                    hold(b,false);
                }
                if (t == 107) {
                    h.assertTrue(now.equals(turned),"No holder but pursued old position");
                    hold(a,true);
                    a.setPos(start.add(200,2,2));
                }
                if (t == 115) {
                    h.assertTrue(now.equals(turned),"Followed distant holder");
                    a.setPos(rig.projected().map.project(23,1.005,3));
                }
                if (t == 123) {
                    h.assertTrue(now.equals(turned),"Onboard guide caused runaway motion");
                    a.setPos(start.add(43,1,-39));
                    rig.halt();
                }
                if (t == 131) {
                    h.assertTrue(now.equals(turned) && !rig.guide.active(),"Halt failed to cancel");
                    rig.follow(true);
                    rig.travel(new BlockPos(0,0,-1));
                    h.assertTrue(!rig.guide.active(),"Travel did not supersede guide");
                    rig.halt();
                    rig.follow(true);
                    rig.sleep();
                    h.assertTrue(!rig.guide.active(),"Sleep retained guide");
                    rig.resume();
                }
                if (t == 132) {
                    h.assertTrue(now.equals(turned),"Unexpected move on wake");
                    rig.follow(true);
                    distance = 0;
                }
                if (t < 560) return false;
                h.assertTrue(!rig.guide.active() && distance > 29 && distance < 32.00001
                        && rig.base().z < start.z-22, "Bounded guide travel " + distance + " " + rig.status());
                LogUtils.getLogger().info("FLEX_BEACON transfer={} lost=held aboard=held reload=idle cap={}",
                        turned.distanceTo(held),distance);
                return true;
            }
            @Override void cleanup() {
                if (a != null) world.removePlayerImmediately(a,Entity.RemovalReason.DISCARDED);
                if (b != null) world.removePlayerImmediately(b,Entity.RemovalReason.DISCARDED);
            }
        }.run(740);
    }
}
