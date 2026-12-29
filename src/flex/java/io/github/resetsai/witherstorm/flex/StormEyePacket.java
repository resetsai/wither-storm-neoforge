package io.github.resetsai.witherstorm.flex;

import java.util.BitSet;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Full replacement of a single 44 by 44 face mask. The latches are authoritative. */
@EventBusSubscriber(modid="witherstorm")
public record StormEyePacket(UUID id,long epoch,long tick,long revision,int head,int latches,long[] pixels)
        implements CustomPacketPayload {
    private static final Type<StormEyePacket> TYPE=new Type<>(
            ResourceLocation.fromNamespaceAndPath("witherstorm","eye_v2"));
    private static final StreamCodec<RegistryFriendlyByteBuf,StormEyePacket> CODEC=
            StreamCodec.ofMember(StormEyePacket::write,StormEyePacket::read);

    public StormEyePacket {
        pixels=pixels.clone();
        if (id==null || head<0 || head>2 || epoch<0 || tick<0 || revision<0 || (latches&~31)!=0
                || pixels.length>StormEyeMask.MAX_WORDS || !StormEyeMask.valid(head,BitSet.valueOf(pixels))
                || pixels.length>0 && pixels[pixels.length-1]==0 || latches!=0 && pixels.length==0)
            throw new IllegalArgumentException("Invalid aperture update");
    }

    @Override public long[] pixels() { return pixels.clone(); }
    @Override public Type<StormEyePacket> type() { return TYPE; }

    void write(RegistryFriendlyByteBuf buf) {
        buf.writeUUID(id);
        buf.writeVarLong(epoch);
        buf.writeVarLong(tick);
        buf.writeVarLong(revision);
        buf.writeByte(head);
        buf.writeByte(latches);
        buf.writeLongArray(pixels);
    }

    static StormEyePacket read(RegistryFriendlyByteBuf buf) {
        return new StormEyePacket(buf.readUUID(),buf.readVarLong(),buf.readVarLong(),buf.readVarLong(),
                buf.readUnsignedByte(),buf.readUnsignedByte(),buf.readLongArray(null,StormEyeMask.MAX_WORDS));
    }

    boolean supersedes(StormEyePacket earlier) {
        return earlier==null || !id.equals(earlier.id) || tick>=earlier.tick &&
                (epoch>earlier.epoch || epoch==earlier.epoch && revision>earlier.revision);
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("eye2").playToClient(TYPE,CODEC,(packet,context)->{
            var level=context.player().level();
            if (level.isClientSide && level.dimension()==Level.OVERWORLD) StormLightView.accept(packet);
        });
    }
}
