package io.github.resetsai.witherstorm.flex;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Pure geometry in an orthonormal frame. No entities, world queries or mutable particle history. */
final class BeamGeometry {
    private static final double TAU = Math.PI*2;
    interface Sink { void vertex(double axial, double u, double v, int argb); }
    private record Point(double s,double u,double v) {
        Point offset(double ds,double du,double dv) { return new Point(s+ds,u+du,v+dv); }
    }

    final Vec3 axis, u, v;
    final double reach;
    private final double power, time, size;
    private final boolean warming, impact;
    private final long seed;

    private BeamGeometry(Vec3 axis,double length,double intensity,BeamRenderer.Phase phase,
                         double time,long seed,double phaseTicks) {
        this.axis = axis;
        var reference = Math.abs(axis.y)<.98 ? new Vec3(0,1,0) : new Vec3(0,0,1);
        u = axis.cross(reference).normalize();
        v = axis.cross(u);
        this.seed = seed;
        this.time = time;
        power = Math.min(1,intensity);
        size = Math.sqrt(power)*Math.min(1,length);
        warming = phase==BeamRenderer.Phase.WARMUP;
        double grown = phase==BeamRenderer.Phase.FIRING ? smooth(phaseTicks/3) : 1;
        reach = warming ? Math.min(length,.24+1.65*power*power) : grown*length;
        impact = !warming && grown==1;
    }

    static BeamGeometry create(Vec3 start,Vec3 end,double intensity,BeamRenderer.Phase phase,
                               double time,long seed,double phaseTicks) {
        if (phase==null || start==null || end==null || !Double.isFinite(time) || !Double.isFinite(phaseTicks)
                || !Double.isFinite(intensity) || intensity<=0) return null;
        var delta = end.subtract(start);
        double length = delta.length();
        if (!(length>=.02 && length<=512)) return null;
        return new BeamGeometry(delta.scale(1/length),length,intensity,phase,time,seed,phaseTicks);
    }

    private static double smooth(double value) {
        double t = Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }

    private double random(int key) {
        int base = (int)(seed ^ (seed>>>32));
        return Integer.toUnsignedLong(Mth.murmurHash3Mixer(base+key*0x9e3779b9))*0x1.0p-32;
    }

    private static Point polar(double s,double r,double angle) {
        return new Point(s,r*Math.cos(angle),r*Math.sin(angle));
    }

    private void vertex(Sink out,Point p,int color) {
        out.vertex(Mth.clamp(p.s,0,reach),p.u,p.v,color);
    }

    private void quad(Sink out,Point a,Point b,Point c,Point d,int rgb,double alpha) {
        int opacity = (int)(Math.min(1,alpha*power)*255+.5);
        if (opacity<=0) return;
        int color = rgb | opacity<<24;
        vertex(out,a,color);
        vertex(out,b,color);
        vertex(out,c,color);
        vertex(out,d,color);
    }

    private void stroke(Sink out,Point a,Point b,double width,int rgb,double opacity) {
        quad(out,a.offset(0,-width,0),b.offset(0,-width,0),b.offset(0,width,0),a.offset(0,width,0),rgb,opacity);
        quad(out,a.offset(0,0,-width),b.offset(0,0,-width),b.offset(0,0,width),a.offset(0,0,width),rgb,opacity);
    }

    private void pixel(Sink out,Point p,double w,int color,double alpha) {
        var a = p.offset(-w,-w,-w); var b = p.offset(-w, w,-w);
        var c = p.offset(-w, w, w); var d = p.offset(-w,-w, w);
        var e = p.offset( w,-w,-w); var f = p.offset( w, w,-w);
        var g = p.offset( w, w, w); var h = p.offset( w,-w, w);
        quad(out,a,b,c,d,color,alpha); quad(out,e,f,g,h,color,alpha);
        quad(out,a,e,h,d,color,alpha); quad(out,b,f,g,c,color,alpha);
        quad(out,a,e,f,b,color,alpha); quad(out,d,h,g,c,color,alpha);
    }

    // Opaque violet silhouette first. The inner filament and outer falloff add light without writing depth.
    private void tube(Sink out,double radius,int color,double alpha,boolean pulse) {
        int count = pulse ? Math.clamp((int)Math.ceil(reach),1,96) : 1;
        Point[] previous = new Point[8], ring = new Point[8];
        double phase = random(0)*TAU+.029*time;
        for (int j=0; j<=count; j++) {
            double s = j*reach/count;
            double moving = s-time*.94;
            double r = radius*size;
            if (pulse) r *= 1+.115*Math.sin(moving*.9)+.064*Math.sin(moving*2.41+phase);
            for (int i=0; i<8; i++) ring[i] = polar(s,r,i*TAU/8+phase);
            var center = new Point(s,0,0);
            for (int i=0; i<8; i++) {
                int k = (i+1)&7;
                if (j>0) quad(out,previous[i],previous[k],ring[k],ring[i],color,alpha);
                if (j==0 || j==count) quad(out,center,ring[i],ring[k],center,color,alpha);
            }
            var swap = previous;
            previous = ring;
            ring = swap;
        }
    }

    private void filaments(Sink out) {
        int count = Math.clamp((int)Math.ceil(reach*1.6),2,144);
        for (int i=0; i<5; i++) {
            int key = 501+i*17;
            double sign = i%2==0 ? 1 : -1;
            double phase = random(key)*TAU+time*(.095+random(key+1)*.12)*sign;
            double twist = sign*(.38+.45*random(key+2));
            double base = .39+.38*random(key+3);
            Point last = new Point(0,0,0);
            for (int j=0; j<=count; j++) {
                double s = j*reach/count;
                double travel = s-time*(.46+.33*random(key+4));
                double flutter = Math.sin(travel*1.23+phase)+.45*Math.sin(travel*2.39+phase*2);
                double radius = size*(base+.082*flutter+.08*Math.sin(travel*.56+phase));
                radius *= .36+.64*smooth(Math.min(s,reach-s)/1.8);
                var p = polar(s,radius,phase-s*twist+.28*flutter);
                double flash = .54+.46*Math.cos(travel*.82-phase);
                if (j>0 && (i<2 || flash>.41))
                    stroke(out,last,p,size*(.022+.033*flash),i%2==0 ? 0xaf71ff : 0x6a35ee,.43+.53*flash);
                last = p;
            }
        }
    }

    // Short, independently phased trains sweep toward the impact. Each has a solid pixel leading edge.
    private void runners(Sink out) {
        int count = Math.clamp((int)Math.ceil(reach*.56),2,46);
        for (int i=0; i<count; i++) {
            int k = 201+9*i;
            double s = Mth.frac(random(k)+time*(.54+random(k+1)*.78)/Math.max(1,reach))*reach;
            double angle = random(k+2)*TAU-time*.13;
            double r = size*(.22+.42*random(k+3));
            var p = polar(s,r,angle);
            var tail = polar(Math.max(0,s-.3-1.42*random(k+4)),r*.91,angle+.18);
            stroke(out,tail,p,.034*size,0xc582ff,.72);
            pixel(out,p,(.021+.025*random(k+5))*size,0xf5dfff,.46);
        }
    }

    private void corona(Sink out,double s,double scale,boolean origin) {
        pixel(out,new Point(s,0,0),.216*scale,0xeccfff,.56);
        pixel(out,new Point(s,0,0),.363*scale,0x9643ff,.21);
        pixel(out,new Point(s,0,0),.531*scale,0x7925fe,.071);
        // Broken octagonal rings have some axial thickness, including in an edge-on view.
        for (int i=0; i<16; i++) {
            if (i%4==0) continue;
            double angle = (i+time*.19)*TAU/16;
            double r = scale*(origin && warming ? .84 : .48);
            double a = s+Math.sin(i*TAU/8+time*.24)*scale*.09;
            var from = polar(a,r,angle);
            var to = polar(a,r,angle+TAU/16);
            quad(out,from,to,polar(a,r*1.14,angle+TAU/16),polar(a,r*1.14,angle),0xb578ff,.61);
            quad(out,from,to,to.offset(.09*scale,0,0),from.offset(.09*scale,0,0),0xa545ff,.46);
        }
    }

    private void sparks(Sink out,boolean origin) {
        for (int i=0; i<(origin ? 21 : 39); i++) {
            int k = (origin ? 1400 : 2100)+i*13;
            double clock = random(k)+time/(6+random(k+1)*10);
            double t = Mth.frac(clock);
            int epoch = k+Mth.floor(clock)*401;
            double angle = random(epoch+2)*TAU+(origin ? time*.11 : 0);
            double speed = .71+random(epoch+3)*1.44;
            double travel = origin ? 1-t : t;
            double radius = size*speed*travel;
            double axial = size*travel*(.27+1.43*random(epoch+4));
            var p = polar(origin ? axial : reach-axial,radius,angle);
            if (!origin) {
                double fall = -.91*t*t*size;
                p = p.offset(0,u.y*fall,v.y*fall);
            }
            double alpha = origin ? Math.sin(t*Math.PI) : 1-t*t;
            int color = !origin && i%5==1 ? 0xff995d : (i%3==0 ? 0xf9dbff : 0xa960ff);
            double r = size*(.031+.065*random(epoch+5))*(.5+.5*alpha);
            pixel(out,p,r,color,.54*alpha);
            if (origin || t>.45) continue;
            var trail = polar(reach-axial*.55,radius*.55,angle);
            stroke(out,trail,p,r*.51,color,alpha*.8);
        }
    }

    private void charge(Sink out,boolean glow) {
        double s = reach*.62;
        double scale = size*(1+.07*Math.sin(time*.66));
        if (!glow) {
            pixel(out,new Point(s,0,0),.315*scale,0x5522cc,.88);
            return;
        }
        // Three tilted streams fold into the muzzle. A charge never draws the distant impact.
        for (int i=0; i<3; i++) {
            double phase = time*.21+i*TAU/3;
            var previous = polar(s,1.26*scale,phase);
            for (int j=1; j<=14; j++) {
                double f = j/14.0, angle = phase+3.4*f;
                double r = (1.33-1.11*f)*scale;
                var point = polar(s+.44*scale*Math.sin(angle+i),r,angle);
                stroke(out,previous,point,.035*scale,0x934bff,.31+.53*f);
                if (j%5==1) pixel(out,point,.045*scale,0xd193ff,.42);
                previous = point;
            }
        }
        corona(out,s,1.17*scale,true);
        sparks(out,true);
    }

    void emit(Sink out,boolean glow) {
        if (reach<=.001) return;
        if (warming) {
            charge(out,glow);
            return;
        }
        if (!glow) {
            tube(out,.225,0x4f19ac,.91,true);
            filaments(out);
            return;
        }
        tube(out,.113,0xfff1ff,.59,true);
        tube(out,.169,0xb697ff,.25,true);
        tube(out,.257,0x812dff,.164,false);
        tube(out,.315,0x672fff,.119,false);
        tube(out,.394,0x682aff,.076,false);
        tube(out,.495,0x7623ff,.044,false);
        tube(out,.634,0x6b1eff,.026,false);
        tube(out,.79,0x751cff,.014,false);
        runners(out);
        double pulse = 1+.08*Math.cos(time*.82+random(1)*TAU);
        corona(out,Math.min(.32,reach*.25),1.15*size*pulse,true);
        sparks(out,true);
        if (impact) {
            corona(out,reach-Math.min(.25,reach*.25),1.43*size*pulse,false);
            sparks(out,false);
        }
    }
}
