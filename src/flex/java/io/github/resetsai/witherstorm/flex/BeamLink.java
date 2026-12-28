package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Optional visual track, sent immediately after the matching accepted BODY material/pose packet. */
final class BeamLink {
    enum Kind { OFF, WARMUP, FIRING, DECAY }
    record Packet(UUID id,long version,long pulse,Kind kind,int age,float intensity,double length)
            implements CustomPacketPayload {
        static final Type<Packet> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","flex_beam"));
        static final StreamCodec<RegistryFriendlyByteBuf,Packet> CODEC=StreamCodec.ofMember(Packet::write,Packet::read);

        Packet {
            if (version<0 || age<0 || age>255 || !(intensity>=0 && intensity<=1)
                    || !(length>=0 && length<=BodySight.RANGE)
                    || (kind==Kind.OFF ? intensity!=0 || length!=0 || age!=0 : intensity==0 || length<.02))
                throw new DecoderException("Invalid beam track");
        }

        @Override public Type<Packet> type() { return TYPE; }
        private void write(RegistryFriendlyByteBuf b) {
            b.writeUUID(id);
            b.writeVarLong(version);
            b.writeLong(pulse);
            b.writeByte(kind.ordinal());
            b.writeByte(age);
            b.writeFloat(intensity);
            b.writeDouble(length);
        }
        private static Packet read(RegistryFriendlyByteBuf b) {
            var id=b.readUUID();
            long v=b.readVarLong(),p=b.readLong();
            int k=b.readUnsignedByte();
            if (k>=Kind.values().length) throw new DecoderException("Unknown beam track");
            return new Packet(id,v,p,Kind.values()[k],b.readUnsignedByte(),b.readFloat(),b.readDouble());
        }
    }

    static final Screen SCREEN=new Screen();
    private Packet last;

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Packet.TYPE,Packet.CODEC,
                (packet,ctx)->SCREEN.accept(Replica.get(ctx.player().level()),packet));
    }

    void publish(UUID id,long version,Set<ServerPlayer> watching,BodySight.Ray ray,HeadMotion.Pose result) {
        var next=capture(id,version,ray,result);
        if (next!=null) for (var player:watching) PacketDistributor.sendToPlayer(player,next);
    }

    // Observers sends a matching frame hide on removal. For an explicit stop publish a null result.
    void reset() { last=null; }

    Packet capture(UUID id,long version,BodySight.Ray ray,HeadMotion.Pose result) {
        if (last!=null && !last.id.equals(id)) reset();
        if (last!=null && version<last.version) return null;
        Kind kind=Kind.OFF;
        double strength=0, length=ray==null ? 0 : Math.min(BodySight.RANGE,ray.mouth().distanceTo(ray.end()));
        boolean chain=last!=null && last.kind!=Kind.OFF && last.version+1==version;
        if (result!=null && length>=.02) {
            switch (result.phase()) {
                case CHARGE, AIM -> { kind=Kind.WARMUP; strength=result.glow(); }
                case FIRE -> {
                    if (ray.eligible()) { kind=Kind.FIRING; strength=result.power(); }
                }
                case FOLLOW, HIT -> {
                    if (chain && (last.kind==Kind.FIRING || last.kind==Kind.DECAY && last.age<3)) {
                        kind=Kind.DECAY;
                        strength=last.intensity*.57;
                        length=Math.min(last.length,length);
                    }
                }
                default -> { }
            }
        }
        if (!(strength>0)) {
            if (last==null || last.kind==Kind.OFF) return null;
            return last=new Packet(id,version,last.pulse,Kind.OFF,0,0,0);
        }
        if (last!=null && version==last.version) return last.kind==Kind.OFF ? null : last;
        boolean continuation=chain && (kind==last.kind || last.kind==Kind.WARMUP && kind==Kind.FIRING
                || last.kind==Kind.FIRING && kind==Kind.DECAY);
        int age=continuation && last.kind==kind ? Math.min(last.age+1,255) : 0;
        long seed=continuation ? last.pulse : id.getLeastSignificantBits()^version;
        return last=new Packet(id,version,seed,kind,age,(float)Math.min(1,strength),length);
    }

    record Sample(Vec3 start,Vec3 end,double intensity,Kind kind,long seed,double phaseTicks) {}

    /** A packet belongs to one exact replica object. No extrapolation across a hide or a new baseline. */
    static final class Screen {
        private Replica frame;
        private Packet current,prior;
        private int silence;

        void clear() { frame=null; current=prior=null; silence=0; }

        void tick(Replica view) {
            if (frame!=null && (frame!=view || ++silence>=4)) clear();
        }

        void accept(Replica view,Packet p) {
            if (view==null) { clear(); return; }
            if (!view.id.equals(p.id) || view.version!=p.version) return;
            if (frame==view && p.kind!=Kind.OFF) return;
            if (!BodySight.present(view.grid)) { clear(); return; }
            prior=frame!=null && frame.grid==view.previous && current.pulse==p.pulse
                    && current.kind==p.kind && current.version+1==p.version ? current : p;
            frame=view;
            current=p;
            silence=0;
        }

        Sample sample(Replica view,double partial) {
            if (view==null || frame!=view || current.kind==Kind.OFF) return null;
            double t=Math.clamp(partial,0,1);
            // The same material vertex interpolation as FlexRenderer, even on a delayed client.
            var map=view.renderMap(t);
            var from=BodySight.mouth(map);
            var dir=BodySight.axis(map);
            double distance=Math.min(current.length,prior.length+(current.length-prior.length)*t);
            double glow=prior.intensity+(current.intensity-prior.intensity)*t;
            return new Sample(from,from.add(dir.scale(distance)),glow,current.kind,current.pulse,current.age+t);
        }
    }
}
