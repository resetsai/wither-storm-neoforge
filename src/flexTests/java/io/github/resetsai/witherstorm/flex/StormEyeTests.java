package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeMask.*;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.BitSet;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormEyeTests {
    @GameTest(template="joint")
    public static void apertureIsAuthored(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var v=rig.design().volume();
        var layout=new StormEyeLayout(rig,StormEyeLayout.REGIONS[1]);
        var chart=StormMouth.of(rig,HEAD);
        var seen=new BitSet();
        int[] bands={5,11,14,15};
        for (var patch:chart.patches) {
            int y=Math.round(patch.a().y())-413;
            int z=Math.round(patch.a().z())+1011;
            for (int i=Math.round(patch.a().x());i<patch.b().x();i++) {
                int x=i+26;
                int p=pixel(x,y);
                h.assertTrue(slot(x,y,z)>=0 && !seen.get(p) && v.groupAt(x,y,z)==12
                        && v.stateAt(x,y,z)==bands[patch.band()] && v.stateAt(x,y,z+1)==0, "Wrong real face "+p);
                seen.set(p);
            }
        }
        h.assertTrue(seen.cardinality()==AREA && Arrays.equals(chart.count,new int[]{336,304,720,576}),
                "Changed V1 aperture");
        int count=0;
        for (int x=X;x<X+SIDE;x++) for (int y=Y;y<Y+SIDE;y++) {
            int ring=Math.max(Math.abs(2*x-51),Math.abs(2*y+827));
            for (int z=Z;z<Z+DEPTH;z++) {
                int expected;
                if (ring>39) expected=z<=1009?5:0;
                else if (ring>35) expected=z==1011?0:z==1003?5:11;
                else if (z<=1008) expected=16;
                else expected=ring<=23 && z>1009?15:14;
                h.assertTrue(v.stateAt(x,y,z)==expected && (expected==0 || v.groupAt(x,y,z)==12),
                        "V1 stepped eye material or owner changed");
                if (expected!=0) count++;
            }
        }
        h.assertTrue(count==16448 && v.palette().get(16).equals("minecraft:pearlescent_froglight[axis=z]"),
                "Core orientation or material count changed");
        // Family 12 contains both jaws. The renderer can suppress its optical
        // boost without changing *other* glass only while this remains true.
        int[] byState=new int[3];
        v.forEach(v.bounds(),(x,y,z,u,w,d,i,g)->{
            if ((g==12 || g==13) && i>=14 && i<=16)
                byState[i-14]+=(u-x)*(w-y)*(d-z);
        });
        h.assertTrue(Arrays.equals(byState,new int[]{2736,1152,7776}), "Unrelated glass in the head family");
        var lost=new BitSet(SLOTS);
        lost.set(slot(46,-413,1009));
        var mask=layout.resolve(lost,0);
        var cut=chart.expose(mask);
        h.assertTrue(!mask.dark() && mask.gain(20.5,.5)<.4 && mask.gain(-20.5,.5)==1
                && cut.count[0]==335 && Arrays.stream(cut.count).sum()==AREA-1, "Wrong sector");
        h.assertTrue(cut.patches.stream().noneMatch(p->p.a().x()<=20 && p.b().x()>20 && p.a().y()==0),
                "Damaged one-cell face still glowing");
        lost.set(slot(45,-413,1009));
        var second=chart.expose(layout.resolve(lost,0));
        h.assertTrue(Arrays.equals(second.count,new int[]{335,303,720,576}), "Wrong stepped face");
        for (int i:new int[]{0,2}) {
            var untouched=StormMouth.of(rig,i);
            h.assertTrue(untouched.expose(mask)==untouched,"Central damage affected another eye");
        }
        h.succeed();
    }

    @GameTest(template="joint")
    public static void drillRepairAndArea(GameTestHelper h) {
        var lost=new BitSet(SLOTS);
        var layout=new StormEyeLayout(StormAssets.load().join(),StormEyeLayout.REGIONS[1]);
        int p=slot(26,-413,Z),q=slot(25,-414,Z);
        lost.set(p+1,p+DEPTH);
        h.assertTrue(!layout.resolve(lost,0).dark(), "Premature shutoff");
        lost.set(p);
        lost.set(q,q+DEPTH);
        var a=layout.resolve(lost,0);
        h.assertTrue(a.dark() && a.count()==2 && a.latches()==9 && a.gain(12,12)==0, "Bores not independent");
        lost.clear(q,q+DEPTH);
        lost.clear(p+1,p+DEPTH);
        var b=layout.resolve(lost,a.latches());
        h.assertTrue(b.dark() && b.latches()==8, "Incomplete repair cleared the second channel");
        lost.clear();
        h.assertTrue(layout.resolve(lost,b.latches())==CLEAR, "All layers restored");
        for (int i=0;i<AREA/2-1;i++) lost.set(i*DEPTH);
        h.assertTrue(!layout.resolve(lost,0).dark(), "Area failure below threshold");
        lost.set((AREA/2-1)*DEPTH);
        h.assertTrue(layout.resolve(lost,0).latches()==16, "Large area failure missed");
        lost.clear((AREA/2-1)*DEPTH);
        h.assertTrue(layout.resolve(lost,16).dark(), "Oscillating area threshold");
        lost.clear((AREA/5)*DEPTH,SLOTS);
        h.assertTrue(!layout.resolve(lost,16).dark(), "Major repair did not recover");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void inclinedShafts(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var v=rig.design().volume();
        for (int eye:new int[]{0,2}) {
            var r=StormEyeLayout.REGIONS[eye];
            var layout=new StormEyeLayout(rig,r);
            var mask=StormMouth.of(rig,eye);
            int[] expected=eye==0?new int[]{371,435,904,523}:new int[]{385,394,879,491};
            h.assertTrue(Arrays.equals(mask.count,expected),"Wrong stepped side aperture");
            var used=new BitSet();
            var loaded=new BitSet();
            for (int x=r.x()>>4;x<(r.x()>>4)+r.nx();x++) for (int z=r.z()>>4;z<(r.z()>>4)+r.nz();z++) {
                var chunk=new BitSet();
                r.mark(chunk,x,z);
                h.assertTrue(r.relevant(x,z) && !chunk.intersects(loaded),"Repeated source address");
                loaded.or(chunk);
            }
            h.assertTrue(loaded.cardinality()==r.size(),"Unreachable border material");
            for (int k=0;k<r.size();k++) if (layout.material[k]!=0) {
                int bit=layout.address[k];
                h.assertTrue(!used.get(bit) && r.slot(r.cx(k),r.cy(k),r.cz(k))==k,"Ambiguous side owner");
                used.set(bit);
            }
            h.assertTrue(used.cardinality()==(eye==0?13522:13497),"Wrong aperture material count");
            int[] wholeFamily=new int[3];
            int group=eye==0?10:14;
            v.forEach(v.bounds(),(x,y,z,u,w,d,i,g)->{
                if ((g==group || g==group+1) && i>=14 && i<=16)
                    wholeFamily[i-14]+=(u-x)*(w-y)*(d-z);
            });
            h.assertTrue(Arrays.equals(wholeFamily,eye==0?new int[]{2267,800,6146}:new int[]{2263,797,6125}),
                    "Extra optical material in a side jaw");
            int edge=eye==0?r.slot(-315,-235,938):r.slot(347,-296,944);
            int ex=r.cx(edge),ey=r.cy(edge),ez=r.cz(edge);
            var direction=rig.head(eye).forward();
            h.assertTrue(layout.material[edge]==11 && v.groupAt(ex,ey,ez)==group
                    && (v.stateAt(ex+(int)Math.signum(direction.x()),ey,ez)==0
                    || v.stateAt(ex,ey+(int)Math.signum(direction.y()),ez)==0
                    || v.stateAt(ex,ey,ez+(int)Math.signum(direction.z()))==0),
                    "Fixture must be a real exposed face of the assigned eye");
            var lost=new BitSet();
            lost.set(layout.address[edge]);
            var small=layout.resolve(lost,0);
            h.assertTrue(small.count()==1 && !small.dark() && small.gain(17.5,.5)<.4
                    && small.gain(-17.5,.5)==1 && mask.expose(small).count[1]<expected[1], "Misaligned edge");
            var all=layout.resolve(used,0);
            h.assertTrue(all.count()==1600 && all.latches()==31 && mask.expose(all).patches.isEmpty(),
                    "Wrong rotated area or aperture not fully dark");
            h.assertTrue(StormMouth.of(rig,HEAD).expose(all)==StormMouth.of(rig,HEAD),"Cross-eye occlusion");
            int[] lengths=eye==0?new int[]{12,13,12,12}:new int[]{11,11,12,12};
            for (int j=0;j<4;j++) {
                var path=layout.core[j];
                var bore=layout.resolve(path,0);
                h.assertTrue(path.cardinality()==lengths[j] && bore.latches()==(1<<j), "Wrong tilted bore");
                h.assertTrue(bore.same(StormEyeLayout.restored(r,path,bore.latches())), "Lost side latch on restart");
                h.assertTrue(Arrays.stream(mask.expose(bore).count).sum()<Arrays.stream(expected).sum(),
                        "Damaged pixel did not reach an authored face");
                for (int i=path.nextSetBit(0);i>=0;i=path.nextSetBit(i+1)) {
                    var missing=(BitSet)path.clone();
                    missing.clear(i);
                    h.assertTrue(!layout.resolve(missing,0).dark(), "Premature shutoff with a layer intact");
                    missing.clear();
                    missing.set(i);
                    h.assertTrue(layout.resolve(missing,bore.latches()).dark(),"Partial repair cleared a bore");
                }
                h.assertTrue(layout.resolve(new BitSet(),bore.latches())==CLEAR,"Failed to reactivate");
            }
        }
        h.succeed();
    }

    @GameTest(template="joint")
    public static void sightNeedsRealBody(GameTestHelper h) {
        var server=h.getLevel().getServer();
        var world=server.overworld();
        var body=server.getLevel(StormGenerator.KEY);
        boolean available=body!=null && body.getChunkSource().getGenerator() instanceof StormGenerator;
        h.assertTrue(!StormEyeLedger.canSee(null,0) && !StormEyeLedger.canSee(world,-1)
                && !StormEyeLedger.canSee(world,3),"Invalid head gained sight");
        int before=available?body.getChunkSource().getLoadedChunksCount():0;
        for (int i=0;i<3;i++) {
            h.assertTrue(!StormEyeLedger.canSee(server.getLevel(net.minecraft.world.level.Level.END),i),
                    "A foreign level gained sight");
            var sample=StormEyeLedger.sample(world,i);
            h.assertTrue(!sample.dark() && sample.count()==0,"Unknown material counted as damage");
            h.assertTrue(StormEyeLedger.canSee(world,i)==available,"Missing body was considered a live eye");
        }
        h.assertTrue(!available || before==body.getChunkSource().getLoadedChunksCount(),"Vision loaded body chunks");
        com.mojang.logging.LogUtils.getLogger().info("STORM_EYE_QUALIFY registered={} chunks={} sample=clear see={}",
                available,before,StormEyeLedger.canSee(world,1));
        h.succeed();
    }

    @GameTest(template="joint")
    public static void apertureNetwork(GameTestHelper h) {
        var id=UUID.randomUUID();
        var all=new BitSet(AREA);
        all.set(0,AREA);
        var bytes=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var old=new StormEyePacket(id,1,100,3,1,16,all.toLongArray());
            old.write(bytes);
            h.assertTrue(bytes.readableBytes()<296, "Unbounded eye delta");
            var copy=StormEyePacket.read(bytes);
            h.assertTrue(!bytes.isReadable() && Arrays.equals(copy.pixels(),all.toLongArray())
                    && copy.head()==1 && copy.latches()==16 && copy.tick()==100 && copy.id().equals(id), "Wrong mask roundtrip");
            var fixed=new StormEyePacket(id,1,100,4,1,0,new long[0]);
            h.assertTrue(fixed.supersedes(copy) && !copy.supersedes(fixed) && !copy.supersedes(old), "Stale damage");
            for (int head:new int[]{0,2}) {
                var side=new BitSet();
                side.set(grid(-.5,.5));
                var off=new StormEyePacket(id,1,100,4,head,4,side.toLongArray());
                off.write(bytes);
                var received=StormEyePacket.read(bytes);
                h.assertTrue(received.head()==head && received.latches()==4
                        && Arrays.equals(received.pixels(),side.toLongArray()), "Lost the eye index");
            }
            all.set(AREA);
            try {
                new StormEyePacket(id,1,100,5,1,0,all.toLongArray());
                h.fail("Unused bits accepted");
            } catch (IllegalArgumentException expected) {
                h.assertTrue(expected.getMessage().contains("aperture"), "Wrong decoder rejection");
            }
        } finally { bytes.release(); }
        h.succeed();
    }
}
