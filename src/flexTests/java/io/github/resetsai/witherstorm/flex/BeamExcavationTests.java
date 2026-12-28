package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamExcavationTests {
    private abstract static class Test extends RigFixture {
        final BeamExcavation beam = new BeamExcavation();
        final ServerPlayer player;
        final BlockPos source = anchor.offset(1,8,2);
        final Vec3 originMouth = Vec3.atCenterOf(source).add(0,0,-13);
        boolean admin = true;
        int ticks;

        Test(GameTestHelper h,int index) {
            super(h,index);
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"BeamProbe"),false);
            player = new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
                @Override protected int getPermissionLevel() { return admin ? 2 : 0; }
            };
            new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            player.setGameMode(GameType.CREATIVE);
        }

        @Override boolean sample() {
            if (!world.isPositionEntityTicking(source) || !world.isPositionEntityTicking(BlockPos.containing(originMouth))
                    || !world.isPositionEntityTicking(source.south(8))) return false;
            if (ticks==0) PlayerFixture.look(player,originMouth.add(-2,2,0),Vec3.atCenterOf(source));
            return step(ticks++);
        }

        abstract boolean step(int t);

        BlockHitResult ray(Vec3 mouth,BlockPos end) {
            return world.clip(new ClipContext(mouth,Vec3.atCenterOf(end),ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.ANY,player));
        }

        List<ItemEntity> items() {
            return world.getEntitiesOfClass(ItemEntity.class,new AABB(source).inflate(20));
        }

        void deny(Runnable action) {
            try { action.run(); } catch (IllegalStateException expected) { return; }
            h.fail("Unexpected excavation authorization");
        }

        @Override void cleanup() {
            beam.stop();
            for (var p : BlockPos.betweenClosed(source.offset(-1,-1,-4),source.offset(1,1,7))) {
                if (world.getBlockEntity(p) instanceof Container box) box.clearContent();
                world.removeBlock(p.immutable(),false);
            }
            items().forEach(ItemEntity::discard);
        }
    }

    @GameTest(template = "joint",timeoutTicks = 450)
    public static void beamPullsActualItems(GameTestHelper h) {
        new Test(h,190) {
            final HashMap<UUID,Vec3> seen = new HashMap<>();
            final HashSet<UUID> received = new HashSet<>();
            double maxSpeed, shift;
            int noAimArrivals;

            @Override boolean step(int t) {
                var end = source.south(7);
                if (t==0) {
                    for (var p : BlockPos.betweenClosed(source.offset(-1,-1,0),end.offset(1,1,0)))
                        world.setBlockAndUpdate(p.immutable(),Blocks.STONE.defaultBlockState());
                    h.assertTrue(!player.canInteractWithBlock(source,0),"Fixture should be beyond hand reach");
                    beam.start(player,source,end);
                }
                var mouth = originMouth.add(.28*Math.sin(.09*t),.2*Math.sin(.07*t),0);
                shift = Math.max(shift,mouth.distanceTo(originMouth));
                var hit = t<24 ? ray(mouth,end) : null;
                for (var item : beam.tick(world,mouth,hit)) {
                    h.assertTrue(received.add(item.getUUID()) && item.getBoundingBox().getCenter().distanceTo(mouth)<=.320001
                            && item.getItem().is(Items.STONE) && world.getEntity(item.getUUID())==item,
                            "Duplicated or remote arrival");
                    if (hit==null) noAimArrivals++;
                }
                h.assertTrue(beam.tick(world,mouth,hit).isEmpty(),"Duplicate same-tick callback");
                int expected = Math.min(8,1+t/3);
                for (int i=0;i<8;i++) {
                    var p = source.south(i);
                    h.assertTrue(world.isEmptyBlock(p)==(i<expected) && world.getBlockState(p.west()).is(Blocks.STONE)
                            && world.getBlockState(p.east()).is(Blocks.STONE),"Wrong cut at t="+t+" p="+p+" "+beam.status());
                }
                var moving = items();
                h.assertTrue(moving.size()==expected,"Lost, merged or duplicated entity");
                for (var item : moving) {
                    Vec3 previous = seen.put(item.getUUID(),item.position());
                    if (previous != null) maxSpeed = Math.max(maxSpeed,item.position().distanceTo(previous));
                    var tag = new CompoundTag();
                    h.assertTrue(item.getItem().getCount()==1 && item.hasPickUpDelay()
                            && item.shouldBeSaved() && item.save(tag) && tag.getString("id").equals("minecraft:item")
                            && tag.getShort("PickupDelay")==0 && !tag.getBoolean("NoGravity"),
                            "Unsafe item lifetime or serialisation");
                }
                if (received.size()!=8) {
                    h.assertTrue(t<90,"Beam stalled " + beam.status());
                    return false;
                }
                h.assertTrue(received.equals(seen.keySet()) && maxSpeed<=.65001 && maxSpeed>.5
                        && shift>.2 && noAimArrivals>=6,"No evidence of bounded pursuit");
                beam.stop();
                h.assertTrue(items().stream().allMatch(item -> !item.hasPickUpDelay()) && items().size()==8,
                        "Stop destroyed or locked collected pieces");
                LogUtils.getLogger().info("FLEX_BEAM_TEST cuts=8 period=3 intactNeighbors=16 actualItems=8 arrivals=8 afterRay={} maxStep={} mouthShift={} unlocked=8",
                        noAimArrivals,maxSpeed,shift);
                return true;
            }
        }.run(420);
    }

    public static final class Veto {
        final Test test;
        int mode, calls;
        Veto(Test test) { this.test = test; }
        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (event.getPlayer()!=test.player) return;
            if (mode==1) {
                calls++;
                event.setCanceled(true);
            }
            if (mode==3) {
                calls++;
                test.world.setBlockAndUpdate(test.source,Blocks.GLASS.defaultBlockState());
            }
        }
        @SubscribeEvent public void onSpawn(EntityJoinLevelEvent event) {
            if (mode==2 && event.getEntity() instanceof ItemEntity item
                    && item.position().distanceToSqr(Vec3.atCenterOf(test.source))<2) {
                calls++;
                event.setCanceled(true);
            }
        }
    }

    @GameTest(template = "joint",timeoutTicks = 430)
    public static void beamGuards(GameTestHelper h) {
        new Test(h,191) {
            final Veto veto = new Veto(this);
            @Override boolean step(int t) {
                var mouth = originMouth;
                if (t==0) {
                    deny(() -> beam.start(player,source,source.east(9)));
                    var unloaded = source.west(16384);
                    deny(() -> beam.start(player,unloaded,unloaded));
                    h.assertTrue(!world.hasChunkAt(unloaded),"Authorized unloaded area");
                    admin = false;
                    deny(() -> beam.start(player,source,source));
                    admin = true;
                    player.setGameMode(GameType.SURVIVAL);
                    deny(() -> beam.start(player,source,source));
                    player.setGameMode(GameType.CREATIVE);
                    beam.start(player,source,source);
                }
                if (t<24) {
                    if (t%3!=0) return false;
                    var state = switch (t) {
                        case 0 -> Blocks.GLASS;
                        case 6 -> Blocks.CHEST;
                        case 9 -> Blocks.FURNACE;
                        default -> Blocks.STONE;
                    };
                    world.setBlockAndUpdate(source,state.defaultBlockState());
                    if (t==6) ((Container)world.getBlockEntity(source)).setItem(4,new ItemStack(Items.DIAMOND,5));
                    if (t==12) world.setBlockAndUpdate(source.west(),Blocks.STONE.defaultBlockState());
                    var hit = ray(mouth,t==12 ? source.west() : source);
                    if (t==3) world.setBlockAndUpdate(source.north(3),Blocks.GLASS.defaultBlockState());
                    veto.mode = (t-12)/3;
                    NeoForge.EVENT_BUS.register(veto);
                    try { beam.tick(world,mouth,hit); }
                    finally { NeoForge.EVENT_BUS.unregister(veto); }
                    if (t==3) world.removeBlock(source.north(3),false);
                    h.assertTrue(world.getBlockState(source).is(t==21 ? Blocks.GLASS : state) && items().isEmpty(),
                            "Forbidden material or stale ray removed source at "+t);
                    if (t==6) {
                        var box = (Container)world.getBlockEntity(source);
                        h.assertTrue(box.getItem(4).getCount()==5,"Touched protected inventory");
                        box.clearContent();
                    }
                    if (t==12) h.assertTrue(world.getBlockState(source.west()).is(Blocks.STONE),"Went outside area");
                    return false;
                }
                if (t==24) {
                    h.assertTrue(veto.calls==3,"Missing break/spawn/race events");
                    beam.stop();
                    world.setBlockAndUpdate(source,Blocks.STONE.defaultBlockState());
                    beam.start(player,source,source);
                    var above = Vec3.atCenterOf(source).add(0,49.5,0);
                    beam.tick(world,above,ray(above,source));
                    h.assertTrue(beam.active() && !world.isEmptyBlock(source) && items().isEmpty(),"Overrange hit accepted");
                    beam.stop();
                }
                if (t==27 || t==30) {
                    if (t==30) world.setBlockAndUpdate(source,Blocks.CLAY.defaultBlockState());
                    beam.start(player,source,source);
                    beam.tick(world,mouth,ray(mouth,source));
                    h.assertTrue(world.isEmptyBlock(source) && items().size()==(t==27 ? 1 : 2),"Missing real item");
                }
                if (t==28) {
                    admin = false;
                    beam.tick(world,mouth,null);
                    h.assertTrue(!beam.active() && !items().getFirst().hasPickUpDelay(),"Kept steering without permission");
                    admin = true;
                }
                if (t==31) world.setBlockAndUpdate(source.north(3),Blocks.GLASS.defaultBlockState());
                if (t>=31 && t<=35) beam.tick(world,mouth,null);
                if (t==35) {
                    h.assertTrue(items().size()==2 && items().stream().noneMatch(ItemEntity::hasPickUpDelay)
                            && items().stream().allMatch(item -> item.getZ()>source.north(3).getZ()+1),
                            "Steered through a new wall or lost an item");
                    beam.stop();
                    LogUtils.getLogger().info("FLEX_BEAM_TEST veto=break,spawn,changedSource protected=glass,chest5,furnace,occlusion,range,bounds,unloaded revoked=1 obstructed=1 looseItems=2");
                }
                if (t==36) {
                    world.setBlockAndUpdate(source,Blocks.CALCITE.defaultBlockState());
                    var above = Vec3.atCenterOf(source).add(0,48.5,0);
                    beam.start(player,source,source);
                    beam.tick(world,above,ray(above,source));
                    h.assertTrue(world.isEmptyBlock(source) && items().size()==3,"Did not include exact 48-block hit");
                }
                if (t<42) return false; // no controller heartbeat
                h.assertTrue(items().size()==3 && items().stream().noneMatch(ItemEntity::hasPickUpDelay),
                        "Abandoned collector kept the item uncollectable");
                LogUtils.getLogger().info("FLEX_BEAM_TEST exact48=accepted loaded49=refused watchdog=unlocked");
                return true;
            }
        }.run(400);
    }
}
