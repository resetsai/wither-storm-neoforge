package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class DriveTests {
    @GameTest(template = "joint")
    public static void adaptiveCodec(GameTestHelper h) {
        var old = new CompoundTag();
        for (String name : List.of("A","B","C")) old.putDouble(name+"w",1);
        old.putDouble("Scale",1);
        var straight = PoseSample.read(old);
        h.assertTrue(straight.straight() && straight.controls().size() == 3,"Legacy pose");
        var id = UUID.randomUUID();
        for (int n : new int[]{3,5,9}) {
            var target = new DriveShape(n == 9 ? 0 : 42,0,n == 9 ? 22 : 0,.72);
            var frames = new ArrayList<Quaterniondc>();
            var q = new Quaterniond();
            for (int i = 0; i < n; i++) frames.add(new Quaterniond(q.mul(target.relative(i,n))));
            var sample = new PoseSample(new Vec3(80,118.5,163),frames,1);
            var pose = PoseSample.read(sample.save());
            var master = Lattice.workshop(sample,true);
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
            try {
                var packet = new FramePacket(id,2,1,1,true,pose,null,new int[0],List.of());
                FramePacket.CODEC.encode(buf,packet);
                var decoded = FramePacket.CODEC.decode(buf).pose();
                var received = Lattice.workshop(decoded,true);
                h.assertTrue(master.safe() && received.safe() && decoded.controls().size() == n && !buf.isReadable(),
                        "Unsupported pose n="+n);
                h.assertTrue(straight.interpolate(decoded,.5).controls().size() == n,"Refining lost controls");
                for (int x = -1; x <= 48; x++) {
                    var p = new Vec3(x,1,3);
                    h.assertTrue(master.project(p).distanceTo(received.project(p)) < 1e-8,"Pose codec error");
                }
            } finally { buf.release(); }
        }
        h.assertTrue(!PoseSample.validCount(4) && !PoseSample.validCount(100),"Unexpected count");
        LogUtils.getLogger().info("FLEX_CONTROLS_CODEC legacy=3 active=3,5,9 sections=50");
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 1700)
    public static void adaptiveMotion(GameTestHelper h) {
        new RigFixture(h,76,true) {
            int tick;
            double peak, left, right, bow;
            boolean curvedBack;
            private Lattice prior;
            private Container chest;
            private UUID id;
            private final List<Integer> counts = new ArrayList<>(), samples = new ArrayList<>();

            @Override boolean sample() {
                int frame = ++tick;
                var pose = rig.pose();
                var map = rig.projected().map;
                if (frame == 1) {
                    id = rig.id();
                    rig.setTarget("bend",112);
                    chest = (Container) grid.getBlockEntity(origin.offset(8,1,4));
                    chest.setItem(0,new ItemStack(Items.DIAMOND,3));
                }
                h.assertTrue(rig.obstacle() == null && map.safe(),"Rejected at "+frame+" "+rig.status());
                h.assertTrue(rig.id().equals(id) && grid.getBlockEntity(origin.offset(8,1,4)) == chest
                        && chest.countItem(Items.DIAMOND)==3,"Moved or copied chest");
                int n = rig.controlCount();
                int k = pose.controls().size();
                if (samples.isEmpty() || samples.getLast()!=k) samples.add(k);
                h.assertTrue(k>=n,"Projected frame discarded live detail");
                if (counts.isEmpty() || counts.getLast()!=n) counts.add(n);
                int mass = 0;
                for (int i = 0; i < n; i++) mass += rig.connectivity().controlMass(n,i);
                h.assertTrue(mass == rig.connectivity().rootMass(),"Refinement changed mass");
                if (prior != null) {
                    h.assertTrue(prior.withinStep(map,.2200001),"Jump across topology change "+frame);
                    for (int i : new int[]{0,11,22,33,44}) {
                        var p = new Vec3(i,.5,3);
                        peak = Math.max(peak,prior.project(p).distanceTo(map.project(p)));
                    }
                }
                prior = map;
                if (frame == 330) {
                    h.assertTrue(Math.abs(pose.yaw()-112) < .7 && n == 9,"Curl missed target "+rig.status());
                    rig.setTarget("wave",22);
                }
                if (frame > 825 && frame <= 1280) {
                    var q1 = pose.sample(.25).transform(new Vector3d(1,0,0));
                    var q2 = pose.sample(.5).transform(new Vector3d(1,0,0));
                    var q3 = pose.sample(.75).transform(new Vector3d(1,0,0));
                    if ((q2.z-q1.z)*(q3.z-q2.z) < -.05) curvedBack = true;
                    double z = map.project(44,.5,3).z - pose.start().z;
                    left = Math.min(left,z);
                    right = Math.max(right,z);
                    bow = Math.max(bow,Math.abs(map.project(22,.5,3).z - pose.start().z - z*.5));
                    h.assertTrue(n == 9 && Math.abs(pose.yaw()) < 2,"Unexpected end frame "+rig.status());
                }
                if (frame == 975) {
                    var tag = rig.save(new CompoundTag(),world.registryAccess());
                    rig.release();
                    h.assertTrue(!rig.ownsResources(),"Resource leak");
                    rig = FlexRig.read(tag,world.registryAccess());
                }
                if (frame == 1280) rig.setTarget("wave",0);
                if (frame < 1480) return false;
                h.assertTrue(counts.equals(List.of(3,5,9,5,3,9,3)) && samples.contains(5) && samples.contains(9)
                        && samples.getLast() == 3 && pose.straight(),
                        "Incorrect control transitions " + counts);
                h.assertTrue(curvedBack && left < -10 && right > 10 && bow > 3,"No travelling curvature");
                LogUtils.getLogger().info("FLEX_CONTROLS counts={} samples={} ticks={} peakStep={} z={}..{} bow={} chest=3 resumed=true",
                        counts,samples,tick,peak,left,right,bow);
                return true;
            }
        }.run(1640);
    }
}
