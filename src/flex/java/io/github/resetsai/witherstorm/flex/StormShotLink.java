package io.github.resetsai.witherstorm.flex;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** Visual replication only. No chunk tickets, synthetic projectiles or client messages. */
final class StormShotLink {
    private StormShotLink() {}

    static void publish(ServerLevel world, StormShot shot, Iterable<ServerPlayer> watching) {
        var phase=switch (shot.state()) {
            case FLYING -> StormShotPacket.Phase.FLYING;
            case HIT -> StormShotPacket.Phase.HIT;
            case CANCELLED,EXPIRED -> StormShotPacket.Phase.END;
        };
        send(world,new StormShotPacket(shot.id(),world.getGameTime(),shot.age(),shot.lead(),phase,
                shot.launch(),shot.position(),shot.velocity(),(float)shot.radius(),shot.impact()),watching);
    }

    static void clear(ServerLevel world, Iterable<ServerPlayer> watching) {
        send(world,StormShotPacket.clear(world.getGameTime()),watching);
    }

    private static void send(ServerLevel world,StormShotPacket sample,Iterable<ServerPlayer> watching) {
        if (world.dimension()!=Level.OVERWORLD) return;
        for (var player:watching) if (player.serverLevel()==world && !player.isRemoved() && !player.hasDisconnected())
            PacketDistributor.sendToPlayer(player,sample);
    }
}
