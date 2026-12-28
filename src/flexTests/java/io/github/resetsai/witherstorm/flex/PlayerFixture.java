package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

final class PlayerFixture {
    static ServerPlayer make(ServerLevel world, String name) {
        return connect(world,new GameProfile(UUID.randomUUID(),name));
    }

    static ServerPlayer connect(ServerLevel world, GameProfile profile) {
        var cookie = CommonListenerCookie.createInitial(profile,false);
        var player = new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation());
        new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.setGameMode(GameType.SURVIVAL);
        return player;
    }

    static void look(ServerPlayer player, Vec3 eye, Vec3 target) {
        player.setPos(eye.subtract(0,player.getEyeHeight(),0));
        var ray = target.subtract(eye);
        player.setYRot((float)Math.toDegrees(Math.atan2(-ray.x,ray.z)));
        player.setYHeadRot(player.getYRot());
        player.setXRot((float)Math.toDegrees(-Math.atan2(ray.y,ray.horizontalDistance())));
    }

    private PlayerFixture() {}
}
