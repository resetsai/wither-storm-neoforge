package io.github.resetsai.witherstorm.flex;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Suppress the underlying vanilla click even when the server declines our proposal. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class FlexInput {
    private static long sequence;
    private static int lastMine = -1;
    private static BlockPos mining;
    private static BlockState material;

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        sequence = 0;
        lastMine = -1;
        mining = null;
        material = null;
    }

    @SubscribeEvent
    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack() && !event.isUseItem()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.player.isSpectator()) return;
        var view = Replica.get(mc.level);
        if (view == null) return;
        var hit = Aim.pick(mc.player,view.grid);
        if (hit == null && (mining == null || !event.isAttack())) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
        if (hit == null) return;
        if (event.isAttack()) {
            if (mining == null) {
                mining = hit.pos();
                material = view.grid.cells.getBlockState(mining);
            }
            mine(mc,view,hit);
        } else {
            var hand = mc.player.getMainHandItem().isEmpty() && mc.player.getOffhandItem().getItem() instanceof BlockItem
                    ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            send(view,hit,ActionPacket.Kind.USE,hand);
            mc.player.swing(hand);
        }
    }

    @SubscribeEvent
    public static void continued(ClientTickEvent.Post event) {
        if (!Minecraft.getInstance().isPaused()) Replica.tick();
        if (mining == null) return;
        var mc = Minecraft.getInstance();
        var view = mc.level == null ? null : Replica.get(mc.level);
        if (mc.player == null || view == null || mc.screen != null || !mc.options.keyAttack.isDown()) {
            if (view != null && mc.player != null)
                PacketDistributor.sendToServer(new ActionPacket(view.id,view.version,view.revision,++sequence,
                        ActionPacket.Kind.RELEASE,InteractionHand.MAIN_HAND,mining,net.minecraft.core.Direction.UP));
            mining = null;
            material = null;
            return;
        }
        // Vanilla sends no continue event if the world behind the projection is empty.
        var hit = Aim.pick(mc.player,view.grid);
        if (hit != null) mine(mc,view,hit);
    }

    private static void mine(Minecraft mc, Replica view, ProjectedGrid.Hit hit) {
        if (lastMine == mc.player.tickCount || !hit.pos().equals(mining) || view.grid.cells.getBlockState(mining) != material) return;
        lastMine = mc.player.tickCount;
        send(view,hit,ActionPacket.Kind.MINE,InteractionHand.MAIN_HAND);
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    private static void send(Replica view, ProjectedGrid.Hit hit, ActionPacket.Kind kind, InteractionHand hand) {
        PacketDistributor.sendToServer(new ActionPacket(view.id,view.version,view.revision,++sequence,kind,hand,hit.pos(),hit.face()));
    }
}
