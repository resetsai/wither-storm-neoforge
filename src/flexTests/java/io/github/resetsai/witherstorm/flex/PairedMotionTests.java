package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class PairedMotionTests {
    static double yaw(Quaterniondc q) {
        var axis=q.transform(new Vector3d(1,0,0));
        return Math.toDegrees(Math.atan2(-axis.z,axis.x));
    }

    static double step(Lattice a,Lattice b) {
        double largest=0;
        for (int x=-36;x<=48;x++) for (int y=-2;y<=9;y+=11) for (int z=0;z<=6;z+=6)
            largest=Math.max(largest,a.project(x,y,z).distanceToSqr(b.project(x,y,z)));
        return Math.sqrt(largest);
    }

    static Motion.Stage stage(int t) {
        return t<=200 ? Motion.Stage.DONE : t<=214 ? Motion.Stage.WATCH : t<=250 ? Motion.Stage.LOAD :
                t<=410 ? Motion.Stage.REACH : t<=465 ? Motion.Stage.BRAKE : t<=490 ? Motion.Stage.CONTACT :
                t<=570 ? Motion.Stage.CURL : t<=650 ? Motion.Stage.HOLD : t<=900 ? Motion.Stage.RETURN :
                t<=970 ? Motion.Stage.SETTLE : Motion.Stage.DONE;
    }

    @GameTest(template="joint",timeoutTicks=1200,batch="motion_pair")
    public static void pairedGeometry(GameTestHelper h) {
        for (int limit : new int[]{32,45,56,60}) {
            var motion=new PairedMotion(limit,17);
            Lattice previous=null;
            double peak=0,l=0,r=0,idle=0;
            int at=0;
            for (int t=1;t<=1030;t++) {
                int side=t==525 ? -1 : t==565 ? 1 : 0;
                var q=motion.update(t,stage(t),12*Math.sin(.049*t),side);
                if (t==365) {
                    motion.resolve(false);
                    var still=motion.update(t-1,stage(t),-22,0);
                    var rejected=GridLayout.TWIN.map(new PoseSample(Vec3.ZERO,still,1),1);
                    h.assertTrue(previous.withinStep(rejected,1e-8),"rejected turn committed");
                    motion.resolve(true);
                    q=motion.update(t,stage(t),12*Math.sin(.049*t),side);
                }
                h.assertTrue(q.size()==9 && q.get(4).w()==1,"bad centre");
                var map=GridLayout.TWIN.map(new PoseSample(Vec3.ZERO,q,1),1);
                h.assertTrue(map.safe() && (previous==null || previous.safeTo(map)),"strain "+limit+" "+t);
                if (previous!=null) {
                    double d=step(previous,map);
                    if (d>peak) { peak=d; at=t; }
                }
                if (t<200) idle=Math.max(idle,Math.abs(map.project(-32,.5,3).z));
                l=Math.max(l,-yaw(q.getFirst()));
                r=Math.max(r,yaw(q.getLast()));
                previous=map;
                motion.resolve(true);
            }
            LogUtils.getLogger().info("PAIRED_SWEEP limit={} yaw={}/{} idle={} peak={} at={}",limit,l,r,idle,peak,at);
            h.assertTrue(idle>3 && peak<.22 && Math.min(l,r)>limit-.5,"bad motion range "+limit+" "+peak);
        }
        h.succeed();
    }
}
