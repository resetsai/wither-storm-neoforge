package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormLiftTests {
    private static final BlockPos SITE=new BlockPos(56344,288,136);
    private final UUID stage=UUID.randomUUID();
    private ServerLevel world;
    private ServerPlayer op;
    private int breaks;
    private boolean tamper;

    @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer()!=op) return;
        breaks++;
        if (tamper) place(SITE.south(),Blocks.BARREL);
    }

    private void place(BlockPos at,Block block) { world.setBlock(at,block.defaultBlockState(),18); }

    private void row(Block block) {
        for (int x=-3;x<=3;x++) place(SITE.offset(x,0,0),block);
    }

    private StormLift plan() { return new StormLift(op,stage,SITE,Direction.NORTH,1); }

    private void deny(GameTestHelper h,String cause) {
        try {
            plan();
        } catch (IllegalStateException expected) {
            h.assertTrue(expected.getMessage().contains(cause),"Wrong denial "+expected.getMessage());
            return;
        }
        h.fail("Allowed "+cause);
    }

    private List<TendrilCut.Receipt> pay(StormLift lift) {
        var cut=new TendrilCut(stage,(w,id)->id.equals(op.getUUID())?op:null);
        var source=lift.next();
        var point=Vec3.atCenterOf(source);
        cut.aperture(op,1,source,()->lift.safe(world,op),lift);
        try {
            return cut.tick(world,12,List.of(new TendrilCut.Sweep(point.add(0,0,-1),point)));
        } finally { cut.stop(); }
    }

    private void corner(GameTestHelper h) {
        for (int i=0;i<3;i++) {
            place(SITE.north(i),Blocks.OAK_LOG);
            place(SITE.east(i),Blocks.OAK_LOG);
        }
        var front=Direction.WEST;
        var normal=StormLift.secondary(front,new Vec3(-6,0,1.5));
        h.assertTrue(normal==Direction.SOUTH,"The eye cannot see the back face");
        var flat=new StormLift(op,stage,SITE,front,2);
        h.assertTrue(flat.size==3 && flat.resistance==20,"Default warrant escaped its plane");
        var folded=new StormLift(op,stage,SITE,front,2,normal);
        h.assertTrue(folded.size==5 && folded.resistance==20 && folded.nextFace()==normal
                && folded.next().equals(SITE.east(2)),"Expected a connected exterior fold");
        var source=Vec3.atCenterOf(SITE).add(-6,0,1.5);
        var aim=folded.paymentPoint().subtract(source);
        var ray=StormRay.cast(world,source,aim.normalize(),aim.length()+.01);
        var touch=TendrilTrace.first(world,ray.last(source,aim.normalize()));
        h.assertTrue(!ray.stopped() && folded.next().equals(ray.block()) && touch!=null && touch.face()==normal
                && folded.peel().face()==normal && folded.safe(world,op),"Second surface must be the first contact");
        place(SITE.east(2).south(2),Blocks.BARREL);
        h.assertTrue(!folded.safe(world,op),"Side machine introduced during peel");
        place(SITE.east(2).south(2),Blocks.AIR);
        place(SITE.east().south(),Blocks.OAK_LOG);
        try {
            new StormLift(op,stage,SITE,front,2,normal);
            h.fail("Allowed an inward turn behind a blocker");
        } catch (IllegalStateException expected) {
            h.assertTrue(expected.getMessage().contains("第二面"),"Unexpected denial");
        }
        place(SITE.east().south(),Blocks.AIR);
        place(SITE.north(),Blocks.AIR);
        place(SITE.north(2),Blocks.AIR);
        place(SITE.east(),Blocks.AIR);
        place(SITE.east(2),Blocks.AIR);
        LogUtils.getLogger().info("LIFT_CORNER planar=3 folded=5 face={} machine=stopped concealed=denied",normal);
    }

    private void probe(GameTestHelper h) {
        corner(h);
        row(Blocks.STONE);
        h.assertTrue(plan().size==3,"Failed to bound a connected row");
        place(SITE.south(),Blocks.STONE);
        deny(h,"受力不足");
        row(Blocks.DIRT);
        h.assertTrue(plan().size==3,"Loose cap");
        row(Blocks.OAK_LOG);
        h.assertTrue(plan().size==3,"Beam");
        place(SITE.east().south(),Blocks.STONE);
        deny(h,"受力不足");
        place(SITE.east().south(),Blocks.AIR);
        place(SITE.south(),Blocks.AIR);
        place(SITE.below(),Blocks.OBSIDIAN);
        deny(h,"高抗性");
        place(SITE.below(),Blocks.AIR);
        place(SITE.north(),Blocks.STONE);
        deny(h,"暴露面");
        place(SITE.north(),Blocks.AIR);

        var lift=plan();
        tamper=true;
        h.assertTrue(pay(lift).isEmpty() && breaks==1 && world.getBlockState(lift.next()).is(Blocks.OAK_LOG)
                && !lift.safe(world,op),"Machine acquired between preflight and debit");
        tamper=false;
        place(SITE.south(),Blocks.AIR);
        lift=plan();
        var receipts=pay(lift);
        h.assertTrue(receipts.size()==1 && breaks==2,"Debit or cancellation mismatch");
        var receipt=receipts.getFirst();
        lift.acknowledge(receipt.source(),world.getGameTime());
        h.assertTrue(lift.paid()==1 && lift.safe(world,op) && world.isEmptyBlock(receipt.source())
                && receipt.cargo().state().is(Blocks.OAK_LOG),"Wrong material");
        var supply=new StageSupply(stage);
        var origin=Vec3.atCenterOf(SITE).add(0,50,-100);
        h.assertTrue(supply.receive(world,receipt,origin,3000) && !supply.receive(world,receipt,origin,3000),
                "Duplicate flight or no payment");
        var restored=new StageSupply(stage);
        restored.load(world);
        h.assertTrue(restored.credited()==1 && restored.units().size()==1
                && restored.units().getFirst().id().equals(receipt.id())
                && new FlowPath.Peel(Direction.NORTH,2).equals(restored.units().getFirst().peel()),"Lost receipt on reload");
        op.setPos(Vec3.atBottomCenterOf(SITE.above()));
        h.assertTrue(!lift.safe(world,op),"Crossed bonded support after the first debit");
        op.setPos(Vec3.atCenterOf(SITE).add(5,0,0));
        place(SITE.south(),Blocks.BARREL);
        h.assertTrue(!lift.safe(world,op),"Continued beside a machine");
        place(SITE.south(),Blocks.AIR);
        place(receipt.source(),Blocks.DIRT);
        h.assertTrue(!lift.safe(world,op),"Dug the replacement");
        place(receipt.source(),Blocks.AIR);
        h.assertTrue(lift.safe(world,op),"Invalid control");
        StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(null));
        StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(op.getUUID()));
        h.assertTrue(!lift.safe(world,op),"Restored authority after rebind");
        LogUtils.getLogger().info("LIFT_TRIAL contacts=2 paid=1 reopened=1 materials=4 veto=machine rebind=deny support=deny");
    }

    private void run(GameTestHelper h) {
        var storage=world.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        op=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"LiftPilot")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(Vec3.atCenterOf(SITE).add(5,0,0));
        op.setGameMode(GameType.CREATIVE);
        world.addNewPlayer(op);
        NeoForge.EVENT_BUS.register(this);
        try {
            var tag=new CompoundTag();
            tag.putInt("Format",1);
            tag.putUUID("Id",stage);
            tag.putLong("Origin",BlockPos.ZERO.asLong());
            tag.putString("Mode","LIVE");
            tag.putInt("Divisor",1);
            tag.putLong("Epoch",1);
            tag.put("Targeting",new StormPolicy(stage,op.getUUID()).save());
            storage.set(StormStage.FILE,StormStage.read(tag,world.registryAccess()));
            StormAssets.load().join();
            StormStage.update(world);
            h.assertTrue(StormStage.currentWork(world,stage,1)!=null,"No accepted pose");
            var min=SITE.offset(-4,-2,-2);
            var max=SITE.offset(4,2,2);
            for (var p:BlockPos.betweenClosed(min,max)) h.assertTrue(world.isEmptyBlock(p),"Occupied site");
            try { probe(h); }
            finally {
                for (var p:BlockPos.betweenClosed(min,max)) if (!world.isEmptyBlock(p)) place(p,Blocks.AIR);
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(this);
            world.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            storage.set(StormStage.FILE,previous);
        }
    }

    @GameTest(template="joint",batch="stormLift",timeoutTicks=300)
    public static void boundedLift(GameTestHelper h) {
        var test=new StormLiftTests();
        test.world=h.getLevel();
        h.assertTrue(test.world.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        int x=SITE.getX()>>4,z=SITE.getZ()>>4;
        h.assertTrue(test.world.setChunkForced(x,z,true),"Shared site");
        try {
            for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) test.world.getChunk(x+dx,z+dz);
        } catch (RuntimeException | Error e) {
            test.world.setChunkForced(x,z,false);
            throw e;
        }
        var started=new boolean[]{false};
        var elapsed=new int[]{0};
        h.onEachTick(()->{
            if (started[0]) return;
            elapsed[0]++;
            if (!TendrilTrace.loaded(test.world,SITE)) {
                if (elapsed[0]>=298) {
                    started[0]=true;
                    test.world.setChunkForced(x,z,false);
                    h.fail("Unloaded site");
                }
                return;
            }
            started[0]=true;
            try {
                h.assertTrue(TendrilTrace.loaded(test.world,SITE),"Unloaded site");
                test.run(h);
            } finally { test.world.setChunkForced(x,z,false); }
            h.succeed();
        });
    }
}
