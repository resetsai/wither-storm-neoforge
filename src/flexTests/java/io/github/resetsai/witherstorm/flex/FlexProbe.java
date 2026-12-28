package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** The integrated and dedicated fixtures use exactly the same server assertions. No player emulation. */
final class FlexProbe {
    private final ServerLevel world, grid;
    private final UUID id;
    private final BlockPos origin;
    private final List<Integer> edges = new ArrayList<>();
    private final boolean reopen;
    private int age, frame, slept;
    private long previousVersion = -1;
    private double minYaw, maxYaw;
    private boolean previousLight;
    private ChestBlockEntity initialChest;
    private Vec3 straight;
    private int hits, staleChecks;
    private CellGrid previous, decoded;
    private long revision = -1;
    private int bytes, deltas;

    FlexProbe(ServerLevel world, ServerLevel grid, FlexRig rig, boolean reopen) {
        this.world = world;
        this.grid = grid;
        this.id = rig.id();
        this.origin = rig.origin();
        this.reopen = reopen;
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }

    boolean advance(FlexRig rig) {
        require(++age <= 430, "timed out while waiting for ticking chunks or motion");
        require(id.equals(rig.id()) && origin.equals(rig.origin()), "grid identity changed");
        if (slept > 0) {
            require(!rig.active() && !rig.ownsResources(), "sleep retained physical handles or tickets");
            if (--slept == 0) rig.resume();
            return false;
        }
        if (!rig.active()) return false;
        int t = ++frame;
        require(rig.version() > previousVersion, "pose version did not advance");
        previousVersion = rig.version();
        BlockPos lamp = origin.offset(8, 1, 1);
        BlockPos lever = origin.offset(3, 1, 1);
        BlockPos box = origin.offset(8, 1, 4);
        require(grid.isPositionEntityTicking(lever) && grid.isPositionEntityTicking(box), "grid asleep");
        require(world.getBlockEntity(rig.anchor().offset(8, 1, 4)) == null, "duplicate chest in display world");
        var chest = (ChestBlockEntity) grid.getBlockEntity(box);
        require(chest != null, "missing chest");
        if (initialChest == null) initialChest = chest;
        if (t <= 170) require(initialChest == chest, "chest was replaced during motion");
        if (!reopen) {
            if (t == 6 || t == 27 || t == 55 || t == 76) {
                var state = grid.getBlockState(lever);
                ((LeverBlock) Blocks.LEVER).pull(state, grid, lever, null);
                LogUtils.getLogger().info("FLEX_SWITCH frame={} on={}", t, !state.getValue(LeverBlock.POWERED));
            }
            if (t == 48) rig.setTarget("bend", 24);
            if (t == 49) {
                var source = (HopperBlockEntity) grid.getBlockEntity(box.west(5));
                require(source != null && source.isEmpty(), "already supplied");
                source.setItem(0, new ItemStack(Items.DIAMOND, 3));
                source.setChanged();
            }
            if (t == 94) rig.setTarget("bend", -24);
        }
        double yaw = rig.pose().yaw();
        var projection = rig.projected();
        checkCodec(rig);
        var target = projection.map.project(new Vec3(8.5, 1.5, 4.5));
        if (t == 1) straight = target;
        var actual = projection.pick(target.add(0, 2, 0), target);
        require(actual != null && actual.pos().equals(new BlockPos(8,1,4))
                && actual.face() == Direction.UP && projection.map.project(actual.local()).distanceTo(actual.world()) < 1e-7,
                "projected chest unreachable " + actual);
        hits++;
        if (!reopen && Math.abs(yaw) > 22) {
            var old = projection.pick(straight.add(0,2,0), straight);
            require(old == null || !old.pos().equals(actual.pos()), "stale world position hit a moving chest");
            staleChecks++;
        }
        minYaw = Math.min(minYaw, yaw);
        maxYaw = Math.max(maxYaw, yaw);
        int received = chest.countItem(Items.DIAMOND);
        int total = received;
        for (int i = 1; i <= 5; i++)
            total += ((Container) grid.getBlockEntity(box.west(i))).countItem(Items.DIAMOND);
        require(total == (reopen || t >= 49 ? 3 : 0), "invalid item count " + total + " at " + t);
        boolean lit = grid.getBlockState(lamp).getValue(RedstoneLampBlock.LIT);
        boolean edge = lit != previousLight;
        if (edge) edges.add(t);
        previousLight = lit;
        if (edge || t == 1 || t == 49 || t % 20 == 0 || t == 171) {
            LogUtils.getLogger().info("FLEX_TRACE id={} dim={} origin={} chest={} frame={} pose={} yaw={} lit={} received={}/{}",
                id, grid.dimension().location(), origin.toShortString(), box.toShortString(), t, rig.version(), yaw, lit, received, total);
        }
        if (reopen) {
            require(received == 3 && !lit, "saved machine did not survive re-open");
            if (t != 25) return false;
            require(yaw < -22, "failed to restore pose");
            LogUtils.getLogger().info("FLEX_REOPEN_OK id={} version={} received={} yaw={}", id, rig.version(), received, yaw);
            return true;
        }
        if (t == 170) {
            require(edges.size() == 4 && edges.get(0) - 6 == edges.get(2) - 55
                    && edges.get(1) - 27 == edges.get(3) - 76 && edges.get(0) > 6 && edges.get(1) > 27,
                    "timing drift " + edges);
            require(received == 3 && minYaw < -22 && maxYaw > 22, "motion or transport failed");
            rig.sleep();
            require(!rig.active() && !rig.ownsResources(), "sleep leaked");
            slept = 16;
        }
        if (t != 201) return false;
        require(received == 3 && !lit && yaw < -22, "machine or pose lost on resume");
        require(hits == 201 && staleChecks > 8, "insufficient mapped samples");
        require(deltas > 0, "missing block deltas");
        LogUtils.getLogger().info("FLEX_CODEC samples={} bytes={} deltas={}", hits, bytes, deltas);
        LogUtils.getLogger().info("FLEX_PROOF_OK id={} edges={} range={}..{} received={} released=true version={} hits={} staleChecks={}",
            id, edges, minYaw, maxYaw, received, rig.version(), hits, staleChecks);
        return true;
    }

    // Integrated clients may bypass serialization. Force real encode/decode in both test modes.
    private void checkCodec(FlexRig rig) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), grid.registryAccess(), ConnectionType.NEOFORGE);
        try {
            var packet = FramePacket.between(rig, previous, revision);
            FramePacket.CODEC.encode(buffer, packet);
            bytes += buffer.readableBytes();
            var frame = FramePacket.CODEC.decode(buffer);
            require(!buffer.isReadable() && frame.id().equals(id) && frame.version() == rig.version()
                    && frame.baseRevision() == revision && frame.revision() == rig.revision(), "bad frame header");
            if (previous != null && frame.changes().length > 0) deltas++;
            decoded = frame.apply(decoded);
            previous = rig.projected().cells;
            revision = rig.revision();
            for (int i = 0; i < CellGrid.SIZE; i++) require(decoded.state(i) == previous.state(i), "stale replica");
        } finally {
            buffer.release();
        }
    }
}
