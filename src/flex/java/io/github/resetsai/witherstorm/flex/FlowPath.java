package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One authorized material, one world-space cube. No camera, registry, inventory or entity state. */
final class FlowPath {
    static final double DEFAULT_RADIUS = 50;
    private static final int LIFT = 10;
    private static final int BREAKUP = 24;
    private static final double TAU = 2*Math.PI;

    /** One additional byte only for material from a surface order. Delay
     * counts the other planned debits, never grants or reserves their blocks. */
    record Peel(Direction face,int delay) {
        Peel {
            if (face==null || delay<0 || delay>24) throw new IllegalArgumentException("Invalid peel");
        }
        byte packed() { return (byte)(delay<<3|face.get3DDataValue()); }
        static Peel unpack(byte payload) {
            int value=Byte.toUnsignedInt(payload);
            if ((value&7)>=6) throw new IllegalArgumentException("Invalid peel axis");
            return new Peel(Direction.from3DDataValue(value&7),value>>>3);
        }
        Vec3 offset(long seed,double age) {
            double t=age-delay;
            if (t<=0) return Vec3.ZERO;
            // Keep all centres on one face at first. Independent normal
            // distances then open the joints without shrinking any cube.
            var axis=Vec3.atLowerCornerOf(face.getNormal());
            if (t<=LIFT) return axis.scale(2*ease(t/LIFT));
            double lag=(seed>>>7)&7;
            double split=ease(Math.clamp((t-LIFT-lag)/(BREAKUP-lag),0,1));
            double rise=face.getStepY()==0 ? 3*ease(Math.min(1,(t-LIFT)/BREAKUP)) : 0;
            return axis.scale(2+split*(1.75+1.5*noise(seed,20))).add(0,rise,0);
        }
    }

    // The launch center fixes the source bearing even if the body later passes over the old source.
    record Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel,byte look) {
        Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel) { this(id,born,source,origin,peel,(byte)0); }
        Unit(UUID id,long born,Vec3 source,Vec3 origin) { this(id,born,source,origin,null,(byte)0); }
        Unit(UUID id,long born,Vec3 source) { this(id,born,source,null); }
        Unit withLook(byte next) { return new Unit(id,born,source,origin,peel,next); }
        int separation() { return peel==null?LIFT:LIFT+BREAKUP+peel.delay; }
        Unit {
            if (id==null || born<0 || !valid(source) || origin!=null && !valid(origin)
                    || peel!=null && (origin==null || source.x!=Math.floor(source.x)+.5
                    || source.y!=Math.floor(source.y)+.5 || source.z!=Math.floor(source.z)+.5)
                    || (look&0xf0)!=0)
                throw new IllegalArgumentException("Invalid flow source");
        }
    }

    record Sample(UUID id,Vec3 center,double size) {
        AABB bounds() { return AABB.ofSize(center,size,size,size); }
    }

    record Hit(UUID id,Vec3 point,double distance,Vec3 center,double size) {
        double half() { return size*.5; }
    }

    static boolean valid(Vec3 v) {
        return v!=null && Math.abs(v.x)<=30_000_128 && Math.abs(v.y)<=32768 && Math.abs(v.z)<=30_000_128;
    }

    static boolean valid(double radius) { return radius>=12 && radius<=4096; }

    /** Widen the original lanes for a full-scale volume, never the material being carried. */
    static double thickness(double radius) { return Math.max(1,radius/128); }

    private static long seed(UUID id) {
        long x = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(),29);
        x = (x^(x>>>30))*0xbf58476d1ce4e5b9L;
        x = (x^(x>>>27))*0x94d049bb133111ebL;
        return x^(x>>>31);
    }

    private static double noise(long s,int shift) { return ((s>>>shift)&1023)/511.5-1; }
    private static double ease(double u) { return u*u*(3-2*u); }

    static int ingress(Unit unit,Vec3 center,double radius) {
        if (!valid(center) || !valid(radius)) throw new IllegalArgumentException("Invalid flow geometry");
        // Duration follows the actual disk point. The UUID bearing can sit on the far rim,
        // so the old radial lane gap underestimates the chord and the step exceeds 1.
        if (unit.origin==null) return (int)Math.ceil(240+RingDisk.extentXZ(radius)*3);
        // Launch origin fixes the chord. A later center shift must not change the entry tick.
        var dest=RingDisk.position(unit,unit.origin,radius,unit.born());
        // 5 blocks of travel budget per block of chord keeps the step under 1 while the
        // tilted disk is still precessing at full scale.
        return unit.separation()+48+(int)Math.ceil(5*unit.source.distanceTo(dest));
    }

    static Sample sample(Unit unit,Vec3 center,double radius,double tick) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick))
            throw new IllegalArgumentException("Invalid flow geometry");
        return new Sample(unit.id,position(unit,center,radius,tick),RingDisk.drawScale(unit.look()));
    }

    static Vec3 position(Unit unit,Vec3 center,double radius,double tick) {
        double age = tick-unit.born;
        if (age<=0) return unit.source;
        // Extract vertically before moving laterally past the adjacent blocks.
        if (unit.peel==null && age<=LIFT) return unit.source.add(0,2*ease(age/LIFT),0);
        long bits = seed(unit.id);
        int free=unit.separation();
        if (unit.peel!=null && age<=free) return unit.source.add(unit.peel.offset(bits,age));
        int enter = ingress(unit,center,radius);
        double t = Math.min(1,(age-free)/(enter-free));
        var ring = RingDisk.position(unit,center,radius,tick);
        if (age>=enter) return ring.add(RingWave.offset(unit,center,radius,tick));
        // One local rising curl during entry, zero offset and zero derivative at both ends.
        double envelope = 16*t*t*(1-t)*(1-t);
        double spin = TAU*(.86*t+.5*noise(bits,43));
        double wind = envelope*(2.45+.7*noise(bits,53));
        var departure=unit.peel==null?unit.source.add(0,2,0):unit.source.add(unit.peel.offset(bits,free));
        // Five-tier disk is the only orbit. Ingress still rises from the source; no bottom funnel.
        return departure.lerp(ring,ease(t))
                .add(wind*StrictMath.cos(spin),1.2*envelope,wind*StrictMath.sin(spin));
    }

    static Hit pick(Iterable<Unit> units,Vec3 center,double radius,double tick,Vec3 from,Vec3 to) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick) || !valid(from) || !valid(to)) return null;
        Hit best = null;
        for (var unit : units) if (unit.born<=tick)
            best = nearer(best,unit.id,position(unit,center,radius,tick),RingDisk.drawScale(unit.look()),from,to);
        return best;
    }

    static Hit nearer(Hit best,UUID id,Vec3 point,Vec3 from,Vec3 to) {
        return nearer(best,id,point,1,from,to);
    }

    static Hit nearer(Hit best,UUID id,Vec3 point,double size,Vec3 from,Vec3 to) {
        if (!Double.isFinite(size) || size<=0) return best;
        double half=size*.5;
        if (point.x<Math.min(from.x,to.x)-half || point.x>Math.max(from.x,to.x)+half
                || point.y<Math.min(from.y,to.y)-half || point.y>Math.max(from.y,to.y)+half
                || point.z<Math.min(from.z,to.z)-half || point.z>Math.max(from.z,to.z)+half) return best;
        var box = AABB.ofSize(point,size,size,size);
        var hit = box.contains(from) ? from : box.clip(from,to).orElse(null);
        if (hit==null) return best;
        double distance = from.distanceTo(hit);
        if (best!=null && (distance>best.distance || distance==best.distance && id.compareTo(best.id)>=0)) return best;
        return new Hit(id,hit,distance,point,size);
    }

    private FlowPath() {}
}
