package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import org.joml.Vector3d;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Beat;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Bindings are installed locally. Send only the performance and its accepted clock. */
record StormPacket(UUID id,long serverTime,BlockPos origin,int divisor,Mode mode,long epoch,
        Cue prior,Cue cue,BlockPos focus,StormPaths paths,Light beam,Pressure pressure,
        List<Light> beams,List<Cue> extraCues,long switchTick) implements CustomPacketPayload {
    static final Type<StormPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","storm_stage"));
    static final StreamCodec<RegistryFriendlyByteBuf,StormPacket> CODEC=StreamCodec.ofMember(StormPacket::write,StormPacket::read);
    enum Mode { STOP, BIND, LIVE, DEMO }
    private static final Beat[] PROGRAM={Beat.SEARCH,Beat.PULL,Beat.BITE,Beat.SWEEP,Beat.HURT,Beat.GUARD,Beat.MOVE};
    private static final int CYCLE=java.util.Arrays.stream(PROGRAM).mapToInt(b->StormScore.duration(b)+22).sum();

    record Light(int head,double length,boolean contact) {
        Light {
            if (head<0 || head>2 || !(length>0 && length<=StormRay.MAX))
                throw new IllegalArgumentException("Invalid range");
        }
    }

    /** The server alone chooses the mechanical stop. Never extrapolate
     * beyond it, or send material, a claimant or a block edit to a client. */
    record Pressure(int head,double before,double after) {
        Pressure {
            if (head<0 || head>2 || !(before>=0 && before<=1 && after>=0 && after<=1))
                throw new IllegalArgumentException("Invalid pressure interval");
        }
        double gape(double alpha) {
            return alpha<=0?before:alpha>=1?after:before+(after-before)*alpha;
        }
    }

    StormPacket(UUID id,long time,BlockPos origin,int divisor,Mode mode,long epoch,Cue prior,Cue cue,
                BlockPos focus,StormPaths paths,Light beam,Pressure pressure,List<Light> beams) {
        this(id,time,origin,divisor,mode,epoch,prior,cue,focus,paths,beam,pressure,beams,List.of(),0L);
    }

    StormPacket(UUID id,long time,BlockPos origin,int divisor,Mode mode,long epoch,Cue prior,Cue cue,
                BlockPos focus,StormPaths paths,Light beam,Pressure pressure) {
        this(id,time,origin,divisor,mode,epoch,prior,cue,focus,paths,beam,pressure,
                beam==null?List.of():List.of(beam),List.of(),0L);
    }

    StormPacket(UUID id,long time,BlockPos origin,int divisor,Mode mode,long epoch,Cue prior,Cue cue,
                BlockPos focus,StormPaths paths,Light beam) {
        this(id,time,origin,divisor,mode,epoch,prior,cue,focus,paths,beam,null);
    }

    StormPacket(UUID id,long time,BlockPos origin,int divisor,Mode mode,long epoch,Cue prior,Cue cue) {
        this(id,time,origin,divisor,mode,epoch,prior,cue,null,StormPaths.EMPTY,null);
    }

    StormPacket {
        if (beams==null || beams.isEmpty()) {
            beams=beam==null?List.of():List.of(beam);
        } else {
            if (beams.size()>StormBeam.HEADS)
                throw new IllegalArgumentException("Too many active beams");
            int seen=0;
            for (var item:beams) {
                if (item==null) throw new IllegalArgumentException("Null beam entry");
                int bit=1<<item.head();
                if ((seen&bit)!=0) throw new IllegalArgumentException("Duplicate beam head");
                seen|=bit;
            }
            beams=List.copyOf(beams);
        }
        if (!beams.isEmpty()) {
            Light expected=beams.getFirst();
            for (var item:beams) {
                if (item.head()==cue.lead()) { expected=item; break; }
            }
            if (beam==null) {
                beam=expected;
            } else if (!beam.equals(expected)) {
                throw new IllegalArgumentException("Primary beam must match cue lead or first beam");
            }
        }
        if (extraCues==null || extraCues.isEmpty()) {
            extraCues=List.of();
        } else {
            if (extraCues.size()>StormBeam.HEADS-1)
                throw new IllegalArgumentException("Too many extra head cues");
            int seenExtra=1<<cue.lead();
            for (var ec:extraCues) {
                if (ec==null || ec.beat()!=Beat.PULL || ec.discharge())
                    throw new IllegalArgumentException("Invalid extra head cue");
                int bit=1<<ec.lead();
                if ((seenExtra&bit)!=0) throw new IllegalArgumentException("Duplicate extra head cue");
                seenExtra|=bit;
            }
            extraCues=List.copyOf(extraCues);
        }
        if (switchTick<0) throw new IllegalArgumentException("Invalid switch tick");
        if (pressure!=null && (mode!=Mode.LIVE || divisor!=1 || cue.beat()!=Beat.IDLE
                || prior.beat()!=Beat.IDLE || epoch>serverTime
                || focus!=null || !beams.isEmpty() || !extraCues.isEmpty() || switchTick!=0 || paths.moving()))
            throw new IllegalArgumentException("Conflicting pressure and performance");
        if (focus!=null && (mode!=Mode.LIVE || cue.beat()!=Beat.PULL))
            throw new IllegalArgumentException("Invalid focus for performance");
        if ((mode==Mode.STOP || mode==Mode.BIND) && (paths.moving() || !beams.isEmpty() || !extraCues.isEmpty() || switchTick!=0))
            throw new IllegalArgumentException("Stopped motion carries live data");
        if (divisor<1 || divisor>128 || serverTime<0 || epoch<0)
            throw new IllegalArgumentException("Invalid volume clock or scale");
    }
    @Override public Type<StormPacket> type() { return TYPE; }

    Light beam(int head) {
        if (head<0 || head>=StormBeam.HEADS) return null;
        for (var item:beams) if (item.head()==head) return item;
        return null;
    }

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
        b.writeBoolean(focus!=null);
        if (focus!=null) b.writeBlockPos(focus);
        paths.write(b);
        b.writeByte(beams.size());
        for (var item:beams) {
            b.writeByte(item.head());
            b.writeFloat((float)item.length());
            b.writeBoolean(item.contact());
        }
        b.writeBoolean(pressure!=null);
        if (pressure!=null) {
            b.writeByte(pressure.head);
            b.writeDouble(pressure.before);
            b.writeDouble(pressure.after);
        }
        b.writeByte(extraCues.size());
        for (var ec:extraCues) writeCue(b,ec);
        b.writeVarLong(switchTick);
    }
    private static StormPacket read(RegistryFriendlyByteBuf b) {
        var id=b.readUUID();
        long serverTime=b.readVarLong();
        var origin=b.readBlockPos();
        int divisor=b.readVarInt();
        var mode=b.readEnum(Mode.class);
        long epoch=b.readVarLong();
        var prior=readCue(b);
        var cue=readCue(b);
        var focus=b.readBoolean()?b.readBlockPos():null;
        var paths=StormPaths.read(b);
        int count=b.readUnsignedByte();
        if (count>StormBeam.HEADS) throw new IllegalArgumentException("Invalid beam count: "+count);
        List<Light> beams=count==0?List.of():new ArrayList<>(count);
        for (int i=0;i<count;i++)
            beams.add(new Light(b.readUnsignedByte(),b.readFloat(),b.readBoolean()));
        var pressure=b.readBoolean()?new Pressure(b.readUnsignedByte(),b.readDouble(),b.readDouble()):null;
        int extraCount=b.readUnsignedByte();
        if (extraCount>StormBeam.HEADS-1) throw new IllegalArgumentException("Invalid extra cue count: "+extraCount);
        List<Cue> extraCues=extraCount==0?List.of():new ArrayList<>(extraCount);
        for (int i=0;i<extraCount;i++) extraCues.add(readCue(b));
        long switchTick=b.readVarLong();
        return new StormPacket(id,serverTime,origin,divisor,mode,epoch,prior,cue,focus,paths,null,pressure,beams,extraCues,switchTick);
    }

    Cue current(double tick) {
        if (mode!=Mode.DEMO) return StormScore.bearing(tick,prior,cue);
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
    boolean liveUpdates() {
        return paths.moving() || !beams.isEmpty() || pressure!=null && pressure.before!=pressure.after;
    }

    static Vector3d target(BlockPos center,BlockPos origin,int divisor) {
        return new Vector3d(center.getX()+.5-origin.getX(),center.getY()+.5-origin.getY(),
                center.getZ()+.5-origin.getZ()).mul(divisor);
    }

    Cue aimed(StormRig rig,double tick) {
        if (focus==null) return current(tick);
        return StormAim.track(rig,tick,cue,target(focus,origin,divisor));
    }

    StormScore.Pose sample(StormRig rig,double tick) {
        if (focus==null) return sample(tick);
        return StormScore.interruptAt(tick,switchTick,prior,aimed(rig,tick),extraCues);
    }

    /** Do not extrapolate a controlled path past the last accepted pair, even on a lost update. */
    StormFrame render(StormRig rig,long elapsed,double partial) {
        if (mode==Mode.BIND) return rig.rest();
        if (mode==Mode.STOP) throw new IllegalStateException("Stage is hidden");
        double alpha=Math.clamp(partial,0,1);
        if (liveUpdates()) {
            double u=elapsed>0?1:alpha;
            return rig.frame(sample(rig,Math.max(0,serverTime-1+u)),paths.interpolate(u));
        }
        return rig.frame(sample(rig,serverTime+Math.clamp(elapsed,0L,40L)+alpha));
    }

    StormScore.Pose sample(double tick) {
        if (pressure!=null)
            return StormScore.closure(tick,pressure.head,pressure.gape(tick-serverTime+1));
        return mode==Mode.DEMO ? StormScore.sample(tick,current(tick))
                : StormScore.interruptAt(tick,switchTick,prior,current(tick),extraCues);
    }
}
