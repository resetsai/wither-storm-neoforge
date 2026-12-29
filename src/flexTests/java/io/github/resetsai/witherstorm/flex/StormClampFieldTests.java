package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormBite;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormClampFieldTests {
    private static final BlockState STONE=Blocks.STONE.defaultBlockState();
    private static final BlockState AIR=Blocks.AIR.defaultBlockState();
    private static final BlockPos BASE=new BlockPos(73000,252,-264);

    private final UUID id=UUID.randomUUID();
    private final ArrayList<BlockPos> placed=new ArrayList<>();
    private GameTestHelper h;
    private ServerLevel world;
    private StormRig rig;

    private void put(int x,int y,int z,BlockState state) {
        var at=BASE.offset(x,y,z);
        h.assertTrue(world.getBlockState(at).isAir(),"Fixture occupied "+at);
        placed.add(at);
        world.setBlock(at,state,18);
    }

    private void cleanup() {
        for (var p:placed) world.setBlock(p,AIR,18);
        placed.clear();
    }

    private StormClampField field(BlockPos local,int height) {
        return new StormClampField(world,id,BASE.subtract(local),BASE,height);
    }

    private StormSpatial.Result box(int head,double gape,BlockPos p,int height) {
        double e=1.e-6;
        return StormSpatial.box(rig.frame(StormScore.closure(0,head,gape)),
                new Vector3d(p.getX()+e,p.getY()+e,p.getZ()+e),
                new Vector3d(p.getX()+1-e,p.getY()+height-e,p.getZ()+1-e));
    }

    private void pair(int head,BlockPos local,int height,int side) {
        var jaw=new StormBite(rig,head);
        for (int y=0;y<height;y++) put(0,y,0,STONE);
        var post=jaw.close(local.getX(),local.getY(),local.getZ(),height);
        var empty=field(local,height);
        h.assertTrue(post.kind()==StormBite.Kind.PINCH && empty.resolve(jaw,post).stop()==post,"Lost single post");
        var neighbor=local.offset(side,-2,0);
        for (int y=-2;y<height;y++) put(side,y,0,STONE);
        h.assertTrue(!empty.unchanged(world),"Added post went unnoticed");
        var field=field(local,height);
        var load=field.resolve(jaw,post);
        h.assertTrue(load.bearings()==1 && !load.wedged(),"Separated columns registered a double pinch");
        var stop=load.stop();
        var next=jaw.close(neighbor.getX(),neighbor.getY(),neighbor.getZ(),height+2);
        h.assertTrue(stop.kind()==StormBite.Kind.BRUSH && stop.touch()==null && stop.gape()>post.gape()
                && Math.abs(stop.gape()-next.gape())<1.e-8,"Wrong stop "+head+" "+stop);
        var prior=box(head,post.gape(),neighbor,height+2);
        var before=box(head,stop.gape(),neighbor,height+2);
        var after=box(head,stop.gape()-.002,neighbor,height+2);
        h.assertTrue(before.clear() && prior.hit()!=null && after.hit()!=null && prior.hit().group()==11+2*head
                && after.hit().group()==11+2*head,"Missing independent volume contact "+head);
        var begin=System.nanoTime();
        for (int i=0;i<100;i++) h.assertTrue(field.unchanged(world),"Lost stable neighbour");
        long cost=(System.nanoTime()-begin)/100_000;
        world.setBlock(BASE.offset(side,-2,0),AIR,18);
        h.assertTrue(!field.unchanged(world),"Lost neighbouring support went unnoticed");
        LogUtils.getLogger().info("CLAMP_PAIR head={} single={} blocked={} group={} verifyUs={}",
                head,post.gape(),stop.gape(),after.hit().group(),cost);
        cleanup();
    }

    private void surfaces() {
        var jaw=new StormBite(rig,1);
        var local=new BlockPos(-25,-501,1008);
        var post=jaw.close(-25,-501,1008,24);
        var slab=Blocks.STONE_SLAB.defaultBlockState();
        var stair=Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.NORTH);
        for (int y=0;y<24;y++) put(0,y,0,STONE);
        put(2,-2,0,slab);
        var shape=field(local,24);
        var lower=shape.resolve(jaw,post).stop();
        world.setBlock(BASE.offset(2,-2,0),slab.setValue(SlabBlock.TYPE,SlabType.TOP),18);
        h.assertTrue(!shape.unchanged(world),"Slab change not detected");
        var upper=field(local,24).resolve(jaw,post).stop();
        h.assertTrue(lower.kind()==StormBite.Kind.BRUSH && upper.kind()==StormBite.Kind.BRUSH
                && lower.gape()>upper.gape()+.005 && upper.gape()>post.gape(),"Filled missing half");
        world.setBlock(BASE.offset(2,-2,0),stair,18);
        var steps=field(local,24).resolve(jaw,post).stop();
        h.assertTrue(steps.kind()==StormBite.Kind.BRUSH && Math.abs(steps.gape()-lower.gape())<1.e-8,"Step lip");
        for (int x=3;x<=9;x++) for (int y=-2;y<8;y++) put(x,y,0,STONE);
        var wall=field(local,24).resolve(jaw,post).stop();
        h.assertTrue(wall.kind()==StormBite.Kind.BRUSH && wall.touch()==null
                && Math.abs(wall.gape()-lower.gape())<1.e-8,"Wide wall");
        cleanup();
        var idle=jaw.close(-10,-501,1008,1);
        var mid=new BlockPos(-10,-501,1008);
        for (int dx=-3;dx<=2;dx++) put(dx,0,0,STONE);
        var shortBeam=field(mid,1).resolve(jaw,idle).stop();
        h.assertTrue(idle.kind()==StormBite.Kind.CLEAR && shortBeam.kind()==StormBite.Kind.CLEAR,"Closed real tooth gap");
        for (int dx=-4;dx>=-11;dx--) put(dx,0,0,STONE);
        var longBeam=field(mid,1).resolve(jaw,idle).stop();
        h.assertTrue(longBeam.kind()==StormBite.Kind.BRUSH && longBeam.touch()==null
                && Math.abs(longBeam.gape()-post.gape())<1.e-8,"Missed beam at tooth gap");
        LogUtils.getLogger().info("CLAMP_FACE lower={} upper={} stair={} wall={} gap={} extended={}",
                lower.gape(),upper.gape(),steps.gape(),wall.gape(),shortBeam.gape(),longBeam.gape());
        cleanup();
    }

    private void rightBeam() {
        var jaw=new StormBite(rig,2);
        var post=jaw.close(304,-374,935,30);
        var local=new BlockPos(304,-374,935);
        for (int y=0;y<30;y++) put(0,y,0,STONE);
        for (int x=-6;x<6;x++) put(x,-2,0,STONE);
        var stop=field(local,30).resolve(jaw,post).stop();
        h.assertTrue(stop.kind()==StormBite.Kind.BRUSH && stop.touch()==null && stop.gape()>post.gape(),"Right beam");
        boolean penetrated=false;
        for (int x=-6;x<6;x++) {
            var cell=local.offset(x,-2,0);
            h.assertTrue(box(2,stop.gape(),cell,1).clear(),"Inside beam before contact");
            var after=box(2,stop.gape()-.002,cell,1);
            penetrated|=after.hit()!=null && after.hit().group()==15;
        }
        h.assertTrue(penetrated,"No material at the predicted contact");
        LogUtils.getLogger().info("CLAMP_RIGHT_BEAM stop={}",stop.gape());
        cleanup();
    }

    private void limits() {
        var jaw=new StormBite(rig,1);
        var local=new BlockPos(-25,-501,1008);
        var post=jaw.close(-25,-501,1008,24);
        for (int y=0;y<24;y++) put(0,y,0,STONE);
        put(2,14,0,STONE);
        var field=field(local,24);
        h.assertTrue(field.resolve(jaw,post).stop()==post,"A later contact prevented the first");
        put(13,0,0,STONE);
        h.assertTrue(field.unchanged(world),"Remote edit cancelled a local query");
        put(2,0,0,STONE);
        var shared=field(local,24).resolve(jaw,post).stop();
        h.assertTrue(shared.kind()==StormBite.Kind.BRUSH && shared.touch()==null
                && Math.abs(post.gape()-shared.gape())<1.e-8,"Simultaneous load granted extraction");
        var single=new StormBite.Obstacle(-23,-501,1008,-22,-500,1009);
        h.assertTrue(jaw.constrain(post,java.util.Collections.nCopies(97,single)).stop().kind()
                ==StormBite.Kind.UNCERTAIN,"Ignored shape budget");
        put(7,0,0,Blocks.CHEST.defaultBlockState());
        boolean blocked=false;
        try { field(local,24); }
        catch (IllegalStateException failure) { blocked=true; }
        h.assertTrue(blocked && !field.unchanged(world),"Storage accepted as a rigid test piece");
        cleanup();
    }

    private void bearing() {
        var jaw=new StormBite(rig,1);
        var local=new BlockPos(-25,-501,1008);
        var post=jaw.close(-25,-501,1008,24);
        for (int y=0;y<24;y++) {
            put(0,y,0,STONE);
            put(2,y,0,STONE);
        }
        var equal=field(local,24).resolve(jaw,post);
        h.assertTrue(equal.wedged() && equal.bearings()==2 && equal.stop().touch()==null
                && equal.stop().kind()==StormBite.Kind.BRUSH,"Did not share the load");
        put(2,-1,0,STONE);
        put(2,-2,0,STONE);
        var early=field(local,24).resolve(jaw,post);
        h.assertTrue(!early.wedged() && early.bearings()==1 && early.stop().gape()>post.gape(),"Late post bears load");
        for (int y=-2;y<24;y++) put(-2,y,0,STONE);
        var two=field(local,24).resolve(jaw,post);
        h.assertTrue(two.wedged() && two.bearings()==2 && two.stop().touch()==null
                && two.stop().gape()==early.stop().gape(),"Missed two earlier supports");
        verifyStroke(two.stop().gape(),local);
        cleanup();
    }

    private void verifyStroke(double stop,BlockPos local) {
        var id=UUID.randomUUID();
        var rest=rig.rest();
        var idle=StormScore.idle();
        double before=1;
        for (int i=1;i<=68;i++) {
            double now=i<=48?StormClamp.drive(i,stop,true):StormClamp.unload(i-48,stop);
            if (i<=24 || i>=40 && i<=46) h.assertTrue(now<before,"Did not close on stroke "+i);
            if (i>=24 && i<=30 || i>=46 && i<=48) h.assertTrue(now==stop,"Missed accepted mechanical stop");
            if (i>=31 && i<=37 || i>48) h.assertTrue(now>before,"Blocked return "+i);
            if (i>=37 && i<=39) h.assertTrue(now==stop+.085,"Missing pause before second bite");
            var packet=new StormPacket(id,i,BASE.subtract(local),1,StormPacket.Mode.LIVE,0,idle,idle,null,
                    StormPaths.EMPTY,null,new StormPacket.Pressure(1,before,now));
            for (double partial:new double[]{.5,1}) {
                var frame=packet.render(rig,0,partial);
                double gap=frame.action().head(1).gape();
                h.assertTrue(gap>=stop && gap>=Math.min(before,now) && gap<=Math.max(before,now)
                        && (partial!=1 || gap==now),"Interpolated through a post");
                for (int skull=0;skull<3;skull++)
                    h.assertTrue(frame.eye(skull).distance(rest.eye(skull))<1.e-8
                            && frame.forward(skull).distance(rest.forward(skull))<1.e-8,"Unrelated eye motion");
                for (int side:new int[]{-2,0,2}) {
                    var low=local.offset(side,side==0?0:-2,0);
                    double e=1.e-6;
                    var occupied=StormSpatial.box(frame,new Vector3d(low.getX()+e,low.getY()+e,low.getZ()+e),
                            new Vector3d(low.getX()+1-e,local.getY()+24-e,low.getZ()+1-e));
                    h.assertTrue(occupied.clear(),"Crossed post at "+i+"/"+partial+" "+side+" "+occupied);
                }
            }
            h.assertTrue(packet.render(rig,40,0).action().head(1).gape()==now,"Replayed a retry on a stale frame");
            double retract=now;
            for (int t=1;t<=20;t++) {
                double released=StormClamp.unload(t,now);
                h.assertTrue(released>=retract && released<=1,"Replayed a cancelled stroke on release");
                retract=released;
            }
            h.assertTrue(retract==1,"Partial release");
            before=now;
        }
        h.assertTrue(before==1,"Did not release");
        LogUtils.getLogger().info("CLAMP_BRACE_PROOF first={} unload={} retry={} clear=408",stop,
                StormClamp.drive(38,stop,true),StormClamp.drive(48,stop,true));
    }

    private void run(GameTestHelper helper) {
        h=helper;
        world=h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"Disposable GameTest only");
        rig=StormAssets.load().join();
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++)
            world.getChunk((BASE.getX()>>4)+x,(BASE.getZ()>>4)+z);
        try {
            pair(0,new BlockPos(-277,-303,929),24,-2);
            pair(1,new BlockPos(-25,-501,1008),24,2);
            pair(2,new BlockPos(304,-374,935),30,2);
            surfaces();
            rightBeam();
            limits();
            bearing();
        } finally { cleanup(); }
        h.succeed();
    }

    @GameTest(template="joint",batch="clampNeighbour",timeoutTicks=200)
    public static void actualCollisionShapes(GameTestHelper h) {
        new StormClampFieldTests().run(h);
    }
}
