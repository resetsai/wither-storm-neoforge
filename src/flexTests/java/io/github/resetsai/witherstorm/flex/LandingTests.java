package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LandingTests {
    private static final String KEY = "witherstorm:footing";

    @GameTest(template = "joint",timeoutTicks = 1100)
    public static void coldReturn(GameTestHelper h) {
        new RigFixture(h,166,true) {
            final ServerPlayer p = PlayerFixture.make(world,"Reconnect");
            FlexRig cold, stalled;
            ServerPlayer late;
            Vec3 feet;
            int ticks, start, released, leases, ends, sent;

            void observePackets() {
                var server = world.getServer();
                var cookie = CommonListenerCookie.createInitial(p.getGameProfile(),false);
                new ServerGamePacketListenerImpl(server,new Connection(PacketFlow.SERVERBOUND),p,cookie) {
                    @Override public void send(Packet<?> packet) {
                        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof LandingPacket l) {
                            if (l.waiting()) {
                                leases++;
                                sent = server.getTickCount();
                            } else ends++;
                        }
                    }
                    @Override public void send(Packet<?> packet,PacketSendListener listener) { send(packet); }
                };
            }

            ServerPlayer returning(String name) {
                var other = PlayerFixture.make(world,name);
                other.setPos(feet);
                other.getPersistentData().put(KEY,p.getPersistentData().getCompound(KEY).copy());
                return other;
            }

            void save() {
                observePackets();
                p.setGameMode(GameType.CREATIVE);
                p.getAbilities().flying = false;
                p.setPos(rig.projected().map.project(21.62,1,3.52));
                var floor = new SurfaceMotion(rig.projected()).support(p.getBoundingBox(),.15,.15);
                h.assertTrue(floor != null && rig.pose().yaw()>45,"Need actual bent deck");
                p.setPos(p.getX(),floor.point().y,p.getZ());
                p.setOnGround(true);
                feet = p.position();
                var tag = rig.save(new CompoundTag(),world.registryAccess());
                cold = FlexRig.read(tag,world.registryAccess());
                stalled = FlexRig.read(tag,world.registryAccess());
                h.assertTrue(FlexRig.find(world)==null,"Unexpected active world fixture");
                try {
                    world.getDataStorage().set("witherstorm_flex",rig);
                    Landings.remember(new PlayerTickEvent.Post(p));
                    h.assertTrue(p.getPersistentData().contains(KEY),"Missing saved support");
                    world.getDataStorage().set("witherstorm_flex",cold);
                    Landings.login(new PlayerEvent.PlayerLoggedInEvent(p));
                } finally {
                    world.getDataStorage().set("witherstorm_flex",null);
                }
                h.assertTrue(cold.landings.waiting(p),"Standing creative not protected");
                start = world.getServer().getTickCount();
                late = returning("Stalled");
                stalled.landings.begin(stalled,late);

                var unrelated = PlayerFixture.make(world,"FirstLogin");
                unrelated.setPos(feet);
                cold.landings.begin(cold,unrelated);
                h.assertTrue(!cold.landings.waiting(unrelated),"First login held");
                var flying = returning("Flying");
                flying.getAbilities().flying = true;
                cold.landings.begin(cold,flying);
                h.assertTrue(!cold.landings.waiting(flying),"Flying player held");
                var left = returning("OtherWorld");
                cold.landings.begin(cold,left);
                Landings.changedDimension(new PlayerEvent.PlayerChangedDimensionEvent(left,Level.OVERWORLD,Level.NETHER));
                cold.landings.update(cold);
                h.assertTrue(!cold.landings.waiting(left) && !left.getPersistentData().contains(KEY),"Stale dimension hold");
                var corrupt = returning("BadData");
                corrupt.getPersistentData().getCompound(KEY).remove("DeltaX");
                cold.landings.begin(cold,corrupt);
                h.assertTrue(!cold.landings.waiting(corrupt),"Incomplete record held");
                var changed = returning("MovedAway");
                changed.setPos(feet.add(1,0,0));
                cold.landings.begin(cold,changed);
                h.assertTrue(!cold.landings.waiting(changed),"Unrelated location held");
                // An unchanged local cell now projects two blocks away from a player's saved position.
                var far = returning("Far");
                far.setPos(feet.add(2,0,0));
                var distance = far.position();
                far.getPersistentData().getCompound(KEY).putDouble("FeetX",distance.x);
                rig.landings.begin(rig,far);
                h.assertTrue(rig.landings.waiting(far),"Remote case did not exercise reprojection");
                rig.landings.update(rig);
                h.assertTrue(!rig.landings.waiting(far) && far.position().equals(distance)
                        && !far.getPersistentData().contains(KEY),"Distant reposition");
                var sleeping = FlexRig.read(tag,world.registryAccess());
                var leftBehind = returning("Suspended");
                sleeping.landings.begin(sleeping,leftBehind);
                sleeping.sleep();
                sleeping.landings.update(sleeping);
                h.assertTrue(!sleeping.landings.waiting(leftBehind) && !leftBehind.getPersistentData().contains(KEY),
                        "Suspended structure held player");
            }

            @Override boolean sample() {
                if (++ticks==1) rig.setTarget("bend",50);
                if (ticks<230) return false;
                if (ticks==230) save();
                int age = world.getServer().getTickCount()-start;
                stalled.landings.update(stalled);
                h.assertTrue(!stalled.ownsResources() && stalled.landings.waiting(late)==(age<400),"Timeout at "+age);
                if (age<145) {
                    // Simulate unavailable main-world chunks. The cold instance owns no tickets or motor.
                    cold.landings.update(cold);
                    h.assertTrue(leases>0 && ends==0 && world.getServer().getTickCount()-sent<Landings.TIMEOUT,"Client lease expired at "+age);
                    h.assertTrue(!cold.ownsResources() && cold.landings.waiting(p) && p.position().equals(feet),
                            "Early release at "+age);
                    if (age==144) {
                        rig.release();
                        rig = cold;
                    }
                    return false;
                }
                if (released==0) {
                    h.assertTrue(rig==cold && rig.landings.waiting(p),"Missing pending contact");
                    rig.landings.update(rig);
                    var floor = new SurfaceMotion(rig.projected()).support(p.getBoundingBox(),.001,.001);
                    h.assertTrue(leases>=8 && ends==1,"Missing lease packets "+leases+"/"+ends);
                    h.assertTrue(!rig.landings.waiting(p) && p.getPersistentData().contains(KEY)
                            && p.position().distanceTo(feet)<.5 && floor!=null,"Lost landing at "+age);
                    released = age;
                }
                if (age<400) return false;
                h.assertTrue(!late.getPersistentData().contains(KEY) && late.position().equals(feet),"Expired hold moved player");
                LogUtils.getLogger().info("LANDING_COLD release={} timeout={} shift={} leases={} ends={} creative=ok excluded=first,fly,dimension,corrupt,moved,far,sleep",
                        released,age,p.position().distanceTo(feet),leases,ends);
                return true;
            }
        }.run(1050);
    }
}
