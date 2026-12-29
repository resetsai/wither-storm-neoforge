package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormShotMotionTests {
    private enum Trial { CROSS, DRY, TERRAIN, RIDERS, DRAFT, TRANSFER, LATE, SECOND, FAST, EVENT, MOVING }
    private static final BlockPos MID=new BlockPos(66248,247,136);
    private static final Vec3 ORIGIN=Vec3.atCenterOf(MID.north(22)), DIR=new Vec3(0,0,1);
    private final UUID stage=UUID.randomUUID();
    private final ArrayList<ChunkPos> tickets=new ArrayList<>();
    private GameTestHelper h;
    private ServerLevel level;
    private StormStage trial;
    private ServerPlayer op,partner;
    private Pig subject,crossing;
    private Entity vehicle;
    private StormShot shot;
    private Trial mode;
    private int impacts,index;
    private boolean placed,pull;
    private long launched;

    @SubscribeEvent public void impact(ProjectileImpactEvent e) {
        if (e.getRayTraceResult().getLocation().distanceToSqr(ORIGIN)>=32*32) return;
        impacts++;
        if (mode==Trial.EVENT) crossing.move(MoverType.SELF,new Vec3(24,0,0));
    }

    private Pig pig(Vec3 p) {
        var actor=EntityType.PIG.create(level);
        actor.setNoAi(!pull);
        actor.setNoGravity(true);
        actor.setPos(p);
        h.assertTrue(level.addFreshEntity(actor),"Cannot spawn animal");
        return actor;
    }

    private void setup() {
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        var origin=pull?MID.offset(18,413,-1092):new BlockPos(-9000,170,0);
        tag.putLong("Origin",origin.asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        var policy=new StormPolicy(stage,null);
        policy.mode(StormPolicy.Mode.ALL);
        policy.range(22);
        tag.put("Targeting",policy.save());
        trial=StormStage.read(tag,level.registryAccess());
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"FlightTrial")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(Vec3.atCenterOf(MID.east(35)));
        op.setGameMode(GameType.CREATIVE);
        level.addNewPlayer(op);
        StormAssets.load().join();
        launched=level.getGameTime();
        NeoForge.EVENT_BUS.register(this);
    }

    private void start() {
        mode=Trial.values()[index++];
        impacts=0;
        h.assertTrue(level.isEmptyBlock(MID),"Lane occupied");
        if (mode==Trial.TERRAIN) {
            placed=level.setBlock(MID,Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(placed,"Could not place the terrain target");
        }
        else subject=pig(Vec3.atCenterOf(MID));
        crossing=pig(mode==Trial.DRAFT?ORIGIN.add(8.2,0,10):ORIGIN.add(-12,0,mode==Trial.LATE || mode==Trial.MOVING?23.5:8));
        if (mode==Trial.RIDERS) {
            partner=PlayerFixture.make(level,"FlightRider");
            partner.setPos(crossing.position());
            level.addNewPlayer(partner);
            StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(partner.getUUID()));
            vehicle=EntityType.BOAT.create(level);
            vehicle.setNoGravity(true);
            vehicle.setPos(crossing.position());
            h.assertTrue(level.addFreshEntity(vehicle) && partner.startRiding(vehicle,true)
                    && crossing.startRiding(vehicle,true),"Boarding");
            vehicle.positionRider(crossing);
            vehicle.positionRider(partner);
            h.assertTrue(StormStage.protectedByBond(level,stage,crossing),"Same-vehicle protection");
        }
        shot=switch (mode) {
            case DRY -> StormShot.launchDry(op,stage,1,1,ORIGIN,DIR,MID);
            case TERRAIN -> StormShot.launch(op,stage,1,1,ORIGIN,DIR,MID,true,false);
            default -> StormShot.launchMarked(op,stage,1,1,
                    mode==Trial.SECOND?ORIGIN.add(0,0,-16):ORIGIN,DIR,MID,subject,MID);
        };
        h.assertTrue(shot!=null,"Launch "+mode);
    }

    private void finish() {
        if (mode==Trial.TRANSFER) {
            StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(op.getUUID()));
            StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(null));
        }
        var actor=vehicle==null?crossing:vehicle;
        double start=actor.getX();
        Vec3 motion=mode==Trial.DRAFT?StormDraft.velocity(Vec3.ZERO,new Vec3(-1,0,0),Vec3.ZERO,20,1)
                :new Vec3(mode==Trial.FAST?48:24,0,0);
        if (mode==Trial.MOVING) subject.move(MoverType.SELF,new Vec3(0,0,-2));
        if (mode!=Trial.EVENT) actor.move(MoverType.SELF,motion);
        if (vehicle!=null) {
            vehicle.positionRider(crossing);
            vehicle.positionRider(partner);
        }
        h.assertTrue(!shot.tick(level,stage,1) && !shot.tick(level,stage,1),"Wrong terminal result "+mode);
        h.assertTrue(Math.abs(actor.getX()-start-motion.x)<.001,"Crossing was impeded "+mode);
        boolean pays=mode==Trial.LATE || mode==Trial.MOVING;
        LogUtils.getLogger().info("STORM_CROSS mode={} dx={} state={} center={} health={} impacts={} exploded={}",
                mode,actor.getX()-start,shot.state(),shot.position().z-ORIGIN.z,
                subject==null?-1:subject.getHealth(),impacts,shot.exploded());
        h.assertTrue(crossing.getHealth()==crossing.getMaxHealth() && !shot.exploded(),"Unintended effect "+mode);
        if (mode==Trial.TERRAIN) h.assertTrue(level.getBlockState(MID).is(Blocks.STONE),"Hit behind crossing");
        if (subject!=null) h.assertTrue(subject.getHealth()==subject.getMaxHealth()-(pays?2:0),
                "Wrong marked damage "+mode);
        h.assertTrue(impacts==(pays || mode==Trial.EVENT?1:0),"Wrong callback count "+mode);
        if (mode==Trial.TRANSFER || mode==Trial.FAST)
            h.assertTrue(shot.state()==StormShot.State.CANCELLED,"Expected cancellation "+mode);
        else {
            h.assertTrue(shot.state()==StormShot.State.HIT,"Missing contact "+mode);
            double z=shot.position().z-ORIGIN.z;
            double expected=switch (mode) {
                case LATE, EVENT -> 13.55;
                case MOVING -> 11.55;
                case DRAFT -> 1.55;
                case RIDERS -> (12-8-vehicle.getBbWidth()/2.0)*16/24;
                default -> (12-8-crossing.getBbWidth()/2.0)*16/24;
            };
            h.assertTrue(Math.abs(z-expected)<1.e-5,"Wrong contact time "+mode);
            Vec3 gap=shot.impact().subtract(shot.position());
            h.assertTrue(Math.max(Math.max(Math.abs(gap.x),Math.abs(gap.y)),Math.abs(gap.z))<=8.000001,
                    "Contact outside the cube "+mode);
        }
        if (mode==Trial.RIDERS) {
            h.assertTrue(partner.getVehicle()==vehicle && crossing.getVehicle()==vehicle
                    && partner.getHealth()==partner.getMaxHealth(),"Passenger effect");
            StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(null));
        }
    }

    private void clearLane() {
        if (crossing!=null) crossing.discard();
        if (partner!=null) {
            partner.stopRiding();
            level.removePlayerImmediately(partner,Entity.RemovalReason.DISCARDED);
            partner=null;
        }
        if (vehicle!=null) vehicle.discard();
        if (subject!=null) subject.discard();
        if (placed && level.getBlockState(MID).is(Blocks.STONE)) level.removeBlock(MID,false);
        placed=false;
        subject=crossing=null;
        vehicle=null;
    }

    private void capacity() {
        var actors=new ArrayList<Entity>();
        try {
            for (int i=0;i<=StormShotMotion.LIMIT;i++) {
                var marker=EntityType.MARKER.create(level);
                marker.setPos(ORIGIN.add(15,0,0));
                h.assertTrue(level.addFreshEntity(marker),"Cannot populate motion budget");
                actors.add(marker);
            }
            h.assertTrue(StormShot.launchDry(op,stage,1,1,ORIGIN,DIR,MID)==null,"Partial budget fired");
        } finally {
            for (var e:actors) e.discard();
        }
        h.assertTrue(StormShot.launchDry(op,stage,1,1,ORIGIN,DIR,MID)!=null,"Budget did not recover");
    }

    @GameTest(template="joint")
    public static void crossingIntervals(GameTestHelper h) {
        // At t=.5 the right bound first reaches -1. A constant-width
        // approximation at the final centre would report the wrong time.
        var a=new AABB(-4,-1,0,-2,1,1);
        var b=new AABB(-4,-1,0,0,1,1);
        h.assertTrue(StormShotMotion.enter(Vec3.ZERO,DIR,1,a,b)==.5,"Width change");
        // Just one instant in common. A union of swept bounds would also
        // report the second case where the X and Z intervals do not overlap.
        var end=a.move(10,0,0);
        var step=DIR.scale(4);
        h.assertTrue(StormShotMotion.enter(Vec3.ZERO,step,1,a.move(0,0,3),end.move(0,0,3))==.5,"Grazing");
        h.assertTrue(StormShotMotion.enter(Vec3.ZERO,step,1,a.move(0,0,3.001),end.move(0,0,3.001))>1,
                "Non-simultaneous overlap");
        h.succeed();
    }

    // Use /draft's actual force and ordinary animal travel. The separate dry
    // flight probes the production collision code, not a second user command.
    private boolean pullStep(long age) {
        if (age==0) {
            var command="flex storm draft 1 "+MID.getX()+" "+MID.getY()+" "+MID.getZ();
            try {
                int result=level.getServer().getCommands().getDispatcher().execute(command,op.createCommandSourceStack());
                h.assertTrue(result==1,"Draft command rejected");
            } catch (CommandSyntaxException error) {
                h.fail(error.getMessage());
            }
        }
        if (shot!=null) {
            var from=shot.launch();
            double gap=from.z-8-crossing.getBoundingBox().maxZ;
            h.assertTrue(gap>0,"Final span still occupied: gap="+gap+" ticks="+crossing.tickCount
                    +" delta="+crossing.getDeltaMovement());
            h.assertTrue(!shot.tick(level,stage,1) && shot.state()==StormShot.State.HIT
                    && !shot.exploded() && impacts==0 && crossing.getHealth()==crossing.getMaxHealth(),
                    "Moving draft subject was missed or damaged");
            double travel=shot.position().x-from.x;
            h.assertTrue(travel>0 && travel<2,"Wrong draft interception");
            LogUtils.getLogger().info("STORM_CROSS_PULL age={} finalGap={} advance={} health={}",
                    age,gap,travel,crossing.getHealth());
            return true;
        }
        if (crossing!=null && crossing.tickCount>0 && crossing.getDeltaMovement().z<-.05) {
            var box=crossing.getBoundingBox();
            var from=new Vec3(box.minX-9,box.getCenter().y,box.maxZ+8+.4*crossing.getDeltaMovement().z);
            var aim=BlockPos.containing(from.add(22,0,0));
            shot=StormShot.launchDry(op,stage,1,1,from,new Vec3(1,0,0),aim);
            h.assertTrue(shot!=null,"Cannot start transverse probe");
            LogUtils.getLogger().info("STORM_CROSS_FORCE age={} ticks={} velocity={}",
                    age,crossing.tickCount,crossing.getDeltaMovement());
        }
        h.assertTrue(age<85,"No real draft force");
        return false;
    }

    private void step() {
        var data=level.getDataStorage();
        var previous=data.get(StormStage.FACTORY,StormStage.FILE);
        boolean pending=false;
        try {
            if (trial==null) setup();
            data.set(StormStage.FILE,trial);
            long age=level.getGameTime()-launched;
            if (pull && age==72) crossing=pig(Vec3.atCenterOf(MID.west(8)).add(0,-.45,0));
            StormStage.update(level);
            if (pull) {
                if (pullStep(age)) h.succeed();
                else {
                    h.runAfterDelay(1,this::step);
                    pending=true;
                }
                return;
            }
            if (mode==Trial.SECOND && shot.age()==0) {
                h.assertTrue(shot.tick(level,stage,1) && shot.tick(level,stage,1) && shot.age()==1
                        && shot.position().equals(ORIGIN),"Segment did not advance exactly once");
                h.runAfterDelay(1,this::step);
                pending=true;
                return;
            }
            if (shot!=null) {
                finish();
                clearLane();
            }
            if (index==Trial.values().length) {
                capacity();
                h.succeed();
                return;
            }
            start();
            h.runAfterDelay(1,this::step);
            pending=true;
        } finally {
            data.set(StormStage.FILE,previous);
            if (!pending) {
                clearLane();
                NeoForge.EVENT_BUS.unregister(this);
                if (op!=null) level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
                for (var chunk:tickets) level.setChunkForced(chunk.x,chunk.z,false);
            }
        }
    }

    @GameTest(template="joint",batch="shotMotion",timeoutTicks=150)
    public static void crossingWithinOneTick(GameTestHelper h) { run(h,false); }

    @GameTest(template="joint",batch="shotDraft",timeoutTicks=220)
    public static void pulledSubjectLeavesSpan(GameTestHelper h) { run(h,true); }

    private static void run(GameTestHelper h,boolean pull) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"GameTest only");
        var test=new StormShotMotionTests();
        test.pull=pull;
        test.h=h;
        test.level=h.getLevel();
        var home=new ChunkPos(MID);
        for (int x=-2;x<=2;x++) for (int z=pull?-7:-3;z<=2;z++) {
            var chunk=new ChunkPos(home.x+x,home.z+z);
            if (test.level.setChunkForced(chunk.x,chunk.z,true)) test.tickets.add(chunk);
        }
        h.runAfterDelay(35,test::step);
    }
}
