package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormShotPacket.Phase.*;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormShotViewTests {
    private static StormShotPacket roundTrip(GameTestHelper h,StormShotPacket sample) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            StormShotPacket.CODEC.encode(b,sample);
            int size=b.readableBytes();
            var copy=StormShotPacket.CODEC.decode(b);
            h.assertTrue(sample.equals(copy) && !b.isReadable() && size<=132,"Projectile packet "+size);
            return copy;
        } finally { b.release(); }
    }

    @GameTest(template="joint")
    public static void realShotPositionsOnly(GameTestHelper h) {
        var id=UUID.randomUUID();
        var a=new Vec3(29_895_001.25,172,-12_114_992.375);
        var speed=new Vec3(0,0,16);
        var send=new StormShotPacket(id,230,0,1,FLYING,a,a,speed,8,null);
        var flight=new StormShotPacket(id,231,1,1,FLYING,a,a.add(speed),speed,8,null);
        var contact=a.add(0,0,27.625);
        var last=new StormShotPacket(id,232,2,1,HIT,a,contact,speed,8,contact.add(8,0,8));
        var track=new StormShotTrack();
        track.accept(roundTrip(h,send),10);
        h.assertTrue(track.sample(1,10.75).center().equals(a),"Lost the real launch point");
        track.accept(roundTrip(h,flight),11);
        track.accept(send,11);
        h.assertTrue(track.sample(1,11.5).center().equals(a.add(0,0,8)),"Late frame rewound flight");
        track.accept(roundTrip(h,last),12);
        track.accept(flight,13);
        h.assertTrue(track.sample(1,12.5).center().equals(a.add(0,0,21.8125))
                && track.sample(1,12.5).hit()==null,"Did not finish final partial step");
        h.assertTrue(track.sample(1,13).center().equals(contact) && last.hit().equals(track.sample(1,13).hit()),
                "Impact was extrapolated or anchor replaced");
        h.assertTrue(track.sample(1,20)==null && track.sample(0,11)==null,"Leaking trail");
        track.accept(roundTrip(h,StormShotPacket.clear(234)),20);
        track.accept(last,21);
        h.assertTrue(track.sample(1,21)==null,"Late shot after stop");
        track.reset();
        track.accept(roundTrip(h,flight),44);
        track.accept(roundTrip(h,new StormShotPacket(id,232,1,1,END,a,a.add(speed),speed,8,null)),45);
        h.assertTrue(track.sample(1,45)==null,"Cancelled flight ignited");
        boolean rejected=false;
        try {
            new StormShotPacket(id,230,0,1,HIT,a,a,speed,8,contact);
        } catch (IllegalArgumentException expected) { rejected=true; }
        h.assertTrue(rejected,"Accepted a contact beyond the box");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void closedEmberShell(GameTestHelper h) {
        class Shell implements StormShotShape.Sink {
            Vec3[] p=new Vec3[4];
            Vec3 volume=Vec3.ZERO;
            int vertices,flames;
            @Override public void vertex(double x,double y,double z,int color) {
                h.assertTrue(Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)))<=8,"Corner outside accepted AABB");
                p[vertices++&3]=new Vec3(x,y,z);
                if ((vertices&3)!=0) return;
                var area=p[1].subtract(p[0]).cross(p[3].subtract(p[0]));
                h.assertTrue(area.lengthSqr()>0 && p[0].add(p[2]).equals(p[1].add(p[3])),"Folded face");
                volume=volume.add(area.multiply(p[0]));
                if (area.z>0 && (color>>>16&255)>220) flames+=Math.round((float)area.z);
            }
        }
        var shell=new Shell();
        StormShotShape.emit(shell,1);
        h.assertTrue(shell.volume.equals(new Vec3(3190,3190,3190)) && shell.vertices==StormShotShape.faces()*4
                && shell.flames==16,"Broken shell or covered vents");
        LogUtils.getLogger().info("STORM_SHOT_VIEW shell={} faces={} vents={}",shell.volume.x,
                StormShotShape.faces(),shell.flames);
        h.succeed();
    }
}
