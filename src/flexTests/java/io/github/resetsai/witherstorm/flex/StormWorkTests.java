package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** The real bundled model drives the same server pose, ray, escrow and packet path as the user commands. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormWorkTests {
    private static final int SCALE=32;
    private static final StormScore.Cue IDLE=StormScore.idle();

    @GameTest(template="joint")
    public static void stageAudienceBoundary(GameTestHelper h) {
        var mode=StormPacket.Mode.LIVE;
        h.assertTrue(StormStage.near(mode,1,6728.*6728,false)
                && !StormStage.near(mode,1,6729.*6729,false)
                && StormStage.near(mode,1,6920.*6920,true)
                && !StormStage.near(mode,1,6921.*6921,true),"Changed original-scale cutoff");
        for (int divisor=1;divisor<=128;divisor++) {
            double outer=6600./divisor+320;
            boolean retained=true;
            int starts=0,stops=0;
            for (int t=0;t<400;t++) {
                double d=outer+(t%2==0?1:-1);
                boolean visible=StormStage.near(mode,divisor,d*d,retained);
                if (visible && !retained) starts++;
                if (!visible && retained) stops++;
                retained=visible;
            }
            h.assertTrue(starts==0 && stops==1,"Audience thrashing at scale "+divisor);
            double entered=outer-192;
            h.assertTrue(StormStage.near(mode,divisor,entered*entered,false)
                    && StormStage.near(StormPacket.Mode.BIND,divisor,outer*outer,true)
                    && !StormStage.near(StormPacket.Mode.STOP,divisor,0,true),
                    "Entry/stop failed at scale "+divisor);
        }
        h.succeed();
    }

    private abstract static class Test extends StormIntakeTests.Test {
        final UUID id=UUID.randomUUID();
        final StormRig model=StormAssets.load().join();
        ServerPlayer online=player;
        final StormWork work=new StormWork(id,(level,key)->key.equals(player.getUUID())?online:null);
        BlockPos hub;
        StormScore.Cue cue;
        long start;
        int lights;

        Test(GameTestHelper h,int index) { super(h,index); }

        @Override boolean sample() {
            if (source==null) {
                var cell=anchor.offset(14,32,24);
                for (int i=0;i<48;i+=8)
                    if (!world.isPositionEntityTicking(cell.north(i).west(6))) return false;
                source=cell;
                hub=source.offset(-4,15,-71);
                var center=Vec3.atCenterOf(source);
                PlayerFixture.look(player,center.add(-8,1,0),center);
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                world.removeBlock(source.north(2),false);
                start=world.getGameTime();
                work.tick(world,new StormPacket(id,start,hub,SCALE,StormPacket.Mode.LIVE,start,IDLE,IDLE),model);
                var plan=StormAim.plan(work.frame(),1,StormPacket.target(source,hub,SCALE),start,2874);
                h.assertTrue(plan.reachable(),"Test target unreachable "+plan.reason());
                cue=plan.cue();
                work.ready(world);
            }
            return step(access(player),frame++);
        }

        void request() { work.beam.arm(player,source,cue); }

        void tick() {
            long now=world.getGameTime();
            var state=new StormPacket(id,now,hub,SCALE,StormPacket.Mode.LIVE,start,IDLE,cue,source,
                    StormPaths.EMPTY,null);
            work.tick(world,state,model);
            var prior=work.frame();
            work.tick(world,state,model);
            h.assertTrue(work.frame()==prior,"A repeated world frame ran twice");
            var light=work.beam.light();
            if (light==null) return;
            lights++;
            h.assertTrue(light.head()==1 && light.length()>0 && prior.action().head(1).power()>0,
                    "Light outside the active eye");
            if (lights!=1 && !light.contact()) return;
            var packet=new StormPacket(id,now,hub,SCALE,StormPacket.Mode.LIVE,start,IDLE,cue,source,
                    work.paths(),light);
            var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
            try {
                StormPacket.CODEC.encode(b,packet);
                var wire=StormPacket.CODEC.decode(b);
                var remote=wire.render(model,0,1);
                h.assertTrue(!b.isReadable() && wire.focus().equals(source)
                        && Math.abs(wire.beam().length()-light.length())<.001
                        && wire.beam().contact()==light.contact()
                        && remote.eye(1).distance(prior.eye(1))<1.e-6
                        && remote.forward(1).distance(prior.forward(1))<1.e-6,
                        "Wire view lost the accepted aperture");
            } finally { b.release(); }
        }

        void noCredit() {
            h.assertTrue(!work.beam.armed() && work.hand(true).supply().credited()==0
                    && (work.beam.light()==null || !work.beam.light().contact())
                    && new TendrilCut(id).pending(world)==null && world.getBlockState(source).is(Blocks.GRANITE),
                    "Unauthorized terrain or receipt change");
        }

        @Override void cleanup() {
            work.reset();
            if (source!=null) {
                world.removeBlock(source,false);
                world.removeBlock(source.north(2),false);
            }
        }
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void aimedStageSettlement(GameTestHelper h) {
        new Test(h,460) {
            int debit=-1;
            @Override boolean step(VolumeAccess access,int age) {
                if (age==0) {
                    request();
                    deny(this::request);
                    return false;
                }
                tick();
                var supply=work.hand(true).supply();
                if (supply.credited()>0 && debit<0) {
                    debit=age;
                    var light=work.beam.light();
                    h.assertTrue(light!=null && light.contact() && !work.beam.armed()
                            && StormAim.measure(work.frame(),1,StormPacket.target(source,hub,SCALE)).within(.0032),
                            "Debit without accepted line of sight");
                }
                if (age<104) return false;
                h.assertTrue(debit>0 && lights>1 && world.isEmptyBlock(source)
                        && supply.credited()==1 && supply.units().size()==1
                        && supply.units().getFirst().source().equals(Vec3.atCenterOf(source))
                        && new TendrilCut(id).pending(world)==null,"Missing or duplicate stage credit");
                work.reset();
                var reopened=new StageSupply(id);
                reopened.load(world);
                h.assertTrue(!work.beam.armed() && reopened.credited()==1
                        && reopened.units().equals(supply.units()),"Debit lost at reload");
                LogUtils.getLogger().info("STORM_STAGE_SETTLED debit={} lightFrames={} source={} id={}",
                        debit,lights,source.toShortString(),reopened.units().getFirst().id());
                return true;
            }
        }.run(470);
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void aimedStageNoPermit(GameTestHelper h) {
        new Test(h,461) {
            @Override boolean step(VolumeAccess access,int age) {
                if (age==0) {
                    admin=false;
                    deny(this::request);
                    admin=true;
                    return false;
                }
                tick();
                noCredit();
                if (age<104) return false;
                h.assertTrue(lights>1,"The unarmed control did not actually fire");
                return true;
            }
        }.run(470);
    }

    public static final class Obstruct {
        private final Test test;
        private int calls;
        Obstruct(Test test) { this.test=test; }

        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPlayer()!=test.player) return;
            calls++;
            test.world.setBlockAndUpdate(test.source.north(2),Blocks.GLASS.defaultBlockState());
        }
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void aimedStageLateWall(GameTestHelper h) {
        new Test(h,462) {
            final Obstruct block=new Obstruct(this);
            @Override boolean step(VolumeAccess access,int age) {
                if (age==0) {
                    request();
                    return false;
                }
                NeoForge.EVENT_BUS.register(block);
                try { tick(); }
                finally { NeoForge.EVENT_BUS.unregister(block); }
                if (block.calls>0) {
                    noCredit();
                    world.removeBlock(source.north(2),false);
                }
                if (age<104) return false;
                h.assertTrue(block.calls==1 && lights>1,"A late wall was ignored or the consumed request retried");
                return true;
            }
        }.run(470);
    }

    @GameTest(template="joint",timeoutTicks=520)
    public static void aimedStageRevocation(GameTestHelper h) {
        new Test(h,463) {
            @Override boolean step(VolumeAccess access,int age) {
                var point=Vec3.atCenterOf(source);
                if (age==0) {
                    deny(()->work.dig(player,4,source,source));
                    work.aim(player,4,point);
                    work.dig(player,4,source,source);
                    work.aim(player,4,point.add(1,0,0));
                    h.assertTrue(!work.arm(4).contains("可拆取"),"Retarget kept permission");
                    work.dig(player,4,source,source);
                    work.release(4);
                    deny(()->work.dig(player,4,source,source));
                    request();
                    return false;
                }
                if (age==3) online=PlayerFixture.connect(world,player.getGameProfile());
                if (age==4) online=player;
                tick();
                if (age>=3) noCredit();
                return age>=104 && lights>1;
            }
        }.run(470);
    }

    @GameTest(template="joint",batch="auditBatch1",timeoutTicks=520)
    public static void stormWorkIsolatesSupplyPreCommitAndFullReset(GameTestHelper h) {
        new Test(h,464) {
            boolean injected;
            long preFailureClock;

            @Override boolean step(VolumeAccess access,int age) {
                if (age==0) {
                    request();
                    tick();
                    return false;
                }
                var supply=work.supply;
                if (!injected && supply.credited()>0 && !supply.units().isEmpty()
                        && (supply.time()+1)%100==0) {
                    var head=world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                            .resolve("data").resolve("witherstorm_stage_supply")
                            .resolve(id.toString()).resolve("current.nbt");
                    h.assertTrue(java.nio.file.Files.isRegularFile(head),
                            "Missing current.nbt before checkpoint fault injection");
                    preFailureClock=supply.time();
                    try {
                        byte[] backup=java.nio.file.Files.readAllBytes(head);
                        byte[] tampered=backup.clone();
                        tampered[tampered.length-1]^=0x3C;
                        java.nio.file.Files.write(head,tampered);
                        try {
                            // Cross-tick checkpoint (clock+1 == 100): must catch & roll back PreCommitException.
                            tick();
                        } finally {
                            java.nio.file.Files.write(head,backup);
                        }
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException(e);
                    }
                    h.assertTrue(!supply.isFailed(),
                            "Checkpoint PreCommitException left supply permanently failed");
                    h.assertTrue(supply.time()==preFailureClock && !supply.units().isEmpty(),
                            "Checkpoint PreCommitException did not roll back clock or flights");
                    injected=true;
                    return false;
                }
                tick();
                if (injected) {
                    h.assertTrue(!supply.isFailed() && supply.time()>preFailureClock && !supply.units().isEmpty(),
                            "Supply failed to advance after checkpoint rollback recovery");
                    work.reset();
                    h.assertTrue(work.beam.pendingAbortedPeels().isEmpty(),
                            "StormWork.reset() must clear abortedPeels");
                    LogUtils.getLogger().info("AUDIT_BATCH1_STORMWORK_ISOLATION_OK clock={}",supply.time());
                    return true;
                }
                return false;
            }
        }.run(470);
    }
}

