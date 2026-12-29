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
            final Vec3[] p=new Vec3[4];
            final boolean[][] faces=new boolean[6][64];
            final int[] front=new int[8];
            Vec3 volume=Vec3.ZERO;
            int vertices,tone;
            @Override public void vertex(double x,double y,double z,int color) {
                h.assertTrue(Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)))<=8
                        && x%2==0 && y%2==0 && z%2==0,"Off the 8x8 shell "+new Vec3(x,y,z));
                if ((vertices&3)==0) tone=color;
                h.assertTrue(color==tone && (color>>>24)==255,"Not an opaque flat pixel");
                p[vertices++&3]=new Vec3(x,y,z);
                if ((vertices&3)!=0) return;
                var e=p[1].subtract(p[0]);
                var f=p[3].subtract(p[0]);
                var area=e.cross(f);
                h.assertTrue(e.lengthSqr()==4 && f.lengthSqr()==4 && area.lengthSqr()==16
                        && p[0].add(p[2]).equals(p[1].add(p[3])),"Not a two-block square");
                int axis=area.x!=0?0:area.y!=0?1:2;
                int side=area.x+area.y+area.z>0?1:0;
                for (var point:p) h.assertTrue(area.dot(point)==32,"Internal face or wrong winding");
                var corner=new double[]{p[0].x,p[0].y,p[0].z};
                int u=(axis+2-side)%3,v=3-u-axis;
                int a=(int)(corner[u]+8)/2,b=(int)(corner[v]+8)/2;
                h.assertTrue(a<8 && b<8 && !faces[axis*2+side][8*b+a],"Duplicate or reversed pixel");
                faces[axis*2+side][8*b+a]=true;
                if (axis==2 && side==1 && (color>>8&255)>105) front[b]|=1<<a;
                volume=volume.add(area.multiply(p[0]));
            }
        }
        var shell=new Shell();
        StormShotShape.emit(shell);
        for (var side:shell.faces) for (boolean pixel:side) h.assertTrue(pixel,"Hole in a face");
        h.assertTrue(shell.volume.equals(new Vec3(4096,4096,4096)) && shell.vertices==6*64*4
                && StormShotShape.faces()==6*64,"Broken cube "+shell.volume);
        // Preserve the silhouette at distance without fixing the palette or each pixel.
        int eyes=shell.front[3],teeth=shell.front[1];
        h.assertTrue(Integer.bitCount(eyes & ~(eyes<<1))==2 && Integer.bitCount(eyes)>=4
                && Integer.bitCount(teeth & ~(teeth<<1))==1 && Integer.bitCount(teeth)>=4
                && shell.front[2]==0 && shell.front[4]==0 && shell.front[0]!=0 && (shell.front[0]&~teeth)==0,"Lost low-set eyes, dark gap or single row of teeth");
        LogUtils.getLogger().info("STORM_SHOT_VIEW shell={} faces={} width=16 pixelGrid=8x8",
                shell.volume.x,StormShotShape.faces());
        h.succeed();
    }
}
