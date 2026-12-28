package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormIntakeTests {
    private static final BlockPos A = new BlockPos(19,1,0), B = new BlockPos(27,1,0);

    abstract static class Test extends RigFixture {
        final ServerPlayer player;
        final List<String> stages = new ArrayList<>();
        final GrowthLedger ledger = new GrowthLedger((ctx,log) -> stages.add(log.save().getString("Stage")));
        final StormIntake intake = new StormIntake(ledger);
        BlockPos source;
        boolean admin = true, disconnected;
        int frame;

        Test(GameTestHelper h, int index) {
            super(h,index,true);
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"IntakeProbe"),false);
            player = new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
                @Override protected int getPermissionLevel() { return admin ? 2 : 0; }
                @Override public boolean hasDisconnected() { return disconnected; }
            };
            new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            player.setGameMode(GameType.CREATIVE);
        }

        void look() {
            var point = Vec3.atCenterOf(source);
            PlayerFixture.look(player,point.add(0,-2,0),point);
        }

        @Override boolean sample() {
            var ctx = access(player);
            if (source == null) {
                for (int x=0;x<=3;x++) for (int z=-1;z<=1;z++)
                    if (!world.isPositionEntityTicking(anchor.offset(16*x,0,16*z))) return false;
                source = BlockPos.containing(ctx.center(A).add(0,2,-8));
                look();
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
            }
            return step(ctx,frame++);
        }

        abstract boolean step(VolumeAccess ctx, int frame);

        List<Display.BlockDisplay> displays() {
            var area = new AABB(source).inflate(24);
            h.assertTrue(world.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),"Intake created a real drop");
            return world.getEntitiesOfClass(Display.BlockDisplay.class,area);
        }

        void deny(Runnable action) {
            try { action.run(); } catch (IllegalStateException expected) { return; }
            h.fail("Forbidden intake accepted");
        }

        @Override void cleanup() {
            intake.stop();
            if (source == null) return;
            for (var p : List.of(source,source.above(),source.west(),source.south(3))) world.removeBlock(p,false);
        }
    }

    @GameTest(template = "joint", timeoutTicks = 520)
    public static void intakeTracksMovingArm(GameTestHelper h) {
        new Test(h,155) {
            Vec3 start, preceding;
            double farthest, largest;
            int samples;
            @Override boolean step(VolumeAccess ctx, int frame) {
                if (frame == 0) {
                    start = ctx.center(A);
                    world.setBlockAndUpdate(source.above(),Blocks.ANDESITE.defaultBlockState());
                    rig.setTarget("bend",5);
                    intake.start(ctx,source.above(),source);
                    h.assertTrue(stages.equals(List.of("PREPARED","HELD")) && world.isEmptyBlock(source)
                            && world.getBlockState(source.above()).is(Blocks.ANDESITE)
                            && grid.isEmptyBlock(ctx.address(A)),"First block not exclusively in escrow");
                    deny(() -> ledger.recover(ctx));
                    deny(() -> ledger.refund(ctx));
                    deny(() -> intake.start(ctx,source.above(),source.above()));
                    // Stay in range but move sideways and look away for the entire second debit.
                    var eye = player.getEyePosition().add(-1,0,0);
                    PlayerFixture.look(player,eye,eye.add(0,0,-1));
                } else intake.tick(rig,world,grid);
                var visible = displays();
                if (visible.isEmpty()) {
                    preceding = null;
                } else {
                    h.assertTrue(visible.size()==1,"Multiple displays");
                    var display = visible.getFirst();
                    h.assertTrue(!display.shouldBeSaved() && !display.save(new CompoundTag()) && !display.isPickable(),
                            "Display is persistent or selectable");
                    if (preceding != null) largest = Math.max(largest,display.position().distanceTo(preceding));
                    preceding = display.position();
                    farthest = Math.max(farthest,preceding.distanceTo(Vec3.atCenterOf(source)));
                    samples++;
                }
                if (!rig.projected().cells.getBlockState(B).is(Blocks.ANDESITE)) {
                    h.assertTrue(frame < 190,"Intake stalled " + intake.status());
                    return false;
                }
                h.assertTrue(visible.isEmpty() && samples>25 && farthest>5 && largest>.05 && largest<=.30001
                        && start.distanceTo(ctx.center(A))>.1,"Expected bounded moving flight and bend");
                h.assertTrue(stages.equals(List.of("PREPARED","HELD","INSTALLING","DONE","PREPARED","HELD","INSTALLING","DONE"))
                        && world.isEmptyBlock(source) && world.isEmptyBlock(source.above())
                        && grid.getBlockState(ctx.address(A)).is(Blocks.GRANITE)
                        && grid.getBlockState(ctx.address(B)).is(Blocks.ANDESITE),"Conservation failure");
                LogUtils.getLogger().info("FLEX_INTAKE_TEST moving=2 visibleTicks={} maxStep={} targetShift={} source=0 grid=2 drops=0 displays=0",
                        samples,largest,start.distanceTo(ctx.center(A)));
                return true;
            }
        }.run(500);
    }

    public static final class Veto {
        private final ServerPlayer player;
        int calls;
        Veto(ServerPlayer player) { this.player = player; }
        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPlayer() == player) {
                calls++;
                event.setCanceled(true);
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 420)
    public static void intakeBoundary(GameTestHelper h) {
        new Test(h,156) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                Runnable begin = () -> intake.start(ctx,source,source);
                admin = false;
                deny(begin);
                admin = true;
                player.setGameMode(GameType.SURVIVAL);
                deny(begin);
                player.setGameMode(GameType.CREATIVE);
                deny(() -> intake.start(ctx,source,source.above(4)));
                deny(() -> intake.start(ctx,source,source.west().above()));
                // Fixture positions grow along X. Check a cold chunk on a different Z row.
                var far = source.north(16384);
                h.assertTrue(!world.hasChunkAt(far),"Unloaded-chunk control was already warm");
                deny(() -> intake.start(ctx,far,far));
                h.assertTrue(!world.hasChunkAt(far),"Forced a remote chunk");
                world.setBlockAndUpdate(source.west(),Blocks.STONE.defaultBlockState());
                deny(begin);
                world.removeBlock(source.west(),false);
                world.setBlockAndUpdate(source.above(),Blocks.CHEST.defaultBlockState());
                deny(() -> intake.start(ctx,source.above(),source));
                world.removeBlock(source.above(),false);
                var veto = new Veto(player);
                NeoForge.EVENT_BUS.register(veto);
                try { deny(begin); }
                finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(stages.isEmpty() && veto.calls==1 && displays().isEmpty()
                        && world.getBlockState(source).is(Blocks.GRANITE) && grid.isEmptyBlock(ctx.address(A)),
                        "Boundary changed source or target");
                LogUtils.getLogger().info("FLEX_INTAKE_TEST forbidden=op,mode,bounds,unloaded,neighbor,chest,breakVeto debits=0");
                return true;
            }
        }.run(395);
    }

    @GameTest(template = "joint", timeoutTicks = 420)
    public static void intakeInterrupted(GameTestHelper h) {
        new Test(h,157) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) intake.start(ctx,source,source);
                if (frame==3) world.setBlockAndUpdate(source.south(3),Blocks.OBSIDIAN.defaultBlockState());
                if (frame>0) intake.tick(rig,world,grid);
                if (!displays().isEmpty()) {
                    h.assertTrue(frame<32,"Ignored obstacle");
                    return false;
                }
                h.assertTrue(frame>3 && stages.equals(List.of("PREPARED","HELD"))
                        && grid.isEmptyBlock(ctx.address(A)) && world.isEmptyBlock(source),"Unsafe interruption");
                var saved = ledger.save();
                var restored = new GrowthLedger((access,log) -> {});
                restored.read(saved);
                world.removeBlock(source.south(3),false);
                restored.refund(ctx);
                deny(() -> restored.refund(ctx));
                restored.recover(ctx);
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && displays().isEmpty()
                        && grid.isEmptyBlock(ctx.address(A)),"Refund duplicated material");
                LogUtils.getLogger().info("FLEX_INTAKE_TEST path=blocked snapshot=HELD refund=1 replay=0 grid=0 displays=0");
                return true;
            }
        }.run(395);
    }

    @GameTest(template = "joint", timeoutTicks = 420)
    public static void intakeLoss(GameTestHelper h) {
        new Test(h,158) {
            final GrowthTests.Veto late = new GrowthTests.Veto(rig.id());
            int phase;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame>13) return lateChecks(ctx);
                if (frame==0 || frame==2 || frame==4 || frame==6) {
                    intake.start(ctx,source,source);
                    h.assertTrue(displays().size()==1,"Expected preview");
                    return false;
                }
                if (frame==1) disconnected = true;
                if (frame==3) admin = false;
                if (frame==5) intake.stop();
                if (frame>6 && frame<13) return false; // no service heartbeat
                if (frame==13) h.assertTrue(displays().isEmpty(),"Orphan display outlived its heartbeat");
                intake.tick(rig,world,grid);
                disconnected = false;
                admin = true;
                h.assertTrue(displays().isEmpty() && grid.isEmptyBlock(ctx.address(A))
                        && ledger.save().getString("Stage").equals("HELD"),"Lost escrow or retained orphan");
                ledger.refund(ctx);
                deny(() -> ledger.refund(ctx));
                if (frame!=13) return false;
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && displays().isEmpty(),"Missing refund");
                LogUtils.getLogger().info("FLEX_INTAKE_TEST disconnect,demote,stop,watchdog held=4 returned=4 displays=0");
                return false;
            }

            boolean lateChecks(VolumeAccess ctx) {
                int x = source.getX()>>4, z = source.getZ()>>4;
                switch (phase) {
                    case 0 -> { intake.start(ctx,source,source); phase++; }
                    case 1 -> {
                        NeoForge.EVENT_BUS.register(late);
                        try { intake.tick(rig,world,grid); }
                        finally { NeoForge.EVENT_BUS.unregister(late); }
                        if (late.calls==0) return false;
                        h.assertTrue(late.calls==1 && grid.isEmptyBlock(ctx.address(A)) && displays().isEmpty(),
                                "Late permission was ignored");
                        ledger.refund(ctx);
                        phase++;
                    }
                    case 2 -> {
                        intake.start(ctx,source,source);
                        h.assertTrue(world.setChunkForced(x,z,false),"Could not release source ticket");
                        phase++;
                    }
                    case 3 -> {
                        intake.tick(rig,world,grid);
                        if (world.isPositionEntityTicking(source)) return false;
                        h.assertTrue(displays().isEmpty() && ledger.save().getString("Stage").equals("HELD"),
                                "Preview survived loss of entity ticking");
                        world.setChunkForced(x,z,true);
                        phase++;
                    }
                    default -> {
                        if (!world.isPositionEntityTicking(source)) return false;
                        ledger.refund(ctx);
                        h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && displays().isEmpty()
                                && grid.isEmptyBlock(ctx.address(A)),"Display or delivery returned with ticket");
                        LogUtils.getLogger().info("FLEX_INTAKE_TEST lateVeto=1 sourceTickingLost=1 refunds=2 displays=0");
                        return true;
                    }
                }
                return false;
            }
        }.run(395);
    }
}
