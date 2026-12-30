package io.github.resetsai.witherstorm.flex;

import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Five-tier celestial disk. Pure geometry: no inventory, entity or world write. */
final class RingDisk {
    static final int LAYERS=5;
    static final double TILT=Math.toRadians(15);
    static final double PRECESS_PERIOD=12_000;
    static final int COOLDOWN=80;
    static double tilt() { return RingTune.tilt(); }
    static double precess() { return RingTune.precess(); }
    static int cooldown() { return RingTune.cooldown(); }
    static final byte LOOK_ATTRACTED=0, LOOK_DEBRIS=1;
    static final byte PHASE_ORBIT=0, PHASE_EVICTING=1, PHASE_REPAIRING=2;
    private static final double TAU=2*Math.PI;
    private static final Vec3[] ZERO={Vec3.ZERO,Vec3.ZERO,Vec3.ZERO,Vec3.ZERO,Vec3.ZERO};
    private static Vec3[] lag=ZERO;
    private static Vec3 lastCenter;
    private static long followedTick=Long.MIN_VALUE;

    static byte look(int origin,int phase) {
        return (byte)((phase&3)<<2 | (origin&1));
    }

    static int origin(byte look) { return look&1; }
    static int phase(byte look) { return (look>>>2)&3; }

    static int layer(UUID id,byte look) {
        // look==0 is ATTRACTED+ORBIT, not an unspecified source.
        // Source still prefers inner debris and outer attracted tiers; quota splits each pair.
        int hash=Math.floorMod(id.hashCode(),1024);
        double u=hash/1024.0;
        if (origin(look)==LOOK_DEBRIS) {
            double inner=RingTune.quota(0), mid=RingTune.quota(1), spill=RingTune.quota(2)*.45;
            double sum=inner+mid+spill;
            if (u<inner/sum) return 0;
            return u<(inner+mid)/sum ? 1 : 2;
        }
        double outer=RingTune.quota(4), mid=RingTune.quota(3), spill=RingTune.quota(2)*.45;
        double sum=outer+mid+spill;
        if (u<outer/sum) return 4;
        return u<(outer+mid)/sum ? 3 : 2;
    }

    static double radius(double scale,int layer) {
        return scale*RingTune.radial(layer);
    }

    static double band(double scale) { return Math.max(.35,scale*.012); }

    static double height(double scale,int layer) {
        return (5.5+2.1*layer)*FlowPath.thickness(scale);
    }

    static double omega(double scale,int layer) {
        double r=Math.max(1,radius(scale,layer));
        return .42/Math.pow(r,1.5);
    }

    static double extentXZ(double scale) {
        return radius(scale,LAYERS-1)+band(scale)+5;
    }

    static double extentY(double scale) {
        return height(scale,LAYERS-1)+radius(scale,LAYERS-1)*Math.sin(tilt())+8;
    }

    static void clear() {
        lag=ZERO;
        lastCenter=null;
        followedTick=Long.MIN_VALUE;
    }

    /** One follow step per game tick, so a singleplayer client packet cannot apply lag twice. */
    static void followTick(Vec3 center,long tick) {
        if (tick==followedTick) return;
        followedTick=tick;
        follow(center);
    }

    static void follow(Vec3 center) {
        if (center==null) {
            clear();
            return;
        }
        if (lastCenter==null) {
            lastCenter=center;
            lag=ZERO;
            return;
        }
        var next=new Vec3[LAYERS];
        var delta=lastCenter.subtract(center);
        for (int i=0;i<LAYERS;i++) {
            double follow=.58-.10*i;
            next[i]=lag[i].scale(1-follow).add(delta.scale(1-follow));
            if (next[i].lengthSqr()>64) next[i]=next[i].normalize().scale(8);
        }
        lag=next;
        lastCenter=center;
    }

    static void adopt(Vec3[] offsets) {
        if (offsets==null || offsets.length!=LAYERS) {
            lag=ZERO;
            return;
        }
        lag=offsets.clone();
    }

    static Vec3[] lag() { return lag.clone(); }

    static List<Vec3> lagList() { return List.of(lag); }

    static Vec3 offset(int layer) {
        return layer<0 || layer>=LAYERS ? Vec3.ZERO : lag[layer];
    }

    static Vec3 position(FlowPath.Unit unit,Vec3 center,double scale,double tick) {
        int layer=layer(unit.id(),unit.look());
        long bits=seed(unit.id());
        double r=radius(scale,layer);
        double rim=band(scale)*(.55+.45*noise(bits,8));
        double angle=TAU*noise(bits,3)+omega(scale,layer)*(tick-unit.born());
        double localX=(r+rim)*StrictMath.cos(angle);
        double localZ=(r+rim)*StrictMath.sin(angle);
        double localY=height(scale,layer)+.18*FlowPath.thickness(scale)*noise(bits,18);
        var tilted=tilt(new Vec3(localX,localY,localZ),tick);
        return center.add(tilted).add(offset(layer));
    }

    static Vec3 tangent(FlowPath.Unit unit,Vec3 center,double scale,double tick) {
        return position(unit,center,scale,tick).subtract(position(unit,center,scale,tick-1));
    }

    static Vec3 tilt(Vec3 local,double tick) {
        double precess=TAU*(tick/precess());
        double c=StrictMath.cos(precess), s=StrictMath.sin(precess);
        double x=local.x*c-local.z*s, z=local.x*s+local.z*c;
        double ct=StrictMath.cos(tilt()), st=StrictMath.sin(tilt());
        double y=local.y*ct-z*st;
        double z2=local.y*st+z*ct;
        return new Vec3(x*c+z2*s,y,-x*s+z2*c);
    }

    static int tint(byte look,long age) {
        int origin=origin(look), phase=phase(look);
        if (phase==PHASE_REPAIRING) return 0xffc070ff;
        if (phase==PHASE_EVICTING) return 0xff2a2430;
        double cool=Math.clamp(age/(double)RingTune.coolTicks(),0,1);
        if (origin==LOOK_DEBRIS) {
            int r=(int)Math.round(210-90*cool), g=(int)Math.round(70-40*cool), b=(int)Math.round(230-70*cool);
            return 0xff000000|r<<16|g<<8|b;
        }
        int v=(int)Math.round(210-120*cool);
        return 0xff000000|v<<16|v<<8|(int)Math.round(v*.92);
    }

    static float drawScale(byte look) {
        return phase(look)==PHASE_EVICTING ? RingTune.shatterScale() : 1f;
    }

    static boolean funnel(Vec3 center,Vec3 point) {
        var d=point.subtract(center);
        return d.horizontalDistance()<8 && d.y<-4;
    }

    private static long seed(UUID id) {
        long x=id.getMostSignificantBits()^Long.rotateLeft(id.getLeastSignificantBits(),29);
        x=(x^(x>>>30))*0xbf58476d1ce4e5b9L;
        x=(x^(x>>>27))*0x94d049bb133111ebL;
        return x^(x>>>31);
    }

    private static double noise(long s,int shift) { return ((s>>>shift)&1023)/511.5-1; }

    private RingDisk() {}
}
