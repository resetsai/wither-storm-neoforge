package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class GrowthTests {
    private static final BlockPos TIP = new BlockPos(12, 0, 2);

    private abstract static class Test extends RigFixture {
        BlockPos source;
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

        // CoatSite also inspects a 13-block piston margin, beyond the two motor anchors.
        // Wait only on the nine overworld chunks the room fixture already requested.
        boolean roomReady() {
            for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++) {
                var at = anchor.offset(16*x,0,16*z);
                if (!world.isPositionEntityTicking(at)
                        || world.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==null) return false;
            }
            return true;
        }

        void offer(VolumeAccess ctx, BlockPos local) {
            var site = CoatSite.at(rig,local);
            var center = ctx.center(local);
            var outward = center.subtract(ctx.center(local.relative(site.inward()))).normalize();
            var eye = center.add(outward.scale(6));
            source = BlockPos.containing(eye.add(0,2.5,0));
            h.assertTrue(world.isPositionEntityTicking(source) && world.isEmptyBlock(source), "bad test donor site");
            world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
            PlayerFixture.look(player,eye,Vec3.atCenterOf(source));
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

        void interrupt(String stage, Runnable action) {
            fault = stage;
            try { action.run(); h.fail("missed " + stage); }
            catch (Interrupted expected) { fault = null; }
            restart();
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
                        // Fixture positions grow along X. Check a cold chunk on a different Z row.
                        var unloaded = source.north(16384);
                        h.assertTrue(!world.hasChunkAt(unloaded),"Unloaded-chunk control was already warm");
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

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void coatBentArm(GameTestHelper h) {
        new Test(h,79,true) {
            final BlockPos[] targets = {new BlockPos(19,1,0), new BlockPos(27,1,0),
                    new BlockPos(36,0,5), new BlockPos(40,1,5)};
            int frame;
            @Override boolean sample() {
                if (++frame == 1) rig.setTarget("bend",45);
                if (frame < 90) return false;
                h.assertTrue(Math.abs(rig.pose().yaw()) > 25, "arm did not bend");
                var ctx = access(player);
                int i = frame - 90;
                if (i < targets.length) {
                    var p = targets[i];
                    offer(ctx,p);
                    h.assertTrue(grid.isEmptyBlock(ctx.address(p)), "site not originally empty " + p);
                    ledger.coat(ctx,source);
                    h.assertTrue(world.isEmptyBlock(source) && grid.getBlockState(ctx.address(p)).is(Blocks.GRANITE),
                            "wrong surface " + p + " " + ledger.status());
                    restart();
                    return false;
                }
                var cells = rig.projected().cells;
                for (var p : targets) h.assertTrue(cells.getBlockState(p).is(Blocks.GRANITE)
                        && rig.connectivity().controlled(p), "coat did not join the live shell");
                for (int x = 12; x < 44; x++) for (int z = 2; z <= 3; z++)
                    h.assertTrue(cells.getBlockState(new BlockPos(x,1,z)).isAir(), "filled a walkway");
                var first = targets[0];
                grid.removeBlock(ctx.address(first),false);
                offer(ctx,first);
                deny(() -> ledger.coat(ctx,source));
                h.assertTrue(grid.isEmptyBlock(ctx.address(first)) && world.getBlockState(source).is(Blocks.GRANITE),
                        "refilled an old coat after reload");
                h.assertTrue(grid.isEmptyBlock(origin.offset(44,0,2)), "coat extended the end");
                LogUtils.getLogger().info("FLEX_COAT_ARM yaw={} sides=4 projected=4 corridor=clear oldHole=preserved",
                        rig.pose().yaw());
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void coatRoomGuard(GameTestHelper h) {
        new Test(h,80) {
            @Override boolean sample() {
                if (!roomReady()) return false;
                var ctx = access(player);
                var rear = new BlockPos(-1,2,1);
                var second = new BlockPos(-1,2,4);
                var at = ctx.address(rear);
                var backing = at.east();
                var wall = grid.getBlockState(backing);
                var chest = grid.getBlockEntity(origin.offset(8,1,4));
                offer(ctx,rear);
                // Recreate a saved ladder whose centre was outside this cell, but whose
                // hitbox extended 0.06 into it. Genuine drops must continue to block coating.
                var debris = new net.minecraft.world.entity.item.ItemEntity(grid,at.getX()+.846,
                        at.getY()+.422,at.getZ()+1.065,new ItemStack(Items.LADDER));
                h.assertTrue(grid.addFreshEntity(debris),"Failed to set up overlapping drop");
                try {
                    h.assertTrue(!GrowthRules.candidate(ctx,rear,java.util.Set.of(),java.util.Set.of()),
                            "Coated over a real drop");
                } finally { debris.discard(); }
                h.assertTrue(GrowthRules.candidate(ctx,rear,java.util.Set.of(),java.util.Set.of()), "bad rear panel " +
                        CoatSite.at(rig,rear).conflict(ctx,java.util.Set.of(),java.util.Set.of()));
                operator = false;
                deny(() -> ledger.coat(ctx,source));
                operator = true;
                var veto = new Veto(rig.id());
                NeoForge.EVENT_BUS.register(veto);
                try { deny(() -> ledger.coat(ctx,source)); }
                finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(veto.calls == 1, "missing coat permission event");

                // Protected air, an adjacent service space and a protected original backing.
                for (var protectedPos : new BlockPos[]{rear,rear.above().south(),rear.east()}) {
                    var probe = new GrowthLedger(this::checkpoint);
                    probe.reserve(rig,protectedPos,protectedPos);
                    var saved = probe.save();
                    var copy = new GrowthLedger(this::checkpoint);
                    copy.read(saved);
                    deny(() -> copy.coat(ctx,source));
                }
                grid.removeBlock(backing,false);
                deny(() -> ledger.coat(ctx,source));
                grid.setBlockAndUpdate(backing,wall);
                grid.setBlockAndUpdate(at.above(),Blocks.CHEST.defaultBlockState());
                deny(() -> ledger.coat(ctx,source));
                grid.removeBlock(at.above(),false);
                var piston = at.east(5);
                var west = Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,Direction.WEST);
                grid.setBlockAndUpdate(piston,west);
                deny(() -> ledger.coat(ctx,source));
                grid.removeBlock(piston,false);

                var center = BlockPos.containing(ctx.center(rear));
                for (var screen : new BlockPos[]{center,center.west(3),center.south(6)}) {
                    world.setBlockAndUpdate(screen,screen.equals(center.south(6)) ? west : Blocks.OBSIDIAN.defaultBlockState());
                    try { deny(() -> ledger.coat(ctx,source)); }
                    finally { world.removeBlock(screen,false); }
                }
                h.assertTrue(grid.isEmptyBlock(at) && grid.isEmptyBlock(ctx.address(second))
                        && world.getBlockState(source).is(Blocks.GRANITE), "refusal redirected or removed donor");

                // A failed receipt must not make recovery substitute a different panel.
                fault = "PREPARED";
                try { ledger.coat(ctx,source); h.fail("missed PREPARED"); }
                catch (Interrupted expected) { fault = null; }
                restart();
                ledger.recover(ctx);
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && grid.isEmptyBlock(at), "lost prepared donor");
                fault = "HELD";
                try { ledger.coat(ctx,source); h.fail("missed HELD"); }
                catch (Interrupted expected) { fault = null; }
                restart();
                grid.setBlockAndUpdate(piston,west);
                deny(() -> ledger.recover(ctx));
                h.assertTrue(world.isEmptyBlock(source) && grid.isEmptyBlock(at) && grid.isEmptyBlock(ctx.address(second)),
                        "held material duplicated or redirected");
                grid.removeBlock(piston,false);
                ledger.recover(ctx);
                restart();
                ledger.recover(ctx);
                h.assertTrue(world.isEmptyBlock(source) && grid.getBlockState(at).is(Blocks.GRANITE), "failed recovery");

                offer(ctx,second);
                ledger.coat(ctx,source);
                h.assertTrue(grid.getBlockState(ctx.address(second)).is(Blocks.GRANITE) && world.isEmptyBlock(source)
                        && grid.getBlockState(backing) == wall && chest != null
                        && grid.getBlockEntity(origin.offset(8,1,4)) == chest && grid.isEmptyBlock(target),
                        "room changed outside rear slots");
                LogUtils.getLogger().info("FLEX_COAT_ROOM rear=2 drop=blocked veto=blocked protected=blocked pistons=blocked "
                        + "occlusion=blocked prepared=canceled held=resumed chest=preserved");
                return true;
            }
        }.run(470);
    }

    public static final class PlaceVeto {
        final ServerPlayer player;
        final BlockPos source;
        final boolean replace;
        int calls;

        PlaceVeto(ServerPlayer player, BlockPos source, boolean replace) {
            this.player = player;
            this.source = source;
            this.replace = replace;
        }

        @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent event) {
            if (event.getEntity() != player || !event.getPos().equals(source)) return;
            calls++;
            event.setCanceled(true);
            if (replace) player.serverLevel().setBlockAndUpdate(source,Blocks.OBSIDIAN.defaultBlockState());
        }
    }

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void coatRefund(GameTestHelper h) {
        new Test(h,81) {
            @Override boolean sample() {
                if (!roomReady()) return false;
                var ctx = access(player);
                var rear = new BlockPos(-1,2,1);
                var at = ctx.address(rear);
                offer(ctx,rear);
                var empty = ledger.save();
                var veto = new Veto(rig.id());
                NeoForge.EVENT_BUS.register(veto);
                try {
                    var preview = ledger.preview(ctx);
                    h.assertTrue(preview.contains(rear.toShortString()) && preview.contains("净空通过")
                            && ledger.save().equals(empty) && veto.calls == 0 && world.getBlockState(source).is(Blocks.GRANITE)
                            && grid.isEmptyBlock(at), "preview changed state or requested permission " + preview);
                } finally { NeoForge.EVENT_BUS.unregister(veto); }
                interrupt("HELD",() -> ledger.coat(ctx,source));
                var operation = last.getUUID("Operation");
                ledger.reserve(rig,rear,rear);
                deny(() -> ledger.recover(ctx));
                deny(() -> ledger.preview(ctx));
                h.assertTrue(world.isEmptyBlock(source) && grid.isEmptyBlock(at), "reserve did not block delivery");

                operator = false;
                deny(() -> ledger.refund(ctx));
                operator = true;
                var wrong = ledger.save();
                wrong.putUUID("Owner",UUID.randomUUID());
                var stranger = new GrowthLedger(this::checkpoint);
                stranger.read(wrong);
                deny(() -> stranger.refund(ctx));
                var eye = player.getEyePosition();
                PlayerFixture.look(player,eye.add(-10,0,0),Vec3.atCenterOf(source));
                deny(() -> ledger.refund(ctx));
                PlayerFixture.look(player,eye,Vec3.atCenterOf(source));
                world.setBlockAndUpdate(source,Blocks.OBSIDIAN.defaultBlockState());
                deny(() -> ledger.refund(ctx));
                h.assertTrue(world.getBlockState(source).is(Blocks.OBSIDIAN), "replaced foreign source");
                world.removeBlock(source,false);
                grid.setBlockAndUpdate(at,Blocks.GRANITE.defaultBlockState());
                deny(() -> ledger.refund(ctx));
                grid.setBlockAndUpdate(at,Blocks.CHEST.defaultBlockState());
                var box = (ChestBlockEntity)grid.getBlockEntity(at);
                box.setItem(0,new ItemStack(Items.DIAMOND,3));
                var cancel = new PlaceVeto(player,source,false);
                NeoForge.EVENT_BUS.register(cancel);
                try { deny(() -> ledger.refund(ctx)); }
                finally { NeoForge.EVENT_BUS.unregister(cancel); }
                h.assertTrue(cancel.calls == 1 && world.isEmptyBlock(source) && last.getString("Stage").equals("HELD")
                        && !world.captureBlockSnapshots && !world.restoringBlockSnapshots && world.capturedBlockSnapshots.isEmpty(),
                        "canceled placement was not rolled back");
                restart();
                ledger.refund(ctx);
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && grid.getBlockEntity(at) == box
                        && box.getItem(0).getCount() == 3 && last.getString("Stage").equals("REFUNDED")
                        && last.getLongArray("Grown").length == 0 && last.getUUID("Operation").equals(operation),
                        "refund altered ownership or the occupied target");
                restart();
                h.assertTrue(ledger.preview(ctx).contains("已预留"), "missing protected preview");
                world.removeBlock(source,false);
                deny(() -> ledger.refund(ctx));
                ledger.recover(ctx);
                h.assertTrue(world.isEmptyBlock(source) && grid.getBlockEntity(at) == box, "repeated a settled refund");
                LogUtils.getLogger().info("FLEX_REFUND_COAT preview=readonly reserved=blocked owner=checked occupied=preserved "
                        + "veto=rolledBack returned=1 chest=3 replay=0");
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void refundInterruptions(GameTestHelper h) {
        new Test(h,82) {
            @Override boolean sample() {
                var ctx = access(player);
                point();
                for (String phase : new String[]{"REFUNDING","REFUNDED","foreign"}) {
                    ledger = new GrowthLedger(this::checkpoint);
                    world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                    interrupt("HELD",() -> ledger.absorb(ctx,source));
                    grid.setBlockAndUpdate(target,Blocks.OBSIDIAN.defaultBlockState());
                    if (phase.equals("foreign")) {
                        var veto = new PlaceVeto(player,source,true);
                        NeoForge.EVENT_BUS.register(veto);
                        try { deny(() -> ledger.refund(ctx)); }
                        finally { NeoForge.EVENT_BUS.unregister(veto); }
                        restart();
                        deny(() -> ledger.recover(ctx));
                        deny(() -> ledger.refund(ctx));
                        h.assertTrue(veto.calls == 1 && world.getBlockState(source).is(Blocks.OBSIDIAN)
                                && last.getString("Stage").equals("REFUNDING"), "overwrote a foreign event edit");
                    } else {
                        interrupt(phase,() -> ledger.refund(ctx));
                        deny(() -> ledger.refund(ctx));
                        if (phase.equals("REFUNDING")) {
                            deny(() -> ledger.recover(ctx));
                            h.assertTrue(world.isEmptyBlock(source), "replayed an ambiguous refund");
                            // The same intent can survive a completed chunk write with no final receipt.
                            world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                            restart();
                        }
                        ledger.recover(ctx);
                        h.assertTrue(world.getBlockState(source).is(Blocks.STONE) && last.getString("Stage").equals("REFUNDED"),
                                "lost refund receipt");
                        world.removeBlock(source,false);
                        restart();
                        ledger.recover(ctx);
                        deny(() -> ledger.refund(ctx));
                        h.assertTrue(world.isEmptyBlock(source),"recreated a mined refund");
                    }
                    h.assertTrue(grid.getBlockState(target).is(Blocks.OBSIDIAN), "changed the occupied tail");
                    grid.removeBlock(target,false);
                    world.removeBlock(source,false);
                    LogUtils.getLogger().info("FLEX_REFUND_RECOVER interrupted={} replay=0 target=preserved",phase);
                }
                return true;
            }
        }.run(470);
    }
}
