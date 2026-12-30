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
                && !RingTune.nMax(8) && !RingTune.waveAmp(2) && !RingTune.wakeAmp(0.35)
                && !RingTune.quota(new double[]{1,0,0,0,0})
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
        for (int t=500;t<=503;t++) RingWave.sweep(RingDisk.position(debris,CENTER,R,t),t);
        var lifted=FlowPath.position(debris,CENTER,R,503);
        rest=RingDisk.position(debris,CENTER,R,503);
        h.assertTrue(lifted.distanceTo(rest)>0.04 && lifted.y>rest.y,"Nearby arm did not part the ring");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringWakeLeavesFarOrbit(GameTestHelper h) {
        reset();
        var near=unit(8,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        FlowPath.Unit far=null;
        for (int i=9;i<40 && far==null;i++) {
            var candidate=unit(i,RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT));
            if (RingDisk.position(candidate,CENTER,R,600).distanceTo(RingDisk.position(near,CENTER,R,600))>RingWave.reach(R)+1)
                far=candidate;
        }
        h.assertTrue(far!=null,"No far orbit block outside wake reach");
        for (int t=596;t<=600;t++) RingWave.sweep(RingDisk.position(near,CENTER,R,t),t);
        var rest=RingDisk.position(near,CENTER,R,600);
        var farRest=RingDisk.position(far,CENTER,R,600);
        h.assertTrue(FlowPath.ingress(near,CENTER,R)<500 && FlowPath.ingress(far,CENTER,R)<500
                && FlowPath.position(near,CENTER,R,600).distanceTo(rest)>0.04
                && FlowPath.position(far,CENTER,R,600).distanceTo(farRest)<1e-6,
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

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSeismicExpiresToIdleWire(GameTestHelper h) {
        reset();
        RingWave.seismic(CENTER,CENTER.add(20,0,0),700);
        h.assertTrue(RingWave.snapshot().seismic(),"Pulse missing");
        var idle=RingWave.snapshot(700+RingWave.span()+1);
        h.assertTrue(!idle.active(),"Expired seismic stayed on the wire");
        var id=new UUID(10,11);
        var origin=new Vec3(8.5,121.5,8.5);
        var unit=new FlowPath.Unit(id,15,new Vec3(10.5,121.5,23.5),origin);
        var packet=new FlowPacket(UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),1,25,-1,1,origin,50,
                List.of(unit),List.of(),RingDisk.lagList(),idle);
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        FlowPacket.CODEC.encode(buf,packet);
        int expired=buf.readableBytes();
        buf.clear();
        FlowPacket.CODEC.encode(buf,new FlowPacket(packet.structure(),1,25,-1,1,origin,50,List.of(unit),List.of()));
        h.assertTrue(expired==buf.readableBytes(),"Expired pulse still appended a trailer");
        buf.release();
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringSweepRequiresNearbyBlock(GameTestHelper h) {
        reset();
        var debris=unit(11,RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT));
        var rest=RingDisk.position(debris,CENTER,R,800);
        var far=CENTER.add(RingDisk.extentXZ(R),0,0);
        h.assertTrue(far.distanceTo(rest)>RingWave.reach(R),"Far tip was inside wake reach");
        RingWave.sweep(far,800);
        h.assertTrue(FlowPath.position(debris,CENTER,R,800).distanceTo(rest)<1e-6,
                "Distant arm tip moved the orbit block");
        RingWave.sweep(rest,800);
        h.assertTrue(RingWave.snapshot().arm()!=null,"Nearby tip did not attach");
        RingWave.sweep(null,801);
        h.assertTrue(RingWave.snapshot().arm()==null,"Wake stayed after the arm left");
        reset();
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTuneQuotaChangesLayer(GameTestHelper h) {
        reset();
        var debris=RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT);
        int before=0;
        for (int i=0;i<64;i++) if (RingDisk.layer(new UUID(81173L*i+1,17401L*i+3),debris)==0) before++;
        h.assertTrue(RingTune.quota(new double[]{0.90,0.025,0.025,0.025,0.025}),"Quota write rejected");
        int after=0;
        for (int i=0;i<64;i++) {
            int layer=RingDisk.layer(new UUID(81173L*i+1,17401L*i+3),debris);
            h.assertTrue(layer<=2,"Quota moved debris off the inner and middle tiers");
            if (layer==0) after++;
        }
        RingTune.reset();
        h.assertTrue(after>before && after>=48,"Quota did not change live tier assignment");
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTuneParticleDistanceChangesRange(GameTestHelper h) {
        reset();
        var observer=PlayerFixture.make(h.getLevel(),"RingParticle");
        observer.setPos(CENTER.add(208,0,0));
        var unit=unit(12,(byte)0);
        int[] sent={0};
        var feed=new FlowBroadcast((player,packet) -> sent[0]++);
        feed.publish(h.getLevel(),UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),CENTER,R,900,List.of(unit),List.of(observer));
        int far=sent[0];
        h.assertTrue(RingTune.particleDistance(140),"Particle distance rejected");
        feed.publish(h.getLevel(),UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),CENTER,R,901,List.of(unit),List.of(observer));
        RingTune.reset();
        h.assertTrue(far==0 && sent[0]>far,"Particle distance did not change the detail cutoff");
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringWakeAmpKeepsFullScaleStep(GameTestHelper h) {
        reset();
        h.assertTrue(RingTune.fullScaleSafe() && RingTune.tilt(Math.toRadians(15)),"Default tune broke the R=4096 step");
        h.assertTrue(!RingTune.tilt(Math.toRadians(28)) && Math.abs(RingTune.tilt()-Math.toRadians(15))<1e-12,
                "tilt 28 was accepted");
        h.assertTrue(!RingTune.precess(2000) && RingTune.precess()==12_000,"precess 2000 was accepted");
        h.assertTrue(!RingTune.radial(4,1.8) && RingTune.radial(4)==1.36,"radial 1.8 was accepted");
        h.assertTrue(!RingTune.wakeAmp(0.35) && RingTune.wakeAmp(RingTune.WAKE_AMP_MAX),"Unsafe wake amplitude was accepted");
        h.assertTrue(!RingTune.tilt(Math.toRadians(18.5)) && Math.abs(RingTune.tilt()-Math.toRadians(15))<1e-12,
                "tilt 18.5 with seismic and wake broke the R=4096 step");
        h.assertTrue(RingTune.waveAmp(RingTune.waveAmp()) && RingTune.fullScaleSafe(),"Accepted max wake broke the R=4096 step");
        var center=new Vec3(72,1650,120);
        double scale=4096;
        double peak=0;
        for (int k=0;k<8;k++) {
            var unit=new FlowPath.Unit(new UUID(81173L*k+1,17401L*k+3),0,new Vec3(471.5,-38.5,3000.5+k),center)
                    .withLook(RingDisk.look(k%2,RingDisk.PHASE_ORBIT));
            int enter=FlowPath.ingress(unit,center,scale);
            var prev=unit.source();
            for (int t=1;t<=enter+70;t++) {
                if (t>=enter) RingWave.sweep(RingDisk.position(unit,center,scale,t),t);
                var next=FlowPath.position(unit,center,scale,t);
                peak=Math.max(peak,next.distanceTo(prev));
                prev=next;
            }
        }
        int ticks=(int)Math.ceil(RingTune.precess());
        for (int i=0;i<8;i++) {
            var unit=new FlowPath.Unit(new UUID(81173L*i+1,17401L*i+3),0,center.add(8,0,0),center)
                    .withLook(RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT));
            int enter=FlowPath.ingress(unit,center,scale);
            var prev=FlowPath.position(unit,center,scale,enter);
            for (int t=enter+1;t<=enter+ticks;t++) {
                RingWave.sweep(RingDisk.position(unit,center,scale,t),t);
                var next=FlowPath.position(unit,center,scale,t);
                peak=Math.max(peak,next.distanceTo(prev));
                prev=next;
            }
        }
        h.assertTrue(peak<1,"R=4096 step reached "+peak);
        reset();
        LogUtils.getLogger().info("FLEX_RING3 wakeAmpStep={} scale=4096",peak);
        h.succeed();
    }
}
