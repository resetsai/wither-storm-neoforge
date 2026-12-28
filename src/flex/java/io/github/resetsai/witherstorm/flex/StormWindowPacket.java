package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** One authenticated server-to-client stream. No client-supplied identity or edit. */
@EventBusSubscriber(modid="witherstorm")
public record StormWindowPacket(UUID id,long time,int site,byte[] data) implements CustomPacketPayload {
    private static final Type<StormWindowPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","body_window"));
    private static final StreamCodec<RegistryFriendlyByteBuf,StormWindowPacket> CODEC=StreamCodec.ofMember(
            StormWindowPacket::write,StormWindowPacket::read);

    public StormWindowPacket {
        if (time<0 || site< -1 || site>=StormWindows.values().length || site==-1 && data.length!=0
                || data.length>StormEditsSnapshot.MAX_BYTES) throw new IllegalArgumentException("Invalid body window");
    }

    @Override public Type<StormWindowPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(time);
        b.writeByte(site);
        b.writeByteArray(data);
    }

    private static StormWindowPacket read(RegistryFriendlyByteBuf b) {
        return new StormWindowPacket(b.readUUID(),b.readVarLong(),b.readByte(),b.readByteArray(StormEditsSnapshot.MAX_BYTES));
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("flex10").playToClient(TYPE,CODEC,
                (packet,context)->StormWindowView.receive(context.player().level(),packet));
    }
}
