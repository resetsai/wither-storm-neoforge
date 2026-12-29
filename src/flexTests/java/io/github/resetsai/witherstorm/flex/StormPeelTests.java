package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormPeelTests {
    private static final UUID ID=new UUID(76,88);
    private static final Vec3 ORIGIN=new Vec3(12,120,23);

    private static FlowPacket packet(List<FlowPath.Unit> units) {
        return new FlowPacket(ID,1,25,-1,1,ORIGIN,50,units,List.of());
    }

    private static void invalid(GameTestHelper h,RegistryFriendlyByteBuf b) {
        b.readerIndex(0);
        try { FlowPacket.CODEC.decode(b); }
        catch (DecoderException expected) { return; }
        h.fail("Malformed peel accepted");
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void legacyAndNew(GameTestHelper h) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try {
            var address=new Vec3(10.5,121.5,23.5);
            var uid=new UUID(10,11);
            var single=packet(List.of(new FlowPath.Unit(uid,15,address,ORIGIN)));
            // A literal pre-flow2 packet. Build once independently of the current writer.
            b.writeUUID(ID).writeVarLong(1).writeVarLong(25).writeBoolean(true);
            b.writeVarLong(0).writeVarLong(1).writeVec3(ORIGIN);
            b.writeDouble(50).writeVarInt(1).writeVarInt(0);
            b.writeUUID(uid).writeVarLong(10).writeByte(3);
            b.writeVarInt(3).writeVarInt(2).writeVarInt(0);
            var bytes=new byte[b.readableBytes()];
            b.getBytes(0,bytes);
            h.assertTrue(FlowPacket.CODEC.decode(b).equals(single) && !b.isReadable(),"Old unit lost");
            b.clear();
            FlowPacket.CODEC.encode(b,single);
            h.assertTrue(b.readableBytes()==bytes.length,"Legacy length");
            for (byte value:bytes) h.assertTrue(value==b.readByte(),"Legacy layout changed");
            var modern=packet(List.of(new FlowPath.Unit(uid,15,address,ORIGIN,
                    new FlowPath.Peel(Direction.EAST,24))));
            b.clear();
            FlowPacket.CODEC.encode(b,modern);
            int length=b.readableBytes();
            h.assertTrue(length==bytes.length+1 && FlowPacket.CODEC.decode(b).equals(modern)
                    && !b.isReadable(),"Expected one-byte extension");
            b.setByte(length-1,6);
            invalid(h,b);
            b.setByte(length-1,25<<3);
            invalid(h,b);
            b.readerIndex(0);
            b.writerIndex(length-1);
            invalid(h,b);
            LogUtils.getLogger().info("PEEL_WIRE legacy={} modern={} rejection=3",bytes.length,length);
        } finally { b.release(); }
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void paidOnly(GameTestHelper h) {
        var replica=new FlowReplica();
        var primary=Direction.NORTH;
        var source=ORIGIN.add(.5,.5,.5);
        var cells=new HashSet<UUID>();
        var handed=new HashSet<UUID>();
        var sink=new FlowReplica.Sink() {
            @Override public void handoff(UUID id,Vec3 center) {
                h.assertTrue(handed.add(id) && center.equals(source.add(0,id.getLeastSignificantBits()-1,0)),
                        "Duplicate or displaced stationary debit");
                cube(id,center);
            }
            @Override public void cube(UUID id,Vec3 center) {
                h.assertTrue(cells.add(id),"Double submission");
            }
        };
        for (int i=1;i<=9;i++) {
            var unit=new FlowPath.Unit(new UUID(44,i),i,source.add(0,i-1,0),ORIGIN,new FlowPath.Peel(primary,9-i));
            var packet=new FlowPacket(ID,i,i,i==1?-1:i-1,i,ORIGIN,50,List.of(unit),List.of());
            cells.clear();
            handed.clear();
            h.assertTrue(replica.accept(packet,i) && replica.draw(i,.1,sink)==i
                    && handed.size()==i && cells.equals(handed),"Unpaid cell drawn or a just-paid cell missing");
            var hit=replica.hit(unit.source().add(0,0,-1),unit.source(),i);
            h.assertTrue(hit!=null && hit.id().equals(unit.id()),"Same-frame pickup missed");
        }
        cells.clear();
        handed.clear();
        var next=new FlowPacket(ID,10,10,9,9,ORIGIN,50,List.of(),List.of());
        h.assertTrue(replica.accept(next,10) && replica.draw(10,1,sink)==9 && handed.isEmpty()
                && cells.size()==9,"Handoff should end as soon as the cube moves");
        LogUtils.getLogger().info("PEEL_DRAW first=1 last=9 early=0 missing=0 moved=9");
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void oneSurface(GameTestHelper h) {
        double largest=0,leastSplit=Double.MAX_VALUE;
        for (var face:Direction.values()) {
            var normal=Vec3.atLowerCornerOf(face.getNormal());
            var u=face.getStepX()==0?new Vec3(1,0,0):new Vec3(0,1,0);
            var v=normal.cross(u);
            var parts=new ArrayList<FlowPath.Unit>();
            for (int i=-3;i<=3;i++) for (int j=-3;j<=3;j++) if (Math.abs(i)+Math.abs(j)<=3) {
                int n=parts.size();
                var cell=new Vec3(-25.5,45.5,70.5).add(u.scale(i)).add(v.scale(j));
                var peel=new FlowPath.Peel(face,24-n);
                h.assertTrue(peel.equals(FlowPath.Peel.unpack(peel.packed())),"Face or phase lost");
                var unit=new FlowPath.Unit(new UUID(181917L*n,3793L+n),n+1,cell,ORIGIN,peel);
                parts.add(unit);
                h.assertTrue(FlowPath.position(unit,ORIGIN,50,25).equals(cell),"Early detachment");
                var prior=cell;
                for (int step=1;step<=40;step++) {
                    var current=FlowPath.position(unit,ORIGIN,50,25+step);
                    h.assertTrue(current.distanceTo(prior)<.61,"Abrupt movement");
                    prior=current;
                }
            }
            double min=10,max=0;
            for (double t=25;t<=35;t+=.25) {
                var drift=FlowPath.position(parts.getFirst(),ORIGIN,50,t).subtract(parts.getFirst().source());
                for (var unit:parts) {
                    var at=FlowPath.position(unit,ORIGIN,50,t);
                    largest=Math.max(largest,at.distanceTo(unit.source().add(drift)));
                }
            }
            for (var unit:parts) {
                var at=FlowPath.position(unit,ORIGIN,50,35);
                h.assertTrue(at.distanceTo(unit.source().add(normal.scale(2)))<1.e-9,"Wrong exit side");
                var hit=FlowPath.pick(parts,ORIGIN,50,35,at.add(normal),at);
                h.assertTrue(hit!=null && hit.id().equals(unit.id()),"Wrong physical material");
                var after=FlowPath.position(unit,ORIGIN,50,59);
                double offset=after.subtract(unit.source()).dot(normal);
                min=Math.min(min,offset);
                max=Math.max(max,offset);
            }
            leastSplit=Math.min(leastSplit,max-min);
            var replica=new FlowReplica();
            var ids=new HashSet<UUID>();
            var initial=packet(parts);
            h.assertTrue(replica.accept(initial,7) && !replica.accept(initial,7),"Baseline replay");
            int copies=replica.draw(7,1,(id,v0)->ids.add(id));
            h.assertTrue(copies==25 && ids.size()==25,"Duplicate material");
            var taken=parts.get(4).id();
            var next=new FlowPacket(ID,2,26,1,2,ORIGIN,50,List.of(),List.of(taken));
            ids.clear();
            h.assertTrue(replica.accept(next,8) && replica.draw(8,1,(id,v0)->ids.add(id))==24
                    && !ids.contains(taken),"Withdrawn unit still visible");
            h.assertTrue(replica.accept(FlowPacket.hide(ID,3,26),8) && !replica.visible(8),"No stop");
        }
        h.assertTrue(largest<1.e-9 && leastSplit>1,"No coherent burst");
        LogUtils.getLogger().info("PEEL_PATH faces=6 units=150 step=.25 maxDrift={} minSplit={} withdrawn=6",largest,leastSplit);
        h.succeed();
    }
}
