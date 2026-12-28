package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class GrowthTests {
    private static final BlockPos TIP = new BlockPos(12, 0, 2);

    private abstract static class Test extends RigFixture {
        final BlockPos source;
        final BlockPos target = origin.offset(TIP);
        final ServerPlayer player;
        boolean operator = true;
        CompoundTag last;
        String fault;
        GrowthLedger ledger = new GrowthLedger(this::checkpoint);

        Test(GameTestHelper h, int index) { this(h,index,false); }

        Test(GameTestHelper h, int index, boolean arm) {
            super(h,index,arm);
            source = arm ? anchor.offset(40,4,-5) : anchor.offset(5,2,-5);
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "GrowthProbe"), false);
            player = new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
                @Override protected int getPermissionLevel() { return operator ? 2 : 0; }
            };
            new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            player.setGameMode(GameType.SURVIVAL);
        }

        void point() {
            var center = Vec3.atCenterOf(source);
            PlayerFixture.look(player, center.add(0,0,-3), center);
        }

        void checkpoint(VolumeAccess ctx, GrowthLedger ledger) {
            last = ledger.save().copy();
            if (last.getString("Stage").equals(fault)) throw new Interrupted();
        }

        void restart() {
            ledger = new GrowthLedger(this::checkpoint);
            ledger.read(last.copy());
            h.assertTrue(ledger.save().equals(last), "Journal round trip changed the operation");
        }

        void deny(Runnable action) {
            try { action.run(); } catch (IllegalStateException expected) { return; }
            h.fail("Unexpectedly accepted a forbidden transfer");
        }

        @Override void cleanup() {
            if (world.getBlockEntity(source) instanceof ChestBlockEntity box) box.clearContent();
            world.removeBlock(source,false);
        }
    }

    private static final class Interrupted extends RuntimeException {}

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void fillArmEnd(GameTestHelper h) {
        new Test(h,40,true) {
            int step;
            @Override boolean sample() {
                var ctx = access(player);
                var tip = new BlockPos(44,0,2);
                if (!world.isPositionEntityTicking(source) || !world.isPositionEntityTicking(anchor.east(48))) return false;
                point();
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                if (step < 8) {
                    var expected = tip.offset(step/2,0,step%2);
                    ledger.absorb(ctx,source);
                    h.assertTrue(world.isEmptyBlock(source) && grid.getBlockState(origin.offset(expected)).is(Blocks.GRANITE),
                            "Incorrect arm append " + step);
                    restart();
                    step++;
                    return false;
                }
                deny(() -> ledger.absorb(ctx,source));
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE),"Full arm consumed source");
                for (int i = 0; i < step; i++)
                    h.assertTrue(rig.projected().cells.getBlockState(tip.offset(i/2,0,i%2)).is(Blocks.GRANITE),
                            "Missing projected cell " + i);
                LogUtils.getLogger().info("FLEX_GROWTH_ARM slots=8 projected=8 ninth=refused");
                return true;
            }
        }.run(470);
    }

    public static final class Veto {
        private final UUID rig;
        int calls;
        Veto(UUID rig) { this.rig = rig; }
        @SubscribeEvent public void onTransfer(VolumeActionEvent event) {
            if (event.structure.equals(rig) && event.operation == VolumeActionEvent.Operation.ABSORB) {
                calls++;
                event.setCanceled(true);
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void boundedGrowth(GameTestHelper h) {
        new Test(h,38) {
            int frame;
            @Override boolean sample() {
                var ctx = access(player);
                switch (++frame) {
                    case 1 -> {
                        point();
                        world.setBlockAndUpdate(source,Blocks.CHEST.defaultBlockState());
                        var chest = (ChestBlockEntity)world.getBlockEntity(source);
                        chest.setItem(0,new ItemStack(Items.DIAMOND,3));
                        deny(() -> ledger.absorb(ctx,source));
                        h.assertTrue(world.getBlockEntity(source) == chest && chest.getItem(0).getCount() == 3,
                                "Container moved or lost inventory");
                        chest.clearContent();
                        world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                        operator = false;
                        deny(() -> ledger.absorb(ctx,source));
                        operator = true;
                        PlayerFixture.look(player,Vec3.atCenterOf(source).add(0,0,-7),Vec3.atCenterOf(source));
                        deny(() -> ledger.absorb(ctx,source));
                        var unloaded = source.east(16384);
                        var far = Vec3.atCenterOf(unloaded);
                        PlayerFixture.look(player,far.add(0,0,-3),far);
                        deny(() -> ledger.absorb(ctx,unloaded));
                        h.assertTrue(!world.hasChunkAt(unloaded),"Read forced an unloaded chunk");
                        point();
                        ledger.reserve(rig,TIP.south(),TIP.south().east(2));
                        var veto = new Veto(rig.id());
                        NeoForge.EVENT_BUS.register(veto);
                        try { deny(() -> ledger.absorb(ctx,source)); }
                        finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(veto.calls == 1,"Missing growth veto");
                        grid.setBlockAndUpdate(target,Blocks.OBSIDIAN.defaultBlockState());
                        deny(() -> ledger.absorb(ctx,source));
                        grid.removeBlock(target,false);
                        grid.removeBlock(target.west(),false);
                        deny(() -> ledger.absorb(ctx,source));
                        grid.setBlockAndUpdate(target.west(),Blocks.DEEPSLATE_TILES.defaultBlockState());
                        var screen = BlockPos.containing(ctx.center(TIP));
                        world.setBlockAndUpdate(screen,Blocks.OBSIDIAN.defaultBlockState());
                        try { deny(() -> ledger.absorb(ctx,source)); }
                        finally { world.removeBlock(screen,false); }
                        h.assertTrue(world.getBlockState(source).is(Blocks.STONE) && grid.isEmptyBlock(target),
                                "Denial consumed material");
                        rig.setTarget("bend",15);
                    }
                    case 40 -> {
                        ledger.absorb(ctx,source);
                        h.assertTrue(world.isEmptyBlock(source) && grid.getBlockState(target).is(Blocks.STONE),
                                "Transfer failed while bent");
                        deny(() -> ledger.absorb(ctx,source));
                        world.setBlockAndUpdate(source,Blocks.DIRT.defaultBlockState());
                        ledger.protect(TIP);
                        grid.removeBlock(target,false);
                        last = ledger.save();
                        restart();
                        deny(() -> ledger.absorb(ctx,source));
                        h.assertTrue(world.getBlockState(source).is(Blocks.DIRT) && grid.isEmptyBlock(target),
                                "Growth filled a protected hole after reload");
                        LogUtils.getLogger().info("FLEX_GROWTH_GUARD container=3 op=blocked range=blocked occupied=blocked "
                                + "veto=blocked unloaded=blocked support=blocked terrain=blocked bent={} protected=preserved",rig.pose().yaw());
                        return true;
                    }
                }
                return false;
            }
        }.run(370);
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void growthRecovery(GameTestHelper h) {
        new Test(h,39) {
            @Override boolean sample() {
                var ctx = access(player);
                point();
                for (String stage : new String[]{"PREPARED","HELD","INSTALLING","DONE"}) {
                    ledger = new GrowthLedger(this::checkpoint);
                    fault = stage;
                    world.setBlockAndUpdate(source,Blocks.COBBLESTONE.defaultBlockState());
                    try {
                        ledger.absorb(ctx,source);
                        h.fail("Fault point was not reached: " + stage);
                    } catch (Interrupted expected) {
                        fault = null;
                    }
                    restart();
                    boolean prepared = stage.equals("PREPARED");
                    boolean installing = stage.equals("INSTALLING");
                    if (prepared) {
                        // A missing source with the old receipt cannot prove a successful debit.
                        world.removeBlock(source,false);
                        deny(() -> ledger.recover(ctx));
                        h.assertTrue(grid.isEmptyBlock(target) && world.isEmptyBlock(source),
                                "Minted material after uncertain debit");
                        world.setBlockAndUpdate(source,Blocks.COBBLESTONE.defaultBlockState());
                        restart();
                    }
                    if (stage.equals("HELD")) {
                        operator = false;
                        deny(() -> ledger.recover(ctx));
                        operator = true;
                        grid.setBlockAndUpdate(target,Blocks.OBSIDIAN.defaultBlockState());
                        deny(() -> ledger.recover(ctx));
                        h.assertTrue(grid.getBlockState(target).is(Blocks.OBSIDIAN) && world.isEmptyBlock(source),
                                "Occupied slot overwritten");
                        grid.removeBlock(target,false);
                        rig.sleep();
                        deny(() -> ledger.recover(ctx));
                        rig.resume();
                        rig.tick(world,grid);
                        h.assertTrue(rig.active(),"Rig did not reactivate");
                    }
                    if (installing) {
                        deny(() -> ledger.recover(ctx));
                        h.assertTrue(world.isEmptyBlock(source) && grid.isEmptyBlock(target),
                                "Ambiguous delivery replayed");
                        grid.setBlockAndUpdate(target,Blocks.OBSIDIAN.defaultBlockState());
                        deny(() -> ledger.recover(ctx));
                        h.assertTrue(grid.getBlockState(target).is(Blocks.OBSIDIAN),"Replaced foreign material");
                        // The same checkpoint may also precede a completed chunk write.
                        grid.setBlockAndUpdate(target,Blocks.COBBLESTONE.defaultBlockState());
                        restart();
                    }
                    ledger.recover(ctx);
                    restart();
                    ledger.recover(ctx);
                    h.assertTrue(world.getBlockState(source).is(Blocks.COBBLESTONE) == prepared
                            && grid.getBlockState(target).is(Blocks.COBBLESTONE) != prepared, "Ownership " + stage);
                    LogUtils.getLogger().info("FLEX_GROWTH_RECOVER crash={} source={} target={} {}",
                            stage,prepared,!prepared,ledger.status());
                    world.removeBlock(source,false);
                    grid.removeBlock(target,false);
                    restart();
                    ledger.recover(ctx);
                    h.assertTrue(grid.isEmptyBlock(target) && world.isEmptyBlock(source),
                            "A terminal receipt recreated a mined block");
                }
                return true;
            }
        }.run(370);
    }
}
