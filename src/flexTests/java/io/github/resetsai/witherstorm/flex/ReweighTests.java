package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A settled five-link arm. Add and remove one block without changing the rider's footing. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ReweighTests {
    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void stationaryRider(GameTestHelper h) {
        new RigFixture(h,160,true) {
            final BlockPos edit = origin.offset(24,1,2);
            final ServerPlayer p = PlayerFixture.make(world,"Reweigh");
            int age, mass, rejected;
            double peak;
            boolean present;
            AABB from;

            void place(int x,int y,int z) {
                var at = origin.offset(x,y,z);
                h.assertTrue(grid.isEmptyBlock(at) && grid.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState()),
                        "Test load obstructed "+at);
            }

            void stand(double x) {
                var view = rig.projected();
                p.setPos(view.map.project(x,1,3.52));
                var floor = new SurfaceMotion(view).support(p.getBoundingBox(),.15,.15);
                h.assertTrue(floor!=null,"Missing deck");
                p.setPos(p.getX(),floor.point().y,p.getZ());
                p.setOnGround(true);
                from = p.getBoundingBox();
                h.assertTrue(!new SurfaceMotion(view).intersects(from.deflate(1e-5)),"Invalid rider");
                mass = rig.connectivity().rootMass();
            }

            boolean crossed(Vec3 delta) {
                var dest = from.getCenter().add(delta);
                return FlexBodies.crossed(p,from,dest.x,from.minY+delta.y,dest.z);
            }

            void verify(int n, int change) {
                var view = rig.projected();
                var surface = new SurfaceMotion(view);
                var contact = surface.support(from,.12,.12);
                h.assertTrue(contact!=null && rig.connectivity().rootMass()==mass+change
                        && rig.controlCount()==5 && rig.obstacle()==null,"Changed load or contact "+rig.status());
                double rise = contact.point().y-from.minY;
                peak = Math.max(peak,Math.abs(rise));
                // Expose this fixture only for synchronous replay, as in DeckItemTests.
                h.assertTrue(FlexRig.find(world)==null,"Unexpected registered structure");
                try {
                    world.getDataStorage().set("witherstorm_flex",rig);
                    if (crossed(Vec3.ZERO)) rejected++;
                    if (n==1 || n==3 || n==6 || n==12) LogUtils.getLogger().info(
                            "MASS_STEP change={} n={} v={} prevY={} nowY={} rise={} lift={} rejected={} yaw={}",
                            change,n,rig.version(),from.minY,contact.point().y,rise,surface.footLift(from),rejected,rig.pose().yaw());
                    if (n!=12) return;
                    var wall = view.map.project(21.5,1,2.5).subtract(from.getCenter()).multiply(1,0,1);
                    h.assertTrue(crossed(wall) && crossed(new Vec3(0,0,-12))
                            && !rig.rides.matches(from,new Vec3(0,0,-12),.6),"Wall or excess displacement admitted");
                } finally {
                    world.getDataStorage().set("witherstorm_flex",null);
                }
            }

            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    for (int x=2;x<=40;x++) place(x,1,2);
                    for (int x=35;x<=37;x++) place(x,1,3);
                    place(19,2,2);
                    place(20,2,2);
                }
                if (t==5) rig.setTarget("bend",50);
                if (t==240) {
                    h.assertTrue(Math.abs(rig.pose().yaw()-50)<.1,"Arm did not settle");
                    stand(21.62);
                    p.setNoGravity(true);
                    world.addNewPlayer(p);
                    present = true;
                    h.assertTrue(grid.removeBlock(edit,false),"Missing fixture load");
                }
                if (t>240 && t<=252) verify(t-240,-1);
                if (t==290) {
                    stand(22.5);
                    place(24,1,2);
                }
                if (t>290 && t<=302) verify(t-290,1);
                if (t<303) return false;
                LogUtils.getLogger().info("MASS_RIDER checks=24 rejected={} peak={} wall/speed=blocked",rejected,peak);
                h.assertTrue(rejected==0 && peak<.015,"Spurious correction count="+rejected+" rise="+peak);
                return true;
            }

            @Override void cleanup() {
                if (present) world.removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);
            }
        }.run(960);
    }

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void editingDuringBend(GameTestHelper h) {
        new RigFixture(h,161,true) {
            final BlockPos edit = origin.offset(24,1,2);
            int age;
            double initial;

            @Override boolean sample() {
                int t = ++age;
                if (t==1) rig.setTarget("bend",50);
                if (t==240) {
                    initial = rig.pose().yaw();
                    h.assertTrue(rig.controlCount()==5 && Math.abs(initial-50)<.1,"Arm did not settle");
                    rig.setTarget("bend",60);
                }
                if (t>=240 && t<270) {
                    h.assertTrue(t%2==0 ? grid.setBlockAndUpdate(edit,Blocks.STONE.defaultBlockState())
                            : grid.removeBlock(edit,false),"Missed edit");
                }
                if (t==270) {
                    LogUtils.getLogger().info("MASS_MOTION from={} to={} obstacle={}",initial,rig.pose().yaw(),rig.obstacle());
                    h.assertTrue(rig.obstacle()==null && rig.pose().yaw()>initial+3,"Repeated mass edits froze the motor");
                }
                if (t<350) return false;
                h.assertTrue(Math.abs(rig.pose().yaw()-60)<.1,"Lost drive target after editing");
                return true;
            }
        }.run(960);
    }
}
