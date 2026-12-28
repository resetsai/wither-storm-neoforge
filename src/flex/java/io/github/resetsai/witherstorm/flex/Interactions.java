package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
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
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** One transient input stream per actual connection. All effects are recomputed on the server thread. */
final class Interactions {
    private static final class Session {
        long sequence, lastPacket = -100, lastUse = -100, lastHit = -100;
        BlockPos cell;
        VolumeAccess mining;
        ItemStack tool = ItemStack.EMPTY;
        BlockState state;
        float progress;

        void reset() {
            cell = null;
            mining = null;
            state = null;
            tool = ItemStack.EMPTY;
            progress = 0;
        }

        boolean valid(long tick) {
            if (mining == null || tick - lastHit > 8 || !mining.live()) return false;
            var player = mining.player();
            var scene = mining.rig().projected();
            if (player.containerMenu != player.inventoryMenu || player.isUsingItem() || player.isCreative()
                    || !ItemStack.isSameItemSameComponents(player.getMainHandItem(), tool)
                    || scene.cells.getBlockState(cell) != state
                    || mining.grid().getBlockState(mining.address(cell)) != state) return false;
            var hit = Aim.pick(player, scene);
            return hit != null && hit.pos().equals(cell);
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

    boolean cart(VolumeAccess ctx, CartIntent intent) {
        var player = ctx.player();
        if (!ctx.live() || player.containerMenu != player.inventoryMenu || player.isUsingItem()) return false;
        var stream = sessions.computeIfAbsent(player, k -> new Session());
        if (intent.sequence() <= stream.sequence) return false;
        stream.sequence = intent.sequence();
        long tick = ctx.world().getGameTime();
        if (stream.lastPacket == tick || tick - stream.lastUse < 3) return false;
        stream.lastPacket = stream.lastUse = tick;
        stream.reset();
        return CartActions.interact(ctx, intent);
    }

    boolean handle(VolumeAccess context, ActionPacket packet) {
        var player = context.player();
        var rig = context.rig();
        if (!rig.id().equals(packet.id()) || !rig.contains(packet.local())) return false;
        if (!context.live()) {
            var old = sessions.get(player);
            if (old != null) old.reset();
            return false;
        }
        var stream = sessions.computeIfAbsent(player,k -> new Session());
        if (packet.sequence() <= stream.sequence) return false;
        stream.sequence = packet.sequence();
        if (packet.action() == ActionPacket.Kind.RELEASE) {
            stream.reset();
            return false;
        }
        long tick = context.world().getGameTime();
        if (stream.lastPacket == tick) return false;
        if (player.containerMenu != player.inventoryMenu || player.isUsingItem()) {
            stream.reset();
            return false;
        }
        stream.lastPacket = tick;
        // Between two server ticks, another player may have placed an occluding cell.
        // Wait for the next authoritative snapshot before accepting any more edits on a changed grid.
        if (!rig.projected().cells.current(context.grid(),rig.origin())) {
            stream.reset();
            return false;
        }
        var hit = Aim.pick(player,rig.projected());
        if (!packet.matches(rig.id(),rig.version(),rig.revision(),hit) || CartActions.blocks(context)
                || !context.permits(packet.local(),VolumeActionEvent.Operation.USE)) {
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
        if (packet.hand() != InteractionHand.MAIN_HAND) {
            stream.reset();
            return false;
        }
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
        if (!player.isCreative() && !(step > 0)) {
            stream.reset();
            return false;
        }
        stream.progress += step;
        if (!player.isCreative() && stream.progress < 1) {
            // Final harvest still runs the usual cancellable break checks in BlockEdits.
            if (!context.permits(hit.pos(), VolumeActionEvent.Operation.BREAK)
                    || !tool.isEmpty() && !tool.getItem().canAttackBlock(state,context.grid(),context.address(hit.pos()),player))
                stream.reset();
            else stream.mining = context;
            return false;
        }
        stream.reset();
        return BlockEdits.destroy(context,hit,state);
    }

    private boolean use(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand, BlockState state) {
        var player = ctx.player();
        var held = player.getItemInHand(hand);
        if (!held.isEmpty() && player.getCooldowns().isOnCooldown(held.getItem())) return false;
        if (CartActions.supported(held) && RailPlacement.supported(state.getBlock())) return CartActions.place(ctx, hit, hand);
        if (!player.isSecondaryUseActive() || held.isEmpty()) {
            if (held.isEmpty() && state.getBlock() instanceof DoorBlock)
                return PairedAccess.door(ctx,hit,state);
            if (state.is(Blocks.CHEST) || state.is(Blocks.HOPPER) || state.is(Blocks.FURNACE))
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

    record Feedback(BlockPos anchor, MiningPacket packet) {}

    Feedback progress(ServerLevel world) {
        FlexRig rig = null;
        HashMap<BlockPos, Integer> stages = null;
        for (var stream : sessions.values()) {
            if (stream.mining == null) continue;
            if (stream.mining.world() != world || !stream.valid(world.getGameTime())) {
                stream.reset();
                continue;
            }
            rig = stream.mining.rig();
            if (stages == null) stages = new HashMap<>();
            stages.merge(stream.cell, Math.min(9, (int) (stream.progress * 10)), Math::max);
        }
        return rig == null ? null : new Feedback(rig.anchor(),
                new MiningPacket(rig.id(), rig.version(), rig.revision(), stages));
    }

    static boolean watching(ServerPlayer p, ServerLevel world, BlockPos anchor) {
        return world == world.getServer().overworld() && p.serverLevel() == world && !p.isRemoved()
                && !p.hasDisconnected() && p.distanceToSqr(Vec3.atCenterOf(anchor)) <= 128 * 128;
    }

    void expire(ServerLevel world) {
        sessions.keySet().removeIf(p -> p.isRemoved() || p.serverLevel() != world || p.hasDisconnected());
        var feedback = progress(world);
        if (feedback == null) return;
        // FlexRig publishes the matching pose first. An empty tick needs no cancellation packet.
        for (var p : world.players())
            if (watching(p, world, feedback.anchor())) PacketDistributor.sendToPlayer(p, feedback.packet());
    }

    void release() {
        sessions.clear();
    }
}
