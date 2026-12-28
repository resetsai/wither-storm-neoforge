package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Optional;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.event.EventHooks;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Explicitly opt-in, disposable GameTestServer only. Never register for a production world. */
@GameTestHolder("witherstorm_pyrostudy")
@PrefixGameTestTemplate(false)
public final class StormFlameTests {
    private static final BlockPos SITE=new BlockPos(11360,128,6720);
    private static final int RANGE=24;
    private static final AABB REGION=new AABB(SITE).inflate(RANGE);
    private static final BlockPos LO=SITE.offset(-RANGE,-RANGE,-RANGE),HI=SITE.offset(RANGE,RANGE,RANGE);
    private static final int REPEAT=5;

    private record Trial(String fixture,Block material,int power,boolean grief,boolean cancel,int attempt,boolean capped) {
        Trial(String fixture,Block material,int power,boolean grief,boolean cancel,int attempt) {
            this(fixture,material,power,grief,cancel,attempt,false);
        }
    }

    /** Test for a narrower resistance response inside the existing fixture only.
     * Keep inherited vetoes, protected strengths, fluids and unknown blocks intact. */
    private static final class Limited extends EntityBasedExplosionDamageCalculator {
        private final Trial sample;
        Limited(WitherSkull projectile,Trial sample) {
            super(projectile);
            this.sample=sample;
        }
        @Override public Optional<Float> getBlockExplosionResistance(Explosion explosion,BlockGetter world,
                BlockPos pos,BlockState state,FluidState fluid) {
            var original=super.getBlockExplosionResistance(explosion,world,pos,state,fluid);
            if (original.isEmpty() || original.get()>6f || state.hasBlockEntity() || !fluid.isEmpty()
                    || !state.is(sample.material) || !(state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE)
                    || state.is(Blocks.OAK_PLANKS))) return original;
            int x=pos.getX()-SITE.getX(), y=pos.getY()-SITE.getY(), z=pos.getZ()-SITE.getZ();
            boolean inside=sample.material==Blocks.STONE ? Math.abs(x)<=12 && Math.abs(y)<=12 && z>=0 && z<16
                    : Math.abs(x)<=4 && y>=-2 && y<=3 && z>=0 && z<=8;
            return inside?Optional.of(Math.min(.6f,original.get())):original;
        }
    }
    private record Voxel(BlockPos p,Block block,int x,int y,int z) {}
    private final List<Trial> trials=new ArrayList<>();
    private final List<Voxel> original=new ArrayList<>();
    private WitherSkull current;
    private Trial trial;
    private int starts,detonations,selected;

    @SubscribeEvent public void onStart(ExplosionEvent.Start e) {
        if (current!=null && e.getExplosion().getDirectSourceEntity()==current) {
            starts++;
            if (trial.cancel) e.setCanceled(true);
        }
    }
    @SubscribeEvent public void onDetonate(ExplosionEvent.Detonate e) {
        if (current!=null && e.getExplosion().getDirectSourceEntity()==current) {
            detonations++;
            selected=e.getAffectedBlocks().size();
        }
    }

    private void install(ServerLevel level,Block block,int x,int y,int z) {
        var p=SITE.offset(x,y,z);
        if (!level.getBlockState(p).isAir() || !level.setBlock(p,block.defaultBlockState(),18))
            throw new AssertionError("Occupied test cell "+p);
        original.add(new Voxel(p,block,x,y,z));
    }

    private void fixture(ServerLevel level) {
        if (trial.fixture.equals("wall") || trial.fixture.equals("obsidian")) {
            for (int x=-12;x<=12;x++) for (int y=-12;y<=12;y++) for (int z=0;z<16;z++)
                install(level,trial.material,x,y,z);
            return;
        }
        // 9 by 9, four tall inside. Side windows, two-block rear door.
        for (int x=-4;x<=4;x++) for (int z=0;z<=8;z++) for (int y=-2;y<=3;y++) {
            boolean side=Math.abs(x)==4;
            if (y!=3 && y!= -2 && !side && z!=0 && z!=8) continue;
            if (z==8 && x==2 && (y== -1 || y==0)) continue;
            boolean glass=side && (y==0 || y==1) && (z==3 || z==4 || z==5);
            install(level,glass?Blocks.GLASS:trial.material,x,y,z);
        }
    }

    private void shot(GameTestHelper h) {
        var level=h.getLevel();
        if (current!=null) throw new AssertionError("Repeated ignition");
        if (!level.hasChunksAt(LO,HI)) throw new AssertionError("Unloaded test site");
        if (!level.getEntities((net.minecraft.world.entity.Entity)null,REGION).isEmpty())
            throw new AssertionError("Stray entity on the test site");
        fixture(level);
        current=new WitherSkull(EntityType.WITHER_SKULL,level);
        double x=SITE.getX()+.5,y=SITE.getY()+.5,z=SITE.getZ()-.1;
        current.setPos(x,y,z);
        current.setDangerous(false);
        starts=detonations=selected=0;
        var rule=level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean saved=rule.get();
        long micros;
        NeoForge.EVENT_BUS.register(this);
        try {
            rule.set(trial.grief,level.getServer());
            long start=System.nanoTime();
            if (!trial.capped) level.explode(current,x,y,z,trial.power,true,Level.ExplosionInteraction.MOB);
            else {
                boolean allowed=trial.grief && EventHooks.canEntityGrief(level,current);
                level.explode(current,null,allowed?new Limited(current,trial):null,
                        x,y,z,trial.power,allowed,Level.ExplosionInteraction.MOB);
            }
            micros=(System.nanoTime()-start)/1000;
        } finally {
            rule.set(saved,level.getServer());
            NeoForge.EVENT_BUS.unregister(this);
            current.discard();
            current=null;
        }
        int lost=0,roof=0,back=0,front=0,left=13,right=-13,high=-13,low=13,deep=0,center=0;
        for (var v:original) {
            if (level.getBlockState(v.p).is(v.block)) continue;
            lost++;
            if (v.y==3) roof++;
            if (v.z==8) back++;
            if (v.z==0) {
                front++;
                left=Math.min(left,v.x); right=Math.max(right,v.x);
                low=Math.min(low,v.y); high=Math.max(high,v.y);
            }
            deep=Math.max(deep,v.z+1);
            if (v.x==0 && v.y==0 && v.z==center) center++;
        }
        int fire=0;
        for (var p:BlockPos.betweenClosed(LO,HI)) if (level.getBlockState(p).is(Blocks.FIRE)) {
            fire++;
            level.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        }
        var drops=level.getEntitiesOfClass(ItemEntity.class,REGION);
        int items=0;
        for (var e:drops) { items+=e.getItem().getCount(); e.discard(); }
        boolean wall=trial.fixture.equals("wall") || trial.fixture.equals("obsidian");
        LogUtils.getLogger().info("FLAME_TRIAL fixture={} capped={} power={} grief={} cancel={} rep={} total={} lost={} front={} width={} height={} depth={} channel={} roof={} rear={} fire={} drops={} start={} detonate={} selected={} us={}",
                trial.fixture,trial.capped,trial.power,trial.grief,trial.cancel,trial.attempt,original.size(),lost,front,
                Math.max(0,right-left+1),Math.max(0,high-low+1),deep,center,wall?-1:roof,wall?-1:back,fire,items,
                starts,detonations,selected,micros);
        h.assertTrue(starts==1 && detonations==(trial.cancel?0:1),"Incorrect event count");
        h.assertTrue(!(trial.cancel || trial.capped && !trial.grief) || fire==0,"Fire despite cancelled start");
        h.assertTrue(lost==0 || trial.grief && !trial.cancel && trial.material!=Blocks.OBSIDIAN,"Unexpected damage");
        if (trial.grief && !trial.cancel && trial.material!=Blocks.OBSIDIAN)
            h.assertTrue(lost>0,"Positive control failed");
        for (var v:original) level.setBlock(v.p,Blocks.AIR.defaultBlockState(),18);
        original.clear();
    }

    private void run(GameTestHelper h) {
        var level=h.getLevel();
        if (!(level.getServer() instanceof GameTestServer) || !Boolean.getBoolean("witherstorm.flameStudy"))
            throw new IllegalStateException("Dedicated disposable GameTestServer only");
        for (int x=LO.getX()>>4;x<=HI.getX()>>4;x++) for (int z=LO.getZ()>>4;z<=HI.getZ()>>4;z++)
            level.getChunk(x,z);
        for (var p:BlockPos.betweenClosed(LO,HI))
            if (!level.getBlockState(p).isAir()) throw new AssertionError("Only a new empty test site is permitted");
        if (!level.getEntities((net.minecraft.world.entity.Entity)null,REGION).isEmpty())
            throw new AssertionError("Occupied volume");
        LogUtils.getLogger().info("FLAME_SETUP seed={} mobGriefing={} fireTick={} mobDropDecay={} center={}",level.getSeed(),
                level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING),
                level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK),
                level.getGameRules().getBoolean(GameRules.RULE_MOB_EXPLOSION_DROP_DECAY),SITE);
        for (int rep=1;rep<=REPEAT;rep++) {
            for (int power:new int[]{4,6,8,10,12}) {
                trials.add(new Trial("wood",Blocks.OAK_PLANKS,power,true,false,rep));
                trials.add(new Trial("stone",Blocks.COBBLESTONE,power,true,false,rep));
                trials.add(new Trial("wall",Blocks.STONE,power,true,false,rep));
            }
            trials.add(new Trial("obsidian",Blocks.OBSIDIAN,12,true,false,rep));
            trials.add(new Trial("wood",Blocks.OAK_PLANKS,12,false,false,rep));
            trials.add(new Trial("wood",Blocks.OAK_PLANKS,12,true,true,rep));
        }
        for (int rep=1;rep<=REPEAT;rep++) {
            for (int power:new int[]{8,10,12}) {
                trials.add(new Trial("wood",Blocks.OAK_PLANKS,power,true,false,rep,true));
                trials.add(new Trial("stone",Blocks.COBBLESTONE,power,true,false,rep,true));
                trials.add(new Trial("wall",Blocks.STONE,power,true,false,rep,true));
            }
            trials.add(new Trial("obsidian",Blocks.OBSIDIAN,12,true,false,rep,true));
            trials.add(new Trial("wood",Blocks.OAK_PLANKS,12,false,false,rep,true));
            trials.add(new Trial("wood",Blocks.OAK_PLANKS,12,true,true,rep,true));
        }
        // One shot per tick. The region is explicit and bounded, never retained.
        for (int index=0;index<trials.size();index++) {
            int k=index;
            h.runAtTickTime(10+k,()->{
                for (int x=LO.getX()>>4;x<=HI.getX()>>4;x++) for (int z=LO.getZ()>>4;z<=HI.getZ()>>4;z++)
                    level.getChunk(x,z);
                trial=trials.get(k);
                shot(h);
                if (k==trials.size()-1) h.succeed();
            });
        }
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void boundedFlameStudy(GameTestHelper h) {
        new StormFlameTests().run(h);
    }
}
