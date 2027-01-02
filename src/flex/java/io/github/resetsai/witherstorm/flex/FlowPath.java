package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import java.util.UUID;
import org.joml.Vector3d;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One authorized material, one world-space cube. No camera, registry, inventory or entity state. */
final class FlowPath {
    static final double DEFAULT_RADIUS = 50;
    static final int LAYERS = 5;
    private static final int LIFT = 10;
    private static final int BREAKUP = 24;
    private static final double TAU = 2*Math.PI;

    // 2-byte lightweight visual metadata bitfield (zero block-entity/inventory/NBT payload):
    // bits 0..2: phase (0..5), bits 3..6: material palette (0..10), bits 7..10: corruption bias (0..15), bits 11..15: 0.
    static final int PHASE_ORBIT = 0;
    static final int PHASE_DEBRIS_EJECT = 1;
    static final int PHASE_REPAIR_DIRECT = 2;
    static final int PHASE_REPAIR_RECALL = 3;
    static final int PHASE_OVERCAP_SHRED = 4;
    static final int PHASE_LINED_DEFLECT = 5;
    static final int PHASE_MAX = 5;

    static final int PALETTE_STORM = 0;
    static final int PALETTE_GRASS = 1;
    static final int PALETTE_DIRT = 2;
    static final int PALETTE_STONE = 3;
    static final int PALETTE_COBBLESTONE = 4;
    static final int PALETTE_ANDESITE = 5;
    static final int PALETTE_DEEPSLATE = 6;
    static final int PALETTE_OAK_LOG = 7;
    static final int PALETTE_SAND = 8;
    static final int PALETTE_GRAVEL = 9;
    static final int PALETTE_OBSIDIAN = 10;
    static final int PALETTE_COUNT = 11;

    static final int OBSIDIAN_PURPLE_RGB = 0x24163D; // Rich obsidian-purple for terrain corruption
    static final int STORM_OBSIDIAN_TINT_RGB = 0x7050A4; // Lifts already-dark storm_block texture so L1-L2 reads obsidian-purple, not ink-black
    static final int MAGENTA_COMBAT_RGB = 0xEB3AE0;  // RGB(235, 58, 224)
    static final int OVERCAP_MATTE_RGB = 0x34303C;   // RGB(52, 48, 60)
    static final int DEFLECT_SPARK_RGB = 0xE8D8FF;   // Cool-white + magenta tint
    static final int GRASS_TOP_RGB = 0x7CBD6B;       // Natural vanilla grass top
    static final float OVERCAP_SCALE = 0.3f;

    // Immutable Art Baseline v3 (Pillar 1 & 5): 5 stepped layers, 19.6 deg tilt,
    // 3-5 tidal arcs with 25-40 deg dark windows, +/-1.5 deg precession, Keplerian omega, 2-12t lag.
    private static final double[] LAYER_RADIUS = {1.02, 1.09, 1.17, 1.25, 1.33};
    private static final double[] LAYER_STEP_Y = {6.0, 6.8, 7.6, 8.4, 9.2};
    private static final int[] LAYER_ARCS = {3, 4, 5, 4, 3};
    private static final double[] DARK_WINDOW_DEG = {40.0, 38.0, 35.0, 39.0, 40.0};
    private static final double[] PRECESSION_DEG = {-1.5, 1.1, -0.9, 1.4, -1.2};
    private static final double[] LINEAR_SPEED = {0.42, 0.375, 0.33, 0.285, 0.24};
    private static final double[] LAYER_PHASE_OFFSET = {0.0, 0.22, -0.18, 0.31, -0.24};
    private static final int[] LAG_TICKS = {2, 4, 6, 9, 12};
    private static final double[] LAYER_CORRUPTION_FLOOR = {0.82, 0.68, 0.42, 0.14, 0.05};
    private static final double TILT_SIN = StrictMath.sin(Math.toRadians(19.6));
    private static final double TILT_X = 0.65;
    private static final double TILT_Z = -0.76;
    private static final double HEAD_FRACTION = 0.36;

    static short packVisual(int phase,int palette,int corruptionBias) {
        if (phase<0 || phase>PHASE_MAX || palette<0 || palette>=PALETTE_COUNT
                || corruptionBias<0 || corruptionBias>15)
            throw new IllegalArgumentException("Invalid visual metadata");
        return (short)((phase&7)|((palette&15)<<3)|((corruptionBias&15)<<7));
    }

    static boolean validVisual(short visual) {
        int v = Short.toUnsignedInt(visual);
        if ((v>>>11)!=0) return false;
        int phase = v&7;
        int palette = (v>>>3)&15;
        return phase<=PHASE_MAX && palette<PALETTE_COUNT;
    }

    static int visualPhase(short visual) { return visual&7; }

    static int visualPalette(short visual) { return (visual>>>3)&15; }

    static int visualCorruptionBias(short visual) { return (visual>>>7)&15; }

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

    /** Optional 3D repair or glass-deflect target (flow4 flag bit 5: 6-10 B wire payload). */
    record Target(BlockPos pos,long launchTick,int duration,Direction face,int mode) {
        static final int MODE_REPAIR = 0;
        static final int MODE_DEFLECT = 1;
        static final int MAX_DURATION = 600;
        Target {
            if (pos==null || launchTick<0 || duration<=0 || duration>MAX_DURATION || face==null
                    || (mode!=MODE_REPAIR && mode!=MODE_DEFLECT) || !valid(Vec3.atCenterOf(pos)))
                throw new IllegalArgumentException("Invalid flow target");
            pos = pos.immutable();
        }
        byte packFaceMode() { return (byte)(face.get3DDataValue() | (mode<<3)); }
        static boolean validFaceMode(byte raw) {
            int v = Byte.toUnsignedInt(raw);
            return (v&~0x0F)==0 && (v&7)<6 && ((v>>>3)&1)<=1;
        }
        static Direction unpackFace(byte raw) { return Direction.from3DDataValue(Byte.toUnsignedInt(raw)&7); }
        static int unpackMode(byte raw) { return (Byte.toUnsignedInt(raw)>>>3)&1; }
    }

    // The launch center fixes the source bearing even if the body later passes over the old source.
    record Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel,short visual,Target target) {
        Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel,short visual) { this(id,born,source,origin,peel,visual,null); }
        Unit(UUID id,long born,Vec3 source,Vec3 origin,Peel peel) { this(id,born,source,origin,peel,(short)0,null); }
        Unit(UUID id,long born,Vec3 source,Vec3 origin) { this(id,born,source,origin,null,(short)0,null); }
        Unit(UUID id,long born,Vec3 source) { this(id,born,source,null,null,(short)0,null); }
        int separation() { return peel==null?LIFT:LIFT+BREAKUP+peel.delay; }
        Unit {
            if (id==null || born<0 || !valid(source) || origin!=null && !valid(origin)
                    || !validVisual(visual) || !validTargetPhase(visual,target)
                    || (target!=null && target.launchTick()<born)
                    || peel!=null && (origin==null || source.x!=Math.floor(source.x)+.5
                    || source.y!=Math.floor(source.y)+.5 || source.z!=Math.floor(source.z)+.5))
                throw new IllegalArgumentException("Invalid flow source");
        }
        private static boolean validTargetPhase(short visual,Target target) {
            if (target==null) return true;
            int p = visualPhase(visual);
            return target.mode()==Target.MODE_DEFLECT
                    ? p==PHASE_LINED_DEFLECT
                    : (p==PHASE_REPAIR_DIRECT || p==PHASE_REPAIR_RECALL);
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
    static double thickness(double radius) { return Math.max(1.5,radius/35.0); }

    static long seed(UUID id) {
        long x = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(),29);
        x = (x^(x>>>30))*0xbf58476d1ce4e5b9L;
        x = (x^(x>>>27))*0x94d049bb133111ebL;
        return x^(x>>>31);
    }

    static int layer(UUID id) { return Math.floorMod((int)(seed(id)&0x7fffffffL),LAYERS); }

    static int lagTicks(UUID id) { return LAG_TICKS[layer(id)]; }

    static double layerRadius(double radius,int band) { return radius*LAYER_RADIUS[band]; }

    static double layerOmega(double radius,int band) { return LINEAR_SPEED[band]/layerRadius(radius,band); }

    static boolean isLeadingChunk(UUID id) { return unitArcFraction(seed(id))<HEAD_FRACTION; }

    /** Outer-ring L4-L5 steady-state natural terrain speckle selector (~44%, inside 35%-50% baseline). */
    static boolean isNaturalSpeckle(UUID id) {
        int band = layer(id);
        if (band<3) return false;
        int bucket = Math.floorMod((int)(seed(id)>>>48),100);
        return bucket<44;
    }

    /** Effective terrain/storm palette for rendering (outer-ring speckle assigns natural terrain when unset). */
    static int effectivePalette(Unit unit) {
        int p = visualPalette(unit.visual);
        if (p!=PALETTE_STORM) return p;
        int phase = visualPhase(unit.visual);
        if (phase!=PHASE_ORBIT || !isNaturalSpeckle(unit.id)) return PALETTE_STORM;
        int pick = Math.floorMod((int)(seed(unit.id)>>>36),6);
        return switch (pick) {
            case 0 -> PALETTE_GRASS;
            case 1 -> PALETTE_DIRT;
            case 2 -> PALETTE_STONE;
            case 3 -> PALETTE_ANDESITE;
            case 4 -> PALETTE_DEEPSLATE;
            default -> PALETTE_OAK_LOG;
        };
    }

    /** Visual cube scale: 0.3x for OVERCAP_SHRED, 1.0x for all other active units. */
    static float visualScale(Unit unit) {
        return visualPhase(unit.visual)==PHASE_OVERCAP_SHRED ? OVERCAP_SCALE : 1.0f;
    }

    /** True iff this unit is authorized to display combat-exclusive vibrant magenta/bright-purple. */
    static boolean isCombatMagenta(Unit unit) {
        int phase = visualPhase(unit.visual);
        return phase==PHASE_DEBRIS_EJECT || phase==PHASE_REPAIR_DIRECT || phase==PHASE_REPAIR_RECALL;
    }

    /** Three-Stage Albedo Corruption factor in [0, 1] for ORBIT_NATURAL units. */
    static double corruption(Unit unit,double radius,double tick) {
        if (!valid(radius) || !Double.isFinite(tick)) throw new IllegalArgumentException("Invalid flow geometry");
        int phase = visualPhase(unit.visual);
        if (phase!=PHASE_ORBIT) return 0;
        double age = tick-unit.born;
        int band = layer(unit.id);
        int enter = travel(unit,layerRadius(radius,band));
        if (age<=enter) return 0;
        double settle = ease(Math.clamp((age-enter)/40.0,0.0,1.0));
        double omega = layerOmega(radius,band);
        double orbits = ((age-enter)*omega)/TAU;
        double bias = visualCorruptionBias(unit.visual)/15.0;
        double raw = Math.clamp(LAYER_CORRUPTION_FLOOR[band]*settle+0.18*Math.min(2.5,orbits)+0.35*bias*settle,0.0,1.0);
        if (band>=3 && isNaturalSpeckle(unit.id)) return Math.min(raw,0.28);
        return raw;
    }

    /** Resolve vertex RGB tint (0xRRGGBB) obeying Pillar 2 Three-Stage Albedo Corruption. */
    static int albedoRgb(Unit unit,double radius,double tick,int side) {
        int phase = visualPhase(unit.visual);
        if (phase==PHASE_OVERCAP_SHRED) return OVERCAP_MATTE_RGB;
        if (phase==PHASE_LINED_DEFLECT) return DEFLECT_SPARK_RGB;
        if (isCombatMagenta(unit)) return MAGENTA_COMBAT_RGB;

        int pal = effectivePalette(unit);
        int baseRgb = (pal==PALETTE_GRASS && side==3) ? GRASS_TOP_RGB : 0xFFFFFF;
        double c = corruption(unit,radius,tick);
        if (c<=1e-4) return baseRgb;
        int targetRgb = pal==PALETTE_STORM ? STORM_OBSIDIAN_TINT_RGB : OBSIDIAN_PURPLE_RGB;
        return lerpRgb(baseRgb,targetRgb,c);
    }

    private static int lerpRgb(int a,int b,double t) {
        int ar=(a>>>16)&255, ag=(a>>>8)&255, ab=a&255;
        int br=(b>>>16)&255, bg=(b>>>8)&255, bb=b&255;
        int r=(int)Math.round(ar+(br-ar)*t);
        int g=(int)Math.round(ag+(bg-ag)*t);
        int bl=(int)Math.round(ab+(bb-ab)*t);
        return (r<<16)|(g<<8)|bl;
    }

    private static double unitArcFraction(long bits) { return ((bits>>>16)&1023)/1023.0; }

    private static double noise(long s,int shift) { return ((s>>>shift)&1023)/511.5-1; }
    private static double ease(double u) { return u*u*(3-2*u); }

    static int ingress(Unit unit,Vec3 center,double radius) {
        if (!valid(center) || !valid(radius)) throw new IllegalArgumentException("Invalid flow geometry");
        return travel(unit,layerRadius(radius,layer(unit.id)));
    }

    private static int travel(Unit unit,double ring) {
        if (unit.origin==null) return (int)Math.ceil(240+ring*3);
        double x = unit.source.x-unit.origin.x, z = unit.source.z-unit.origin.z;
        double radial = Math.abs(Math.sqrt(x*x+z*z)-ring);
        return unit.separation()+48+(int)Math.ceil(2.35*(radial+Math.abs(unit.source.y-unit.origin.y)+.95*ring));
    }

    /** Tumbling inertia factor in [0, 1]: strictly 0 during TERRAIN_PRY and first 60% of BEAM_ASCENT. */
    static double tumble(Unit unit,Vec3 center,double radius,double tick) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick))
            throw new IllegalArgumentException("Invalid flow geometry");
        double age = tick-unit.born;
        int free = unit.separation();
        if (age<=free) return 0;
        long bits = seed(unit.id);
        int band = Math.floorMod((int)(bits&0x7fffffffL),LAYERS);
        int enter = travel(unit,layerRadius(radius,band));
        double t = Math.min(1,(age-free)/(double)Math.max(1,enter-free));
        if (t<=0.60+1.0e-12) return 0;
        double ramp = ease((t-0.60)/0.40);
        return unitArcFraction(bits)<HEAD_FRACTION ? ramp*0.15 : ramp;
    }

    static Sample sample(Unit unit,Vec3 center,double radius,double tick) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick))
            throw new IllegalArgumentException("Invalid flow geometry");
        return new Sample(unit.id,position(unit,center,radius,tick),1);
    }

    /** World-space projection of a body_v1 wound cell center and outward face normal. */
    record ProjectedTarget(Vec3 worldCenter,Vec3 worldNormal) {}

    @FunctionalInterface interface TargetProjector {
        ProjectedTarget project(BlockPos bodyPos,Direction face);
    }

    /** Projects body_v1 coordinates onto the live deformed Overworld storm body surface with per-frame caching. */
    static TargetProjector projector(BlockPos origin,int divisor,StormFrame frame) {
        if (origin==null || divisor<=0 || frame==null) return null;
        return new CachedProjector(origin,1.0/divisor,frame);
    }

    private static final class CachedProjector implements TargetProjector {
        private static final int CAP = 16;
        private final BlockPos origin;
        private final double invDiv;
        private final StormFrame frame;
        private final Vector3d scratch0 = new Vector3d(), scratch1 = new Vector3d();
        private final long[] keys = new long[CAP];
        private final byte[] faces = new byte[CAP];
        private final ProjectedTarget[] vals = new ProjectedTarget[CAP];
        private int size, nextSlot;

        CachedProjector(BlockPos origin,double invDiv,StormFrame frame) {
            this.origin = origin; this.invDiv = invDiv; this.frame = frame;
        }

        @Override public ProjectedTarget project(BlockPos bodyPos,Direction face) {
            long k = bodyPos.asLong();
            byte f = (byte)face.get3DDataValue();
            for (int i=0;i<size;i++) if (keys[i]==k && faces[i]==f) return vals[i];
            var rig = frame.rig();
            int g = rig.design().volume().groupAt(bodyPos.getX(),bodyPos.getY(),bodyPos.getZ());
            double cx = bodyPos.getX()+0.5, cy = bodyPos.getY()+0.5, cz = bodyPos.getZ()+0.5;
            var skin = rig.bind(Math.max(0,g),cx,cy,cz);
            var p0 = frame.project(skin,scratch0.set(cx,cy,cz));
            var worldCenter = new Vec3(origin.getX()+p0.x*invDiv,origin.getY()+p0.y*invDiv,origin.getZ()+p0.z*invDiv);
            var p1 = frame.project(skin,scratch1.set(cx+face.getStepX(),cy+face.getStepY(),cz+face.getStepZ()));
            double dx = p1.x-p0.x, dy = p1.y-p0.y, dz = p1.z-p0.z;
            double lenSq = dx*dx+dy*dy+dz*dz;
            var worldNormal = lenSq>=1e-12 ? new Vec3(dx/Math.sqrt(lenSq),dy/Math.sqrt(lenSq),dz/Math.sqrt(lenSq))
                    : Vec3.atLowerCornerOf(face.getNormal());
            var res = new ProjectedTarget(worldCenter,worldNormal);
            int slot = size<CAP ? size++ : (nextSlot++&(CAP-1));
            keys[slot] = k; faces[slot] = f; vals[slot] = res;
            return res;
        }
    }

    /** Computes world position; routes targeted repair/deflect units along RepairArc while keeping orbit/shred on ring. */
    static Vec3 position(Unit unit,Vec3 center,double radius,double tick) {
        return position(unit,center,radius,tick,null);
    }

    /** Computes world position with optional body_v1 -> Overworld deformed surface projection for targeted units. */
    static Vec3 position(Unit unit,Vec3 center,double radius,double tick,TargetProjector projector) {
        return position(unit,center,radius,tick,projector,null);
    }

    /** Computes world position with optional surface projection and bounded tentacle wake repulsion (PHASE_ORBIT only). */
    static Vec3 position(Unit unit,Vec3 center,double radius,double tick,TargetProjector projector,TentacleWake wake) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick))
            throw new IllegalArgumentException("Invalid flow geometry");
        if (unit.target!=null && tick>=unit.target.launchTick()) {
            return positionTargeted(unit,center,radius,tick,projector);
        }
        return positionOrbit(unit,center,radius,tick,wake);
    }

    private static Vec3 positionTargeted(Unit unit,Vec3 center,double radius,double tick,TargetProjector projector) {
        var tgt = unit.target;
        double launch = tgt.launchTick();
        double u = Math.clamp((tick-launch)/tgt.duration(),0.0,1.0);
        Vec3 launchPos = positionOrbit(unit,center,radius,launch);
        Vec3 nextPos = positionOrbit(unit,center,radius,launch+1.0);
        Vec3 launchTangent = nextPos.subtract(launchPos).scale(Math.min(12.0,tgt.duration()*0.45));
        ProjectedTarget proj = projector!=null ? projector.project(tgt.pos(),tgt.face()) : null;
        Vec3 targetCenter = proj!=null ? proj.worldCenter() : Vec3.atCenterOf(tgt.pos());
        Vec3 faceNormal = proj!=null ? proj.worldNormal() : Vec3.atLowerCornerOf(tgt.face().getNormal());
        Vec3 reentryPos = positionOrbit(unit,center,radius,launch+tgt.duration());
        return RepairArc.sample(launchPos,launchTangent,targetCenter,faceNormal,reentryPos,
                tgt.mode()==Target.MODE_DEFLECT,u);
    }

    private static Vec3 positionOrbit(Unit unit,Vec3 center,double radius,double tick) {
        return positionOrbit(unit,center,radius,tick,null);
    }

    private static Vec3 positionOrbit(Unit unit,Vec3 center,double radius,double tick,TentacleWake wake) {
        double age = tick-unit.born;
        if (age<=0) return unit.source;
        // Extract vertically before moving laterally past the adjacent blocks (0.5s TERRAIN_PRY).
        if (unit.peel==null && age<=LIFT) return unit.source.add(0,2*ease(age/LIFT),0);
        long bits = seed(unit.id);
        int free = unit.separation();
        if (unit.peel!=null && age<=free) return unit.source.add(unit.peel.offset(bits,age));

        int band = Math.floorMod((int)(bits&0x7fffffffL),LAYERS);
        double lane = layerRadius(radius,band);
        int enter = travel(unit,lane);
        double t = Math.min(1,(age-free)/(double)Math.max(1,enter-free));

        // 3-5 tidal arcs per layer with guaranteed 25-40 deg dark windows between arcs.
        int arcs = LAYER_ARCS[band];
        double sector = TAU/arcs;
        double darkWindow = Math.toRadians(DARK_WINDOW_DEG[band]);
        double arcSpan = sector-darkWindow;
        double u = unitArcFraction(bits);
        boolean head = u<HEAD_FRACTION;
        double omega = LINEAR_SPEED[band]/lane;
        int arcIdx;
        if (unit.origin==null) {
            arcIdx = Math.floorMod((int)(bits>>>8),arcs);
        } else {
            double bearing = StrictMath.atan2(unit.source.z-unit.origin.z,unit.source.x-unit.origin.x);
            double enterTick = unit.born+enter;
            double baseHead = LAYER_PHASE_OFFSET[band]+omega*enterTick-u*arcSpan;
            double delta = Math.IEEEremainder(bearing-baseHead,TAU);
            arcIdx = Math.floorMod((int)Math.round(delta/sector),arcs);
        }
        double arcHeadAngle = LAYER_PHASE_OFFSET[band]+arcIdx*sector+omega*tick;

        double localArcOffset;
        double radialOffset;
        double localY;
        double thick = thickness(radius);
        double scaleBoost = Math.clamp((thick-2.0)/12.0, 0.0, 1.0);
        double chunkSpacing = Math.min(Math.max(1.05, 0.42*thick), 24.0);
        if (head) {
            // Cohesive phase-locked 3x2x2 (L3) or 2x2x2 (L1/L2/L4/L5) leading terrain slab with 3D vertical mass at 1:1.
            int cols = band==2 ? 3 : 2;
            int slot = Math.floorMod((int)(bits>>>26),cols*4);
            int col = slot%cols;
            int row = (slot/cols)%2;
            int tier = slot/(cols*2);
            long spread = bits*0x9e3779b97f4a7c15L;
            double jitterArc = (0.36*chunkSpacing*noise(spread,10))/lane;
            double jitterRad = 0.40*chunkSpacing*noise(spread,24);
            double jitterY = (0.12+0.14*scaleBoost)*noise(spread,38);
            localArcOffset = Math.max(0.0,(col*chunkSpacing)/lane+jitterArc);
            radialOffset = (row-0.5)*chunkSpacing+jitterRad;
            double headHalfY = 0.32+0.23*scaleBoost;
            localY = (tier==0 ? -headHalfY : headHalfY)+jitterY;
        } else {
            // Sheared debris tail concentrated behind the leading slab, preserving clean 35-40 deg dark windows.
            double tailU = (u-HEAD_FRACTION)/(1.0-HEAD_FRACTION);
            double tailDense = tailU*tailU*0.72+tailU*0.28;
            double tailStart = ((band==2 ? 3.2 : 2.2)*chunkSpacing)/lane;
            double available = Math.max(0.02,arcSpan-tailStart);
            double ripple = Math.min(0.025*available,1.4/lane)*StrictMath.sin(0.015*tick+noise(bits,12)*TAU);
            localArcOffset = Math.clamp(tailStart+tailDense*available+ripple,tailStart,arcSpan);
            radialOffset = (0.65+1.10*tailU)*noise(bits,22);
            localY = ((0.30+0.12*scaleBoost)+(0.42+0.04*scaleBoost)*tailU)*noise(bits,32);
        }

        double angle = arcHeadAngle-localArcOffset;
        double c = StrictMath.cos(angle), s = StrictMath.sin(angle);
        double r = lane+radialOffset;

        // True unsquashed 19.6 deg diagonal celestial tilt (lateral + forward slash) + +/-1.5 deg precession.
        double precSin = StrictMath.sin(Math.toRadians(PRECESSION_DEG[band]));
        double tiltScale = Math.min(1.0,(15.6*thick)/Math.max(1e-6,(lane+2.0)*(TILT_SIN+0.03)));
        double tiltY = ((TILT_X*c+TILT_Z*s)*TILT_SIN+(TILT_Z*c-TILT_X*s)*precSin)*r*tiltScale;
        double height = tiltY+(LAYER_STEP_Y[band]+localY)*thick;

        if (age>=enter) {
            double rx = center.x+c*r, ry = center.y+height, rz = center.z+s*r;
            if (wake!=null && unit.target==null && visualPhase(unit.visual)==PHASE_ORBIT
                    && wake.displaceInto(rx,ry,rz,center.x,center.y,center.z,(long)Math.floor(tick))) {
                return new Vec3(rx+wake.outX(),ry+wake.outY(),rz+wake.outZ());
            }
            return new Vec3(rx,ry,rz);
        }
        var ring = center.add(c*r,height,s*r);

        // Asymmetric double-helix ascent + ~0.3s throat compression deceleration around t=0.84.
        double throatWindow = Math.clamp((t-0.76)/0.16,0.0,1.0);
        double tThroat = t-0.015*StrictMath.sin(TAU*throatWindow);
        double envelope = 16*t*t*(1-t)*(1-t);
        double strand = (bits&(1L<<40))==0 ? 0.0 : Math.PI+0.48;
        double spin = TAU*(1.15*t)+strand+0.35*noise(bits,43);
        double wind = envelope*(2.55+0.65*noise(bits,53));
        var departure = unit.peel==null ? unit.source.add(0,2,0) : unit.source.add(unit.peel.offset(bits,free));
        return departure.lerp(ring,ease(tThroat))
                .add(wind*StrictMath.cos(spin),1.15*envelope,wind*StrictMath.sin(spin));
    }

    static Hit pick(Iterable<Unit> units,Vec3 center,double radius,double tick,Vec3 from,Vec3 to) {
        if (!valid(center) || !valid(radius) || !Double.isFinite(tick) || !valid(from) || !valid(to)) return null;
        Hit best = null;
        for (var unit : units) if (unit.born<=tick && visualPhase(unit.visual)!=PHASE_OVERCAP_SHRED
                && visualPhase(unit.visual)!=PHASE_LINED_DEFLECT)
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
