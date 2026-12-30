package io.github.resetsai.witherstorm.flex;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

/**
 * Bounded seismic and arm-wake offsets. Displacement is a function of tick and a compact pulse,
 * so idle {@link FlowPacket} bytes stay unchanged and an active pulse adds only a short trailer.
 */
final class RingWave {
    static final int LIFE=48;
    static final int LAYER_DELAY=4;
    private static final double TAU=2*Math.PI;
    private static Pulse pulse=Pulse.NONE;

    record Pulse(long start,int angle,boolean seismic,Vec3 arm,long wakeTick) {
        static final Pulse NONE=new Pulse(Long.MIN_VALUE,0,false,null,Long.MIN_VALUE);

        Pulse {
            if (arm!=null && !FlowPath.valid(arm)) arm=null;
            angle=Math.floorMod(angle,256);
        }

        Pulse(long start,int angle,boolean seismic,Vec3 arm) {
            this(start,angle,seismic,arm,arm==null?Long.MIN_VALUE:start);
        }

        boolean active() { return seismic || arm!=null; }

        void write(RegistryFriendlyByteBuf b) {
            if (!active()) return;
            b.writeByte(0xA5);
            b.writeByte((seismic?1:0)|(arm!=null?2:0));
            b.writeVarLong(Math.max(0,start));
            b.writeByte(angle);
            if (arm!=null) {
                b.writeVarLong(Math.max(0,wakeTick));
                b.writeVec3(arm);
            }
        }

        static Pulse read(RegistryFriendlyByteBuf b) {
            if (!b.isReadable()) return NONE;
            if (b.readUnsignedByte()!=0xA5) throw new IllegalArgumentException("Invalid ring pulse");
            int kind=b.readUnsignedByte();
            if (kind<1 || kind>3) throw new IllegalArgumentException("Invalid ring pulse kind");
            long start=b.readVarLong();
            int angle=b.readUnsignedByte();
            long wake=start;
            Vec3 arm=null;
            if ((kind&2)!=0) {
                wake=b.readVarLong();
                arm=b.readVec3();
            }
            if (start<0 || wake<0 || ((kind&1)==0 && arm==null)) throw new IllegalArgumentException("Invalid ring pulse body");
            return new Pulse(start,angle,(kind&1)!=0,arm,wake);
        }
    }

    static void clear() { pulse=Pulse.NONE; }

    static Pulse snapshot() { return pulse; }

    static void adopt(Pulse next) { pulse=next==null ? Pulse.NONE : next; }

    static void seismic(Vec3 center,Vec3 at,long tick) {
        if (center==null || at==null || !FlowPath.valid(center) || !FlowPath.valid(at) || tick<0) return;
        var d=at.subtract(center);
        int angle=(int)Math.round((Math.atan2(d.z,d.x)+Math.PI)/TAU*255);
        pulse=new Pulse(tick,angle,true,pulse.arm(),pulse.wakeTick());
    }

    static void body(long tick,int x,int z) {
        if (tick<0) return;
        int angle=(int)Math.round((Math.atan2(z,x)+Math.PI)/TAU*255);
        pulse=new Pulse(tick,angle,true,pulse.arm(),pulse.wakeTick());
    }

    static void sweep(Vec3 arm,long tick) {
        if (tick<0) return;
        if (arm==null || !FlowPath.valid(arm)) {
            pulse=new Pulse(pulse.start(),pulse.angle(),pulse.seismic(),null,Long.MIN_VALUE);
            return;
        }
        pulse=new Pulse(pulse.seismic()?pulse.start():tick,pulse.angle(),pulse.seismic(),arm,tick);
    }

    static Vec3 offset(FlowPath.Unit unit,Vec3 center,double scale,double tick) {
        if (unit==null || center==null || !pulse.active()) return Vec3.ZERO;
        var rest=RingDisk.position(unit,center,scale,tick);
        var shift=Vec3.ZERO;
        if (pulse.seismic()) shift=shift.add(seismic(unit,center,rest,scale,tick));
        if (pulse.arm()!=null && Math.abs(tick-pulse.wakeTick())<=2) shift=shift.add(wake(rest,pulse.arm(),scale));
        double cap=0.55;
        if (shift.lengthSqr()>cap*cap) shift=shift.normalize().scale(cap);
        return shift;
    }

    private static Vec3 seismic(FlowPath.Unit unit,Vec3 center,Vec3 rest,double scale,double tick) {
        int layer=RingDisk.layer(unit.id(),unit.look());
        double age=tick-pulse.start()-layer*LAYER_DELAY;
        if (age<0 || age>LIFE) return Vec3.ZERO;
        double u=age/LIFE;
        double env=Math.sin(Math.PI*u)*Math.exp(-1.6*u);
        var flat=rest.subtract(center);
        double bearing=Math.atan2(flat.z,flat.x);
        double hit=pulse.angle()/255.0*TAU-Math.PI;
        double facing=0.35+0.65*Math.max(0,Math.cos(bearing-hit));
        double damp=1-0.12*layer;
        double amp=RingTune.waveAmp()*env*facing*damp;
        double radial=flat.horizontalDistance()<1e-4 ? 0 : amp*0.28;
        var outward=flat.horizontalDistance()<1e-4 ? Vec3.ZERO
                : new Vec3(flat.x,0,flat.z).normalize().scale(radial);
        return outward.add(0,amp,0);
    }

    private static Vec3 wake(Vec3 rest,Vec3 arm,double scale) {
        double reach=Math.max(3.5,scale*0.08);
        double dist=rest.distanceTo(arm);
        if (dist>=reach) return Vec3.ZERO;
        double t=1-dist/reach;
        double smooth=t*t*(3-2*t);
        var away=rest.subtract(arm);
        var lift=new Vec3(0,RingTune.wakeAmp()*smooth,0);
        if (away.horizontalDistance()>1e-4)
            lift=lift.add(new Vec3(away.x,0,away.z).normalize().scale(RingTune.wakeAmp()*0.35*smooth));
        return lift;
    }

    private RingWave() {}
}
