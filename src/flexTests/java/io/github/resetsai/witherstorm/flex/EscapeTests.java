package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class EscapeTests {
    private static void placeOn(GameTestHelper h,ServerPlayer p,ProjectedGrid view,Vec3 local) {
        p.setPos(view.map.project(local));
        var foot = new SurfaceMotion(view).support(p.getBoundingBox(),.2,.2);
        h.assertTrue(foot!=null,"Missing setup floor");
        p.setPos(p.getX(),foot.point().y,p.getZ());
        p.setOnGround(true);
    }

    private abstract static class Test extends RigFixture {
        final ServerPlayer p;
        int age;

        Test(GameTestHelper h,int index,boolean arm) {
            super(h,index,arm);
            p = PlayerFixture.make(world,arm ? "UpperArm" : "DeckWalker");
        }

        EscapeRoute.Result check(Vec3 local) {
            var view = rig.projected();
            placeOn(h,p,view,local);
            var position = p.position();
            long before = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
            var result = EscapeRoute.request(p,rig,grid);
            long time = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime()-before;
            LogUtils.getLogger().info("ESCAPE_QUERY arm={} age={} yaw={} path={} cost_us={} text={}",
                    rig.arm(),age,rig.pose().yaw(),result.path().size(),time/1000,result.text());
            h.assertTrue(p.position().equals(position) && rig.projected()==view && view.cells.current(grid,origin),
                    "Route edited matter or moved player");
            for (var point : result.path()) {
                var body = p.getBoundingBox().move(point.subtract(position));
                var motion = new SurfaceMotion(view);
                h.assertTrue(!motion.intersects(body.deflate(1e-5)) && motion.support(body,.001,.001)!=null
                        && world.noCollision(p,body.deflate(1e-5)),"Bad waypoint "+point);
            }
            return result;
        }
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void escapeRoom(GameTestHelper h) {
        new Test(h,111,false) {
            final BlockPos panel = origin.offset(8,1,2), roof = origin.offset(9,4,2);
            final Vec3 feet = new Vec3(6.5,1,2.5);
            BlockPos wall;
            void fill(int x,int y,int z) {
                var pos = origin.offset(x,y,z);
                h.assertTrue(grid.isEmptyBlock(pos),"Reserved existing equipment "+pos);
                grid.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
            }
            void door(boolean open) {
                var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.WEST)
                        .setValue(DoorBlock.OPEN,open);
                grid.setBlock(panel,door,18);
                grid.setBlock(panel.above(),door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),18);
            }
            void expect(boolean expected) {
                var result = check(feet);
                h.assertTrue(result.found()==expected && (!expected || result.path().size()==4),
                        "Wrong result at "+age+" "+result.text());
            }
            @Override boolean sample() {
                int t = ++age;
                if (t==1) {
                    var commands = world.getServer().getCommands().getDispatcher().getRoot();
                    var source = p.createCommandSourceStack();
                    h.assertTrue(commands.getChild("flexescape").canUse(source)
                            && !commands.getChild("flex").canUse(source),"Command permissions");
                    h.assertTrue(!EscapeRoute.request(p,rig,grid).found()
                            && !EscapeRoute.request(PlayerFixture.make(grid,"OtherWorld"),rig,grid).found(),
                            "Allowed off-deck or other dimension");
                    fill(5,2,2);
                    fill(10,2,2);
                    for (int x=6; x<=9; x++) {
                        fill(x,2,1);
                        fill(x,2,3);
                    }
                    rig.growth.reserve(rig,new BlockPos(8,1,2),new BlockPos(8,2,2));
                }
                if (t==20) {
                    expect(true);
                    h.assertTrue(!EscapeRoute.request(p,rig,grid).found(),"Bypassed cooldown");
                    fill(8,1,2);
                    fill(8,2,2);
                }
                if (t==40) {
                    expect(false);
                    grid.removeBlock(panel,false);
                }
                if (t==60) {
                    expect(false);
                    grid.removeBlock(panel.above(),false);
                }
                if (t==80) {
                    expect(true);
                    door(false);
                }
                if (t==100) {
                    expect(false);
                    door(true);
                }
                if (t==120) {
                    expect(true);
                    fill(9,4,2);
                }
                if (t==140) {
                    expect(false);
                    grid.removeBlock(roof,false);
                    wall = BlockPos.containing(rig.projected().map.project(9.5,1,2.5)).above(12);
                    h.assertTrue(world.isEmptyBlock(wall),"World roof fixture occupied");
                    world.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                }
                if (t==160) {
                    expect(false);
                    world.removeBlock(wall,false);
                    wall = null;
                    grid.removeBlock(panel.below(),false);
                }
                if (t==180) {
                    expect(false);
                    grid.setBlockAndUpdate(panel.below(),Blocks.STONE.defaultBlockState());
                    wall = BlockPos.containing(rig.projected().map.project(7.5,2.5,2.5));
                    h.assertTrue(world.isEmptyBlock(wall),"Terrain fixture occupied");
                    world.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                }
                if (t==200) {
                    expect(false);
                    world.removeBlock(wall,false);
                    wall = null;
                }
                if (t==220) {
                    placeOn(h,p,rig.projected(),feet);
                    fill(9,4,2);
                    var result = EscapeRoute.request(p,rig,grid);
                    h.assertTrue(!result.found() && result.text().contains("更新"),"Stale geometry accepted");
                    grid.removeBlock(roof,false);
                }
                if (t==240) {
                    expect(true);
                    LogUtils.getLogger().info("FLEX_ESCAPE room=true breach=true door=closed/open roof=grid/world hole=blocked stale=blocked");
                }
                if (t==260 || t==280 || t==300 || t==320 || t==340) {
                    var previous = rig.recent.iterator();
                    previous.next();
                    placeOn(h,p,previous.next(),feet);
                    p.setOnGround(false);
                    p.setDeltaMovement(0,t==280 ? .42 : -.0784,0);
                    p.fallDistance = t==300 ? .1f : 0f;
                    if (t==320) p.setPos(p.position().add(0,.01,0));
                    if (t==340) grid.removeBlock(origin.offset(6,0,2),false);
                    var result = EscapeRoute.request(p,rig,grid);
                    h.assertTrue(result.found()==(t==260) && !p.onGround(),"Previous contact at "+t+": "+result.text());
                    if (t==340) {
                        LogUtils.getLogger().info("FLEX_ESCAPE_GROUND previous=ok jump/fall/gap/removed=denied");
                        return true;
                    }
                }
                return false;
            }
            @Override void cleanup() {
                if (wall!=null && world.getBlockState(wall).is(Blocks.STONE)) world.removeBlock(wall,false);
            }
        }.run(420);
    }

    @GameTest(template = "joint",timeoutTicks = 440)
    public static void escapeArm(GameTestHelper h) {
        new Test(h,113,true) {
            Vec3 first;
            double far;
            int samples;
            @Override boolean sample() {
                int t = ++age;
                if (t==12) rig.setTarget("bend",45);
                if (t>=20 && t<=160 && t%20==0) {
                    var route = check(new Vec3(12.5,1,2.5));
                    h.assertTrue(route.found() && route.path().size()>1,"No arm route at "+t+" "+route.text());
                    var end = route.path().getLast();
                    if (first==null) first = end;
                    far = Math.max(far,first.distanceTo(end));
                    samples++;
                }
                if (t==160) {
                    h.assertTrue(far>.5 && rig.pose().yaw()>35 && samples==8,"Static query control");
                    LogUtils.getLogger().info("FLEX_ESCAPE arm=true yaw={} delta={} checks={}",rig.pose().yaw(),far,samples);
                }
                if (t==180) {
                    var room = check(new Vec3(8.5,1,2.5));
                    h.assertTrue(room.found() && room.path().size()>1 && room.path().getLast().x > p.getX(),
                            "Ladder shaft mistaken for deck, or no usable route "+room.text());
                }
                if (t==200) {
                    var outside = check(new Vec3(17.84,1,2.5));
                    h.assertTrue(outside.found() && outside.path().size()==1 && outside.text().startsWith("脚下已是"),
                            "Misidentified open deck "+outside);
                    return true;
                }
                return false;
            }
        }.run(380);
    }
}
