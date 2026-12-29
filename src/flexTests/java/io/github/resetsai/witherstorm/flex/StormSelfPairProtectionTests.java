package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormBite;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Tractor, bite, tentacle and intake must spare the storm body and the paired player. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormSelfPairProtectionTests {
    private static final BlockPos BASE = new BlockPos(81200,300,400);
    private static final StormScore.Cue IDLE = StormScore.idle();

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void draftPairKeep(GameTestHelper h) { run(h,570,StormSelfPairProtectionTests::draftPair); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void draftFootingKeep(GameTestHelper h) { run(h,571,StormSelfPairProtectionTests::draftFooting); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void tentacleAimKeep(GameTestHelper h) { run(h,572,StormSelfPairProtectionTests::tentacleAim); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void tentacleDebitKeep(GameTestHelper h) { debit(h,573,true); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void biteFieldKeep(GameTestHelper h) { run(h,574,StormSelfPairProtectionTests::biteField); }

    @GameTest(template = "joint", timeoutTicks = 520)
    public static void bitePinchKeep(GameTestHelper h) { new BiteColumn(h,575).run(470); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void liftSafeKeep(GameTestHelper h) { run(h,576,StormSelfPairProtectionTests::liftSafe); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void liftDebitKeep(GameTestHelper h) { debit(h,577,false); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void selfBodyKeep(GameTestHelper h) { run(h,578,StormSelfPairProtectionTests::selfBody); }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void rebindKeep(GameTestHelper h) { run(h,579,StormSelfPairProtectionTests::rebind); }

    @FunctionalInterface
    private interface Probe { void check(GameTestHelper h,Stage stage); }

    private static void run(GameTestHelper h,int slot,Probe probe) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        var site = BASE.offset(slot*64,0,0);
        int x = site.getX()>>4, z = site.getZ()>>4;
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
            world.setChunkForced(x+dx,z+dz,true);
        h.runAfterDelay(30,() -> {
            var stage = new Stage(world,site);
            try {
                h.assertTrue(TendrilTrace.loaded(world,site),"Unloaded site");
                stage.open();
                probe.check(h,stage);
            } finally {
                stage.close();
                for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
                    world.setChunkForced(x+dx,z+dz,false);
            }
            h.succeed();
        });
    }

    private static void debit(GameTestHelper h,int slot,boolean tentacle) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        var site = BASE.offset(slot*64,0,0);
        int x = site.getX()>>4, z = site.getZ()>>4;
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
            world.setChunkForced(x+dx,z+dz,true);
        var stage = new Stage(world,site);
        h.runAfterDelay(30,() -> {
            h.assertTrue(TendrilTrace.loaded(world,site),"Unloaded site");
            stage.open();
            stage.dismount();
            if (tentacle) tentacleControl(h,stage);
            else liftControl(h,stage);
        });
        h.runAfterDelay(31,() -> {
            stage.install(BlockPos.ZERO,stage.partner.getUUID());
            if (tentacle) tentacleDeny(h,stage);
            else liftDeny(h,stage);
        });
        h.runAfterDelay(32,() -> {
            try {
                stage.install(BlockPos.ZERO,stage.partner.getUUID());
                if (tentacle) tentacleLeave(h,stage);
                else liftLeave(h,stage);
            } finally {
                stage.close();
                for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
                    world.setChunkForced(x+dx,z+dz,false);
            }
            h.succeed();
        });
    }

    private static void draftPair(GameTestHelper h,Stage stage) {
        var pig = stage.pig(stage.site.east(3));
        try {
            h.assertTrue(StormStage.protectedByBond(stage.world,stage.id,stage.partner)
                    && StormStage.protectedByBond(stage.world,stage.id,stage.boat)
                    && StormStage.protectedByBond(stage.world,stage.id,stage.rider)
                    && !StormDraft.movable(stage.world,stage.id,stage.partner),
                    "Ride tree lost paired protection");
            stage.partner.stopRiding();
            stage.rider.stopRiding();
            h.assertTrue(!StormDraft.movable(stage.world,stage.id,stage.partner)
                    && StormDraft.movable(stage.world,stage.id,pig)
                    && !StormStage.canTarget(stage.world,stage.partner)
                    && !StormStage.canTarget(stage.world,stage.pet)
                    && StormStage.protectedByBond(stage.world,stage.id,stage.partner),
                    "Draft admitted the paired tree or skipped a control pig");
            stage.pair(stage.op);
            h.assertTrue(StormDraft.movable(stage.world,stage.id,stage.partner)
                    && StormDraft.movable(stage.world,stage.id,pig),"Unpaired survival partner stayed immune");
            stage.pair(stage.partner);
            h.assertTrue(!StormDraft.movable(stage.world,stage.id,stage.partner)
                    && StormDraft.movable(stage.world,stage.id,pig),"Rebound draft lost protection or control");
            LogUtils.getLogger().info("FLEX_SELF_PAIR draft=deny pig=allow pet=deny ride=deny rebind=deny");
        } finally {
            pig.discard();
        }
    }

    private static void draftFooting(GameTestHelper h,Stage stage) {
        stage.dismount();
        stage.world.setBlock(stage.site,Blocks.STONE.defaultBlockState(),18);
        stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
        var far = stage.site.east(6);
        stage.world.setBlock(far,Blocks.STONE.defaultBlockState(),18);
        try {
            h.assertTrue(StormStage.nearBond(stage.world,stage.id,stage.site)
                    && !StormStage.permittedTarget(stage.world,stage.id,stage.site)
                    && StormStage.permittedTarget(stage.world,stage.id,far)
                    && stage.world.getBlockState(stage.site).is(Blocks.STONE),
                    "Draft footing missed the paired support or blocked a far cell");
            LogUtils.getLogger().info("FLEX_SELF_PAIR draftFooting=deny far=allow stone=kept");
        } finally {
            stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
            stage.world.setBlock(far,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static void tentacleAim(GameTestHelper h,Stage stage) {
        stage.install(stage.site.offset(7000,0,0),stage.partner.getUUID());
        var work = stage.work();
        stage.dismount();
        stage.world.setBlock(stage.site,Blocks.STONE.defaultBlockState(),18);
        stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
        var far = Vec3.atCenterOf(stage.site.east(6));
        try {
            h.assertTrue(!work.permitted(stage.world,stage.site),"Tentacle permitted a paired footing");
            var listed = stage.world.getServer().getPlayerList().getPlayer(stage.op.getUUID());
            h.assertTrue(listed==stage.op,"Operator missing from the player list: "+listed);
            boolean denied = false;
            try { work.aim(stage.op,2,Vec3.atCenterOf(stage.site)); }
            catch (IllegalStateException expected) {
                denied = expected.getMessage().contains("配对玩家") || expected.getMessage().contains("本体");
            }
            h.assertTrue(denied,"Tentacle aimed at the paired footing");
            stage.partner.setPos(Vec3.atCenterOf(stage.site).add(8,0,0));
            h.assertTrue(work.permitted(stage.world,stage.site),"Cleared footing stayed blocked");
            work.aim(stage.op,2,far);
            LogUtils.getLogger().info("FLEX_SELF_PAIR tentacleAim=deny leave=allow");
        } finally {
            work.release(2);
            stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static TendrilCut.Sweep sweep(Stage stage) {
        return new TendrilCut.Sweep(Vec3.atCenterOf(stage.site).add(0,0,-1),Vec3.atCenterOf(stage.site));
    }

    private static void tentacleControl(GameTestHelper h,Stage stage) {
        stage.world.setBlock(stage.site,Blocks.STONE.defaultBlockState(),18);
        stage.cut = stage.cut();
        stage.cut.start(stage.op,2,stage.site,stage.site);
        var held = stage.cut.tick(stage.world,2,List.of(sweep(stage)));
        h.assertTrue(held.size()==1 && stage.world.isEmptyBlock(stage.site)
                && stage.cut.ack(stage.world,held.getFirst().id()),
                "Control tentacle debit failed");
        stage.cut.stop();
        stage.world.setBlock(stage.site,Blocks.STONE.defaultBlockState(),18);
    }

    private static void tentacleDeny(GameTestHelper h,Stage stage) {
        stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
        stage.cut.start(stage.op,2,stage.site,stage.site);
        var held = stage.cut.tick(stage.world,2,List.of(sweep(stage)));
        h.assertTrue(held.isEmpty() && stage.world.getBlockState(stage.site).is(Blocks.STONE),
                "Tentacle debited the paired footing");
        stage.cut.stop();
    }

    private static void tentacleLeave(GameTestHelper h,Stage stage) {
        stage.partner.setPos(Vec3.atCenterOf(stage.site).add(8,0,0));
        stage.cut.start(stage.op,2,stage.site,stage.site);
        var held = stage.cut.tick(stage.world,2,List.of(sweep(stage)));
        h.assertTrue(held.size()==1 && stage.world.isEmptyBlock(stage.site)
                && stage.cut.ack(stage.world,held.getFirst().id()),
                "Unprotected tentacle debit failed");
        stage.cut.stop();
        stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        LogUtils.getLogger().info("FLEX_SELF_PAIR tentacleDebit=control deny leave=allow");
    }

    private static void biteField(GameTestHelper h,Stage stage) {
        stage.dismount();
        for (int i=0;i<4;i++) stage.world.setBlock(stage.site.above(i),Blocks.OAK_LOG.defaultBlockState(),18);
        stage.partner.setPos(Vec3.atCenterOf(stage.site).add(24,0,0));
        try {
            var open = new StormClampField(stage.world,stage.id,BlockPos.ZERO,stage.site,4);
            h.assertTrue(open.unchanged(stage.world),"Open bite field was already blocked");
            stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
            boolean denied = false;
            try { new StormClampField(stage.world,stage.id,BlockPos.ZERO,stage.site,4); }
            catch (IllegalStateException expected) { denied = true; }
            h.assertTrue(denied && stage.world.getBlockState(stage.site).is(Blocks.OAK_LOG),
                    "Bite field ignored the paired player");
            stage.partner.setPos(Vec3.atCenterOf(stage.site).add(24,0,0));
            var field = new StormClampField(stage.world,stage.id,BlockPos.ZERO,stage.site,4);
            h.assertTrue(field.unchanged(stage.world),"Cleared bite field stayed blocked");
            LogUtils.getLogger().info("FLEX_SELF_PAIR biteField=deny leave=allow");
        } finally {
            for (int i=0;i<4;i++) stage.world.setBlock(stage.site.above(i),Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static void liftSafe(GameTestHelper h,Stage stage) {
        stage.dismount();
        stage.world.setBlock(stage.site,Blocks.OAK_LOG.defaultBlockState(),18);
        stage.world.setBlock(stage.site.north(),Blocks.AIR.defaultBlockState(),18);
        var lift = new StormLift(stage.op,stage.id,stage.site,Direction.NORTH,1);
        try {
            h.assertTrue(lift.safe(stage.world,stage.op),"Fresh lift was unsafe");
            stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
            h.assertTrue(!lift.safe(stage.world,stage.op)
                    && stage.world.getBlockState(stage.site).is(Blocks.OAK_LOG),
                    "Lift stayed safe on paired footing");
            stage.partner.setPos(Vec3.atCenterOf(stage.site).add(8,0,0));
            h.assertTrue(lift.safe(stage.world,stage.op),"Lift stayed blocked after the partner left");
            LogUtils.getLogger().info("FLEX_SELF_PAIR liftSafe=deny leave=allow");
        } finally {
            stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static void liftControl(GameTestHelper h,Stage stage) {
        stage.world.setBlock(stage.site,Blocks.OAK_LOG.defaultBlockState(),18);
        stage.plan = new StormLift[]{new StormLift(stage.op,stage.id,stage.site,Direction.NORTH,1)};
        stage.cut = new TendrilCut(stage.id,(world,key) -> key.equals(stage.op.getUUID())?stage.op:null);
        stage.cut.aperture(stage.op,1,stage.site,() -> stage.plan[0].safe(stage.world,stage.op),stage.plan[0]);
        var held = stage.cut.tick(stage.world,12,List.of(sweep(stage)));
        h.assertTrue(held.size()==1 && stage.world.isEmptyBlock(stage.site)
                && stage.cut.ack(stage.world,held.getFirst().id()),
                "Control intake debit failed");
        stage.cut.stop();
        stage.world.setBlock(stage.site,Blocks.OAK_LOG.defaultBlockState(),18);
        stage.plan[0] = new StormLift(stage.op,stage.id,stage.site,Direction.NORTH,1);
    }

    private static void liftDeny(GameTestHelper h,Stage stage) {
        stage.partner.setPos(Vec3.atBottomCenterOf(stage.site.above()));
        stage.cut.aperture(stage.op,1,stage.site,() -> stage.plan[0].safe(stage.world,stage.op),stage.plan[0]);
        var held = stage.cut.tick(stage.world,12,List.of(sweep(stage)));
        h.assertTrue(held.isEmpty() && stage.world.getBlockState(stage.site).is(Blocks.OAK_LOG),
                "Intake debited the paired footing");
        stage.cut.stop();
    }

    private static void liftLeave(GameTestHelper h,Stage stage) {
        stage.partner.setPos(Vec3.atCenterOf(stage.site).add(8,0,0));
        h.assertTrue(stage.plan[0].safe(stage.world,stage.op),"Lift stayed blocked after the partner left");
        stage.cut.aperture(stage.op,1,stage.site,() -> stage.plan[0].safe(stage.world,stage.op),stage.plan[0]);
        var held = stage.cut.tick(stage.world,12,List.of(sweep(stage)));
        h.assertTrue(held.size()==1 && stage.world.isEmptyBlock(stage.site)
                && stage.cut.ack(stage.world,held.getFirst().id()),
                "Unprotected intake debit failed");
        stage.cut.stop();
        stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        LogUtils.getLogger().info("FLEX_SELF_PAIR liftDebit=control deny leave=allow");
    }

    private static void selfBody(GameTestHelper h,Stage stage) {
        var work = stage.work();
        var frame = work.frame();
        var point = new org.joml.Vector3d(-948.5,-333.5,245.5);
        frame.project(frame.rig().bind(2,point.x,point.y,point.z),point);
        stage.install(stage.site.subtract(BlockPos.containing(point.x,point.y,point.z)),stage.partner.getUUID());
        work = stage.work();
        stage.world.setBlock(stage.site,Blocks.STONE.defaultBlockState(),18);
        try {
            h.assertTrue(!work.clearBody(stage.world,stage.site,0)
                    && !StormStage.permittedTarget(stage.world,stage.id,stage.site)
                    && !work.permitted(stage.world,stage.site)
                    && stage.world.getBlockState(stage.site).is(Blocks.STONE),
                    "Own body cell stayed a legal target");
            boolean denied = false;
            try { work.aim(stage.op,2,Vec3.atCenterOf(stage.site)); }
            catch (IllegalStateException expected) {
                denied = expected.getMessage().contains("配对玩家") || expected.getMessage().contains("本体");
            }
            h.assertTrue(denied,"Tentacle aimed at its own cell");
            LogUtils.getLogger().info("FLEX_SELF_PAIR self=deny stone=kept");
        } finally {
            work.release(2);
            stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static void rebind(GameTestHelper h,Stage stage) {
        long before = StormStage.bondVersion(stage.world,stage.id);
        stage.dismount();
        stage.world.setBlock(stage.site,Blocks.OAK_LOG.defaultBlockState(),18);
        var lift = new StormLift(stage.op,stage.id,stage.site,Direction.NORTH,1);
        float hp = stage.partner.getHealth();
        try {
            h.assertTrue(lift.safe(stage.world,stage.op),"Lift unsafe before rebind");
            stage.pair(stage.op);
            stage.pair(stage.partner);
            h.assertTrue(StormStage.bondVersion(stage.world,stage.id)!=before
                    && !lift.safe(stage.world,stage.op)
                    && !StormDraft.movable(stage.world,stage.id,stage.partner)
                    && stage.partner.hurt(stage.world.damageSources().fellOutOfWorld(),1)
                    && stage.partner.getHealth()<hp,
                    "A-B-A rebind restored a stale intake or muted external damage");
            LogUtils.getLogger().info("FLEX_SELF_PAIR rebind=deny external=allow");
        } finally {
            stage.world.setBlock(stage.site,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private static final class BiteColumn extends StormIntakeTests.Test {
        private final UUID id = UUID.randomUUID();
        private final StormRig model = StormAssets.load().join();
        private final StormWork work = new StormWork(id,(level,key) -> key.equals(player.getUUID())?player:null);
        private final StormBite.Stop stop = new StormBite(model,1).close(-25,-501,1008,24);
        private ServerPlayer partner;
        private StormStage previous;

        BiteColumn(GameTestHelper h,int index) { super(h,index); }

        @Override boolean sample() {
            if (source==null) {
                var cell = anchor.offset(14,32,24);
                if (!world.isPositionEntityTicking(cell)) return false;
                source = cell;
                var center = Vec3.atCenterOf(cell);
                PlayerFixture.look(player,center.add(-8,0,0),center);
                for (int i=0;i<24;i++) world.setBlockAndUpdate(source.above(i),Blocks.OAK_LOG.defaultBlockState());
                previous = world.getDataStorage().get(StormStage.FACTORY,StormStage.FILE);
                var tag = new CompoundTag();
                tag.putInt("Format",1);
                tag.putUUID("Id",id);
                tag.putLong("Origin",source.offset(25,501,-1008).asLong());
                tag.putString("Mode","LIVE");
                tag.putInt("Divisor",1);
                tag.putLong("Epoch",1);
                tag.put("Targeting",new StormPolicy(id,player.getUUID()).save());
                world.getDataStorage().set(StormStage.FILE,StormStage.read(tag,world.registryAccess()));
                partner = PlayerFixture.make(world,"BiteWard");
                partner.setGameMode(GameType.SURVIVAL);
                world.addNewPlayer(partner);
                StormStage.configure(player.createCommandSourceStack(),true,p -> p.transfer(partner.getUUID()));
            }
            return step(access(player),frame++);
        }

        @Override boolean step(VolumeAccess ctx,int frame) {
            long tick = world.getGameTime();
            var origin = source.offset(25,501,-1008);
            var pressure = new StormPacket.Pressure(1,frame==0?1:stop.gape(),stop.gape());
            work.tick(world,new StormPacket(id,tick,origin,1,StormPacket.Mode.LIVE,tick-frame,
                    IDLE,IDLE,null,StormPaths.EMPTY,null,pressure),model);
            if (frame==0) {
                partner.setPos(Vec3.atBottomCenterOf(source.above()));
                h.assertTrue(!work.outsideMouth(world,source,24)
                        && !work.pinch(player,1,source,24,stop,() -> true)
                        && world.getBlockState(source).is(Blocks.OAK_LOG),
                        "Bite debited the paired footing");
                return false;
            }
            partner.setPos(Vec3.atCenterOf(source).add(16,0,0));
            h.assertTrue(work.outsideMouth(world,source,24),"Cleared mouth stayed blocked");
            boolean paid = work.pinch(player,1,source,24,stop,() -> true);
            h.assertTrue(paid && world.isEmptyBlock(source)
                    && world.getBlockState(source.above()).is(Blocks.OAK_LOG),
                    "Unprotected bite debit failed");
            LogUtils.getLogger().info("FLEX_SELF_PAIR bitePinch=deny leave=allow");
            return true;
        }

        @Override void cleanup() {
            work.reset();
            if (partner!=null) world.removePlayerImmediately(partner,Entity.RemovalReason.DISCARDED);
            world.getDataStorage().set(StormStage.FILE,previous);
            if (source!=null) for (int i=0;i<24;i++) world.removeBlock(source.above(i),false);
        }
    }

    private static final class Stage {
        final ServerLevel world;
        final BlockPos site;
        final UUID id = UUID.randomUUID();
        final StormStage previous;
        ServerPlayer op,partner;
        Wolf pet;
        Pig rider;
        net.minecraft.world.entity.vehicle.Boat boat;
        TendrilCut cut;
        StormLift[] plan;

        Stage(ServerLevel world,BlockPos site) {
            this.world = world;
            this.site = site;
            previous = world.getDataStorage().get(StormStage.FACTORY,StormStage.FILE);
        }

        void open() {
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"PairPilot"),false);
            op = new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),op,cookie) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            op.setPos(Vec3.atCenterOf(site).add(5,0,0));
            op.setGameMode(GameType.CREATIVE);
            world.addNewPlayer(op);
            list(op,true);
            partner = PlayerFixture.make(world,"PairWard");
            partner.setPos(Vec3.atCenterOf(site).add(8,0,0));
            partner.setGameMode(GameType.SURVIVAL);
            world.addNewPlayer(partner);
            pet = EntityType.WOLF.create(world);
            pet.setOwnerUUID(partner.getUUID());
            pet.setPos(Vec3.atCenterOf(site).add(9,0,0));
            world.addFreshEntity(pet);
            boat = EntityType.BOAT.create(world);
            rider = EntityType.PIG.create(world);
            boat.setPos(Vec3.atCenterOf(site).add(10,0,0));
            rider.setPos(boat.position());
            world.addFreshEntity(boat);
            world.addFreshEntity(rider);
            partner.startRiding(boat,true);
            rider.startRiding(boat,true);
            install(BlockPos.ZERO,partner.getUUID());
        }

        void install(BlockPos origin,UUID manager) {
            var tag = new CompoundTag();
            tag.putInt("Format",1);
            tag.putUUID("Id",id);
            tag.putLong("Origin",origin.asLong());
            tag.putString("Mode","LIVE");
            tag.putInt("Divisor",1);
            tag.putLong("Epoch",1);
            tag.put("Targeting",new StormPolicy(id,manager).save());
            world.getDataStorage().set(StormStage.FILE,StormStage.read(tag,world.registryAccess()));
            StormAssets.load().join();
            StormStage.update(world);
            if (manager!=null) pair(partner);
        }

        void pair(ServerPlayer who) {
            StormStage.configure(op.createCommandSourceStack(),true,
                    p -> p.transfer(who==null?null:who.getUUID()));
        }

        StormWork work() {
            var work = StormStage.currentWork(world,id,1);
            if (work==null) throw new IllegalStateException("Missing accepted stage");
            return work;
        }

        TendrilCut cut() {
            return new TendrilCut(id,(level,key) -> key.equals(op.getUUID())?op:null,
                    (level,group,pos) -> work().permitted(level,pos));
        }

        @SuppressWarnings("unchecked")
        void list(ServerPlayer who,boolean add) {
            var players = world.getServer().getPlayerList();
            try {
                for (Class<?> type=players.getClass(); type!=null; type=type.getSuperclass()) {
                    for (var field:type.getDeclaredFields()) {
                        if (!java.util.Map.class.isAssignableFrom(field.getType())) continue;
                        field.setAccessible(true);
                        var map = (java.util.Map<Object,Object>) field.get(players);
                        if (add) {
                            map.put(who.getUUID(),who);
                            if (players.getPlayer(who.getUUID())==who) return;
                            map.remove(who.getUUID(),who);
                        } else if (map.get(who.getUUID())==who) {
                            map.remove(who.getUUID(),who);
                            return;
                        }
                    }
                }
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Player list fixture",error);
            }
            if (add) throw new IllegalStateException("Player list fixture");
        }

        void dismount() {
            if (partner!=null) partner.stopRiding();
            if (rider!=null) rider.stopRiding();
        }

        Pig pig(BlockPos at) {
            var pig = EntityType.PIG.create(world);
            pig.setPos(Vec3.atCenterOf(at));
            world.addFreshEntity(pig);
            return pig;
        }

        void close() {
            if (pet!=null) pet.discard();
            if (rider!=null) rider.discard();
            if (boat!=null) boat.discard();
            if (cut!=null) cut.stop();
            if (partner!=null) world.removePlayerImmediately(partner,Entity.RemovalReason.DISCARDED);
            if (op!=null) {
                list(op,false);
                world.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            }
            world.getDataStorage().set(StormStage.FILE,previous);
        }
    }
}
