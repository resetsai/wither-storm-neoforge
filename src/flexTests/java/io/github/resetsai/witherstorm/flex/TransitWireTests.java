package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.bundle.PacketAndPayloadAcceptor;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import static io.github.resetsai.witherstorm.flex.TransitAnchor.Kind.*;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid="witherstorm",bus=EventBusSubscriber.Bus.MOD)
public final class TransitWireTests {
    private static final UUID ID = UUID.fromString("88201ce2-7f6d-462f-bb3e-f68f785d863b");
    private static final UUID BATCH = UUID.fromString("6d10d272-70e0-4993-b347-71cb4eac117d");
    private static final long START = 60_000, SEED = 37091;
    private static final int BASE = 1000;

    // Lab-only registration allows the actual clientbound game codec to be exercised in memory.
    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("lab1").optional().playToClient(TransitAnchor.TYPE,TransitAnchor.CODEC,(p,ctx) -> {});
    }

    private static final class Tally {
        int packets,body,framed;
        void add(Tally other) { packets+=other.packets; body+=other.body; framed+=other.framed; }
        @Override public String toString() { return packets+"/"+body+"/"+framed; }
    }

    private static final class Wire implements AutoCloseable {
        final RegistryFriendlyByteBuf bytes;
        final ProtocolInfo<ClientGamePacketListener> protocol;
        Wire(ServerLevel world) {
            var wrap = RegistryFriendlyByteBuf.decorator(world.registryAccess(),ConnectionType.NEOFORGE);
            protocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(wrap);
            bytes = wrap.apply(Unpooled.buffer());
        }
        @Override public void close() { bytes.release(); }

        @SuppressWarnings("unchecked")
        Packet<?> roundTrip(Packet<?> packet,Tally sum) {
            bytes.clear();
            protocol.codec().encode(bytes,(Packet<? super ClientGamePacketListener>)packet);
            int length = bytes.readableBytes();
            sum.packets++;
            sum.framed += length+VarInt.getByteSize(length);
            bytes.readVarInt(); // packet id
            if (packet instanceof ClientboundCustomPayloadPacket) bytes.readResourceLocation();
            sum.body += bytes.readableBytes();
            bytes.readerIndex(0);
            var copy = protocol.codec().decode(bytes);
            if (bytes.isReadable() || !copy.type().equals(packet.type())) throw new IllegalStateException("Frame mismatch");
            return copy;
        }

        TransitAnchor send(TransitAnchor frame,Tally sum) {
            var packet = roundTrip(frame.toVanillaClientbound(),sum);
            if (!(packet instanceof ClientboundCustomPayloadPacket custom)
                    || !(custom.payload() instanceof TransitAnchor copy) || !frame.equals(copy))
                throw new IllegalStateException("Transit codec mismatch");
            return copy;
        }
    }

    private static Vec3 position(int i,double t) { return TransitPlayback.path(SEED,i,t); }
    private static Vec3 velocity(int i,double t) { return TransitPlayback.velocity(SEED,i,t); }

    private static TransitAnchor.Group group(int i,int width,int t) {
        return TransitAnchor.Group.of(BASE+i,width,0,position(i,t),velocity(i,t));
    }

    private static TransitAnchor sample(int n,int width,int t) {
        var groups = new ArrayList<TransitAnchor.Group>();
        for (int i=0;i<n;i+=width) groups.add(group(i,Math.min(width,n-i),t));
        return frame(n,t,List.of(),groups,List.of());
    }

    private static TransitAnchor frame(int n,int t,List<TransitAnchor.Range> far,List<TransitAnchor.Group> groups,
                                       List<TransitAnchor.Local> local) {
        return new TransitAnchor(ID,BATCH,13,1000+t,START+t,t,SEED,BASE,n,LIVE,far,groups,local);
    }

    private static TransitAnchor hide(int n,int t) {
        return new TransitAnchor(ID,BATCH,13,1000+t,START+t,t,SEED,BASE,n,HIDE,List.of(),List.of(),List.of());
    }

    private static TransitAnchor mixed(int n,int t,List<TransitAnchor.Local> contacts) {
        return frame(n,t,List.of(new TransitAnchor.Range(BASE+4,4),new TransitAnchor.Range(BASE+16,n-16)),
                List.of(group(8,8,t)),contacts);
    }

    private static ItemEntity vanilla(ServerLevel level,ServerPlayer observer,Wire wire,int i,Tally cold,Tally forced,
                                Tally ordinary,Tally remove) {
        // Tracking input trace only. No added entities, tickets, pickups, client or world simulation.
        var p = position(i,0);
        var item = new ItemEntity(level,p.x,p.y,p.z,new ItemStack(Items.STONE),0,0,0);
        item.setId(BASE+i);
        item.setDeltaMovement(velocity(i,0));
        var type = EntityType.ITEM;
        var sink = new Tally[]{new Tally()};
        var tracker = new ServerEntity(level,item,type.updateInterval(),type.trackDeltas(),packet -> wire.roundTrip(packet,sink[0]));
        var joining = new ArrayList<Packet<? super ClientGamePacketListener>>();
        tracker.sendPairingData(observer,new PacketAndPayloadAcceptor<>(joining::add));
        wire.protocol.bundlerInfo().unbundlePacket(new ClientboundBundlePacket(joining),p1 -> wire.roundTrip(p1,cold));
        wire.roundTrip(new ClientboundRemoveEntitiesPacket(item.getId()),remove);
        // Initial dirty state is represented in pairing. Measure the next full second after t=0.
        item.getEntityData().packDirty();
        tracker.sendChanges();
        sink[0] = forced;
        for (int t=1;t<=20;t++) {
            item.setPos(position(i,t));
            item.setDeltaMovement(velocity(i,t));
            item.hasImpulse = true;
            tracker.sendChanges();
        }
        item.setPos(position(i,0));
        item.setDeltaMovement(velocity(i,0));
        sink[0] = new Tally();
        tracker = new ServerEntity(level,item,type.updateInterval(),type.trackDeltas(),packet -> wire.roundTrip(packet,sink[0]));
        tracker.sendChanges();
        sink[0] = ordinary;
        for (int t=1;t<=20;t++) {
            item.setPos(position(i,t));
            item.setDeltaMovement(velocity(i,t));
            tracker.sendChanges();
        }
        return item;
    }

    private static void compare(GameTestHelper h,Wire wire,int n,Tally cold,Tally forced,Tally ordinary,Tally remove,
                                List<ItemEntity> sources,Tally firstCold,Tally firstForced,Tally firstRemove) {
        var contacts = new ArrayList<TransitAnchor.Local>();
        var ids = new java.util.HashSet<UUID>();
        for (int i=0;i<n;i++) {
            var item = sources.get(i);
            h.assertTrue(item.getId()==BASE+i && ids.add(item.getUUID()) && item.getItem().is(Items.STONE)
                    && item.getItem().getCount()==1,"Missing or duplicate material");
            if (i<4) contacts.add(new TransitAnchor.Local(BASE+i,item.getId(),item.getUUID()));
        }
        h.assertTrue(forced.packets==40*n && ordinary.packets==2*n && cold.packets==5*n && remove.packets==n,
                "Unexpected tracking cadence "+n+" "+cold+" "+forced+" "+ordinary+" "+remove);
        LogUtils.getLogger().info("TRANSIT_ITEM n={} interval={} join={} forced={} ordinary={} remove={}",
                n,EntityType.ITEM.updateInterval(),cold,forced,ordinary,remove);
        for (int width : new int[]{1,8}) {
            var initial = new Tally();
            var steady = new Tally();
            var hide = new Tally();
            var anchor = wire.send(sample(n,width,0),initial);
            int units = 0;
            for (var group : anchor.groups()) for (int j=0;j<group.count();j++) {
                var cell = group.position().add(j&1,(j>>1)&1,(j>>2)&1);
                h.assertTrue(group.first()+j==BASE+units && cell.distanceTo(position(units,0))<.0034,"Changed units");
                units++;
            }
            for (int t=5;t<=20;t+=5) wire.send(sample(n,width,t),steady);
            wire.send(hide(n,21),hide);
            h.assertTrue(units==n && steady.body==initial.body*4 && steady.packets==4
                    && steady.body<forced.body && (width==1 || steady.body<ordinary.body),"Bad roster "+steady);
            LogUtils.getLogger().info("TRANSIT_FRAME n={} width={} groups={} join={} steady={} hide={}",
                    n,width,anchor.groups().size(),initial,steady,hide);
        }
        var runs = List.of(new TransitAnchor.Range(BASE,n));
        var join = new Tally();
        var far = new Tally();
        var gone = new Tally();
        var view = new TransitPlayback(ID,BATCH);
        var full = wire.send(frame(n,0,runs,List.of(),List.of()),join);
        h.assertTrue(view.accept(full,START),"Failed far baseline");
        for (int i=0;i<n;i++) h.assertTrue(position(i,0).equals(view.at(BASE+i,START+8)),"Unlisted or missing source");
        h.assertTrue(view.at(BASE+n,START+8)==null && view.at(BASE-1,START+8)==null,"Unbacked material");
        for (int t=10;t<=20;t+=10) wire.send(frame(n,t,runs,List.of(),List.of()),far);
        wire.send(hide(n,21),gone);
        LogUtils.getLogger().info("TRANSIT_FAR n={} join={} steady={} hide={}",n,join,far,gone);

        var mixedJoin = new Tally();
        var mixedSteady = new Tally();
        var mixedRemove = new Tally();
        mixedJoin.add(firstCold);
        mixedSteady.add(firstForced);
        mixedRemove.add(firstRemove);
        var roster = wire.send(mixed(n,0,contacts),mixedJoin);
        h.assertTrue(roster.local().size()==4 && roster.groups().size()==1,"Wrong mixture");
        // Move an existing far observer through the same transition. Only contacts with matching
        // live entity ID and UUID may stand in for their material. No fallback duplicate is drawn.
        var transition = wire.send(mixed(n,10,contacts),new Tally());
        h.assertTrue(view.accept(transition,START+10) && !view.accept(full,START+10),"Reordered handoff");
        for (int i=0;i<n;i++) {
            var item = sources.get(i);
            boolean direct = view.contact(BASE+i,item.getId(),item.getUUID(),START+10);
            var point = view.at(BASE+i,START+10);
            h.assertTrue(direct==(i<4) && direct==(point==null) && !view.contact(BASE+i,item.getId(),ID,START+10)
                    && (direct || point.distanceTo(position(i,2))<.004),"Lost or duplicated handoff");
        }
        // Corrupt the first local member to overlap the near group. Each contact is 1+2+16 bytes here.
        wire.bytes.clear();
        TransitAnchor.CODEC.encode(wire.bytes,roster);
        wire.bytes.setByte(wire.bytes.writerIndex()-19*4,8);
        boolean rejected = false;
        try { TransitAnchor.CODEC.decode(wire.bytes); }
        catch (DecoderException malformed) { rejected = true; }
        h.assertTrue(rejected,"Overlapping contact decoded");
        for (int t=5;t<=20;t+=5) wire.send(mixed(n,t,contacts),mixedSteady);
        wire.send(hide(n,21),mixedRemove);
        LogUtils.getLogger().info("TRANSIT_MIXED n={} far={} near=8 local=4 join={} steady={} remove={}",
                n,n-12,mixedJoin,mixedSteady,mixedRemove);
    }

    @GameTest(batch="transit",template="joint",timeoutTicks=300)
    public static void encodedBytes(GameTestHelper h) {
        var level = h.getLevel();
        var observer = PlayerFixture.make(level,"TransitObserver");
        var cold = new Tally();
        var forced = new Tally();
        var ordinary = new Tally();
        var remove = new Tally();
        var firstCold = new Tally();
        var firstForced = new Tally();
        var firstRemove = new Tally();
        var sources = new ArrayList<ItemEntity>();
        for (int start=0;start<1024;start+=16) {
            int from = start;
            h.runAfterDelay(start/16+1,() -> {
                try (var wire = new Wire(level)) {
                    for (int i=from;i<from+16;i++) {
                        sources.add(vanilla(level,observer,wire,i,cold,forced,ordinary,remove));
                        if (i==3) {
                            firstCold.add(cold);
                            firstForced.add(forced);
                            firstRemove.add(remove);
                        }
                        int n = i+1;
                        if (n==24 || n==128 || n==1024)
                            compare(h,wire,n,cold,forced,ordinary,remove,sources,firstCold,firstForced,firstRemove);
                    }
                }
                if (from==1008) h.succeed();
            });
        }
    }

    private static TransitBatch restart(GameTestHelper h,TransitBatch original) {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var restored = original.reopen(b);
            h.assertTrue(original.flight()+original.stored()+original.returned()==0 && original.manifest().isEmpty(),
                    "Old instance still controls units");
            return restored;
        } finally { b.release(); }
    }

    private static void observe(GameTestHelper h,Wire wire,TransitBatch server,TransitPlayback viewer,Tally bytes,
                                int n,int t,long epoch) {
        var snapshot = new TransitAnchor(ID,BATCH,epoch,1000+t,START+t,t,SEED,BASE,n,LIVE,
                server.manifest(),List.of(),List.of());
        var decoded = wire.send(snapshot,bytes);
        h.assertTrue(viewer.accept(decoded,START+t) && !viewer.accept(decoded,START+t),"Repeated roster");
        for (int i=0;i<n;i++) h.assertTrue((viewer.at(BASE+i,START+t)!=null)==server.visible(BASE+i),
                "Phantom or hidden unit "+i+" t="+t);
        h.assertTrue(server.flight()+server.returned()+server.stored()==n,"Changed material total");
    }

    @GameTest(batch="transit",template="joint")
    public static void withdrawals(GameTestHelper h) {
        try (var wire = new Wire(h.getLevel())) {
            for (int n : new int[]{24,128,1024}) {
                var server = new TransitBatch(BATCH,BASE,n);
                server.loadStone();
                var viewer = new TransitPlayback(ID,BATCH);
                var steady = new Tally();
                observe(h,wire,server,viewer,new Tally(),n,0,13);
                var claims = new ArrayList<TransitBatch.Ticket>();
                for (int i=0;i<n;i+=16) {
                    var ticket = server.reserve(BASE+i,false);
                    h.assertTrue(ticket!=null && server.reserve(BASE+i,true)==null,"Double reserve");
                    claims.add(ticket);
                }
                observe(h,wire,server,viewer,steady,n,4,13);
                for (int k=1;k<claims.size();k+=2) h.assertTrue(server.settle(claims.get(k),false),"Cancel");
                observe(h,wire,server,viewer,steady,n,6,13);
                server = restart(h,server); // some claims were pending, others cancelled
                for (int k=0;k<claims.size();k++) {
                    var ticket = claims.get(k);
                    var foreign = new TransitBatch.Ticket(ID,ticket.serial(),ticket.operation());
                    h.assertTrue(!server.settle(foreign,true) && server.settle(ticket,true)==((k&1)==0)
                            && !server.settle(ticket,true) && !server.settle(ticket,false),"Duplicate/foreign settlement");
                }
                observe(h,wire,server,viewer,steady,n,10,14);
                var retry = new ArrayList<TransitBatch.Ticket>();
                for (int k=1;k<claims.size();k+=2) {
                    var old = claims.get(k);
                    var newer = server.reserve(old.serial(),true);
                    h.assertTrue(newer!=null && !server.settle(old,true),"Late confirmation stole a retry");
                    retry.add(newer);
                }
                observe(h,wire,server,viewer,steady,n,14,14);
                for (var ticket : retry) h.assertTrue(server.settle(ticket,true),"Store once");
                observe(h,wire,server,viewer,steady,n,16,14);
                server = restart(h,server);
                observe(h,wire,server,viewer,steady,n,20,15);
                for (var ticket : claims) h.assertTrue(server.reserve(ticket.serial(),true)==null
                        && !server.settle(ticket,true),"Reactivated a consumed unit");
                for (var ticket : retry) h.assertTrue(!server.settle(ticket,true),"Repeated storage");
                h.assertTrue(server.returned()==claims.size()/2 && server.stored()==retry.size()
                        && server.flight()==n-claims.size(),"Ownership mismatch");
                LogUtils.getLogger().info("TRANSIT_CHURN n={} reservations={} cancels={} returned={} stored={} remaining={} reopen=2 steady={}",
                        n,claims.size(),retry.size(),server.returned(),server.stored(),server.flight(),steady);
            }
        }
        h.succeed();
    }

    @GameTest(batch="transit",template="joint")
    public static void jitter(GameTestHelper h) {
        int[] delay = {0,3,1,0,3,2,1};
        var view = new TransitPlayback(ID,BATCH);
        double square = 0, held = 0, peak = 0, step = 0;
        Vec3 previous = null;
        int measurements = 0;
        try (var wire = new Wire(h.getLevel())) {
            for (int t=0;t<=240;t++) {
                int index = t/5;
                if (t%5==delay[index%delay.length]) {
                    var frame = wire.send(sample(24,8,index*5),new Tally());
                    h.assertTrue(view.accept(frame,START+t) && !view.accept(frame,START+t),"Failed duplicate rejection");
                }
                if (t<15) continue;
                int target = t-TransitPlayback.DELAY;
                var truth = position(0,target);
                var point = view.at(BASE,START+t);
                double error = point.distanceTo(truth);
                square += error*error;
                held += truth.distanceToSqr(position(0,target/5*5));
                peak = Math.max(peak,error);
                if (previous!=null) step = Math.max(step,point.distanceTo(previous));
                previous = point;
                measurements++;
            }
        }
        h.assertTrue(peak<.005 && step<.23 && square*100<held,"Bad interpolation "+peak);
        LogUtils.getLogger().info("TRANSIT_JITTER ticks={} jitter=0..3 delay={} holdRms={} smoothRms={} peak={} maxStep={}",
                measurements,TransitPlayback.DELAY,Math.sqrt(held/measurements),Math.sqrt(square/measurements),peak,step);
        h.succeed();
    }

    @GameTest(batch="transit",template="joint")
    public static void streamLifecycle(GameTestHelper h) {
        try (var wire = new Wire(h.getLevel())) {
            var sum = new Tally();
            var view = new TransitPlayback(ID,BATCH);
            var first = wire.send(sample(24,8,20),sum);
            h.assertTrue(view.accept(first,START+20) && view.at(BASE,START+20).equals(first.groups().getFirst().position()),
                    "Cold join requires missing history");
            h.assertTrue(view.at(BASE,START+30).equals(view.at(BASE,START+34))
                    && view.at(BASE,START+36)==null && !view.accept(first,START+36),"Failed coast or expiry");
            h.assertTrue(!view.accept(wire.send(sample(24,8,25),sum),START+50),"Stale backlog");
            // Deliver three frames together. No incremental animation replay or backwards sequence.
            for (int t : new int[]{40,45,50}) h.assertTrue(view.accept(wire.send(sample(24,8,t),sum),START+50),"Catch-up");
            h.assertTrue(!view.accept(first,START+50) && view.at(BASE,START+50).distanceTo(position(0,42))<.005,
                    "Bad catch-up point");
            var frozen = sample(24,8,55).groups();
            for (int t : new int[]{55,65}) {
                var pause = new TransitAnchor(ID,BATCH,13,1000+t,START+t,55,SEED,BASE,24,PAUSE,List.of(),frozen,List.of());
                h.assertTrue(view.accept(wire.send(pause,sum),START+t)
                        && view.at(BASE,START+t+9).equals(frozen.getFirst().position()),"Pause moved");
            }
            var resumed = new TransitAnchor(ID,BATCH,13,1075,START+75,56,SEED,BASE,24,LIVE,
                    List.of(),sample(24,8,56).groups(),List.of());
            h.assertTrue(view.accept(wire.send(resumed,sum),START+75)
                    && view.at(BASE,START+75).distanceTo(position(0,56))<.004,"Resume replayed paused ticks");
            var stop = wire.send(hide(24,76),sum);
            h.assertTrue(view.accept(stop,START+76) && view.at(BASE,START+76)==null
                    && !view.accept(sample(24,8,77),START+77),"Retired stream revived");
            var reopen = new TransitAnchor(ID,BATCH,14,1,START+78,56,SEED,BASE,24,LIVE,
                    List.of(new TransitAnchor.Range(BASE,24)),List.of(),List.of());
            h.assertTrue(view.accept(wire.send(reopen,sum),START+78) && !view.accept(stop,START+78)
                    && view.at(BASE,START+78)!=null,"Stale removal won");
            LogUtils.getLogger().info("TRANSIT_STREAM cold=ok coast=2 timeout=15 catchup=3 pause=held resume=ok hide=terminal reopen=ok");
        }
        h.succeed();
    }
}
