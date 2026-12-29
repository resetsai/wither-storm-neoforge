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
    record Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel) {
        Unit(UUID id,long born,Vec3 source,Vec3 origin) { this(id,born,source,origin,null); }
        Unit(UUID id,long born,Vec3 source) { this(id,born,source,null); }
        int separation() { return peel==null?LIFT:LIFT+BREAKUP+peel.delay; }
        Unit {
            if (id==null || born<0 || !valid(source) || origin!=null && !valid(origin)
                    || peel!=null && (origin==null || source.x!=Math.floor(source.x)+.5
                    || source.y!=Math.floor(source.y)+.5 || source.z!=Math.floor(source.z)+.5))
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
        return travel(unit,radius*(1+.12*(seed(unit.id)&3)));
    }

    private static int travel(Unit unit,double ring) {
        if (unit.origin==null) return (int)Math.ceil(240+ring*3);
        double x = unit.source.x-unit.origin.x, z = unit.source.z-unit.origin.z;
        double radial = Math.abs(Math.sqrt(x*x+z*z)-ring);
        return unit.separation()+48+(int)Math.ceil(2.35*(radial+Math.abs(unit.source.y-unit.origin.y)+.5*ring));
    }

    static Sample sample(Unit unit,Vec3 center,double radius,double tick) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick))
            throw new IllegalArgumentException("Invalid flow geometry");
        return new Sample(unit.id,position(unit,center,radius,tick),1);
    }

    static Vec3 position(Unit unit,Vec3 center,double radius,double tick) {
        double age = tick-unit.born;
        if (age<=0) return unit.source;
        // Extract vertically before moving laterally past the adjacent blocks.
        if (unit.peel==null && age<=LIFT) return unit.source.add(0,2*ease(age/LIFT),0);
        long bits = seed(unit.id);
        int free=unit.separation();
        if (unit.peel!=null && age<=free) return unit.source.add(unit.peel.offset(bits,age));
        int band = (int)(bits&3);
        double lane = radius*(1+.12*band);
        int enter = travel(unit,lane);
        double t = Math.min(1,(age-free)/(enter-free));
        double bearing = unit.origin==null ? Math.PI*noise(bits,2)
                : StrictMath.atan2(unit.source.z-unit.origin.z,unit.source.x-unit.origin.x);
        double omega = (.345-.024*band+.035*noise(bits,12))/lane;
        // Smooth endpoint tangent at the handoff. The lobes vary density without allocating copies.
        double phase = bearing+.22+.19*noise(bits,2)+omega*(age-enter)*t*t;
        double lobe = phase*3+band*1.61;
        double angle = phase+.206*StrictMath.sin(lobe);
        double c = StrictMath.cos(angle), s = StrictMath.sin(angle);
        double r = lane+(1.15+.52*StrictMath.sin(lobe))*noise(bits,22)
                +1.23*StrictMath.sin(2*angle+band*.73)+.62*StrictMath.cos(4*angle);
        // Wide radial bands separated vertically at close range. Raise/lower the front (-Z)
        // lanes out of the body's vertical range instead of hiding material as the camera moves.
        double front = ease(Math.max(0,Math.min(1,(-s-.63)/.29)));
        double height = 6+2.35*band+1.6*noise(bits,32)+1.55*StrictMath.sin(2*angle+band*1.1);
        height += front*(17+1.65*band+noise(bits,32)-height);
        if ((bits&(1L<<42))!=0) height = -height;
        var ring = center.add(c*r,height*thickness(radius),s*r);
        if (age>=enter) return ring;
        // One local rising curl during entry, zero offset and zero derivative at both ends.
        double envelope = 16*t*t*(1-t)*(1-t);
        double spin = TAU*(.86*t+.5*noise(bits,43));
        double wind = envelope*(2.45+.7*noise(bits,53));
        var departure=unit.peel==null?unit.source.add(0,2,0):unit.source.add(unit.peel.offset(bits,free));
        return departure.lerp(ring,ease(t))
                .add(wind*StrictMath.cos(spin),1.2*envelope,wind*StrictMath.sin(spin));
    }

    static Hit pick(Iterable<Unit> units,Vec3 center,double radius,double tick,Vec3 from,Vec3 to) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick) || !valid(from) || !valid(to)) return null;
        Hit best = null;
        for (var unit : units) if (unit.born<=tick)
            best = nearer(best,unit.id,position(unit,center,radius,tick),from,to);
        return best;
    }

    static Hit nearer(Hit best,UUID id,Vec3 point,Vec3 from,Vec3 to) {
        if (point.x<Math.min(from.x,to.x)-.5 || point.x>Math.max(from.x,to.x)+.5
                || point.y<Math.min(from.y,to.y)-.5 || point.y>Math.max(from.y,to.y)+.5
                || point.z<Math.min(from.z,to.z)-.5 || point.z>Math.max(from.z,to.z)+.5) return best;
        var box = AABB.ofSize(point,1,1,1);
        var hit = box.contains(from) ? from : box.clip(from,to).orElse(null);
        if (hit==null) return best;
        double distance = from.distanceTo(hit);
        if (best!=null && (distance>best.distance || distance==best.distance && id.compareTo(best.id)>=0)) return best;
        return new Hit(id,hit,distance,point,1);
    }

    private FlowPath() {}
}
