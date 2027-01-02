package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class FlowFlightTests {
    private static final UUID ID = UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d");
    private static final Vec3 CENTER = new Vec3(96.25,132.75,-160.5);
    private static final long NOW = 60_000;
    private static final double R = FlowPath.DEFAULT_RADIUS;

    private static FlowPath.Unit unit(int i) {
        double angle = .349*i;
        var source = new Vec3(Math.floor(CENTER.x+50*Math.cos(angle))+.5,78.5+(i%13),
                Math.floor(CENTER.z+50*Math.sin(angle))+.5);
        var origin = i%5==1 ? CENTER.add(2.07,0,-1.23):CENTER;
        return new FlowPath.Unit(new UUID(81173L*i+1,17401L*i+3),NOW-800-(i%800),source,origin);
    }

    private static final class Wire implements AutoCloseable {
        final RegistryFriendlyByteBuf b;
        final GameTestHelper h;
        int bytes;
        Wire(GameTestHelper h) {
            this.h = h;
            b = new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        }
        @Override public void close() { b.release(); }
        FlowPacket copy(FlowPacket p) {
            b.clear();
            FlowPacket.CODEC.encode(b,p);
            bytes = b.readableBytes();
            var decoded = FlowPacket.CODEC.decode(b);
            h.assertTrue(decoded.equals(p) && !b.isReadable(),"Lossy anchor");
            return decoded;
        }
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void fullScale(GameTestHelper h) {
        h.assertTrue(FlowPath.valid(4096) && !FlowPath.valid(4096.1),"Full-scale radius limits");
        var center=new Vec3(72,1650,120);
        double speed=0;
        try (var wire=new Wire(h)) {
            for (double r:new double[]{129,1500,3000,4096}) {
                for (int k=0;k<8;k++) {
                    var unit=new FlowPath.Unit(unit(k).id(),NOW,new Vec3(471.5,-38.5,3000.5+k),center);
                    int n=FlowPath.ingress(unit,center,r);
                    var packet=wire.copy(new FlowPacket(ID,1,NOW,-1,1,center,r,List.of(unit),List.of()));
                    var decoded=packet.added().getFirst();
                    var prior=unit.source();
                    for (int j=1;j<=n+70;j++) {
                        var p=FlowPath.position(decoded,center,r,NOW+j);
                        speed=Math.max(speed,p.distanceTo(prior));
                        prior=p;
                    }
                    var delta=prior.subtract(center);
                    h.assertTrue(delta.horizontalDistance()>=r-4 && delta.horizontalDistance()<=r*1.36+4 &&
                            Math.abs(delta.y)<=26*FlowPath.thickness(r),"Unit outside published bounds");
                    var hit=FlowPath.pick(packet.added(),center,r,NOW+n+70,prior.add(0,0,-2),prior);
                    h.assertTrue(hit!=null && hit.id().equals(unit.id()) && hit.size()==1,"Ray missed real cargo");
                }
            }
        }
        h.assertTrue(speed<1,"Large ring speed "+speed);
        LogUtils.getLogger().info("FLOW_FULL_SIZE flights=32 peak={} maxRadius=4096",speed);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void continuousPath(GameTestHelper h) {
        double min = Double.MAX_VALUE, max = 0, speed = 0, clearance = Double.MAX_VALUE;
        int front = 0;
        var body = new AABB(CENTER.add(-44,-12,-10),CENTER.add(38,13,10));
        for (int i=0;i<64;i++) {
            var unit = unit(i);
            int enter = FlowPath.ingress(unit,CENTER,R);
            var prior = unit.source();
            for (int t=0;t<=enter+1050;t++) {
                var point = FlowPath.sample(unit,CENTER,R,unit.born()+t);
                h.assertTrue(point.id().equals(unit.id()) && point.size()==1 && point.bounds().getXsize()>.99999,
                        "Changed shape");
                if (t==0) h.assertTrue(point.center().equals(unit.source()),"Missing extraction");
                if (t<=10) h.assertTrue(point.center().subtract(unit.source()).horizontalDistance()==0
                        && point.center().y>=prior.y,"Sideways extraction");
                speed = Math.max(speed,point.center().distanceTo(prior));
                prior = point.center();
                if (t<enter) continue;
                h.assertTrue(!point.bounds().intersects(body),"Ring hits default body "+point);
                var local = point.center().subtract(CENTER);
                double radius = local.horizontalDistance();
                min = Math.min(min,radius);
                max = Math.max(max,radius);
                if (local.z<0 && Math.abs(local.x)<16) {
                    front++;
                    clearance = Math.min(clearance,Math.abs(local.y));
                }
            }
        }
        h.assertTrue(speed<1 && min>45 && max>68 && front>1000 && clearance>=15.9,"Bad flight profile "+speed);
        var saved = unit(3);
        var earlier = FlowPath.sample(saved,CENTER,R,NOW);
        var shifted = FlowPath.sample(saved,CENTER.add(123,0,50),R,NOW);
        h.assertTrue(earlier.center().add(123,0,50).distanceTo(shifted.center())<1e-8,"Launch bearing jumped");
        h.assertTrue(FlowPath.sample(saved,CENTER,76,NOW).center().distanceTo(CENTER)>72,"Radius not applied");
        LogUtils.getLogger().info("AIR_PATH units=64 min={} max={} step={} front={} clearance={}",
                min,max,speed,front,clearance);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void displayedRay(GameTestHelper h) {
        var a = unit(1);
        var view = new FlowReplica();
        var shown = new HashMap<UUID,Vec3>();
        try (var wire = new Wire(h)) {
            var full = new FlowPacket(ID,1,NOW,-1,1,CENTER,R,List.of(a),List.of());
            var moved = CENTER.add(.08,.02,-.03);
            var delta = new FlowPacket(ID,2,NOW+1,1,1,moved,R,List.of(),List.of());
            h.assertTrue(view.accept(wire.copy(full),0) && view.accept(wire.copy(delta),1),"No ray baseline");
            var before = FlowPath.sample(a,CENTER,R,NOW).center();
            var after = FlowPath.sample(a,CENTER,R,NOW+1).center();
            for (double fraction : new double[]{0,.25,.5,.75,1}) {
                h.assertTrue(view.draw(1,fraction,shown::put)==1,"Lost cube");
                var center = shown.get(a.id());
                var start = center.add(0,0,-2);
                var end = center.add(0,0,2);
                var hit = view.hit(start,end,1);
                h.assertTrue(center.distanceTo(before.lerp(after,fraction))<1e-8 && hit!=null && hit.id().equals(a.id())
                        && hit.center().equals(center) && Math.abs(hit.distance()-1.5)<1e-8,"Image and ray disagree");
                h.assertTrue(view.hit(start.add(.51,0,0),end.add(.51,0,0),1)==null,"Excessive hit width");
            }
            var inside = FlowPath.pick(List.of(a),moved,R,NOW+1,after,after.add(0,0,1));
            h.assertTrue(inside!=null && inside.distance()==0,"Inside ray");
            view.draw(2,.1,shown::put);
            h.assertTrue(shown.get(a.id()).distanceTo(after)<1e-8,"Replayed prior segment");
            var near = new FlowPath.Unit(new UUID(0,1),NOW,after,CENTER);
            var far = new FlowPath.Unit(new UUID(0,2),NOW,after.add(0,0,2),CENTER);
            var hit = FlowPath.pick(List.of(far,near),CENTER,R,NOW,after.add(0,0,-2),after.add(0,0,4));
            h.assertTrue(hit!=null && hit.id().equals(near.id()),"Not the nearest real unit");
            h.assertTrue(!view.accept(full,2) && !view.visible(1+FlowReplica.TIMEOUT+1),"Old or expired sample");
            LogUtils.getLogger().info("AIR_PICK samples=5 edge=0.51 inside=0 closest=ok stale=hidden");
        }
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void observers(GameTestHelper h) {
        var world = h.getLevel();
        var primary = PlayerFixture.make(world,"FlowA");
        var late = PlayerFixture.make(world,"FlowB");
        var observers = List.of(primary,late);
        primary.setPos(CENTER);
        late.setPos(CENTER.add(500,0,0));
        var pending = new IdentityHashMap<ServerPlayer,FlowPacket>();
        var units = new ArrayList<>(List.of(unit(1),unit(2)));
        var view = new FlowReplica();
        var missed = new FlowReplica();
        try (var wire = new Wire(h)) {
            var feed = new FlowBroadcast((p,packet) -> pending.put(p,wire.copy(packet)));
            feed.publish(world,ID,CENTER,R,NOW,units,observers);
            var full = pending.remove(primary);
            h.assertTrue(full.base()<0 && pending.isEmpty() && view.accept(full,NOW) && missed.accept(full,NOW),
                    "Cold delivery");
            late.setPos(CENTER);
            units.removeFirst();
            units.add(unit(3));
            feed.publish(world,ID,CENTER,R,NOW+1,units,observers);
            var update = pending.remove(primary);
            h.assertTrue(pending.remove(late).base()<0 && update.added().size()==1 && update.removed().size()==1
                    && view.accept(update,NOW+1),"Incomplete handoff");
            var shown = new HashMap<UUID,Vec3>();
            h.assertTrue(view.draw(NOW+1,1,shown::put)==2 && !shown.containsKey(unit(1).id())
                    && shown.containsKey(unit(3).id()),"Ghost material");
            late.setPos(CENTER.add(500,0,0));
            feed.publish(world,ID,CENTER,R,NOW+2,units,observers);
            var anchor = pending.remove(primary);
            h.assertTrue(pending.remove(late).center()==null && !missed.accept(anchor,NOW+2)
                    && !missed.visible(NOW+2) && view.accept(anchor,NOW+2),"Stale or distant roster");
            long t = NOW+FlowBroadcast.BASELINE_INTERVAL;
            h.assertTrue(feed.requestResync(primary,ID,t),"Resync rejected");
            var replacement = pending.remove(primary);
            h.assertTrue(missed.accept(replacement,t) && missed.visible(t) && !missed.accept(update,t),"No repair");
            feed.reset();
            h.assertTrue(missed.accept(pending.remove(primary),t) && !missed.visible(t),"Reset failed");
            feed.publish(world,ID,CENTER,R,t+1,units,observers);
            h.assertTrue(missed.accept(pending.remove(primary),t+1) && missed.visible(t+1),"No reconnect");
            feed.publish(world,ID,CENTER,R,t+2,List.of(unit(1),unit(1)),observers);
            h.assertTrue(pending.remove(primary).center()==null,"Duplicate source still shown");
            LogUtils.getLogger().info("AIR_WATCH late=full changed=1+1 far=hide missing=hidden baseline={} restart=ok duplicate=hidden",
                    FlowBroadcast.BASELINE_INTERVAL);
        }
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void protocol(GameTestHelper h) {
        try (var wire = new Wire(h)) {
            var a = new FlowPath.Unit(new UUID(33,22),150,new Vec3(-7823.5,3034.5,221.5),CENTER);
            var b = new FlowPath.Unit(new UUID(55,44),101,new Vec3(.000001,3333.7,-8.12345));
            var c = new FlowPath.Unit(new UUID(66,77),150,new Vec3(-2,2000,5),CENTER.add(-.01,2,7));
            var full = new FlowPacket(ID,2,NOW,-1,1,CENTER,R,List.of(a,b,c),List.of());
            wire.copy(full);
            wire.b.readerIndex(0);
            wire.b.writerIndex(wire.bytes-1);
            boolean shortPacket = false, overlap = false, oversized = false;
            try { FlowPacket.CODEC.decode(wire.b); }
            catch (DecoderException malformed) { shortPacket = true; }
            try { new FlowPacket(ID,3,NOW+1,1,3,CENTER,R,List.of(a),List.of(a.id())); }
            catch (DecoderException malformed) { overlap = true; }
            wire.b.clear();
            wire.b.writeUUID(ID).writeVarLong(2).writeVarLong(NOW).writeBoolean(true);
            wire.b.writeVarLong(0).writeVarLong(1);
            wire.b.writeVec3(CENTER);
            wire.b.writeDouble(R);
            wire.b.writeVarInt(FlowPacket.LIMIT+1).writeVarInt(0);
            try { FlowPacket.CODEC.decode(wire.b); }
            catch (DecoderException malformed) { oversized = true; }
            h.assertTrue(shortPacket && overlap && oversized,"Weak packet validation");
            LogUtils.getLogger().info("AIR_CODEC high=3034.5 exact=3 truncated=rejected overlap=rejected oversized=rejected");
        }
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint",timeoutTicks=300)
    public static void samplingBudget(GameTestHelper h) {
        int[] counts = {24,128,1024,4096,FlowPacket.LIMIT};
        for (int j=0;j<counts.length;j++) {
            int n = counts[j];
            h.runAfterDelay(3*j+1,() -> {
                profile(h,n);
                if (n==FlowPacket.LIMIT) h.succeed();
            });
        }
    }

    private static void profile(GameTestHelper h,int n) {
        var clock = ManagementFactory.getThreadMXBean();
        var cpu = clock.isCurrentThreadCpuTimeSupported() && clock.isThreadCpuTimeEnabled();
        java.util.function.LongSupplier time = cpu ? clock::getCurrentThreadCpuTime : System::nanoTime;
        var observer = PlayerFixture.make(h.getLevel(),"AirObserver");
        observer.setPos(CENTER);
        var clients = List.of(observer);
        var units = new ArrayList<FlowPath.Unit>(n);
        for (int i=0;i<n;i++) units.add(unit(i));
        var display = new FlowReplica();
        var sums = new double[2];
        FlowReplica.Sink checksum = (id,pos) -> sums[1]+=pos.y;
        long[] server = new long[48], client = new long[48];
        try (var wire = new Wire(h)) {
            int[] coldBytes = new int[1];
            int[] maxColdPacket = new int[1];
            boolean[] measuringCold = {true};
            var feed = new FlowBroadcast((p,packet) -> {
                var decoded = wire.copy(packet);
                if (measuringCold[0]) {
                    coldBytes[0] += wire.bytes;
                    maxColdPacket[0] = Math.max(maxColdPacket[0],wire.bytes);
                }
                h.assertTrue(display.accept(decoded,packet.tick()),"Lost frame");
            });
            int coldPages = n<=FlowBroadcast.PAGE_SIZE ? 1 : (n+FlowBroadcast.PAGE_SIZE-1)/FlowBroadcast.PAGE_SIZE;
            for (int pg=0;pg<coldPages;pg++) {
                feed.publish(h.getLevel(),ID,CENTER,R,NOW+pg,units,clients);
            }
            measuringCold[0] = false;
            int cold = coldBytes[0];
            h.assertTrue(maxColdPacket[0]<1_048_576 && cold<1_048_576,"Cold join wire budget exceeded");
            long steadyStart = NOW+coldPages-1;
            for (int t=1;t<=64;t++) {
                long before = time.getAsLong();
                for (var unit : units) sums[0]+=FlowPath.sample(unit,CENTER,R,steadyStart+t).center().y;
                feed.publish(h.getLevel(),ID,CENTER,R,steadyStart+t,units,clients);
                long after = time.getAsLong();
                int shown = display.draw(steadyStart+t,1,checksum);
                long rendered = time.getAsLong();
                h.assertTrue(shown==n && wire.bytes<100,"Unexpected steady payload");
                if (t>16) {
                    server[t-17] = after-before;
                    client[t-17] = rendered-after;
                }
            }
            int steady = wire.bytes;
            h.assertTrue(Math.abs(sums[0]-sums[1])<1e-5,"Server and client disagree");
            units.removeLast();
            units.add(unit(n+1));
            feed.publish(h.getLevel(),ID,CENTER,R,steadyStart+65,units,clients);
            int changed = wire.bytes;
            h.assertTrue(changed>steady && changed<200 && cold<1_048_576,"Unbounded delta");
            Arrays.sort(server);
            Arrays.sort(client);
            LogUtils.getLogger().info("AIR_LOAD n={} cold={} steady={} change={} clock={} serverNsP50={} serverNsP95={} clientNsP50={} clientNsP95={}",
                    n,cold,steady,changed,cpu ? "cpu" : "wall",server[23],server[45],client[23],client[45]);
            feed.reset();
            h.assertTrue(!display.visible(NOW+65),"Leftover geometry");
        }
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void fiveLayerVisualBaseline(GameTestHelper h) {
        int[] layerCounts = new int[FlowPath.LAYERS];
        int leadingCount = 0;
        var layerAngles = new ArrayList<ArrayList<Double>>(FlowPath.LAYERS);
        for (int b=0;b<FlowPath.LAYERS;b++) layerAngles.add(new ArrayList<>());

        // 1. Verify 5 layers, Keplerian omega gradient, leading chunks, dark windows, and tumbling inertia
        for (int b=0;b<FlowPath.LAYERS-1;b++) {
            h.assertTrue(FlowPath.layerRadius(R,b)<FlowPath.layerRadius(R,b+1),"Layer radii not stepped");
            h.assertTrue(FlowPath.layerOmega(R,b)>FlowPath.layerOmega(R,b+1),"Omega not Keplerian");
        }
        var sampleTick = NOW+5000;
        for (int i=0;i<240;i++) {
            var u = unit(i);
            int b = FlowPath.layer(u.id());
            layerCounts[b]++;
            if (FlowPath.isLeadingChunk(u.id())) leadingCount++;
            var p = FlowPath.position(u,CENTER,R,sampleTick).subtract(CENTER);
            layerAngles.get(b).add(StrictMath.atan2(p.z,p.x));
            if (i<16) {
                int enter = FlowPath.ingress(u,CENTER,R);
                h.assertTrue(FlowPath.tumble(u,CENTER,R,u.born()+5)==0,"Tumble non-zero during TERRAIN_PRY");
                h.assertTrue(FlowPath.tumble(u,CENTER,R,u.born()+10+0.5*(enter-10))==0,"Tumble non-zero in first 60% ascent");
                h.assertTrue(FlowPath.tumble(u,CENTER,R,u.born()+enter+20)>0,"Tumble zero in orbit cruise");
            }
        }
        for (int b=0;b<FlowPath.LAYERS;b++) {
            h.assertTrue(layerCounts[b]>=20,"Layer "+b+" underpopulated: "+layerCounts[b]);
            var angs = layerAngles.get(b);
            angs.sort(Double::compareTo);
            double maxGapDeg = 0;
            for (int k=0;k<angs.size();k++) {
                double next = k+1<angs.size() ? angs.get(k+1) : angs.get(0)+2*Math.PI;
                maxGapDeg = Math.max(maxGapDeg,Math.toDegrees(next-angs.get(k)));
            }
            h.assertTrue(maxGapDeg>=24.0,"Layer "+b+" missing 25-40 deg dark window: maxGap="+maxGapDeg);
        }
        h.assertTrue(leadingCount>=20,"Missing phase-locked leading chunks");
        // Verify leading-chunk units occupy distinct 3D centers (no 172-slot stacking at 8192 scale).
        var leadCenters = new java.util.HashSet<Vec3>();
        int leadChecked = 0;
        for (int i=0;i<1024;i++) {
            var u = unit(i);
            if (!FlowPath.isLeadingChunk(u.id())) continue;
            leadChecked++;
            leadCenters.add(FlowPath.position(u,CENTER,R,sampleTick));
        }
        h.assertTrue(leadChecked>=200 && leadCenters.size()==leadChecked,
                "Leading-chunk centers stacked: "+leadCenters.size()+"/"+leadChecked);

        // 2. Verify 5-layer differential inertia lag in FlowReplica (L1=2t, L3=6t, L5=12t)
        FlowPath.Unit[] byLayer = new FlowPath.Unit[FlowPath.LAYERS];
        for (int i=0;i<200;i++) {
            var u = unit(i);
            int b = FlowPath.layer(u.id());
            if (byLayer[b]==null) byLayer[b] = u;
        }
        var activeUnits = new ArrayList<FlowPath.Unit>();
        for (var u : byLayer) {
            h.assertTrue(u!=null,"Missing sample unit for layer");
            activeUnits.add(u);
        }
        var replica = new FlowReplica();
        long t0 = NOW+2000;
        for (int step=0;step<=15;step++) {
            var c = CENTER.add(step,0,0);
            var pkt = step==0
                    ? new FlowPacket(ID,1,t0,-1,1,c,R,activeUnits,List.of())
                    : new FlowPacket(ID,step+1,t0+step,1,1,c,R,List.of(),List.of());
            h.assertTrue(replica.accept(pkt,t0+step),"Replica rejected step "+step);
        }
        var shown = new HashMap<UUID,Vec3>();
        h.assertTrue(replica.draw(t0+15,1.0,shown::put)==FlowPath.LAYERS,"Replica draw count mismatch");
        for (int b=0;b<FlowPath.LAYERS;b++) {
            var u = byLayer[b];
            int lag = FlowPath.lagTicks(u.id());
            var expectedCenter = CENTER.add(15-lag,0,0);
            var expected = FlowPath.position(u,expectedCenter,R,t0+15);
            h.assertTrue(shown.get(u.id()).distanceTo(expected)<1e-6,"Layer "+b+" lag mismatch");
        }
        LogUtils.getLogger().info("RING_V3_PHASE_A layers=5 leading={} lagCheck=ok darkWindows=ok tumble=ok",leadingCount);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void visualMetadataAndAlbedo(GameTestHelper h) {
        try (var wire = new Wire(h)) {
            // 1. Verify zero-byte overhead when visual==0 and exact 2-byte overhead when visual!=0
            var plain = new FlowPath.Unit(new UUID(101,202),NOW-100,new Vec3(10.5,80.5,-10.5),CENTER);
            short grassVis = FlowPath.packVisual(FlowPath.PHASE_ORBIT,FlowPath.PALETTE_GRASS,0);
            short ejectVis = FlowPath.packVisual(FlowPath.PHASE_DEBRIS_EJECT,FlowPath.PALETTE_STORM,0);
            short shredVis = FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,FlowPath.PALETTE_STONE,0);
            var withVis = new FlowPath.Unit(plain.id(),plain.born(),plain.source(),plain.origin(),null,grassVis);
            wire.copy(new FlowPacket(ID,1,NOW,-1,1,CENTER,R,List.of(plain),List.of()));
            int plainBytes = wire.bytes;
            var decodedVis = wire.copy(new FlowPacket(ID,2,NOW,-1,2,CENTER,R,List.of(withVis),List.of()));
            int visBytes = wire.bytes;
            h.assertTrue(visBytes==plainBytes+2 && decodedVis.added().getFirst().visual()==grassVis,
                    "Expected exact 2-byte visual overhead: "+plainBytes+" -> "+visBytes);

            // 2. Verify malformed visual bits rejected by FlowPacket.CODEC
            wire.b.clear();
            FlowPacket.CODEC.encode(wire.b,decodedVis);
            int badPos = wire.b.writerIndex()-2;
            wire.b.setShort(badPos,(short)0x8000); // invalid reserved high bit
            boolean rejected = false;
            try { FlowPacket.CODEC.decode(wire.b); }
            catch (DecoderException expected) { rejected = true; }
            h.assertTrue(rejected,"Malformed visual metadata not rejected");

            // 3. Verify Three-Stage Albedo Corruption & strict magenta exclusivity
            var ejectUnit = new FlowPath.Unit(new UUID(301,402),NOW-500,plain.source(),CENTER,null,ejectVis);
            var repairUnit = new FlowPath.Unit(new UUID(302,403),NOW-500,plain.source(),CENTER,null,
                    FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT,FlowPath.PALETTE_STORM,0));
            var shredUnit = new FlowPath.Unit(new UUID(303,404),NOW-500,plain.source(),CENTER,null,shredVis);
            h.assertTrue(FlowPath.isCombatMagenta(ejectUnit) && FlowPath.isCombatMagenta(repairUnit)
                    && FlowPath.albedoRgb(ejectUnit,R,NOW,0)==FlowPath.MAGENTA_COMBAT_RGB,"Combat magenta missing");
            h.assertTrue(!FlowPath.isCombatMagenta(withVis) && !FlowPath.isCombatMagenta(shredUnit),
                    "Magenta leaked to non-combat unit");
            h.assertTrue(FlowPath.visualScale(shredUnit)==FlowPath.OVERCAP_SCALE
                    && FlowPath.albedoRgb(shredUnit,R,NOW,0)==FlowPath.OVERCAP_MATTE_RGB,"Overcap shred style mismatch");
            // OVERCAP_SHRED units must not be hit by full-block ray pick on server or client.
            var shredPos = FlowPath.position(shredUnit,CENTER,R,NOW);
            h.assertTrue(FlowPath.pick(List.of(shredUnit),CENTER,R,NOW,shredPos.add(0,0,-2),shredPos.add(0,0,2))==null,
                    "OVERCAP_SHRED unit remained pickable");
            // Grass top vs side during ascent (corruption == 0) and smooth 40-tick ramp after orbit entry.
            var risingGrass = new FlowPath.Unit(plain.id(),NOW-5,plain.source(),CENTER,null,grassVis);
            h.assertTrue(FlowPath.corruption(risingGrass,R,NOW)==0
                    && FlowPath.albedoRgb(risingGrass,R,NOW,3)==FlowPath.GRASS_TOP_RGB
                    && FlowPath.albedoRgb(risingGrass,R,NOW,0)==0xFFFFFF,"Natural ascent albedo corrupted early");
            int grassEnter = FlowPath.ingress(risingGrass,CENTER,R);
            double cEarly = FlowPath.corruption(risingGrass,R,risingGrass.born()+grassEnter+1.0);
            double cSettled = FlowPath.corruption(risingGrass,R,risingGrass.born()+grassEnter+40.0);
            h.assertTrue(cEarly>0 && cEarly<0.10 && cSettled>cEarly,
                    "Corruption discontinuity at orbit entry: early="+cEarly+" settled="+cSettled);

            // 4. Verify outer rings L4-L5 preserve 35%-50% natural terrain speckle
            int outerTotal = 0, outerNatural = 0;
            for (int i=0;i<400;i++) {
                var u = unit(i);
                if (FlowPath.layer(u.id())>=3) {
                    outerTotal++;
                    if (FlowPath.isNaturalSpeckle(u.id())) outerNatural++;
                }
            }
            double ratio = outerNatural/(double)Math.max(1,outerTotal);
            h.assertTrue(ratio>=0.35 && ratio<=0.50,"Outer natural speckle ratio out of 35-50% band: "+ratio);
            LogUtils.getLogger().info("RING_V3_PHASE_B visOverhead=2 outerSpeckle={} magentaExclusive=ok shredScale=0.3",ratio);
        }
        h.succeed();
    }

    @GameTest(batch="auditBatch2",template="joint")
    public static void flowPathPackagePrivateRejectsInvalidGeometry(GameTestHelper h) {
        var u = unit(1);
        var badCenter = new Vec3(Double.NaN,0,0);
        int rejected = 0;
        try { FlowPath.position(u,badCenter,R,NOW); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.position(u,CENTER,-1,NOW); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.position(u,CENTER,R,Double.POSITIVE_INFINITY); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.tumble(u,badCenter,R,NOW); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.tumble(u,CENTER,Double.NaN,NOW); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.tumble(u,CENTER,R,Double.NaN); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.corruption(u,-5,NOW); } catch (IllegalArgumentException e) { rejected++; }
        try { FlowPath.corruption(u,R,Double.NEGATIVE_INFINITY); } catch (IllegalArgumentException e) { rejected++; }
        h.assertTrue(rejected==8,"Expected all 8 invalid geometry calls to throw IllegalArgumentException, got "+rejected);
        LogUtils.getLogger().info("AUDIT_BATCH2_FLOWPATH_VALIDATION_OK rejected={}",rejected);
        h.succeed();
    }
}
