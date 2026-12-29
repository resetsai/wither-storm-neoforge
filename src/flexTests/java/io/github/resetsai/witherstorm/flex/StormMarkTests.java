package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormMarkTests {
    private static final Vec3 DIR=new Vec3(0,0,1);
    private final UUID stage=UUID.randomUUID();
    private ServerLevel level;
    private ServerPlayer op;
    private Pig victim;
    private GameTestHelper h;
    private BlockPos mark;
    private Vec3 aim;
    private int veto,impacts,damages;

    private void policy(java.util.function.Consumer<StormPolicy> edit) {
        StormStage.configure(op.createCommandSourceStack(),true,edit);
    }

    private StormShot launch() {
        return StormShot.launchMarked(op,stage,1,1,aim.add(0,0,-22),DIR,mark,victim,mark);
    }

    @SubscribeEvent public void onHit(ProjectileImpactEvent e) {
        if (e.getRayTraceResult() instanceof EntityHitResult hit && hit.getEntity()==victim) {
            impacts++;
            h.assertTrue(e.getProjectile().getOwner()==null && !e.getProjectile().isAddedToLevel(),"Proxy flight");
            if (veto==1) e.setCanceled(true);
            if (veto==2) policy(p->p.transfer(op.getUUID()));
            if (veto==3) level.setBlock(mark.north(3),Blocks.STONE.defaultBlockState(),18);
        }
    }

    @SubscribeEvent public void onDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity()!=victim) return;
        damages++;
        h.assertTrue(event.getSource().is(DamageTypes.MOB_PROJECTILE)
                && event.getSource().getEntity()==null && event.getSource().getDirectEntity()!=null
                && event.getAmount()==2,"Wrong damage attribution or power");
        if (veto==4) event.setCanceled(true);
        if (veto==5) policy(p->p.mode(StormPolicy.Mode.NONE));
    }

    private void attempt(StormShot s,boolean hurts,String trial) {
        float before=victim.getHealth();
        h.assertTrue(s!=null && !s.tick(level,stage,1) && !s.tick(level,stage,1) && !s.exploded(),
                "Flight did not terminate once "+trial);
        h.assertTrue(victim.getHealth()==before-(hurts?2:0) && !victim.isOnFire() && victim.getActiveEffects().isEmpty(),
                "Unexpected damage or secondary effect "+trial+" health="+victim.getHealth());
    }

    private void trials() {
        var wall=mark.north(3);
        h.assertTrue(launch()==null,"Default range too large");
        policy(p->p.range(22));
        h.assertTrue(launch()==null,"Monster-only policy");
        policy(p->p.mode(StormPolicy.Mode.ALL));
        h.assertTrue(level.getBlockState(wall).isAir(),"Occupied test site");
        level.setBlock(wall,Blocks.STONE.defaultBlockState(),18);
        attempt(launch(),false,"wall");
        h.assertTrue(level.getBlockState(wall).is(Blocks.STONE),"Damaged wall");
        level.setBlock(wall,Blocks.AIR.defaultBlockState(),18);
        var other=EntityType.PIG.create(level);
        other.setPos(aim.add(0,0,-3));
        h.assertTrue(level.addFreshEntity(other),"Second live target");
        try {
            attempt(launch(),false,"bystander");
            other.setPos(aim.add(1.5,0,0));
            attempt(launch(),false,"tie");
            h.assertTrue(other.getHealth()==other.getMaxHealth(),"Affected bystander");
        } finally { other.discard(); }
        var outside=StormShot.launchMarked(op,stage,1,1,aim.add(0,0,-22),DIR,mark.north(3),
                victim,mark.south(21));
        h.assertTrue(outside==null,"Aim outside allowed area");
        var stale=launch();
        victim.setPos(aim.add(30,0,0));
        attempt(stale,false,"outside");
        victim.setPos(aim);
        stale=launch();
        policy(p->p.range(25));
        attempt(stale,false,"area changed");
        policy(p->p.range(22));
        h.assertTrue(impacts==0 && damages==0,"Unrelated callbacks");
        for (veto=1;veto<=5;veto++) {
            attempt(launch(),false,"veto "+veto);
            policy(p->{ p.mode(StormPolicy.Mode.ALL); p.transfer(null); });
            level.setBlock(wall,Blocks.AIR.defaultBlockState(),18);
        }
        veto=0;
        h.assertTrue(impacts==5 && damages==2,"Skipped event "+impacts+"/"+damages);
        attempt(launch(),true,"positive");
        h.assertTrue(impacts==6 && damages==3 && victim.getLastHurtByMob()==null,"Attribution or duplicate");
        LogUtils.getLogger().info("SHOT_MARK health={} impacts={} incoming={} owner=none wall=deny "
                +"tie=deny bystander=deny left=deny radius=deny callback=deny blast=off",victim.getHealth(),impacts,damages);
    }

    private void run(GameTestHelper helper) {
        h=helper;
        level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"GameTest only");
        mark=h.absolutePos(new BlockPos(1,1,1)).atY(280);
        aim=Vec3.atCenterOf(mark);
        for (int x=-2;x<=2;x++) for (int z=-3;z<=2;z++)
            level.getChunk((mark.getX()>>4)+x,(mark.getZ()>>4)+z);
        var storage=level.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        tag.putLong("Origin",new BlockPos(-9000,170,0).asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(stage,null).save());
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"ShotTrial")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(aim.add(30,0,0));
        op.setGameMode(GameType.CREATIVE);
        victim=EntityType.PIG.create(level);
        victim.setPos(aim);
        h.assertTrue(level.addFreshEntity(victim),"Victim");
        level.addNewPlayer(op);
        NeoForge.EVENT_BUS.register(this);
        try {
            storage.set(StormStage.FILE,StormStage.read(tag,level.registryAccess()));
            StormAssets.load().join();
            StormStage.update(level);
            trials();
        } finally {
            NeoForge.EVENT_BUS.unregister(this);
            level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            victim.discard();
            storage.set(StormStage.FILE,previous);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void oneSubjectOnly(GameTestHelper h) {
        new StormMarkTests().run(h);
    }
}
