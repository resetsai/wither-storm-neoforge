package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Beat;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Bindings are installed locally. Send only the performance and its accepted clock. */
record StormPacket(UUID id,long serverTime,BlockPos origin,int divisor,Mode mode,long epoch,
                   Cue prior,Cue cue) implements CustomPacketPayload {
    static final Type<StormPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","storm_stage"));
    static final StreamCodec<RegistryFriendlyByteBuf,StormPacket> CODEC=StreamCodec.ofMember(StormPacket::write,StormPacket::read);
    enum Mode { STOP, BIND, LIVE, DEMO }
    private static final Beat[] PROGRAM={Beat.SEARCH,Beat.PULL,Beat.BITE,Beat.SWEEP,Beat.HURT,Beat.GUARD,Beat.MOVE};
    private static final int CYCLE=java.util.Arrays.stream(PROGRAM).mapToInt(b->StormScore.duration(b)+22).sum();

    StormPacket {
        if (divisor<1 || divisor>128 || serverTime<0 || epoch<0)
            throw new IllegalArgumentException("Invalid volume clock or scale");
    }
    @Override public Type<StormPacket> type() { return TYPE; }

    private static void writeCue(RegistryFriendlyByteBuf b,Cue c) {
        b.writeEnum(c.beat()); b.writeDouble(c.start()); b.writeByte(c.lead());
        b.writeDouble(c.yaw()); b.writeDouble(c.pitch()); b.writeByte(c.affected()); b.writeLong(c.seed());
    }
    private static Cue readCue(RegistryFriendlyByteBuf b) {
        return new Cue(b.readEnum(Beat.class),b.readDouble(),b.readUnsignedByte(),b.readDouble(),
                b.readDouble(),b.readByte(),b.readLong());
    }
    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id); b.writeVarLong(serverTime); b.writeBlockPos(origin); b.writeVarInt(divisor);
        b.writeEnum(mode); b.writeVarLong(epoch); writeCue(b,prior); writeCue(b,cue);
    }
    private static StormPacket read(RegistryFriendlyByteBuf b) {
        return new StormPacket(b.readUUID(),b.readVarLong(),b.readBlockPos(),b.readVarInt(),b.readEnum(Mode.class),
                b.readVarLong(),readCue(b),readCue(b));
    }

    Cue current(double tick) {
        if (mode!=Mode.DEMO) return cue;
        long elapsed=Math.max(0,(long)Math.floor(tick)-epoch);
        long loop=elapsed/CYCLE;
        long start=epoch+CYCLE*loop;
        int direction=(loop&1)==0?1:-1;
        for (var b:PROGRAM) {
            int span=StormScore.duration(b)+22;
            if (tick<start+span) {
                int lead=b==Beat.SWEEP ? (direction>0?0:2) : b==Beat.SEARCH || b==Beat.BITE ? (direction>0?2:0):1;
                return new Cue(b,start,lead,direction*(b==Beat.SEARCH?-15:8),b==Beat.SEARCH?5:-9,
                        b==Beat.HURT?(direction>0?3:2):-1,id.getLeastSignificantBits()+loop);
            }
            start+=span;
        }
        return StormScore.idle();
    }
    StormScore.Pose sample(double tick) {
        return mode==Mode.DEMO ? StormScore.sample(tick,current(tick)) : StormScore.interrupt(tick,prior,cue);
    }
}
