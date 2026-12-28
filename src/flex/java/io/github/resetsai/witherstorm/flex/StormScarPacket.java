package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Bounded replacement of client-only air differences. Contains no block entity data. */
@EventBusSubscriber(modid="witherstorm")
public record StormScarPacket(UUID id,long time,long revision,long[] holes) implements CustomPacketPayload {
    static final int LIMIT=2048;
    private static final Type<StormScarPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","body_scars"));
    private static final StreamCodec<RegistryFriendlyByteBuf,StormScarPacket> CODEC=StreamCodec.ofMember(
            StormScarPacket::write,StormScarPacket::read);

    public StormScarPacket {
        if (time<0 || revision<=0 || holes.length>LIMIT) throw new IllegalArgumentException("Invalid body delta");
        for (int i=1;i<holes.length;i++) if (holes[i-1]>=holes[i])
            throw new IllegalArgumentException("Unsorted body delta");
        holes=holes.clone();
    }

    @Override public long[] holes() { return holes.clone(); }
    @Override public Type<StormScarPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUUID(id);
        buf.writeVarLong(time);
        buf.writeVarLong(revision);
        buf.writeLongArray(holes);
    }

    private static StormScarPacket read(RegistryFriendlyByteBuf buf) {
        return new StormScarPacket(buf.readUUID(),buf.readVarLong(),buf.readVarLong(),buf.readLongArray(null,LIMIT));
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("flex10").playToClient(TYPE,CODEC,
                (packet,context)->StormView.receiveScars(context.player().level(),packet));
    }
}
