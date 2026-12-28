package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MiningFeedbackTests {
    public static final class Veto {
        ServerPlayer denied;
        int refusals;
        @SubscribeEvent public void permit(VolumeActionEvent event) {
            if (event.player == denied && event.operation == VolumeActionEvent.Operation.BREAK) {
                refusals++;
                event.setCanceled(true);
            }
        }
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void miningFeedback(GameTestHelper h) {
        new RigFixture(h, 67) {
            final ServerPlayer a = PlayerFixture.make(world, "FastMiner"), b = PlayerFixture.make(world, "SlowMiner");
            final BlockPos first = new BlockPos(4, 0, 3), second = new BlockPos(8, 0, 3), chest = new BlockPos(8, 1, 4);
            final BlockPos screen = anchor.offset(4, 1, 3);
            final Veto hook = new Veto();
            final HashSet<Integer> stages = new HashSet<>();
            int tick, broken;
            long sequence;
            float fast, slow;
            double begin;

            ActionPacket aim(ServerPlayer player, BlockPos p) {
                var scene = rig.projected();
                var point = Vec3.atLowerCornerOf(p).add(.5, p.equals(chest) ? .65 : .99, .5);
                PlayerFixture.look(player, scene.map.project(point.add(0, 1.65, -.7)), scene.map.project(point));
                player.setOnGround(true);
                var hit = Aim.pick(player, scene);
                h.assertTrue(hit != null && hit.pos().equals(p), "Missing mining target " + p + " hit=" + hit);
                return new ActionPacket(rig.id(), rig.version(), rig.revision(), ++sequence,
                        ActionPacket.Kind.MINE, InteractionHand.MAIN_HAND, p, hit.face());
            }

            void release(ServerPlayer player, BlockPos p) {
                rig.actions.handle(access(player), new ActionPacket(rig.id(), rig.version(), rig.revision(), ++sequence,
                        ActionPacket.Kind.RELEASE, InteractionHand.MAIN_HAND, p, Direction.UP));
            }

            float step(ServerPlayer player, BlockPos p) {
                var at = origin.offset(p);
                return grid.getBlockState(at).getDestroyProgress(player, grid, at);
            }

            void expect(Map<BlockPos, Integer> expected) {
                var update = rig.actions.progress(world);
                if (expected.isEmpty()) {
                    h.assertTrue(update == null, "Ghost progress at " + tick + " actual=" + update);
                    return;
                }
                h.assertTrue(update != null && update.anchor().equals(anchor) && update.packet().stages().equals(expected),
                        "Mining stages at " + tick + " expected=" + expected + " actual=" + update);
                var packet = update.packet();
                var cells = rig.projected().cells;
                h.assertTrue(packet.matches(rig.id(), rig.version(), rig.revision(), cells)
                        && !packet.matches(UUID.randomUUID(), rig.version(), rig.revision(), cells)
                        && !packet.matches(rig.id(), rig.version() + 1, rig.revision(), cells)
                        && !packet.matches(rig.id(), rig.version(), rig.revision() + 1, cells), "Frame mismatch");
                var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), grid.registryAccess(), ConnectionType.NEOFORGE);
                try {
                    MiningPacket.CODEC.encode(buf, packet);
                    h.assertTrue(MiningPacket.CODEC.decode(buf).equals(packet) && !buf.isReadable(), "Stage codec");
                    buf.clear();
                    MiningPacket.CODEC.encode(buf, new MiningPacket(rig.id(), rig.version(), rig.revision(), Map.of(first, 10)));
                    try {
                        MiningPacket.CODEC.decode(buf);
                        h.fail("Invalid stage accepted");
                    } catch (DecoderException expectedFailure) {
                        // Only the ten vanilla destroy stages are valid.
                    }
                } finally { buf.release(); }
            }

            @Override boolean sample() {
                tick++;
                if (tick == 1) {
                    NeoForge.EVENT_BUS.register(hook);
                    a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                    aim(a, first);
                    h.assertTrue(Interactions.watching(a, world, anchor) && !Interactions.watching(a, world, anchor.east(400))
                            && !Interactions.watching(a, grid, anchor), "Wrong viewer scope");
                }
                if (tick <= 5) {
                    var mine = aim(a, first);
                    h.assertTrue(!rig.actions.handle(access(a), mine) && !rig.actions.handle(access(a), mine)
                            && !rig.actions.handle(access(b), aim(b, first)), "Broken too soon");
                    fast += step(a, first);
                    slow += step(b, first);
                    expect(Map.of(first, (int) (fast * 10)));
                    if (tick == 5) {
                        h.assertTrue((int) (fast * 10) > (int) (slow * 10), "Indistinguishable tools");
                        release(a, first);
                        expect(Map.of(first, (int) (slow * 10)));
                    }
                }
                switch (tick) {
                    case 6 -> {
                        rig.actions.handle(access(a), aim(a, second));
                        expect(Map.of(first, (int) (slow * 10), second, (int) (step(a, second) * 10)));
                        a.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        expect(Map.of(first, (int) (slow * 10)));
                    }
                    case 7 -> {
                        world.setBlockAndUpdate(screen, Blocks.OBSIDIAN.defaultBlockState());
                        h.assertTrue(Aim.pick(b, rig.projected()) == null, "Occlusion control missed");
                        expect(Map.of());
                        world.removeBlock(screen, false);
                    }
                    case 8 -> {
                        rig.actions.handle(access(a), aim(a, chest));
                        expect(Map.of(chest, 0));
                    }
                    case 16 -> expect(Map.of(chest, 0));
                    case 17 -> expect(Map.of());
                    case 18 -> {
                        hook.denied = b;
                        rig.actions.handle(access(b), aim(b, first));
                        h.assertTrue(hook.refusals == 1, "Missing break check");
                        expect(Map.of());
                        hook.denied = null;
                    }
                    case 19 -> {
                        rig.actions.handle(access(a), aim(a, first));
                        rig.actions.handle(access(b), aim(b, first));
                        expect(Map.of(first, 0));
                        grid.setBlockAndUpdate(origin.offset(first), Blocks.STONE.defaultBlockState());
                        expect(Map.of());
                    }
                    case 20 -> {
                        a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                        rig.setTarget("bend", 28);
                        fast = 0;
                    }
                    case 24 -> begin = rig.pose().yaw();
                    case 50 -> {
                        expect(Map.of());
                        h.assertTrue(stages.size() == 10 && broken == 1 && a.getMainHandItem().getDamageValue() == 1
                                && grid.isEmptyBlock(origin.offset(second)) && rig.pose().yaw() - begin > 6, "Invalid final mining state");
                        rig.actions.handle(access(b), aim(b, chest));
                        expect(Map.of(chest, 0));
                        rig.sleep();
                        expect(Map.of());
                        LogUtils.getLogger().info("MINING_OK stages={} players=2 release=ok occlusion=ok timeouts=ok "
                                + "stateChange=ok permission=ok once={} pose=turn", stages.size(), broken);
                        return true;
                    }
                }
                if (tick >= 24 && tick < 50 && broken == 0) {
                    var mine = aim(a, second);
                    rig.actions.handle(access(b), aim(b, second));
                    fast += step(a, second);
                    if (rig.actions.handle(access(a), mine)) {
                        h.assertTrue(fast >= 1, "Early harvest");
                        broken++;
                        expect(Map.of());
                    } else {
                        int stage = (int) (fast * 10);
                        expect(Map.of(second, stage));
                        stages.add(stage);
                    }
                }
                return false;
            }

            @Override void cleanup() {
                NeoForge.EVENT_BUS.unregister(hook);
                if (world.getBlockState(screen).is(Blocks.OBSIDIAN)) world.removeBlock(screen, false);
                for (var item : world.getEntitiesOfClass(ItemEntity.class, new AABB(anchor).inflate(20, 120, 20)))
                    if (item.getItem().is(Items.DEEPSLATE_TILES)) item.discard();
            }
        }.run(380);
    }
}
