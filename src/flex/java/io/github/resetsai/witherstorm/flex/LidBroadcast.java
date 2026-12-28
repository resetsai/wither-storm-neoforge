package io.github.resetsai.witherstorm.flex;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** One opening per live chest or pair, independent of how many viewers are using it. */
@EventBusSubscriber(modid = "witherstorm")
public final class LidBroadcast {
    private record Opening(ChestBlockEntity box, ChestBlockEntity mate, BlockState state, int step) {}
    private Map<BlockPos, Opening> previous = Map.of();

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("lid1").playToClient(LidPacket.TYPE, LidPacket.CODEC,
                (packet, ctx) -> LidPacket.receive(Replica.get(ctx.player().level()), packet));
    }

    void publish(FlexRig rig, ServerLevel world, Set<ServerPlayer> watching) {
        var packet = capture(rig, world.getServer().getLevel(Workshop.KEY), watching);
        if (packet != null) for (var player : watching) PacketDistributor.sendToPlayer(player, packet);
    }

    void reset() { previous = Map.of(); }

    LidPacket capture(FlexRig rig, ServerLevel grid, Set<ServerPlayer> watching) {
        if (watching.isEmpty() || grid == null || !rig.active()) {
            reset();
            return null;
        }
        if (previous.isEmpty() && watching.stream().noneMatch(p -> p.containerMenu instanceof ChestMenu)) return null;
        var cells = rig.projected().cells.surface();
        var next = new HashMap<BlockPos, Opening>();
        var steps = new HashMap<BlockPos, LidPacket.Step>();
        for (var cell : cells.occupied()) {
            var state = cell.state();
            if (!state.is(Blocks.CHEST)) continue;
            var type = state.getValue(ChestBlock.TYPE);
            if (type == ChestType.RIGHT) continue;
            var local = cell.pos();
            var box = live(grid, rig.origin().offset(local), state);
            if (box == null) continue;
            BlockPos other = null;
            ChestBlockEntity mate = null;
            if (type == ChestType.LEFT) {
                other = local.relative(ChestBlock.getConnectedDirection(state));
                var partner = cells.getBlockState(other);
                if (!partner.is(Blocks.CHEST) || partner.getValue(ChestBlock.TYPE) != ChestType.RIGHT
                        || partner.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING)) continue;
                mate = live(grid, rig.origin().offset(other), partner);
                if (mate == null || mate == box) continue;
            }
            var last = previous.get(local);
            int before = last != null && last.box == box && last.mate == mate && last.state == state ? last.step : 0;
            int after = viewed(watching, box, mate) ? Math.min(10, before + 1) : Math.max(0, before - 1);
            if (before == 0 && after == 0) continue;
            if (after > 0) next.put(local, new Opening(box, mate, state, after));
            var step = new LidPacket.Step(before, after);
            steps.put(local, step);
            if (other != null) steps.put(other, step);
        }
        previous = next;
        return steps.isEmpty() ? null : new LidPacket(rig.id(), rig.version(), rig.revision(), steps);
    }

    private static ChestBlockEntity live(ServerLevel grid, BlockPos at, BlockState state) {
        if (!grid.isPositionEntityTicking(at) || grid.getBlockState(at) != state
                || !(grid.getBlockEntity(at) instanceof ChestBlockEntity chest)
                || chest.isRemoved() || chest.getLevel() != grid) return null;
        return chest;
    }

    private static boolean viewed(Set<ServerPlayer> watching, ChestBlockEntity box, ChestBlockEntity mate) {
        // Vanilla's periodic nearby-player scan is in the storage dimension. Our users stand in the Overworld.
        for (var player : watching) {
            if (!(player.containerMenu instanceof ChestMenu menu) || !player.isAlive()
                    || player.isRemoved() || player.hasDisconnected()) continue;
            var contents = menu.getContainer();
            boolean same = mate == null ? contents == box
                    : contents instanceof CompoundContainer pair && pair.contains(box) && pair.contains(mate);
            if (same && menu.stillValid(player) && player.containerMenu == menu) return true;
        }
        return false;
    }
}
