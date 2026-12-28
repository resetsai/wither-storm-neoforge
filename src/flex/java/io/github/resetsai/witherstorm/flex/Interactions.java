package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

/** One transient input stream per actual connection. All effects are recomputed on the server thread. */
final class Interactions {
    private static final class Session {
        long sequence, lastPacket = -100, lastUse = -100, lastHit = -100;
        BlockPos cell;
        ItemStack tool = ItemStack.EMPTY;
        BlockState state;
        float progress;

        void reset() {
            cell = null;
            state = null;
            tool = ItemStack.EMPTY;
            progress = 0;
        }
    }

    private final Map<ServerPlayer, Session> sessions = new IdentityHashMap<>();

    static void receive(ServerPlayer player, ActionPacket packet) {
        var world = player.getServer().overworld();
        if (player.serverLevel() != world) return;
        var rig = FlexRig.find(world);
        if (rig == null || !rig.active()) return;
        var grid = world.getServer().getLevel(Workshop.KEY);
        var context = new VolumeAccess(rig,world,grid,player);
        rig.actions.handle(context,packet);
    }

    boolean handle(VolumeAccess context, ActionPacket packet) {
        var player = context.player();
        var rig = context.rig();
        if (!context.live() || !rig.id().equals(packet.id()) || !rig.contains(packet.local())) return false;
        var stream = sessions.computeIfAbsent(player,k -> new Session());
        if (packet.sequence() <= stream.sequence) return false;
        stream.sequence = packet.sequence();
        if (packet.action() == ActionPacket.Kind.RELEASE) {
            stream.reset();
            return false;
        }
        long tick = context.world().getGameTime();
        if (stream.lastPacket == tick || player.containerMenu != player.inventoryMenu || player.isUsingItem()) return false;
        stream.lastPacket = tick;
        // Between two server ticks, another player may have placed an occluding cell.
        // Wait for the next authoritative snapshot before accepting any more edits on a changed grid.
        if (!rig.projected().cells.current(context.grid(),rig.origin())) {
            stream.reset();
            return false;
        }
        var hit = Aim.pick(player,rig.projected());
        if (!packet.matches(rig.id(),rig.version(),rig.revision(),hit) || !context.permits(packet.local(),VolumeActionEvent.Operation.USE)) {
            stream.reset();
            return false;
        }
        var state = context.grid().getBlockState(context.address(hit.pos()));
        if (state.isAir() || rig.projected().cells.getBlockState(hit.pos()) != state) {
            stream.reset();
            return false;
        }
        if (packet.action() == ActionPacket.Kind.USE) {
            stream.reset();
            if (tick-stream.lastUse < 3) return false;
            stream.lastUse = tick;
            return use(context,hit,packet.hand(),state);
        }
        if (packet.hand() != InteractionHand.MAIN_HAND) return false;
        var tool = player.getMainHandItem();
        // A slow frame can batch several intents. Missing ticks never earn progress.
        if (!hit.pos().equals(stream.cell) || stream.state != state || tick-stream.lastHit > 8
                || !ItemStack.isSameItemSameComponents(tool,stream.tool)) {
            stream.reset();
            stream.state = state;
            stream.cell = hit.pos();
            stream.tool = tool.copy();
        }
        stream.lastHit = tick;
        float step = state.getDestroyProgress(player,context.grid(),context.address(hit.pos()));
        if (!player.isCreative() && !(step > 0)) return false;
        stream.progress += step;
        if (!player.isCreative() && stream.progress < 1) return false;
        stream.reset();
        return BlockEdits.destroy(context,hit,state);
    }

    private boolean use(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand, BlockState state) {
        var player = ctx.player();
        var held = player.getItemInHand(hand);
        if (!held.isEmpty() && player.getCooldowns().isOnCooldown(held.getItem())) return false;
        if (!player.isSecondaryUseActive() || held.isEmpty()) {
            if (held.isEmpty() && state.getBlock() instanceof DoorBlock)
                return PairedAccess.door(ctx,hit,state);
            if (state.is(Blocks.CHEST) || state.is(Blocks.HOPPER))
                return FlexMenus.open(ctx,hit,state);
            if (state.is(Blocks.LEVER) || state.is(Blocks.REPEATER) || state.is(Blocks.COMPARATOR)) {
                boolean result = state.useWithoutItem(ctx.grid(),player,ctx.localHit(hit)).consumesAction();
                LogUtils.getLogger().debug("FLEX_SWITCH id={} version={} at={} ok={}",
                        ctx.rig().id(),ctx.rig().version(),hit.pos().toShortString(),result);
                return result;
            }
        }
        return BlockEdits.place(ctx,hit,hand);
    }

    void expire(ServerLevel world) {
        sessions.keySet().removeIf(p -> p.isRemoved() || p.serverLevel() != world || p.hasDisconnected());
    }

    void release() {
        sessions.clear();
    }
}
