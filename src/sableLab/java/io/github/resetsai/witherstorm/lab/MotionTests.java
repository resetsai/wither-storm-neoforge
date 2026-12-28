package io.github.resetsai.witherstorm.lab;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;
import java.util.ArrayList;
import java.util.UUID;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class MotionTests {
    private static ServerPlayer player(ServerLevel level) {
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "StormLab"), false);
        var p = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        p.setGameMode(GameType.SURVIVAL);
        return p;
    }

    private static BlockHitResult pick(GameTestHelper h, ServerSubLevel body, ServerPlayer p, BlockPos target) {
        var world = body.logicalPose().transformPosition(Vec3.atCenterOf(target));
        var end = p.getEyePosition().add(world.subtract(p.getEyePosition()).normalize().scale(p.blockInteractionRange()));
        var hit = h.getLevel().clip(new ClipContext(p.getEyePosition(), end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target),
                "Ray expected " + target + ", found " + hit.getType() + " at " + hit.getBlockPos());
        return hit;
    }

    private static void use(ServerPlayer p, BlockHitResult hit, int sequence) {
        p.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, sequence));
    }

    static ServerSubLevel assemble(ServerLevel level, BlockPos anchor, ArrayList<BlockPos> blocks) {
        var body = SubLevelAssemblyHelper.assembleBlocks(level, anchor, blocks, BoundingBox3i.from(blocks));
        SubLevelContainer.getContainer(level).addForceLoadTicket(body, SubLevelLoadingTicketType.COMMAND_FORCED, Unit.INSTANCE);
        return body;
    }

    static void release(ServerSubLevel body) {
        var container = SubLevelContainer.getContainer(body.getLevel());
        container.removeForceLoadTicket(body, SubLevelLoadingTicketType.COMMAND_FORCED, Unit.INSTANCE);
        container.removeSubLevel(body, SubLevelRemovalReason.REMOVED);
    }

    @GameTest(template = "motion")
    public static void movingPlatform(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(6, 15, 6));
        var blocks = new ArrayList<BlockPos>();
        for (int x=-2; x<=2; x++) for (int z=-2; z<=2; z++) {
            var pos = root.offset(x,0,z);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            blocks.add(pos);
        }
        var original = root.above();
        level.setBlockAndUpdate(original, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) level.getBlockEntity(original)).setItem(0, new ItemStack(Items.DIAMOND, 3));
        blocks.add(original);
        var body = assemble(level, root, blocks);
        var center = body.getPlot().getCenterBlock();
        var chest = center.above();
        var base = center.east(2);
        var relay = chest.north(2);
        var lamp = relay.east();
        var from = body.logicalPose().transformPosition(Vec3.atCenterOf(chest));
        h.assertTrue(level.isEmptyBlock(original) && !chest.equals(original), "Assembly did not move chest");
        h.assertTrue(from.distanceTo(Vec3.atCenterOf(original)) < 0.01, "Incorrect initial pose: " + from);
        var box = (ChestBlockEntity) level.getBlockEntity(chest);
        h.assertTrue(box != null && box.getItem(0).is(Items.DIAMOND) && box.getItem(0).getCount()==3, "Chest transfer failed");
        var p = player(level);
        var handle = RigidBodyHandle.of(body);
        h.assertTrue(handle != null && handle.isValid(), "No physical body");
        handle.addLinearAndAngularVelocity(new Vector3d(2, 1, 0), new Vector3d(0, 0.4, 0));
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(relay, Blocks.REPEATER.defaultBlockState()
            .setValue(RepeaterBlock.FACING, Direction.WEST).setValue(RepeaterBlock.DELAY, 4));
        level.setBlockAndUpdate(relay.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        h.runAfterDelay(6, () -> {
            h.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Early redstone signal");
            var now = body.logicalPose().transformPosition(Vec3.atCenterOf(chest));
            h.assertTrue(from.distanceTo(now) > 0.1, "Assembly never moved: " + now);
            p.setPos(body.logicalPose().transformPosition(Vec3.atBottomCenterOf(chest.south(2))));
            h.assertTrue(p.containerMenu == p.inventoryMenu && !p.isCreative(), "Invalid initial menu or game mode");
            use(p, pick(h, body, p, chest), 1);
            h.assertTrue(p.containerMenu instanceof ChestMenu menu && menu.getContainer() == box
                && menu.getSlot(0).getItem().is(Items.DIAMOND) && menu.getSlot(0).getItem().getCount() == 3,
                "Server failed to open the moving chest");
        });
        h.runAfterDelay(10, () -> {
            h.assertTrue(level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Moving lamp didn't light");
            level.removeBlock(relay.west(), false);
            p.setPos(body.logicalPose().transformPosition(Vec3.atBottomCenterOf(chest.south(2))));
            h.assertTrue(p.containerMenu instanceof ChestMenu && p.containerMenu.stillValid(p), "Menu lost while following");
            var hit = pick(h, body, p, chest);
            p.setPos(p.position().add(20,0,0));
            h.assertTrue(!p.containerMenu.stillValid(p), "Remote access retained");
            p.closeContainer();
            use(p, hit, 2);
            h.assertTrue(p.containerMenu == p.inventoryMenu, "Remote chest reopened");
            p.setPos(body.logicalPose().transformPosition(Vec3.atBottomCenterOf(base.above().south(2))));
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
            var face = pick(h, body, p, base);
            h.assertTrue(face.getDirection() == Direction.UP && level.isEmptyBlock(base.above()), "Invalid placement target");
            use(p, face, 3);
            h.assertTrue(level.getBlockState(base.above()).is(Blocks.STONE) && p.getMainHandItem().getCount()==1,
                "Server rejected placement or item count incorrect");
        });
        h.runAfterDelay(24, () -> {
            var end = body.logicalPose().transformPosition(Vec3.atCenterOf(chest));
            h.assertTrue(from.distanceTo(end) > 1, "Motion too small");
            h.assertTrue(level.getBlockEntity(chest) == box && box.getItem(0).getCount() == 3, "Chest identity or content lost");
            h.assertTrue(level.getBlockState(base.above()).is(Blocks.STONE), "Placed block disappeared");
            h.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Moving lamp stayed on");
            LogUtils.getLogger().info("MOTION_OK chest displacement={} lamp=off/on/off, menu+reach+placement passed", from.distanceTo(end));
            release(body);
            h.succeed();
        });
    }
}
