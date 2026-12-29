package io.github.resetsai.witherstorm.flex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure-state regressions alongside the actual server/client field replay. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormDraftTests {
    private static Vec3 pull(Vec3 speed, double radius, double power) {
        return StormDraft.velocity(speed,new Vec3(0,0,1),new Vec3(radius,0,0),20,power);
    }

    @GameTest(template="joint")
    public static void pilotCanLeaveRim(GameTestHelper h) {
        var core=pull(new Vec3(0,0,.4),0,1);
        var edge=pull(new Vec3(0,0,.4),14.2,1);
        h.assertTrue(core!=null && core.z<-.12 && core.y>0, "Core failed to turn outward flight");
        h.assertTrue(edge!=null && edge.z>.20 && edge.x<0, "Rim prevented voluntary exit");
        h.assertTrue(pull(Vec3.ZERO,20,1)==null && pull(Vec3.ZERO,0,0)==null, "Outside or inactive force");
        h.assertTrue(pull(new Vec3(0,0,1.51),0,1)==null, "Commandeered fast movement");
        h.assertTrue(pull(new Vec3(0,Double.NaN,0),0,1)==null, "Non-finite velocity accepted");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void continuousFieldIsBounded(GameTestHelper h) {
        var v=Vec3.ZERO;
        for (int i=0;i<120;i++) {
            var next=pull(v,0,1);
            h.assertTrue(next!=null && next.distanceTo(v)<=.56000001 && next.length()<1,
                    "Unbounded or non-continuous acceleration");
            v=next;
        }
        h.assertTrue(v.distanceTo(new Vec3(0,.27,-.86))<1.e-6, "Failed to converge on the terminal velocity");
        double last=1;
        for (int i=0;i<=200;i++) {
            var next=pull(Vec3.ZERO,.1*i,1);
            double forward=next==null?0:-next.z;
            h.assertTrue(forward>=0 && forward<=last, "Increasing axial speed toward the edge");
            last=forward;
        }
        h.succeed();
    }
}
