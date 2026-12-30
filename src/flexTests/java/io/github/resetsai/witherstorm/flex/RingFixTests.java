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

/** Minimal reproductions for the four ring defects found after Phase 3. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingFixTests {
    private static final Vec3 CENTER=new Vec3(40.5,80.5,12.5);
    private static final double R=50;

    private static void reset() {
        RingWave.clear();
        RingTune.reset();
        RingDisk.clear();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringMiddleLayerHasSources(GameTestHelper h) {
        reset();
        var debris=RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT);
        var attracted=RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT);
        int debrisInner=0, debrisMid=0, attractedOuter=0, attractedMid=0;
        for (int i=0;i<128;i++) {
            var id=new UUID(81173L*i+1,17401L*i+3);
            int d=RingDisk.layer(id,debris);
            int a=RingDisk.layer(id,attracted);
            h.assertTrue(d<=2 && a>=2,"Source left the preferred half of the disk");
            if (d<=1) debrisInner++;
            if (d==2) debrisMid++;
            if (a>=3) attractedOuter++;
            if (a==2) attractedMid++;
        }
        h.assertTrue(debrisMid>0 && attractedMid>0,"Middle tier has no real material source");
        h.assertTrue(debrisInner>debrisMid && attractedOuter>attractedMid,
                "Inner debris and outer attracted preference was lost");
        LogUtils.getLogger().info("FLEX_RINGFIX midDebris={} midAttracted={} inner={} outer={}",
                debrisMid,attractedMid,debrisInner,attractedOuter);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringLagSurvivesRemoteDecode(GameTestHelper h) {
        reset();
        RingDisk.follow(CENTER);
        RingDisk.follow(CENTER.add(6,0,0));
        var server=RingDisk.lagList();
        h.assertTrue(server.get(4).length()>server.get(0).length() && server.get(0).length()>0,
                "Server lag fixture did not separate layers");
        var id=new UUID(10,11);
        var origin=CENTER;
        var unit=new FlowPath.Unit(id,15,CENTER.add(8,0,0),origin);
        var packet=new FlowPacket(UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d"),1,25,-1,1,
                origin,50,List.of(unit),List.of(),server,RingWave.Pulse.NONE);
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        FlowPacket.CODEC.encode(buf,packet);
        RingDisk.clear();
        var decoded=FlowPacket.CODEC.decode(buf);
        buf.release();
        h.assertTrue(decoded.lag().equals(server),"Remote decode lost per-layer follow offsets");
        RingDisk.adopt(decoded.lag().toArray(Vec3[]::new));
        h.assertTrue(RingDisk.offset(4).distanceTo(server.get(4))<1e-9
                        && RingDisk.offset(0).distanceTo(server.get(0))<1e-9,
                "Remote client did not adopt authoritative layer lag");
        RingDisk.clear();
        LogUtils.getLogger().info("FLEX_RINGFIX lagOuter={}",server.get(4).length());
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringEvictHitMatchesScale(GameTestHelper h) {
        reset();
        var look=RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_EVICTING);
        var unit=new FlowPath.Unit(new UUID(21,22),100,CENTER.add(8,0,0),CENTER).withLook(look);
        float scale=RingDisk.drawScale(look);
        h.assertTrue(scale<1f,"Evicting cube was not shrunk");
        var at=FlowPath.position(unit,CENTER,R,180);
        var beside=at.add(scale*.5+.08,0,0);
        var miss=FlowPath.pick(List.of(unit),CENTER,R,180,beside.add(0,0,-2),beside.add(0,0,2));
        var hit=FlowPath.pick(List.of(unit),CENTER,R,180,at.add(0,0,-2),at.add(0,0,2));
        h.assertTrue(hit!=null && hit.id().equals(unit.id()) && Math.abs(hit.size()-scale)<1e-6,
                "Shrunk cube lost its own hit");
        h.assertTrue(miss==null,"Ray beside the shrunk cube still hit adjacent air");
        LogUtils.getLogger().info("FLEX_RINGFIX evictScale={} miss=ok",scale);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringFogKeepsNearRingVisible(GameTestHelper h) {
        reset();
        h.assertTrue(RingSight.visible(81,48,RingTune.seeDistance()),
                "Nearest ring cube at 81 was hidden by 48-block fog");
        h.assertTrue(!RingSight.visible(RingTune.seeDistance()+8,48,RingTune.seeDistance()),
                "See-distance cutoff did not hide a farther cube");
        h.assertTrue(RingTune.seeDistance(160) && RingSight.visible(120,48,RingTune.seeDistance()),
                "See-distance write did not extend visibility");
        h.assertTrue(!RingTune.seeDistance(16),"Unsafe see-distance was accepted");
        RingTune.reset();
        h.assertTrue(RingTune.seeDistance()>=96,"Default see-distance fell back below the observed 81-block ring");
        LogUtils.getLogger().info("FLEX_RINGFIX see={} fogEnd=48 near=81",RingTune.seeDistance());
        h.succeed();
    }
}
