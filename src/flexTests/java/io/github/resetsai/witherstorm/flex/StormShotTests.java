package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormShotTests {
    private static final BlockPos SITE=new BlockPos(52904,215,136);
    private static final Vec3 AIM=Vec3.atCenterOf(SITE),DIR=new Vec3(0,0,1);
    private final UUID stage=UUID.randomUUID();
    private ServerLevel level;
    private ServerPlayer op,partner;
    private int veto,starts,detonations,impacts;
    private StormShot active;
    private boolean muted;
    @SubscribeEvent public void onStart(ExplosionEvent.Start e) {
        if (e.getExplosion().getIndirectSourceEntity()==op) {
            starts++;
            if (veto==9) partner.setPos(AIM.add(0,0,5));
            if (veto==2) e.setCanceled(true);
        }
    }
    @SubscribeEvent public void onHit(ProjectileImpactEvent e) {
        if (e.getProjectile().getOwner()==op) {
            impacts++;
            if (veto==8) partner.setPos(AIM.add(0,0,4));
            if (veto==1) e.setCanceled(true);
        }
    }

    @SubscribeEvent public void onDetonate(ExplosionEvent.Detonate e) {
        if (e.getExplosion().getIndirectSourceEntity()==op) {
            detonations++;
            if (veto==10) {
                pair(op);
                pair(partner);
                var impulse=new ExplosionKnockbackEvent(level,e.getExplosion(),partner,new Vec3(1,.5,0));
                NeoForge.EVENT_BUS.post(impulse);
                muted=impulse.getKnockbackVelocity().equals(Vec3.ZERO);
            }
            if (veto==3) e.getAffectedBlocks().remove(SITE);
            if (veto==5) e.getAffectedBlocks().add(SITE.east(15));
            if (veto==6) active.cancel();
            if (veto==7) level.setBlock(SITE,Blocks.OBSIDIAN.defaultBlockState(),18);
        }
    }
    @SubscribeEvent public void onBreak(BlockEvent.BreakEvent e) {
        if (e.getPlayer()==op && veto==4) e.setCanceled(true);
        if (e.getPlayer()==op && veto==11) partner.setPos(AIM.add(0,0,6));
    }

    private StormShot fire(GameTestHelper h,boolean armed) {
        var shot=active=StormShot.launch(op,stage,1,AIM.add(0,0,-22),DIR,SITE,armed,false);
        h.assertTrue(shot!=null,"Missing flight");
        h.assertTrue(!shot.tick(level,stage,1),"Shot passed first impact");
        h.assertTrue(!shot.tick(level,stage,1),"Terminal flight replayed");
        return shot;
    }

    private void controls(GameTestHelper h) {
        var start=AIM.add(0,0,-22);
        var cold=AIM.add(0,0,320);
        var unknown=BlockPos.containing(cold);
        h.assertTrue(!level.hasChunkAt(unknown),"Cold control already loaded");
        var unloaded=StormShot.launch(op,stage,1,cold,DIR.reverse(),SITE,true,false);
        h.assertTrue(unloaded!=null && !unloaded.tick(level,stage,1)
                && unloaded.state()==StormShot.State.CANCELLED && !level.hasChunkAt(unknown),"Crossed or loaded cold span");
        h.assertTrue(StormShot.launch(op,stage,1,start,DIR,SITE,true,true)==null,"Unapproved fire");
        var wrong=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
        h.assertTrue(!wrong.tick(level,stage,2) && wrong.state()==StormShot.State.CANCELLED,"Stale epoch");
        var moved=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
        level.setBlock(SITE,Blocks.COBBLESTONE.defaultBlockState(),18);
        h.assertTrue(!moved.tick(level,stage,1) && moved.state()==StormShot.State.CANCELLED,"Target changed");
        level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
        var halted=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
        halted.cancel();
        h.assertTrue(!halted.tick(level,stage,1) && halted.state()==StormShot.State.CANCELLED,"Cancelled order");
        var farther=StormShot.launch(op,stage,1,start.add(0,0,-14),DIR,SITE,true,false);
        h.assertTrue(farther.tick(level,stage,1) && farther.tick(level,stage,1)
                && farther.age()==1 && farther.position().equals(start.add(0,0,2)),"Double flight");
        farther.cancel();
        var side=SITE.north(3).east(8);
        var wing=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
        level.setBlock(side,Blocks.STONE_SLAB.defaultBlockState(),18);
        try {
            h.assertTrue(!wing.tick(level,stage,1) && !wing.exploded() && wing.impact()!=null
                    && wing.impact().x==side.getX() && wing.impact().z==side.getZ(),"Late wing-tip slab");
        } finally {
            level.setBlock(side,Blocks.AIR.defaultBlockState(),18);
        }
        var rule=level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean previous=rule.get();
        try {
            rule.set(false,level.getServer());
            h.assertTrue(!fire(h,true).exploded() && level.getBlockState(SITE).is(Blocks.STONE),"mobGriefing");
        } finally {
            rule.set(previous,level.getServer());
        }
        level.setBlock(SITE,Blocks.OBSIDIAN.defaultBlockState(),18);
        h.assertTrue(!fire(h,true).exploded() && level.getBlockState(SITE).is(Blocks.OBSIDIAN),"Obsidian");
        level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
        h.assertTrue(impacts==3 && starts==0,"Unwanted start");
        impacts=0;
    }

    private void cleanDrops() {
        for (var item:level.getEntitiesOfClass(ItemEntity.class,new AABB(SITE).inflate(20))) item.discard();
    }

    private void model(GameTestHelper h,Block material,int trial) {
        boolean wall=material==Blocks.STONE;
        int n=wall?12:4;
        var placed=new java.util.ArrayList<BlockPos>();
        try {
            for (int x=-n;x<=n;x++) for (int z=0;z<(wall?16:9);z++)
                for (int y=wall?-12:-2;y<=(wall?12:3);y++) {
                    if (!wall && (y!=3 && y!= -2 && Math.abs(x)!=4 && z!=0 && z!=8
                            || z==8 && x==2 && (y== -1 || y==0))) continue;
                    boolean glass=!wall && Math.abs(x)==4 && (y==0 || y==1) && z>=3 && z<=5;
                    var state=(glass?Blocks.GLASS:material).defaultBlockState();
                    var pos=SITE.offset(x,y,z);
                    h.assertTrue(level.getBlockState(pos).isAir() && level.setBlock(pos,state,18),"Occupied fixture");
                    placed.add(pos);
                }
            var stamp=System.nanoTime();
            var shot=fire(h,true);
            long micros=(System.nanoTime()-stamp)/1000;
            h.assertTrue(shot.exploded(),"No impact on "+material);
            int broken=0,front=0,roof=0,back=0,deepest=0;
            int lo=30,hi=-30,minY=30,maxY=-30;
            for (var pos:placed) {
                if (!level.getBlockState(pos).isAir()) continue;
                h.assertTrue(pos.distSqr(SITE)<=12*12,"Out-of-bounds impact");
                broken++;
                int z=pos.getZ()-SITE.getZ();
                if (z==0) {
                    front++;
                    lo=Math.min(lo,pos.getX()-SITE.getX());
                    hi=Math.max(hi,pos.getX()-SITE.getX());
                    minY=Math.min(minY,pos.getY()-SITE.getY());
                    maxY=Math.max(maxY,pos.getY()-SITE.getY());
                }
                if (!wall && pos.getY()==SITE.getY()+3) roof++;
                if (!wall && z==8) back++;
                deepest=Math.max(deepest,z+1);
            }
            int drops=level.getEntitiesOfClass(ItemEntity.class,new AABB(SITE).inflate(20)).stream()
                    .mapToInt(e->e.getItem().getCount()).sum();
            LogUtils.getLogger().info("SHOT_MODEL material={} n={} broken={}/{} front={} roof={} back={} width={} height={} depth={} drops={} us={}",
                    material,trial,broken,placed.size(),front,roof,back,hi-lo+1,maxY-minY+1,deepest,drops,micros);
            h.assertTrue(drops<=broken,"Duplicated drops");
            h.assertTrue(wall ? broken>300 && deepest>=4 : broken>144 && roof>30,"Too little structural damage");
        } finally {
            for (var pos:placed) level.setBlock(pos,Blocks.AIR.defaultBlockState(),18);
            cleanDrops();
        }
    }

    private void compare(GameTestHelper h) {
        var random=new java.util.Random(101003);
        var expanded=new AABB(SITE).inflate(8);
        int hit=0,clear=0;
        for(int i=0;i<480;i++) {
            var a=AIM.add(random.nextDouble()*25-12.5,random.nextDouble()*25-12.5,-16-random.nextDouble()*12);
            var step=AIM.add(random.nextDouble()*18-9,random.nextDouble()*18-9,0).subtract(a).normalize().scale(16);
            var reference=expanded.clip(a,a.add(step));
            var actual=StormShotSweep.scan(level,a,step,8,SITE);
            if (reference.isPresent()) {
                hit++;
                h.assertTrue(actual.hit()!=null && reference.get().distanceToSqr(
                        a.add(step.scale(actual.fraction())))<1.e-12,"Incorrect entry point");
            } else {
                clear++;
                h.assertTrue(actual==StormShotSweep.CLEAR,"False impact or missing coverage");
            }
        }
        h.assertTrue(hit==239 && clear==241,"Changed ray distribution");
    }

    private void install(BlockPos origin,UUID manager) {
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        tag.putLong("Origin",origin.asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(stage,manager).save());
        level.getDataStorage().set(StormStage.FILE,StormStage.read(tag,level.registryAccess()));
        StormAssets.load().join();
        StormStage.update(level);
    }

    private void pair(ServerPlayer who) {
        StormStage.configure(op.createCommandSourceStack(),true,
                p->p.transfer(who==null?null:who.getUUID()));
    }

    private void safety(GameTestHelper h) {
        partner=PlayerFixture.make(level,"StormWard");
        partner.setPos(AIM.add(0,0,-6));
        partner.setGameMode(GameType.SURVIVAL);
        level.addNewPlayer(partner);
        var boat=EntityType.BOAT.create(level);
        var other=EntityType.PIG.create(level);
        try {
            pair(partner);
            level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
            var zero=partner.getDeltaMovement();
            float hp=partner.getHealth();
            int events=impacts;
            boolean first=fire(h,true).exploded();
            h.assertTrue(!first && impacts==events && partner.getHealth()==hp
                    && partner.getDeltaMovement().equals(zero) && !partner.isOnFire(),"Direct bonded impact");
            boat.setPos(AIM.add(0,0,-5));
            other.setPos(boat.position());
            h.assertTrue(level.addFreshEntity(boat) && level.addFreshEntity(other)
                    && partner.startRiding(boat,true) && other.startRiding(boat,true),"Mount setup");
            h.assertTrue(StormStage.protectedByBond(level,stage,boat)
                    && StormStage.protectedByBond(level,stage,other),"Vehicle tree");
            var before=boat.getDeltaMovement();
            h.assertTrue(!fire(h,true).exploded() && impacts==events && boat.getDeltaMovement().equals(before)
                    && other.getHealth()==other.getMaxHealth() && !boat.isOnFire(),"Mounted impact");
            partner.stopRiding();
            other.stopRiding();
            other.discard();
            boat.discard();

            for (var delta:new Vec3[]{new Vec3(0,0,9),new Vec3(0,.5,0),new Vec3(5,35,3)}) {
                partner.setPos(AIM.add(delta));
                h.assertTrue(!fire(h,true).exploded() && impacts==events
                        && level.getBlockState(SITE).is(Blocks.STONE),"Protected terrain "+delta);
            }

            var start=AIM.add(0,0,-22);
            partner.setPos(AIM.add(-26,0,0));
            var changed=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
            pair(op);
            pair(partner);
            h.assertTrue(!changed.tick(level,stage,1) && changed.state()==StormShot.State.CANCELLED,
                    "Old launch survived A-B-A rebind");
            var intercepted=StormShot.launch(op,stage,1,start,DIR,SITE,true,false);
            partner.setPos(AIM.add(2,0,-7));
            h.assertTrue(!intercepted.tick(level,stage,1) && intercepted.state()==StormShot.State.HIT
                    && !intercepted.exploded() && impacts==events,"Late entry");
            for (veto=8;veto<=11;veto++) {
                partner.setPos(AIM.add(-26,0,0));
                var denied=fire(h,true);
                h.assertTrue(!denied.exploded() && level.getBlockState(SITE).is(Blocks.STONE)
                        && partner.getHealth()==hp && partner.getDeltaMovement().equals(zero)
                        && !partner.isOnFire(),"Pair moved/rebound in event "+veto);
            }
            h.assertTrue(muted,"Secondary impulse survived");
            veto=0;
            partner.setPos(AIM.add(-26,0,0));
            h.assertTrue(fire(h,true).exploded() && level.getBlockState(SITE).isAir(),"Overbroad protection");
            cleanDrops();
            level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
            level.setBlock(SITE.south(),Blocks.TNT.defaultBlockState(),18);
            try {
                h.assertTrue(!fire(h,true).exploded() && level.getBlockState(SITE).is(Blocks.STONE)
                        && level.getBlockState(SITE.south()).is(Blocks.TNT),"Chain reaction");
            } finally { level.setBlock(SITE.south(),Blocks.AIR.defaultBlockState(),18); }
            int count=impacts;
            var frame=StormStage.currentWork(level,stage,1).frame();
            var point=new org.joml.Vector3d(-948.5,-333.5,245.5);
            frame.project(frame.rig().bind(2,point.x,point.y,point.z),point);
            install(SITE.subtract(BlockPos.containing(point.x,point.y,point.z)),partner.getUUID());
            h.assertTrue(!StormStage.currentWork(level,stage,1).clearBody(level,SITE,0),
                    "Control must overlap the moving arm");
            h.assertTrue(!fire(h,true).exploded() && impacts==count && level.getBlockState(SITE).is(Blocks.STONE),
                    "Failed to protect own cells");
            h.assertTrue(partner.hurt(level.damageSources().fellOutOfWorld(),1) && partner.getHealth()<hp,
                    "Unrelated damage was suppressed");
            LogUtils.getLogger().info("SHOT_WARD direct=deny rideTree=deny rear=deny footing=deny column=deny"
                    +" rebind=deny late=deny events=4 far=allow self=deny tnt=deny impulse=0 external=allow");
        } finally {
            other.discard();
            boat.discard();
            level.removePlayerImmediately(partner,Entity.RemovalReason.DISCARDED);
            level.setBlock(SITE,Blocks.AIR.defaultBlockState(),18);
        }
    }

    private void run(GameTestHelper h) {
        level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        var storage=level.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        try {
            install(BlockPos.ZERO,null);
            h.assertTrue(StormStage.currentWork(level,stage,1)!=null,"Missing accepted stage");
            simulate(h);
        } finally {
            storage.set(StormStage.FILE,previous);
        }
    }

    private void simulate(GameTestHelper h) {
        level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        for (int x=-2;x<=2;x++) for (int z=-3;z<=2;z++)
            level.getChunk((SITE.getX()>>4)+x,(SITE.getZ()>>4)+z);
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"StormPilot")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(AIM.add(30,0,0));
        op.setGameMode(GameType.CREATIVE);
        level.addNewPlayer(op);
        NeoForge.EVENT_BUS.register(this);
        var pig=EntityType.PIG.create(level);
        try {
            h.assertTrue(level.getBlockState(SITE).isAir(),"Occupied test site");
            var miss=StormShot.launchDry(op,stage,1,1,AIM.add(0,0,-12),DIR,SITE);
            h.assertTrue(miss!=null && !miss.tick(level,stage,1)
                    && miss.state()==StormShot.State.EXPIRED && miss.impact()==null
                    && miss.position().equals(AIM.add(0,0,4)),"Air rehearsal overran its target");
            level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class,new AABB(SITE).inflate(20)).isEmpty(),"Stray item");
            compare(h);
            controls(h);
            var dry=fire(h,false);
            h.assertTrue(!dry.exploded() && dry.state()==StormShot.State.HIT
                    && dry.impact().distanceTo(AIM.add(0,0,-.5))<1e-8 && starts==0,"Rehearsal");
            pig.setPos(AIM.add(2,0,-4));
            h.assertTrue(level.addFreshEntity(pig),"Pig excluded");
            var seen=StormShot.launchDry(op,stage,1,1,AIM.add(0,0,-22),DIR,SITE.north(4));
            h.assertTrue(seen!=null && !seen.tick(level,stage,1)
                    && seen.state()==StormShot.State.HIT && seen.impact().z<AIM.z-4
                    && !seen.exploded() && impacts==0,"Dry pig aim emitted damage event");
            var before=fire(h,true);
            h.assertTrue(!before.exploded() && before.impact().z<AIM.z-4 && starts==0,"Pig before wall");
            pig.setPos(AIM.add(2,0,4));
            op.setPos(AIM.add(-3,0,-6));
            var ownerHit=fire(h,true);
            h.assertTrue(!ownerHit.exploded() && ownerHit.impact().z<AIM.z-6 && starts==0,"Creative contact");
            op.setPos(AIM.add(30,0,0));
            for (veto=1;veto<=4;veto++) {
                var denied=fire(h,true);
                h.assertTrue(!denied.exploded() && level.getBlockState(SITE).is(Blocks.STONE),"Veto "+veto);
            }
            veto=0;
            var live=fire(h,true);
            LogUtils.getLogger().info("SHOT_TEST hit={} impact={} impacts={} starts={} det={} exploded={} cell={}",
                    live.state(),live.impact(),impacts,starts,detonations,live.exploded(),level.getBlockState(SITE));
            h.assertTrue(live.exploded() && level.getBlockState(SITE).isAir() && pig.getHealth()==pig.getMaxHealth(),
                    "Wall before pig");
            h.assertTrue(impacts==7 && starts==4 && detonations==3,"Events or duplicate");
            pig.discard();
            cleanDrops();
            level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
            for (veto=5;veto<=7;veto++) {
                var guarded=fire(h,true);
                h.assertTrue(!guarded.exploded() && level.getBlockState(SITE).is(
                        veto==7?Blocks.OBSIDIAN:Blocks.STONE),"Detonate mutation "+veto);
                if (veto==6) h.assertTrue(guarded.state()==StormShot.State.CANCELLED
                        && guarded.impact()==null,"Reentrant cancel");
            }
            veto=0;
            level.setBlock(SITE,Blocks.STONE.defaultBlockState(),18);
            level.setBlock(SITE.south(),Blocks.BARREL.defaultBlockState(),18);
            try {
                h.assertTrue(!fire(h,true).exploded() && level.getBlockState(SITE.south()).is(Blocks.BARREL)
                        && level.getBlockState(SITE).is(Blocks.STONE),"Attached storage");
            } finally {
                level.setBlock(SITE.south(),Blocks.AIR.defaultBlockState(),18);
                level.setBlock(SITE,Blocks.AIR.defaultBlockState(),18);
            }
            for (int repeat=0;repeat<3;repeat++) {
                model(h,Blocks.OAK_PLANKS,repeat);
                model(h,Blocks.COBBLESTONE,repeat);
                model(h,Blocks.STONE,repeat);
            }
            safety(h);
        } finally {
            pig.discard();
            NeoForge.EVENT_BUS.unregister(this);
            level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            level.setBlock(SITE,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void originalImpact(GameTestHelper h) {
        new StormShotTests().run(h);
    }
}
