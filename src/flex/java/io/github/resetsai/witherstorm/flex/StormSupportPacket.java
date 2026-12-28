package io.github.resetsai.witherstorm.flex;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Complete skin pose plus an immutable material version. Revision zero revokes the sample. */
@EventBusSubscriber(modid="witherstorm")
public record StormSupportPacket(StormPacket stage,long revision,long[] air) implements CustomPacketPayload {
    private static final Type<StormSupportPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","body_support"));
    private static final StreamCodec<RegistryFriendlyByteBuf,StormSupportPacket> CODEC=StreamCodec.ofMember(
            StormSupportPacket::write,StormSupportPacket::read);

    public StormSupportPacket {
        if (revision<0 || air!=null && (revision==0 || air.length>StormScarPacket.LIMIT))
            throw new IllegalArgumentException("Invalid body support material");
        if (air!=null) air=air.clone();
    }

    @Override public long[] air() { return air==null?null:air.clone(); }
    @Override public Type<StormSupportPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf buf) {
        StormPacket.CODEC.encode(buf,stage);
        buf.writeVarLong(revision);
        buf.writeBoolean(air!=null);
        if (air!=null) buf.writeLongArray(air);
    }

    private static StormSupportPacket read(RegistryFriendlyByteBuf buf) {
        return new StormSupportPacket(StormPacket.CODEC.decode(buf),buf.readVarLong(),
                buf.readBoolean()?buf.readLongArray(null,StormScarPacket.LIMIT):null);
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("flex10").playToClient(TYPE,CODEC,
                (packet,context)->StormView.receiveSupport(context.player().level(),packet));
    }
}
