package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import java.util.*;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Quaterniond;
import org.slf4j.Logger;

@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class FarmWitness {
    static final Logger LOG=LogUtils.getLogger();
    static final TicketType<UUID> TICKET=TicketType.create("farm_witness",UUID::compareTo,80);
    static final BlockPos HUB=new BlockPos(80,720,160);
    static final BlockPos CORNER=new BlockPos(1,-578,988);
    static final BlockPos SOIL=CORNER.offset(4,0,2);
    static final ChunkPos REGION=new ChunkPos(CORNER);
    static final BlockPos JOB=CORNER.offset(5,1,1);
    static final BlockPos SPAWN=CORNER.offset(1,1,2);
    static volatile FarmWitness running;
    public static volatile boolean done;
    final ServerLevel main,body;
    final UUID owner=UUID.randomUUID();
    final boolean reopen;
    int tick,setup=-1,release=-1,peakLoaded,startLoaded,wheatDrops,seedDrops;
    int seenJob,walking,seenField,externalWalk,externalJob;
    long begin,peakNs,prevFrame,maxFrame;
    double steps;
    Vec3 previous;
    Villager farmer,visitor;
    ProjectedGrid fixture;
    int priorAge=-4,priorSeeds=-1;
    boolean priorGrief;
    int priorSpeed;
    final List<Long> samples=new ArrayList<>();

    FarmWitness(ServerLevel world,boolean reopen) {
        this.main=world;
        this.body=Objects.requireNonNull(world.getServer().getLevel(StormGenerator.KEY));
        this.reopen=reopen;
        priorGrief=main.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
        priorSpeed=main.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        startLoaded=body.getChunkSource().getLoadedChunksCount();
        LOG.info("FARM_START id={} reopen={} t={} loaded={}",owner,reopen,main.getGameTime(),startLoaded);
        done=false;
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        if (!Boolean.getBoolean("witherstorm.showcase") || !Boolean.getBoolean("witherstorm.farmWitness")) return;
        e.getDispatcher().register(literal("farmwitness").requires(src -> src.hasPermission(2) && src.getPlayer()!=null
            && src.getServer() instanceof IntegratedServer host && !host.isPublished()
            && src.getLevel()==host.overworld() && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
            && host.getWorldData().getLevelName().startsWith("Showcase-"))
            .executes(c -> {
                if (running!=null) return 0;
                running=new FarmWitness(c.getSource().getLevel(),System.getProperty("witherstorm.reopen")!=null);
                return 1;
            }));
    }
    @SubscribeEvent public static void pre(ServerTickEvent.Pre e) {
        var run=running;
        if (run!=null && run.main.getServer()==e.getServer()) run.begin=System.nanoTime();
    }
    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        var run=running;
        if (run==null || run.main.getServer()!=e.getServer()) return;
        try {
            run.advance();
            if (run.begin!=0) {
                long time=System.nanoTime()-run.begin;
                run.peakNs=Math.max(run.peakNs,time);
                run.samples.add(time);
            }
        } catch (RuntimeException | AssertionError error) {
            LOG.error("FARM_ERROR",error);
            run.finish();
        }
    }
    @SubscribeEvent public static void preFrame(RenderFrameEvent.Pre e) {
        var run=running;
        if (run==null) return;
        long now=System.nanoTime();
        if (run.prevFrame!=0) run.maxFrame=Math.max(run.maxFrame,now-run.prevFrame);
        run.prevFrame=now;
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent e) {
        var run=running;
        if (run!=null && run.main.getServer()==e.getServer()) run.finish();
    }

    @SubscribeEvent public static void drop(EntityJoinLevelEvent e) {
        var run=running;
        if (run==null || e.getLevel()!=run.body || e.loadedFromDisk() ||
             !(e.getEntity() instanceof ItemEntity item) || item.position().distanceToSqr(Vec3.atCenterOf(SOIL))>25) return;
        var stack=item.getItem();
        if (stack.is(Items.WHEAT)) run.wheatDrops+=stack.getCount();
        else if (stack.is(Items.WHEAT_SEEDS)) run.seedDrops+=stack.getCount();
        LOG.info("FARM_DROP age={} item={} uid={}",run.tick-run.setup,stack,item.getUUID());
    }

    public static Vec3 resolve(Entity entity,Vec3 vanilla) {
        var run=running;
        if (run==null || run.fixture==null || entity.level()!=run.main || entity.isRemoved()
            || entity.noPhysics || entity.isPassenger() || entity.isSpectator() || vanilla.lengthSqr()==0) return vanilla;
        return FlexBodies.collide(entity,vanilla,run.fixture);
    }

    private void updateSupport() {
        var cells=CellGrid.of(BlockPos.ZERO,new BlockPos(6,5,3),
            p->body.getBlockState(CORNER.below().offset(p)));
        var pose=new PoseSample(Vec3.atLowerCornerOf(HUB.offset(CORNER.below())).add(0,.5,3),
                new Quaterniond(),new Quaterniond(),new Quaterniond(),1);
        fixture=new ProjectedGrid(cells,Lattice.workshop(pose));
    }

    private void finish() {
        try {
            release();
            samples.sort(null);
            long p95=samples.isEmpty()?0:samples.get((int)(.95*samples.size()));
            LOG.info("FARM_END owner={} peakLoaded={} nowLoaded={} bodyPlayers={} steps={} seenJob={} secondary={} " +
                    "moving={} externalMoving={} externalJob={} wheat={} seeds={} p95ms={} peakMs={} framePeakMs={} samples={}",
                    owner,peakLoaded,body.getChunkSource().getLoadedChunksCount(),body.players().size(),steps,
                    seenJob,seenField,walking,externalWalk,externalJob,wheatDrops,seedDrops,p95/1e6,peakNs/1e6,maxFrame/1e6,samples.size());
        } finally {
            running=null;
            done=true;
        }
    }

    private void release() {
        if (release>=0) return;
        release=tick;
        fixture=null;
        body.getChunkSource().removeRegionTicket(TICKET,REGION,2,owner);
        main.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(priorGrief,main.getServer());
        main.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(priorSpeed,main.getServer());
        LOG.info("FARM_RELEASE owner={} age={} ticket={}",owner,tick,REGION);
    }

    private void prepare() {
        for (var p:BlockPos.betweenClosed(CORNER,CORNER.offset(6,4,3))) {
            if (!body.isEmptyBlock(p)) throw new IllegalStateException("Occupied "+p+" "+body.getBlockState(p));
        }
        for (var p:BlockPos.betweenClosed(CORNER.below(),CORNER.offset(6,-1,3))) {
            if (!body.getBlockState(p).is(Blocks.SEA_LANTERN))
                throw new IllegalStateException("Unexpected original tooth surface "+p);
        }
        for(int x=0;x<7;x++) for (int z=0;z<4;z++) {
            var p=CORNER.offset(x,0,z);
            boolean wall=x==0 || x==6 || z==0 || z==3;
            body.setBlockAndUpdate(p,p.equals(SOIL) ? Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7)
                :Blocks.STONE.defaultBlockState());
            for(int y=1;y<=4;y++) {
                if (y==4) body.setBlockAndUpdate(p.above(y),Blocks.SEA_LANTERN.defaultBlockState());
                else if (wall) body.setBlockAndUpdate(p.above(y),Blocks.GLASS.defaultBlockState());
            }
        }
        body.setBlockAndUpdate(JOB,Blocks.COMPOSTER.defaultBlockState());
        updateSupport();
        farmer=spawn(body,SPAWN);
        visitor=spawn(main,SPAWN.offset(HUB));
    }

    private Villager spawn(ServerLevel level,BlockPos p) {
        var v=Objects.requireNonNull(EntityType.VILLAGER.create(level));
        v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.FARMER));
        v.setVillagerXp(4);
        v.setPersistenceRequired();
        v.setPos(Vec3.atBottomCenterOf(p));
        // Use the ordinary summon NBT path to initialise profession-specific scheduling.
        v.load(v.saveWithoutId(new net.minecraft.nbt.CompoundTag()));
        if (!level.addFreshEntity(v)) throw new IllegalStateException("spawn denied");
        LOG.info("FARM_SPAWN class={} uuid={} start={} dimension={}",
                v.getVillagerData(),v.getUUID(),v.position(),level.dimension().location());
        return v;
    }

    private void advance() {
        tick++;
        peakLoaded=Math.max(peakLoaded,body.getChunkSource().getLoadedChunksCount());
        if (release>=0) {
            if (tick-release>=355) {
                LOG.info("FARM_AFTER_DROP loaded={} generated={} forced={}",
                        body.getChunkSource().getLoadedChunksCount(),body.hasChunkAt(CORNER),body.getForcedChunks().size());
                finish();
            }
            return;
        }
        if (tick>2200) throw new IllegalStateException("duration exceeded");
        if (tick%30==1) {
            body.getChunkSource().addRegionTicket(TICKET,REGION,2,owner);
            if (Boolean.getBoolean("witherstorm.farmWake") && body.dimension()==StormGenerator.KEY && body.hasChunkAt(CORNER) && body.isPositionEntityTicking(CORNER)) body.resetEmptyTime();
        }
        if (!body.hasChunkAt(CORNER) || !body.isPositionEntityTicking(CORNER)) return;
        if (setup<0) {
            main.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0,main.getServer());
            if (!reopen) {
                if (Boolean.getBoolean("witherstorm.farmColdRule"))
                    main.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(false,main.getServer());
                prepare();
            } else {
                var present=body.getEntitiesOfClass(Villager.class,AABB.encapsulatingFullBlocks(CORNER,CORNER.offset(6,4,3)));
                if (present.isEmpty() && tick<640) return;
                if (present.size()!=1) throw new IllegalStateException("resident count "+present.size());
                farmer=present.getFirst();
            }
            setup=tick;
            LOG.info("FARM_READY tick={} resident={} bodyClock={} floor={} localState={} terrainState={} worker={}",
                    tick,farmer.getUUID(),body.getDayTime(),body.getBlockState(CORNER.below()),
                    body.getBlockState(SOIL), main.getBlockState(HUB.offset(SOIL)),body.getBlockState(JOB));
        }
        int age=tick-setup;
        if (!reopen && age==300) {
            main.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(false,main.getServer());
            body.setBlockAndUpdate(SOIL.above(),Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE,7));
            farmer.getInventory().addItem(new ItemStack(Items.WHEAT_SEEDS,7));
            updateSupport();
        }
        if (!reopen && age==675) main.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(true,main.getServer());
        if (!farmer.isAlive() || farmer.level()!=body) throw new IllegalStateException("missing resident");
        var job=farmer.getBrain().getMemory(MemoryModuleType.JOB_SITE);
        var secondary=farmer.getBrain().getMemory(MemoryModuleType.SECONDARY_JOB_SITE);
        if (job.isPresent()) seenJob++;
        if (secondary.isPresent()) seenField++;
        if (!farmer.getNavigation().isDone()) walking++;
        if (previous!=null) steps+=previous.distanceTo(farmer.position());
        previous=farmer.position();
        if (visitor!=null) {
            if (!visitor.isAlive() || visitor.level()!=main) throw new IllegalStateException("missing visitor");
            if (!visitor.getNavigation().isDone()) externalWalk++;
            if (visitor.getBrain().getMemory(MemoryModuleType.JOB_SITE).isPresent()) externalJob++;
        }

        var crop=body.getBlockState(SOIL.above());
        int stage=crop.is(Blocks.WHEAT)?crop.getValue(CropBlock.AGE):-1;
        int seeds=farmer.getInventory().countItem(Items.WHEAT_SEEDS);
        if (stage!=priorAge || seeds!=priorSeeds || age%100==0 || age==299 || age==674 || age==675) {
            if (!reopen && stage!=priorAge) updateSupport();
            LOG.info("FARM_SAMPLE age={} farmerTicks={} at={} ground={} poi={} farm={} enabled={} crop={} seeds={} wheat={} visitor={} visitorFeet={} walk={} visitorGround={}",
                    age,farmer.tickCount,farmer.blockPosition(),farmer.onGround(),job,secondary,
                    body.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING),stage,seeds,farmer.getInventory().countItem(Items.WHEAT),
                    visitor==null?null:visitor.getUUID(),visitor==null?null:visitor.blockPosition(),walking,visitor!=null&&visitor.onGround());
            priorAge=stage;
            priorSeeds=seeds;
        }
        if ((reopen && age>=140) || !reopen && (age>=1530 || stage==0 && age>=900)) {
            if (visitor!=null) {
                LOG.info("FARM_VISITOR finalActor={} world={} pos={} actualJob={} realGround={} localGround={} unclaimed={}",
                        visitor.getUUID(),visitor.level().dimension(),visitor.position(),main.getBlockState(HUB.offset(JOB)),
                        main.getBlockState(HUB.offset(SOIL)),body.getBlockState(SOIL),visitor.getInventory().isEmpty());
                // Only dispose of our own empty control. It never entered the body.
                if (visitor.getInventory().isEmpty()) visitor.discard();
            }
            release();
        }
    }
}
