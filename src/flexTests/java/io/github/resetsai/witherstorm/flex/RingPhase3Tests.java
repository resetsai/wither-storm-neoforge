package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Ring Phase 3 coding slice: seismic wave, arm wake, and bounded art-tuning knobs. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingPhase3Tests {
    private static final Vec3 CENTER=new Vec3(40.5,80.5,12.5);
    private static final double R=50;

    private static FlowPath.Unit unit(int i,byte look) {
        var id=new UUID(81173L*i+1,17401L*i+3);
        return new FlowPath.Unit(id,100,CENTER.add(8,0,0),CENTER).withLook(look);
    }

    private static void reset() {
        RingWave.clear();
        RingTune.reset();
        RingDisk.clear();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTuneBounds(GameTestHelper h) {
        reset();
        h.assertTrue(RingTune.nMax()==256 && RingTune.coolTicks()==240 && RingTune.shrinkTicks()==8
                && !RingTune.nMax(8) && !RingTune.waveAmp(2) && !RingTune.quota(new double[]{1,0,0,0,0})
                && RingTune.nMax(300) && RingTune.nMax()==300,"Tuning bounds failed");
        double sum=0;
        for (int i=0;i<RingDisk.LAYERS;i++) sum+=RingTune.quota(i);
        h.assertTrue(Math.abs(sum-1)<1e-9 && RingTune.particleDistance()>=48,"Quota or particle threshold drifted");
        RingTune.reset();
        LogUtils.getLogger().info("FLEX_RING3 tune=ok nMax=256");
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTuneColorCurve(GameTestHelper h) {
        reset();
        int early=RingDisk.tint(RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT),0);
        h.assertTrue(RingTune.coolTicks(80),"Cool curve rejected");
        int cooled=RingDisk.tint(RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT),80);
        h.assertTrue(early!=cooled && RingDisk.drawScale(RingDisk.look(0,RingDisk.PHASE_EVICTING))==RingTune.shatterScale(),
                "Color or shatter knob did not reach the disk");
        RingTune.reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSeismicInnerFirst(GameTestHelper h) {
        reset();
        var debris=unit(1,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        var attracted=unit(2,RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT));
        h.assertTrue(RingDisk.layer(debris.id(),debris.look())<=1 && RingDisk.layer(attracted.id(),attracted.look())>=3,
                "Fixture layers wrong");
        var hit=RingDisk.position(debris,CENTER,R,120);
        RingWave.seismic(CENTER,hit,120);
        var inner=RingWave.offset(debris,CENTER,R,132);
        var outer=RingWave.offset(attracted,CENTER,R,132);
        h.assertTrue(inner.length()>0.02 && outer.length()<inner.length(),"Wave did not start on the inner tier");
        reset();
        LogUtils.getLogger().info("FLEX_RING3 seismicInner={} outer={}",inner.length(),outer.length());
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSeismicMovesOutward(GameTestHelper h) {
        reset();
        var attracted=unit(4,RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT));
        int layer=RingDisk.layer(attracted.id(),attracted.look());
        RingWave.seismic(CENTER,CENTER.add(R,0,0),200);
        var early=RingWave.offset(attracted,CENTER,R,201);
        var later=RingWave.offset(attracted,CENTER,R,200+layer*RingWave.LAYER_DELAY+8);
        h.assertTrue(early.length()<0.02 && later.length()>0.02,"Outer tier did not wait for the wave");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSeismicDecays(GameTestHelper h) {
        reset();
        var debris=unit(5,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        RingWave.seismic(CENTER,RingDisk.position(debris,CENTER,R,300),300);
        var peak=RingWave.offset(debris,CENTER,R,308);
        var gone=RingWave.offset(debris,CENTER,R,300+RingWave.LIFE+RingDisk.LAYERS*RingWave.LAYER_DELAY+2);
        h.assertTrue(peak.length()>0.02 && gone.length()<1e-6,"Seismic wave did not decay");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSeismicStepBound(GameTestHelper h) {
        reset();
        var debris=unit(6,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        RingWave.seismic(CENTER,RingDisk.position(debris,CENTER,R,400),400);
        double peak=0;
        var prev=FlowPath.position(debris,CENTER,R,400);
        for (int t=401;t<=460;t++) {
            var next=FlowPath.position(debris,CENTER,R,t);
            peak=Math.max(peak,next.distanceTo(prev));
            prev=next;
        }
        h.assertTrue(peak<1,"Seismic step exceeded full-scale bound");
        reset();
        LogUtils.getLogger().info("FLEX_RING3 seismicStep={}",peak);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringWakePartsNearby(GameTestHelper h) {
        reset();
        var debris=unit(7,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        var rest=RingDisk.position(debris,CENTER,R,500);
        RingWave.sweep(rest,500);
        var lifted=FlowPath.position(debris,CENTER,R,500);
        h.assertTrue(lifted.distanceTo(rest)>0.04 && lifted.y>rest.y,"Nearby arm did not part the ring");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringWakeLeavesFarOrbit(GameTestHelper h) {
        reset();
        var near=unit(8,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        var far=unit(9,RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT));
        var rest=RingDisk.position(near,CENTER,R,520);
        var farRest=RingDisk.position(far,CENTER,R,520);
        RingWave.sweep(rest,520);
        h.assertTrue(FlowPath.position(near,CENTER,R,520).distanceTo(rest)>0.04
                && FlowPath.position(far,CENTER,R,520).distanceTo(farRest)<1e-6,
                "Wake moved a far orbit block");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringWakeKeepsContinuity(GameTestHelper h) {
        reset();
        var debris=unit(10,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        var rest=RingDisk.position(debris,CENTER,R,540);
        double peak=0;
        Vec3 prev=null;
        for (int t=540;t<=560;t++) {
            RingWave.sweep(rest.add((t-540)*0.15,0,0),t);
            var next=FlowPath.position(debris,CENTER,R,t);
            if (prev!=null) peak=Math.max(peak,next.distanceTo(prev));
            prev=next;
        }
        h.assertTrue(peak<1,"Wake broke the orbital step bound");
        reset();
        LogUtils.getLogger().info("FLEX_RING3 wakeStep={}",peak);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringPulseIdleKeepsLegacyWire(GameTestHelper h) {
        reset();
        var id=new UUID(10,11);
        var origin=new Vec3(8.5,121.5,8.5);
        var unit=new FlowPath.Unit(id,15,new Vec3(10.5,121.5,23.5),origin);
        var packet=new FlowPacket(UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),1,25,-1,1,origin,50,List.of(unit),List.of());
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        FlowPacket.CODEC.encode(buf,packet);
        int idle=buf.readableBytes();
        var decoded=FlowPacket.CODEC.decode(buf);
        h.assertTrue(decoded.equals(packet) && !buf.isReadable() && idle<200,"Idle pulse changed the legacy packet");
        buf.release();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringPulseTrailerRoundTrip(GameTestHelper h) {
        reset();
        RingWave.seismic(CENTER,CENTER.add(20,0,0),600);
        RingWave.sweep(CENTER.add(30,4,0),600);
        var id=new UUID(10,11);
        var origin=new Vec3(8.5,121.5,8.5);
        var unit=new FlowPath.Unit(id,15,new Vec3(10.5,121.5,23.5),origin);
        var packet=new FlowPacket(UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),1,25,-1,1,origin,50,
                List.of(unit),List.of(),RingDisk.lagList(),RingWave.snapshot());
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        FlowPacket.CODEC.encode(buf,packet);
        int size=buf.readableBytes();
        var decoded=FlowPacket.CODEC.decode(buf);
        h.assertTrue(decoded.equals(packet) && !buf.isReadable() && size<200,"Active pulse broke wire or budget");
        buf.release();
        reset();
        LogUtils.getLogger().info("FLEX_RING3 pulseBytes={}",size);
        h.succeed();
    }

    private abstract static class Test extends RingLifecycleTests.Fixture {
        Test(GameTestHelper helper,int i) { super(helper,i); }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringStrikeEmitsSeismic(GameTestHelper h) {
        new Test(h,641) {
            @Override boolean step(VolumeAccess ctx,int t) {
                reset();
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                owner.tick(world,point,50);
                h.assertTrue(owner.strike(world,row.id(),Vec3.ZERO) && RingWave.snapshot().seismic(),
                        "Strike did not emit a seismic pulse");
                conserved(owner);
                reset();
                LogUtils.getLogger().info("FLEX_RING3 strikePulse=1");
                return true;
            }
        }.run(420);
    }
}
