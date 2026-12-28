package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.Collections;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamLinkTests {
    private static final UUID ID=UUID.fromString("6cbee89d-b76a-4666-aa92-9012863dc11c");

    private static BeamLink.Packet roundTrip(GameTestHelper h,BeamLink.Packet p) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            BeamLink.Packet.CODEC.encode(b,p);
            var result=BeamLink.Packet.CODEC.decode(b);
            h.assertTrue(!b.isReadable() && result.equals(p),"inconsistent beam packet");
            return result;
        } finally { b.release(); }
    }

    private static HeadMotion.Pose result(HeadMotion.Phase phase) {
        return new HeadMotion.Pose(0,0,0,10,26,.8,false,phase==HeadMotion.Phase.FIRE ? .92 : 0,phase);
    }

    @GameTest(template="joint",batch="body_sight")
    public static void delayedLight(GameTestHelper h) {
        var sender=new BeamLink();
        var screen=new BeamLink.Screen();
        var body=GridLayout.BODY;
        var cells=CellGrid.of(body.min(),body.max(),
                p->(p.equals(BodySight.EMITTER)?Blocks.AMETHYST_BLOCK:Blocks.AIR).defaultBlockState());
        var fired=result(HeadMotion.Phase.FIRE);
        Replica view=null;
        BeamLink.Packet previous=null;
        int count=0;
        double max=0;
        for (int version=1;version<=12;version++) {
            var pose=new PoseSample(new Vec3(-7+.015*version,160,20),Collections.nCopies(9,new Quaterniond()),1,
                    new BodyAngles(3+.3*version,-3+.19*version,-.08*version,10,26));
            var frame=FramePacket.between(ID,version,-1,1,body,pose,1,null,null,cells);
            var old=view;
            view=Replica.next(h.getLevel(),frame,view);
            h.assertTrue(old==null || view.previous==old.grid,"missing interpolation");
            var from=BodySight.mouth(view.grid.map);
            var axis=BodySight.axis(view.grid.map);
            double d=version<6 ? 42 : 11;
            var ray=new BodySight.Ray(from,axis,from.add(axis.scale(d)),null,true);
            var next=sender.capture(ID,version,ray,version<=2 ? result(HeadMotion.Phase.CHARGE)
                    : version==9 ? result(HeadMotion.Phase.HIT) : version==10 ? null : fired);
            h.assertTrue(screen.sample(view,0)==null,"visual leaked into an unmatched frame");
            screen.accept(view,roundTrip(h,next));
            if (previous!=null) screen.accept(view,previous);
            if (version==10) {
                h.assertTrue(screen.sample(view,.5)==null,"off ignored");
                h.assertTrue(sender.capture(ID,version,ray,fired)==null,"resurrected same frame");
            } else {
                if (version==11) h.assertTrue(next.pulse()!=previous.pulse() && next.age()==0,"stale re-entry");
                if (version==3) h.assertTrue(next.age()==0 && next.pulse()==previous.pulse(),"warm-up discontinuity");
                if (version==9) h.assertTrue(next.kind()==BeamLink.Kind.DECAY,"no decay");
                for (int step=0;step<=20;step++) {
                    double t=step/20.;
                    var sample=screen.sample(view,t);
                    var map=view.renderMap(t);
                    var offset=sample.end().subtract(sample.start());
                    max=Math.max(max,sample.start().distanceTo(map.project(6.5,17.5,1)));
                    max=Math.max(max,offset.normalize().distanceTo(BodySight.axis(map)));
                    h.assertTrue(offset.length()<=d+1e-8,"ray past new blocker");
                    count++;
                }
            }
            previous=next;
        }
        var hidden=Replica.next(h.getLevel(),FramePacket.hide(ID,12),view);
        h.assertTrue(screen.sample(hidden,.5)==null,"hide failed");
        for (int i=0;i<4;i++) screen.tick(view);
        h.assertTrue(screen.sample(view,.5)==null && max<1e-10,"ghost beam or drift "+max);
        for (double invalid:new double[]{Double.NaN,-1,49,Double.POSITIVE_INFINITY}) {
            try {
                new BeamLink.Packet(ID,1,1,BeamLink.Kind.FIRING,1,1,invalid);
                h.fail("invalid range accepted");
            } catch (DecoderException expected) { }
        }
        LogUtils.getLogger().info("BEAM_LINK samples={} maxDrift={} clipping=true rapidRestart=true",count,max);
        h.succeed();
    }
}
