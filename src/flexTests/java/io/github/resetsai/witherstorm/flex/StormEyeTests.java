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
        var mask=resolve(lost,0);
        var cut=chart.expose(mask);
        h.assertTrue(!mask.dark() && mask.gain(20.5,.5)<.4 && mask.gain(-20.5,.5)==1
                && cut.count[0]==335 && Arrays.stream(cut.count).sum()==AREA-1, "Wrong sector");
        h.assertTrue(cut.patches.stream().noneMatch(p->p.a().x()<=20 && p.b().x()>20 && p.a().y()==0),
                "Damaged one-cell face still glowing");
        lost.set(slot(45,-413,1009));
        var second=chart.expose(resolve(lost,0));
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
        int p=slot(26,-413,Z),q=slot(25,-414,Z);
        lost.set(p+1,p+DEPTH);
        h.assertTrue(!resolve(lost,0).dark(), "Premature shutoff");
        lost.set(p);
        lost.set(q,q+DEPTH);
        var a=resolve(lost,0);
        h.assertTrue(a.dark() && a.count()==2 && a.latches()==9 && a.gain(12,12)==0, "Bores not independent");
        lost.clear(q,q+DEPTH);
        lost.clear(p+1,p+DEPTH);
        var b=resolve(lost,a.latches());
        h.assertTrue(b.dark() && b.latches()==8, "Incomplete repair cleared the second channel");
        lost.clear();
        h.assertTrue(resolve(lost,b.latches())==CLEAR, "All layers restored");
        for (int i=0;i<AREA/2-1;i++) lost.set(i*DEPTH);
        h.assertTrue(!resolve(lost,0).dark(), "Area failure below threshold");
        lost.set((AREA/2-1)*DEPTH);
        h.assertTrue(resolve(lost,0).latches()==16, "Large area failure missed");
        lost.clear((AREA/2-1)*DEPTH);
        h.assertTrue(resolve(lost,16).dark(), "Oscillating area threshold");
        lost.clear((AREA/5)*DEPTH,SLOTS);
        h.assertTrue(!resolve(lost,16).dark(), "Major repair did not recover");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void apertureNetwork(GameTestHelper h) {
        var id=UUID.randomUUID();
        var all=new BitSet(AREA);
        all.set(0,AREA);
        var bytes=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var old=new StormEyePacket(id,1,100,3,16,all.toLongArray());
            old.write(bytes);
            h.assertTrue(bytes.readableBytes()<296, "Unbounded eye delta");
            var copy=StormEyePacket.read(bytes);
            h.assertTrue(!bytes.isReadable() && Arrays.equals(copy.pixels(),all.toLongArray())
                    && copy.latches()==16 && copy.tick()==100 && copy.id().equals(id), "Wrong mask roundtrip");
            var fixed=new StormEyePacket(id,1,100,4,0,new long[0]);
            h.assertTrue(fixed.supersedes(copy) && !copy.supersedes(fixed) && !copy.supersedes(old), "Stale damage");
            all.set(AREA);
            try {
                new StormEyePacket(id,1,100,5,0,all.toLongArray());
                h.fail("Unused bits accepted");
            } catch (IllegalArgumentException expected) {
                h.assertTrue(expected.getMessage().contains("aperture"), "Wrong decoder rejection");
            }
        } finally { bytes.release(); }
        h.succeed();
    }
}
