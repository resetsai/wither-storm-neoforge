package io.github.resetsai.witherstorm.flex;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A single accepted point of a flight, in absolute Overworld coordinates. */
@EventBusSubscriber(modid="witherstorm")
public record StormShotPacket(UUID id,long tick,int age,int lead,Phase phase,
                              Vec3 launch,Vec3 center,Vec3 velocity,float radius,Vec3 hit) implements CustomPacketPayload {
    enum Phase { FLYING,HIT,END,CLEAR }
    private static final UUID EMPTY=new UUID(0,0);
    private static final Type<StormShotPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","storm_shot"));
    static final StreamCodec<RegistryFriendlyByteBuf,StormShotPacket> CODEC=StreamCodec.ofMember(
            StormShotPacket::write,StormShotPacket::read);

    public StormShotPacket {
        Objects.requireNonNull(id);
        Objects.requireNonNull(phase);
        if (tick<0 || age<0 || age>4096 || lead<0 || lead>2 || !valid(launch) || !valid(center) || !valid(velocity)
                || velocity.lengthSqr()>256*256 || !(radius>0 && radius<=64)
                || center.distanceToSqr(launch)>16_384.*16_384 || (hit!=null)!=(phase==Phase.HIT)
                || hit!=null && (!valid(hit) || hit.distanceToSqr(center)>3*radius*radius+.25)
                || (phase==Phase.CLEAR)!=EMPTY.equals(id))
            throw new IllegalArgumentException("Invalid storm shot sample");
    }

    private static boolean valid(Vec3 v) {
        return v!=null && Math.abs(v.x)<=32_000_000 && Math.abs(v.y)<=32_000_000 && Math.abs(v.z)<=32_000_000;
    }

    static StormShotPacket clear(long tick) {
        return new StormShotPacket(EMPTY,tick,0,0,Phase.CLEAR,Vec3.ZERO,Vec3.ZERO,Vec3.ZERO,1,null);
    }

    @Override public Type<StormShotPacket> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeEnum(phase);
        buf.writeVarLong(tick);
        if (phase==Phase.CLEAR) return;
        buf.writeUUID(id);
        buf.writeVarInt(age);
        buf.writeByte(lead);
        buf.writeVec3(launch);
        buf.writeVec3(center);
        buf.writeVec3(velocity);
        buf.writeFloat(radius);
        if (phase==Phase.HIT) buf.writeVec3(hit);
    }

    private static StormShotPacket read(RegistryFriendlyByteBuf buf) {
        var phase=buf.readEnum(Phase.class);
        long time=buf.readVarLong();
        if (phase==Phase.CLEAR) return clear(time);
        return new StormShotPacket(buf.readUUID(),time,buf.readVarInt(),buf.readUnsignedByte(),phase,
                buf.readVec3(),buf.readVec3(),buf.readVec3(),buf.readFloat(),phase==Phase.HIT?buf.readVec3():null);
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("flex10").playToClient(TYPE,CODEC,
                (packet,context)->StormView.receiveShot(context.player().level(),packet));
    }
}
