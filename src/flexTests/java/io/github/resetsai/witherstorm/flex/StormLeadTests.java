package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDischarge;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormLeadTests {
    private static final Vec3 INITIAL=new Vec3(75.5,268.475,1341.5);
    private static final Vec3 CENTER=new Vec3(86.5,279.5,1341.5);

    private static StormLead window(double speed,int fault) {
        var path=new StormLead(INITIAL);
        for (int i=1;i<=8;i++) {
            var p=INITIAL.add(i*4*speed,0,0);
            if (i==5) {
                if (fault==1) continue;
                if (fault==2) path.sample(i*4,p,false);
                if (fault==3) p=p.add(0,1,0);
                if (fault==4) p=p.add(Double.NaN,0,0);
                if (fault==5) p=p.add(7,0,0);
            }
            if (i>=6 && fault==6) p=INITIAL.add((10-i)*4*speed,0,0);
            path.sample(i*4,p,fault==7 && i==2);
        }
        return path;
    }

    @GameTest(template="joint")
    public static void requireContinuousVisibleMotion(GameTestHelper test) {
        var path=window(.171,0);
        test.assertTrue(new BlockPos(89,268,1341).equals(path.predict(CENTER,20,10.8)),
                "Measured transverse path led to the wrong cell");
        for (int i=1;i<=7;i++)
            test.assertTrue(window(.171,i).predict(CENTER,20,10.8)==null,"Invalid observation "+i+" led a shot");
        for (double s:new double[]{0,.05,.30,.80,Double.NaN})
            test.assertTrue(window(s,0).predict(CENTER,20,11)==null,"Idle, teleport or excessive correction "+s);
        test.assertTrue(new StormLead(INITIAL).predict(CENTER,20,11)==null
                && path.predict(CENTER,10,11)==null && path.predict(CENTER,25,11)==null
                && path.predict(CENTER,20,9)==null && path.predict(CENTER,20,25)==null
                && path.predict(CENTER,20,Double.NaN)==null,"Out-of-window correction");
        test.succeed();
    }

    private static StormPacket replay(GameTestHelper test,StormPacket state) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),test.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            StormPacket.CODEC.encode(b,state);
            var copy=StormPacket.CODEC.decode(b);
            test.assertTrue(!b.isReadable() && copy.cue().equals(state.cue()) && copy.prior().equals(state.prior()),
                    "Lost wind-up over the wire");
            return copy;
        } finally { b.release(); }
    }

    @GameTest(template="joint",timeoutTicks=160)
    public static void sameClockSameMountBeforeRelease(GameTestHelper test) {
        var rig=StormAssets.load().join();
        Vector3d[] initial={new Vector3d(-371.5,-306.5,1100.5),new Vector3d(-4.5,-491.5,1181.5),
                new Vector3d(358.5,-360.5,1117.5)};
        for (int h=0;h<3;h++) {
            long t=610+57*h;
            var p=initial[h];
            var q=new Vector3d(p).add(h==2?-14:14,0,0);
            var first=StormDischarge.plan(rig,h,p,t,73);
            var last=StormDischarge.plan(rig,h,q,t,first.seed());
            test.assertTrue(last!=null && StormScore.sameMount(first,last),"Shoulder changed "+h);
            var id=UUID.randomUUID();
            var state=new StormPacket(id,t+33,BlockPos.ZERO,1,StormPacket.Mode.LIVE,t-100,first,last);
            var wire=replay(test,state);
            var prior=first;
            for (int i=0;i<=160;i++) {
                double tick=t+32+i*.25;
                var bearing=wire.current(tick);
                test.assertTrue(state.sample(rig,tick).head(h).equals(wire.sample(rig,tick).head(h))
                        && bearing.start()==t && bearing.lead()==h && bearing.seed()==first.seed(),
                        "Clock or rig drift in head "+h);
                double step=Math.hypot(bearing.yaw()-prior.yaw(),bearing.pitch()-prior.pitch());
                test.assertTrue(step<=.073 && (tick>t+40 || first.equals(bearing))
                        && (tick<t+66 || last.equals(bearing)), "Bearing jump at "+tick);
                prior=bearing;
            }
            var release=rig.frame(wire.sample(rig,t+72));
            test.assertTrue(StormDischarge.aligned(release,last,q) && !StormDischarge.aligned(release,last,p)
                    && StormDischarge.outlet(release,h),"Deformed outlet did not match led aim");
            var before=rig.frame(wire.sample(rig,t+48));
            var stop=replay(test,new StormPacket(id,t+48,BlockPos.ZERO,1,StormPacket.Mode.LIVE,t-100,
                    wire.current(t+48),StormScore.withdraw(t+48,h)));
            var after=rig.frame(stop.sample(rig,t+48));
            test.assertTrue(before.forward(h).distance(after.forward(h))<1.e-7
                    && StormDischarge.mouth(before,h).distance(StormDischarge.mouth(after,h))<1.e-7
                    && after.action().head(h).power()==0,"Release snapped to the future bearing");
        }
        test.succeed();
    }

    private static StormScore.Cue cue(long t,int head,double y,double p,long seed) {
        return new StormScore.Cue(StormScore.Beat.PULL,t,head,y,p,11+2*head,seed);
    }

    @GameTest(template="joint")
    public static void cannotBorrowAnotherMotion(GameTestHelper test) {
        var a=cue(300,1,-2,0,10);
        for (var b:new StormScore.Cue[]{cue(300,0,-2,0,10),cue(301,1,-2,0,10),
                cue(300,1,-2,0,11),cue(300,1,1.5,0,10),cue(300,1,-5,3,10),
                new StormScore.Cue(StormScore.Beat.PULL,300,1,-2,0,-1,10),StormScore.idle()}) {
            test.assertTrue(!StormScore.sameMount(a,b) && StormScore.bearing(348,a,b)==b,
                    "Borrowed another track or crossed the shoulder stop");
        }
        test.succeed();
    }
}
