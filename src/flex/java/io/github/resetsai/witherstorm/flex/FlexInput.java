package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.ClipContext;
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
    private static UUID owner;
    private static boolean waitForRelease;

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        sequence = 0;
        lastMine = -1;
        mining = null;
        material = null;
        owner = null;
        waitForRelease = false;
        MiningPacket.clear();
        CarryOverlay.clear();
    }

    @SubscribeEvent
    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack() && !event.isUseItem()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.player.isSpectator()) return;
        if (event.isAttack() && waitForRelease) {
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        var view = Replica.get(mc.level);
        if (event.isUseItem() && CarryOverlay.use(mc,view,++sequence)) {
            event.setCanceled(true);
            event.setSwingHand(false);
            if (mining!=null) cancel(mc,view);
            return;
        }
        if (view != null) {
            var vehicle = CartAim.client(mc.player, view, mc.getTimer().getGameTimeDeltaPartialTick(false));
            if (vehicle != null) {
                event.setCanceled(true);
                event.setSwingHand(false);
                if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
                if (mining != null) cancel(mc, view);
                PacketDistributor.sendToServer(new CartIntent(view.id, view.version, view.revision, ++sequence,
                        vehicle.car().id(), event.isAttack()));
                if (event.isAttack()) waitForRelease = true;
                mc.player.swing(InteractionHand.MAIN_HAND);
                return;
            }
        }
        if (event.isAttack() && tryRingMeleeKnockdown(mc,view)) {
            event.setCanceled(true);
            event.setSwingHand(false);
            if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
            if (mining != null && view != null) cancel(mc, view);
            waitForRelease = true;
            mc.player.swing(InteractionHand.MAIN_HAND);
            return;
        }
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
                owner = view.id;
            }
            mine(mc,view,hit);
        } else {
            if (mining != null) cancel(mc, view);
            var hand = mc.player.getMainHandItem().isEmpty() && (mc.player.getOffhandItem().getItem() instanceof BlockItem
                    || CartActions.supported(mc.player.getOffhandItem()))
                    ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            send(view,hit,ActionPacket.Kind.USE,hand);
            mc.player.swing(hand);
        }
    }

    private static boolean tryRingMeleeKnockdown(Minecraft mc,Replica view) {
        if (!mc.player.mayBuild() || mc.player.isUsingItem() || mc.player.isSleeping()) return false;
        var stageId = FlowReplica.stageId(mc.level);
        if (stageId == null) return false;
        double blockRange = mc.player.blockInteractionRange();
        double entityRange = mc.player.entityInteractionRange();
        double rawReach = Math.max(Double.isFinite(blockRange) ? blockRange : 0.0,
                Double.isFinite(entityRange) ? entityRange : 0.0);
        if (!(rawReach > 0.0)) return false;
        double reach = Math.min(32.0, rawReach);
        long sampleTick = FlowReplica.currentFlowTick(mc.level);
        if (sampleTick < 0L) return false;
        float samplePartial = FlowReplica.currentFlowPartial(mc.level);
        var eye = mc.player.getEyePosition();
        var dir = mc.player.getViewVector(1.0F);
        double dirLenSq = dir.lengthSqr();
        if (!FlowPath.valid(eye) || !FlowPath.valid(dir) || !(dirLenSq > 1e-9)) return false;
        var unitDir = dir.scale(1.0 / Math.sqrt(dirLenSq));
        var end = eye.add(unitDir.scale(reach));
        var ringHit = FlowReplica.pick(mc.level, eye, end);
        if (ringHit == null) return false;
        if (view != null) {
            var rigHit = Aim.pick(mc.player, view.grid);
            if (rigHit != null && rigHit.world().distanceToSqr(eye) <= ringHit.distance() * ringHit.distance()) return false;
            if (view.grid.pick(eye, ringHit.point()) != null) return false;
        }
        var support = StormSupport.current(mc.level);
        if (support != null && StormNativeAim.geometry(support, eye, ringHit.point()) != null) return false;
        var line = new net.minecraft.world.phys.AABB(eye, ringHit.point());
        if (!mc.level.hasChunksAt(BlockPos.containing(line.getMinPosition()), BlockPos.containing(line.getMaxPosition()))
                || !Aim.clear(mc.player, eye, ringHit.point(), true, ClipContext.Block.COLLIDER)) return false;
        PacketDistributor.sendToServer(new RingKnockdownPacket(stageId, ++sequence, ringHit.id(), sampleTick, samplePartial, eye, unitDir));
        return true;
    }

    /** Always show the consequence while a disguised inventory is under the crosshair. */
    @SubscribeEvent
    public static void inventoryWarning(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.options.hideGui || mc.player.isSpectator()) return;
        var view = Replica.get(mc.level);
        CarryOverlay.draw(mc,view,event.getGuiGraphics());
        if (view == null || view.grid.cells.surface() == view.grid.cells) return;
        var hit = Aim.pick(mc.player,view.grid);
        if (hit == null || !view.grid.cells.coated(hit.pos()) || !view.grid.cells.getBlockState(hit.pos()).hasBlockEntity()) return;
        var silk = mc.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getHolderOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH);
        boolean exact = net.minecraft.world.item.enchantment.EnchantmentHelper
                .getItemEnchantmentLevel(silk,mc.player.getMainHandItem()) > 0;
        var message = net.minecraft.network.chat.Component.translatable(
                exact ? "hud.witherstorm.captured.silk" : "hud.witherstorm.captured.warning");
        var graphics = event.getGuiGraphics();
        int center = graphics.guiWidth()/2, y = graphics.guiHeight()/2+19;
        int half = mc.font.width(message)/2;
        graphics.fill(center-half-5,y-3,center+half+5,y+11,0xC0161122);
        graphics.drawCenteredString(mc.font,message,center,y,exact ? 0xFFA3FBD7 : 0xFFFFB480);
    }

    @SubscribeEvent
    public static void continued(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        CarryOverlay.tick(mc);
        if (!mc.isPaused()) Replica.tick();
        var view = mc.level == null ? null : Replica.get(mc.level);
        if (!mc.isPaused()) MiningPacket.tick(view);
        if (!mc.options.keyAttack.isDown()) waitForRelease = false;
        if (mining == null) return;
        if (mc.player == null || view == null || mc.screen != null || !mc.options.keyAttack.isDown()
                || mc.player.isSpectator() || mc.player.isUsingItem()) {
            cancel(mc, view);
            return;
        }
        if (CartAim.client(mc.player, view, mc.getTimer().getGameTimeDeltaPartialTick(false)) != null) {
            cancel(mc, view);
            return;
        }
        // Vanilla sends no continue event if the world behind the projection is empty.
        var hit = Aim.pick(mc.player,view.grid);
        mine(mc,view,hit);
    }

    private static void mine(Minecraft mc, Replica view, ProjectedGrid.Hit hit) {
        if (hit == null || !view.id.equals(owner) || !hit.pos().equals(mining)
                || view.grid.cells.getBlockState(mining) != material) {
            cancel(mc, view);
            return;
        }
        if (lastMine == mc.player.tickCount) return;
        lastMine = mc.player.tickCount;
        send(view,hit,ActionPacket.Kind.MINE,InteractionHand.MAIN_HAND);
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    private static void cancel(Minecraft mc, Replica view) {
        if (view != null && view.id.equals(owner) && mc.player != null)
            PacketDistributor.sendToServer(new ActionPacket(view.id,view.version,view.revision,++sequence,
                    ActionPacket.Kind.RELEASE,InteractionHand.MAIN_HAND,mining,net.minecraft.core.Direction.UP));
        // A disappearing target must not continue an attack on terrain behind the projection.
        waitForRelease = mc.options.keyAttack.isDown();
        mining = null;
        material = null;
        owner = null;
    }

    private static void send(Replica view, ProjectedGrid.Hit hit, ActionPacket.Kind kind, InteractionHand hand) {
        PacketDistributor.sendToServer(new ActionPacket(view.id,view.version,view.revision,++sequence,kind,hand,hit.pos(),hit.face()));
    }
}
