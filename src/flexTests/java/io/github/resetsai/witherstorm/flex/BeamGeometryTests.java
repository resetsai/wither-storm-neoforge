package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamGeometryTests {
    private static final BeamRenderer.Phase FIRE = BeamRenderer.Phase.FIRING;

    private static final class Audit implements BeamGeometry.Sink {
        final double reach;
        int vertices;
        long hash, alpha;
        double maxAxial, radius;

        Audit(BeamGeometry beam) {
            reach = beam.reach;
            beam.emit(this,false);
            if (vertices%4!=0) throw new AssertionError("Incomplete core quad");
            beam.emit(this,true);
            if (vertices%4!=0) throw new AssertionError("Incomplete glow quad");
        }

        @Override public void vertex(double s,double u,double v,int argb) {
            if (!(s>=0 && s<=reach) || !Double.isFinite(u+v) || (argb>>>24)==0)
                throw new AssertionError("Invalid vertex");
            vertices++;
            maxAxial = Math.max(s,maxAxial);
            radius = Math.max(radius,Math.sqrt(u*u+v*v));
            alpha += argb>>>24;
            hash = 31*hash+Double.doubleToLongBits(s);
            hash = 31*hash+Double.doubleToLongBits(u);
            hash = 31*hash+Double.doubleToLongBits(v);
            hash = 31*hash+argb;
        }
    }

    @GameTest(template = "joint")
    public static void clippedAxes(GameTestHelper h) {
        var start = new Vec3(20_000_000.125,120.234,-21_145_992.25);
        int peak = 0, count = 0;
        for (var dir : new Vec3[]{new Vec3(1,0,0),new Vec3(0,1,0),new Vec3(0,-1,.0001),
                new Vec3(0,0,-1),new Vec3(-4,1,-7)}) {
            for (double length : new double[]{.031,1.5,30,80,256}) {
                var end = start.add(dir.normalize().scale(length));
                var beam = BeamGeometry.create(start,end,1,FIRE,1_450_023.5,77234L,3);
                h.assertTrue(beam.axis.cross(beam.u).distanceTo(beam.v)<1e-8
                        && Math.abs(beam.v.lengthSqr()-1)<1e-8 && Math.abs(beam.axis.dot(beam.u))<1e-8,
                        "Degenerate axis frame");
                var audit = new Audit(beam);
                h.assertTrue(audit.vertices>0 && audit.radius<3 && start.add(beam.axis.scale(audit.maxAxial))
                        .distanceTo(end)<1e-7,"Geometry failed to reach clipped endpoint");
                count++;
                peak = Math.max(audit.vertices/4,peak);
            }
        }
        h.assertTrue(peak<5600,"Unbounded effect");
        h.assertTrue(BeamGeometry.create(start,start,1,FIRE,0,0,0)==null
                && BeamGeometry.create(start,start.add(50,0,0),0,FIRE,0,0,1)==null
                && BeamGeometry.create(start,new Vec3(Double.NaN,0,0),1,FIRE,0,0,5)==null
                && BeamGeometry.create(start,start.add(30,0,0),1,FIRE,Double.NaN,0,5)==null,
                "Invalid input accepted");
        LogUtils.getLogger().info("BEAM_AXES cases={} peakQuads={} axialOvershoot=0",count,peak);
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void growthAndEnergy(GameTestHelper h) {
        var start = Vec3.ZERO;
        var end = new Vec3(80,0,0);
        double previous = 0;
        for (int step=0; step<=30; step++) {
            var beam = BeamGeometry.create(start,end,1,FIRE,20,7,step*.1);
            h.assertTrue(beam.reach>=previous && (step==30 || beam.reach<80),"Premature impact");
            if (step==15) h.assertTrue(beam.reach==40,"Wrong half growth");
            previous = beam.reach;
        }
        var warm = new Audit(BeamGeometry.create(start,end,.9,BeamRenderer.Phase.WARMUP,20,7,3));
        var hot = new Audit(BeamGeometry.create(start,end,1,FIRE,20,7,3));
        var again = new Audit(BeamGeometry.create(start,end,1,FIRE,20,7,3));
        var moved = new Audit(BeamGeometry.create(start,end,1,FIRE,20.25,7,3));
        var other = new Audit(BeamGeometry.create(start,end,1,FIRE,20,5551,3));
        var fade = new Audit(BeamGeometry.create(start,end,.25,BeamRenderer.Phase.DECAY,20,7,3));
        h.assertTrue(warm.maxAxial<2 && hot.maxAxial==80 && fade.alpha<hot.alpha/2 && fade.radius<hot.radius,
                "Muzzle, endpoint or fade");
        h.assertTrue(hot.hash==again.hash && hot.hash!=moved.hash && hot.hash!=other.hash,"Animation clock or seed ignored");
        LogUtils.getLogger().info("BEAM_MOTION primer={} full={} half=40 quads80={} seedAndTime=ok",
                warm.maxAxial,hot.maxAxial,hot.vertices/4);
        h.succeed();
    }
}
