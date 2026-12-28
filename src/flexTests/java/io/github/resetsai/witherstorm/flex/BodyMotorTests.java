package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyMotorTests {
    @GameTest(template="joint",timeoutTicks=1300,batch="body_drive")
    public static void bodyTravel(GameTestHelper h) { new Trial(h,270,false,false).run(); }
    @GameTest(template="joint",timeoutTicks=1300,batch="body_drive")
    public static void bodyHeavy(GameTestHelper h) { new Trial(h,273,true,false).run(); }
    @GameTest(template="joint",timeoutTicks=1300,batch="body_drive")
    public static void bodyRecovery(GameTestHelper h) { new Trial(h,276,true,true).run(); }

    private record Ticket(ServerLevel level,ChunkPos pos) {}
    private static final class Trial {
        final GameTestHelper h;
        final ServerLevel world,grid;
        final BlockPos base,origin,min=GridLayout.TWIN.min(),max,wall;
        final boolean heavy,blocked;
        final TravelPlan travel;
        final ArrayList<Ticket> tickets=new ArrayList<>();
        boolean done,installed,placed;
        CellGrid cells,deck;
        Connectivity links;
        BodyMotor motor;
        PairedMotion motion=new PairedMotion();
        PoseSample pose;
        ProjectedGrid scene,denied;
        Container chest;
        int age,t,held,capped,cuts,edits,stale,second,third;
        double maxL,maxR,jointError,lag,peak,firstMass,midMass,startTurn,editTurn,returnAngle;

        Trial(GameTestHelper h,int index,boolean heavy,boolean blocked) {
            this.h=h;
            this.heavy=heavy;
            this.blocked=blocked;
            max=heavy ? GridLayout.TWIN.max().above(15) : GridLayout.TWIN.max();
            world=h.getLevel();
            h.assertTrue(world.getServer() instanceof GameTestServer,"GameTest only");
            grid=world.getServer().getLevel(Level.END);
            base=new BlockPos(1220+96*index,153,69);
            origin=new BlockPos(2044+96*index,176,80);
            wall=base.offset(-30,0,0);
            travel=new TravelPlan(base);
        }

        void run() {
            for (int i=1;i<=1150;i++) h.runAfterDelay(i,this::tick);
        }

        void load(ServerLevel level,BlockPos low,BlockPos high) {
            for (int x=low.getX()>>4;x<=high.getX()>>4;x++) for (int z=low.getZ()>>4;z<=high.getZ()>>4;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new Ticket(level,new ChunkPos(x,z)));
        }

        void build() {
            for (var p : BlockPos.betweenClosed(origin.offset(min),origin.offset(max)))
                h.assertTrue(grid.isEmptyBlock(p) && grid.getBlockEntity(p)==null,"occupied fixture");
            installed=true;
            Workshop.install(grid,origin,false);
            for (int x=-32;x<=43;x++) if (x<0 || x>=12)
                for (int z=2;z<=3;z++) grid.setBlockAndUpdate(origin.offset(x,0,z),Blocks.STONE.defaultBlockState());
            // 816 cells over the centre body, 96 additional cells over the shoulders.
            if (heavy) for (int y=7;y<=23;y++) for (int x=1;x<=10;x++) for (int z=0;z<6;z++)
                if (y>=16 || (x>1 && x<10)) grid.setBlockAndUpdate(origin.offset(x,y,z),Blocks.AMETHYST_BLOCK.defaultBlockState());
            var lever=origin.offset(3,1,1);
            grid.setBlockAndUpdate(lever,grid.getBlockState(lever).setValue(LeverBlock.POWERED,true));
            chest=(Container)grid.getBlockEntity(origin.offset(8,1,4));
            ((Container)grid.getBlockEntity(origin.offset(3,1,4))).setItem(0,new ItemStack(Items.DIAMOND,2));
            if (blocked) {
                h.assertTrue(world.isEmptyBlock(wall) && world.setBlockAndUpdate(wall,Blocks.OBSIDIAN.defaultBlockState()),"wall");
                placed=true;
            }
            pose=new PoseSample(travel.base().add(6,.5,3),Collections.nCopies(9,new Quaterniond()),1);
            snapshot();
            motor=new BodyMotor(world,cells,links,pose);
            verifyMass();
            firstMass=motor.mass(0);
            midMass=motor.mass(4);
            h.assertTrue(firstMass==16 && (!heavy || midMass>816),"wrong mass");
            scene=new ProjectedGrid(deck,map(pose));
            h.assertTrue(SweepGuard.obstacle(world,scene,scene)==null,"unclear initial area");
        }

        Lattice map(PoseSample p) {
            return GridLayout.TWIN.map(p,1);
        }

        void snapshot() {
            cells=CellGrid.of(min,max,p->grid.getBlockState(origin.offset(p)));
            // Include every rooted cell in the physical weights. This test sweeps only the TWIN
            // deck. The independently articulated upper assembly is tested by its owner.
            links=Connectivity.analyze(cells,true);
            deck=heavy ? CellGrid.of(min,GridLayout.TWIN.max(),cells::getBlockState) : cells;
        }

        void verifyMass() {
            double total=0;
            for (int i=0;i<9;i++) total+=motor.mass(i);
            h.assertTrue(total==links.rootMass() && motor.live() && motor.count()==9,"bad physical weights "+total);
        }

        void tick() {
            if (done) return;
            try {
                h.assertTrue(++age<1150,"trial timed out");
                if (age==1) {
                    load(world,base.offset(-46,-4,-38),base.offset(57,31,31));
                    load(grid,origin.offset(min),origin.offset(max));
                }
                if (!installed) {
                    for (var ticket : tickets)
                        if (!ticket.level.isPositionEntityTicking(ticket.pos.getMiddleBlockPosition(150))) return;
                    build();
                }
                if (step()) {
                    finish();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                if (!done) finish();
                throw failure;
            }
        }

        void edit() {
            boolean change=t>=120 && t<160;
            if (change) {
                grid.setBlockAndUpdate(origin.offset(-27,1,2),(t%2==0?Blocks.STONE:Blocks.AIR).defaultBlockState());
                edits++;
            }
            if (t==300 || t==320) for (int z=2;z<=3;z++)
                grid.setBlockAndUpdate(origin.offset(-14,0,z),(t==300 ? Blocks.AIR : Blocks.STONE).defaultBlockState());
            if (t==24 || change || t==300 || t==320) {
                snapshot();
                scene=new ProjectedGrid(deck,scene.map);
                boolean active=motor.refresh(cells,links,pose);
                h.assertTrue(active==(t!=300) && active==BodyMotor.driveable(links),"bad cut state");
                if (active) verifyMass();
                if (change) h.assertTrue(motor.mass(0)==firstMass+(t%2==0?1:0),"stale weight");
            }
        }

        void restart() {
            var stored=pose.save();
            motor.close();
            motor.close();
            h.assertTrue(!motor.live() && motor.count()==0,"restart leaked a handle");
            pose=PoseSample.read(stored);
            motor=new BodyMotor(world,cells,links,pose);
            motion=new PairedMotion();
            verifyMass();
        }

        static double yaw(Quaterniondc q) {
            var axis=q.transform(new Vector3d(1,0,0));
            return Math.toDegrees(Math.atan2(-axis.z,axis.x));
        }

        double stepSize(Lattice a,Lattice b) {
            double d=0;
            for (int x=min.getX();x<=max.getX()+1;x++) for (int y : new int[]{min.getY(),GridLayout.TWIN.max().getY()+1})
                for (int z : new int[]{0,6}) d=Math.max(d,a.project(x,y,z).distanceToSqr(b.project(x,y,z)));
            return Math.sqrt(d);
        }

        boolean step() {
            if (denied!=null) {
                h.assertTrue(!motor.live() && SweepGuard.obstacle(world,scene,denied)!=null,"moved while blocked");
                if (++held==16) {
                    world.removeBlock(wall,false);
                    placed=false;
                    h.assertTrue(SweepGuard.obstacle(world,scene,denied)==null,"stale wall");
                    denied=null;
                }
                return false;
            }
            ++t;
            edit();
            if (t>=300 && t<320) {
                h.assertTrue(!motor.live() && motor.count()==0,"drive active after cut");
                cuts++;
                return false;
            }
            if (t==64) travel.travel(new BlockPos(6,4,-7),null);
            if (t>=260 && second==0 && travel.base().equals(travel.goal())) {
                second=t;
                travel.travel(new BlockPos(-8,-2,8),null);
            }
            if (t==490) { returnAngle=pose.yaw(); restart(); }
            if (t>=540 && second>0 && third==0 && travel.base().equals(travel.goal())) {
                third=t;
                travel.travel(new BlockPos(2,-2,-1),null);
            }
            var next=travel.preview(pose.start().subtract(6,.5,3));
            var stage=t<210 ? Motion.Stage.REACH : t<470 ? Motion.Stage.HOLD : Motion.Stage.RETURN;
            var target=motion.update(t,stage,0,t==345 ? 1 : 0);
            var raw=motor.advance(next,target);
            var candidate=raw;
            var map=map(candidate);
            if (!scene.map.withinStep(map,.22)) {
                capped++;
                for (double fraction=.5;fraction>=1./256;fraction*=.5) {
                    candidate=pose.interpolate(raw,fraction);
                    map=map(candidate);
                    if (scene.map.withinStep(map,.22)) break;
                }
            }
            h.assertTrue(map.safe() && scene.map.safeTo(map) && scene.map.withinStep(map,.22),"unsafe step t="+t+" endpoint="+map.safe()+" minDet="+map.minDet());
            var projection=new ProjectedGrid(deck,map);
            String obstacle=SweepGuard.obstacle(world,scene,projection);
            motion.resolve(obstacle==null);
            if (obstacle!=null) {
                h.assertTrue(placed && obstacle.startsWith("地形"),"unexpected obstacle "+obstacle+" at "+t);
                denied=projection;
                motor.reset(pose);
                return false;
            }
            travel.accept(next);
            double distance=stepSize(scene.map,map);
            peak=Math.max(peak,distance);
            if (t>=120 && t<160 && distance<.001) stale++;
            jointError=Math.max(jointError,motor.error());
            lag=Math.max(lag,travel.base().distanceTo(candidate.start().subtract(6,.5,3)));
            if (t==119) startTurn=candidate.yaw();
            if (t==159) editTurn=candidate.yaw()-startTurn;
            if (t==490) h.assertTrue(Math.abs(candidate.yaw()-returnAngle)<.1,"restart snapped to target");
            if (t==1) h.assertTrue(Math.abs(candidate.yaw())<.01,"unmeasured first step");
            maxL=Math.max(maxL,-yaw(candidate.base()));
            maxR=Math.max(maxR,candidate.yaw());
            scene=projection;
            pose=candidate;
            if (t<780) return false;
            double end=pose.start().distanceTo(Vec3.atLowerCornerOf(base).add(6,.5,3));
            LogUtils.getLogger().info("BODY_DRIVE heavy={} blocked={} mass={} centre={} peak={} capped={} lag={} "
                    +"end={} joint={} yaw={}/{} restart={} final={} edits={} delta={} stale={} held={} cut={} second={} third={}",
                    heavy,blocked,links.rootMass(),midMass,peak,capped,lag,end,jointError,maxL,maxR,returnAngle,
                    pose.yaw(),edits,editTurn,stale,held,cuts,second,third);
            h.assertTrue(peak<=.22 && jointError<.10 && third>second && end<.05 && Math.min(maxL,maxR)>54 && returnAngle>37
                    && Math.abs(pose.yaw())<4 && editTurn>6 && stale==0 && cuts==20 && held==(blocked?16:0),"body recovery");
            h.assertTrue(grid.getBlockState(origin.offset(8,1,1)).getValue(RedstoneLampBlock.LIT)
                    && grid.getBlockEntity(origin.offset(8,1,4))==chest && chest.countItem(Items.DIAMOND)==2,"lost machine");
            return true;
        }

        void finish() {
            done=true;
            if (motor!=null) motor.close();
            if (placed && world.getBlockState(wall).is(Blocks.OBSIDIAN)) world.removeBlock(wall,false);
            if (installed) for (var p : BlockPos.betweenClosed(origin.offset(min),origin.offset(max))) {
                if (grid.getBlockEntity(p) instanceof Container chest) chest.clearContent();
                grid.setBlock(p.immutable(),Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
            }
            for (var ticket : tickets) ticket.level.setChunkForced(ticket.pos.x,ticket.pos.z,false);
            h.assertTrue(motor==null || !motor.live(),"leaked control handles");
        }
    }
}
