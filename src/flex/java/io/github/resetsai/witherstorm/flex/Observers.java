package io.github.resetsai.witherstorm.flex;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** One shared diff per tick. New/reconnected clients get a baseline immediately. */
final class Observers {
    // Null in the playable build. The optional local profiler observes successful sends only.
    static java.util.function.BiConsumer<ServerPlayer,FramePacket> trace;

    private static void send(ServerPlayer target, FramePacket packet) {
        PacketDistributor.sendToPlayer(target,packet);
        if (trace != null) trace.accept(target,packet);
    }

    private final Set<ServerPlayer> watching = new HashSet<>();
    private final CartBroadcast carts = new CartBroadcast();
    private final LidBroadcast lids = new LidBroadcast();
    private CellGrid previous;
    private long revision;

    void publish(FlexRig rig, ServerLevel world) {
        FramePacket initial = null, delta = null;
        watching.removeIf(p -> p.isRemoved() || p.serverLevel() != world || p.hasDisconnected());
        for (ServerPlayer p : world.players()) {
            if (p.distanceToSqr(Vec3.atCenterOf(rig.anchor())) > 128*128) {
                if (watching.remove(p)) send(p, FramePacket.hide(rig.id(),rig.version()));
                continue;
            }
            if (watching.add(p) || rig.version() % 100 == 0 || previous == null) {
                if (initial == null) initial = FramePacket.between(rig,null,-1);
                send(p, initial);
            } else {
                if (delta == null) delta = FramePacket.between(rig,previous,revision);
                send(p, delta);
            }
        }
        previous = rig.projected().cells;
        revision = rig.revision();
        carts.publish(rig,world,watching);
        lids.publish(rig,world,watching);
    }

    void reset(FlexRig rig) {
        var hide = FramePacket.hide(rig.id(), rig.version());
        for (var player : watching)
            if (!player.isRemoved() && !player.hasDisconnected()) send(player, hide);
        watching.clear();
        carts.reset();
        lids.reset();
        previous = null;
    }
}
