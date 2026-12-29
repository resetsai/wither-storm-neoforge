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
    public static void frozenFlightKeepsConfirmedEndpoint(GameTestHelper h) {
        var id=UUID.randomUUID();
        var track=new StormShotTrack();
        var launch=new Vec3(115,280,1155);
        var speed=new Vec3(0,0,16);
        // Observed with /tick step 77. Six accepted samples arrived
        // during two client ticks, with no fractional frame at the end.
        for (int age=0;age<=5;age++) {
            var message=new StormShotPacket(id,1130+age,age,1,FLYING,
                    launch,launch.add(speed.scale(age)),speed,8,null);
            track.accept(roundTrip(h,message),age<4?1126:1136);
        }
        var latest=track.sample(1,1136,1135);
        h.assertTrue(latest!=null && latest.age()==5 && latest.center().equals(launch.add(0,0,80)),
                "Frozen rendering lagged a full accepted segment");
        h.assertTrue(latest.equals(track.sample(1,1136,1135)) && latest.equals(track.sample(1,1135)),
                "Unfreezing or a clock correction rewound the shot");
        h.assertTrue(track.sample(1,1141,1140)==null && track.sample(1,1139,1138)==null,
                "Frozen view resurrected an expired shot");
        // A second recording used one receipt tick for all six samples.
        // The client overshot and then corrected while the server stayed at 1702.
        track.reset();
        for (int age=0;age<=5;age++) track.accept(roundTrip(h,new StormShotPacket(
                id,1697+age,age,1,FLYING,launch,launch.add(speed.scale(age)),speed,8,null)),1694);
        for (double now:new double[]{1704.52,1712.64,1709.64,1703}) {
            h.assertTrue(latest.equals(track.sample(1,now,1702)),"Clock correction lost flight at "+now);
        }
        h.assertTrue(latest.equals(track.sample(1,1724.04,1686)),
                "A slower stage heartbeat must not erase a later projectile update");
        h.assertTrue(latest.equals(track.sample(1,1703,1702)),"Server time correction lost held shot");
        h.assertTrue(latest.equals(track.sample(1,1703.125)) && track.sample(1,1706.25)==null,
                "Unfreeze rewound or extended the held flight");
        track.accept(roundTrip(h,new StormShotPacket(id,1703,6,1,HIT,launch,
                launch.add(0,0,87),speed,8,launch.add(0,0,95))),1706);
        h.assertTrue(track.sample(1,1706,1703).hit().equals(launch.add(0,0,95))
                && track.sample(1,1714,1711)==null,"Frozen impact must stop at real contact and expire");
        track.reset();
        h.assertTrue(track.sample(1,1706,1703)==null,"Cleared flight survived a world change");
        h.succeed();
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
        track.reset();
        for (int age=0;age<=12;age++) {
            for (int eye=0;eye<3;eye++) {
                var launch=a.add(eye*64,0,0);
                var msg=new StormShotPacket(new UUID(9,eye+1),230+age,age,eye,FLYING,
                        launch,launch.add(speed.scale(age)),speed,8,null);
                track.accept(roundTrip(h,msg),72+age);
                var instant=track.sample(eye,72.5+age);
                var frozen=track.sample(eye,72.5+age);
                h.assertTrue(instant!=null && instant.equals(frozen)
                        && instant.center().equals(launch.add(speed.scale(Math.max(0,age-.5)))),
                        "Skipped a confirmed flight sample at "+(72+age));
            }
        }
        h.assertTrue(track.sample(1,89)==null,"Stale sample survived missing packets");
        boolean rejected=false;
        try {
            new StormShotPacket(id,230,0,1,HIT,a,a,speed,8,contact);
        } catch (IllegalArgumentException expected) { rejected=true; }
        h.assertTrue(rejected,"Accepted a contact beyond the box");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void mouthUsesSameDepth(GameTestHelper h) {
        var local=new org.joml.Matrix4f();
        int checked=0;
        for (float far:new float[]{128,512,16384}) {
            var p=new org.joml.Matrix4f().perspective(1.13f,16f/9,.05f,far);
            var original=new org.joml.Matrix4f(p);
            for (float z:new float[]{-.125f,-22,-95,-128,-191,-311,-4321,-8192}) {
                for (int x=-8;x<=8;x+=2) for (int y=-8;y<=-4;y+=2) {
                    var q=StormDepth.project(p,new org.joml.Vector3f(x,y,z));
                    int n=StormDepth.band(p,-z);
                    if (n>1) StormDepth.subrange(p,n,local);
                    var a=p.transform(new org.joml.Vector4f(q,1));
                    var b=(n==1?p:local).transform(new org.joml.Vector4f(q,1));
                    double originalDepth=.5+.5*a.z/a.w;
                    double pixelDepth=1.-(.5-.5*b.z/b.w)/n;
                    h.assertTrue(a.x==b.x && a.y==b.y && a.w==b.w && b.z>=-b.w
                            && Math.abs(originalDepth-pixelDepth)<1.2e-7,
                            "Inconsistent clip coordinates or depth at "+z);
                    checked++;
                }
            }
            // Three simultaneous mouth strips. A near body can cross the camera
            // plane while the second and third are fully visible downrange.
            int mask=0;
            for (double centre:new double[]{8,16.5,250})
                mask|=StormDepth.band(p,centre-16);
            h.assertTrue(mask==(1|4|64) && Integer.bitCount(mask)==3,
                    "Mixed near/far shots must retain independent depth bands");
            h.assertTrue(StormDepth.band(p,Double.NaN)==1 && StormDepth.band(p,0)==1,
                    "Unknown distance was remapped");
            h.assertTrue(p.equals(original),"Mutated the world projection");
        }
        h.assertTrue(StormDepth.band(new org.joml.Matrix4f(),100)==1
                && StormDepth.band(local,-1)==1,"Unsafe projection changed");
        LogUtils.getLogger().info("STORM_SHOT_DEPTH clipChecks={}",checked);
        h.succeed();
    }

    @GameTest(template="joint")
    public static void cameraFacingPlanesStayConservative(GameTestHelper h) {
        var p=new org.joml.Matrix4f().perspective((float)Math.toRadians(46),16f/9,.05f,128);
        var view=new org.joml.Matrix4f().rotateY(.17f).rotateX(.2f).translate(-1,-2,.25f);
        var scratch=new org.joml.Matrix4f();
        var eye=new org.joml.Vector3f();
        h.assertTrue(StormDepth.eye(p,view,scratch,eye) && eye.distance(1,2,-.25f)<1e-5,"View shift");
        h.assertTrue(!StormDepth.eye(new org.joml.Matrix4f(),view,scratch,eye)
                && !StormDepth.eye(new org.joml.Matrix4f(p).m30(.02f),view,scratch,eye)
                && !StormDepth.eye(p,new org.joml.Matrix4f(view).scale(-1,1,1),scratch,eye)
                && !StormDepth.eye(p,new org.joml.Matrix4f().zero(),scratch,eye),"Nonstandard view");
        double[] coords={-3000,-8.5,-8,-7.99999,0,7.99999,8,8.5,3000};
        for (double x:coords) for (double y:coords) for (double z:coords) {
            int mask=StormShotShape.visible(x,y,z,8);
            double[] signed={-x,x,-y,y,-z,z};
            for (int i=0;i<6;i++) if (signed[i]>=8)
                h.assertTrue((mask&1<<i)!=0,"Lost a facing or edge-on plane");
        }
        h.assertTrue(StormShotShape.visible(0,0,0,8)==StormShotShape.ALL
                && StormShotShape.visible(0,0,8,8)==StormShotShape.ALL
                && StormShotShape.visible(0,0,19,8)==StormShotShape.FRONT_BIT
                && StormShotShape.visible(-12,0,-100,8)==17
                && StormShotShape.visible(19,11,-90,8)==26,"Hidden plane");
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
        // The engine-supplied strip must replace pixels, not cover an underlying shell.
        var split=new Shell();
        StormShotShape.emit(split,false);
        int solid=split.vertices;
        int n=StormShotShape.NATIVE_ROWS;
        h.assertTrue(n>0 && n<=8 && solid==(384-8*n)*4,"Incorrect strip extent");
        for (int i=0;i<64;i++)
            h.assertTrue(split.faces[5][i]==(i>=8*n),"The boundary cuts the wrong row");
        StormShotShape.emit((x,y,z,ignored)->{
            h.assertTrue(z==8 && y<=-8+2*n,"Textured pixel outside contact face");
            h.assertTrue(StormShotShape.u(x)*64==12+x*.5 && StormShotShape.v(y)*64==47-y*.5,
                    "UV not anchored to the corresponding leading face");
            split.vertex(x,y,z,-1);
        },true);
        for (var side:split.faces) for (boolean pixel:side) h.assertTrue(pixel,"Hole after material switch");
        h.assertTrue(split.volume.equals(shell.volume) && split.vertices==shell.vertices,
                "Renderer and fallback no longer cover the same shell");
        for (int mask=1;mask<=StormShotShape.ALL;mask++) {
            if (mask!=StormShotShape.ALL && (mask&(mask>>1)&0b010101)!=0) continue;
            boolean front=(mask&StormShotShape.FRONT_BIT)!=0;
            var cut=new Shell();
            StormShotShape.solid(cut,mask,front);
            if (front) StormShotShape.emit((x,y,z,argb)->cut.vertex(x,y,z,-1),true);
            for (int f=0;f<6;f++) for (boolean pixel:cut.faces[f])
                h.assertTrue(pixel==((mask&1<<f)!=0),"Missing or hidden face after strip split");
            h.assertTrue(cut.vertices==Integer.bitCount(mask)*256,"Extra geometry after culling");
        }
        LogUtils.getLogger().info("STORM_SHOT_VIEW shell={} faces={} width=16 pixelGrid=8x8 nativeStrip={}",
                shell.volume.x,StormShotShape.faces(),(split.vertices-solid)/4);
        h.succeed();
    }
}
