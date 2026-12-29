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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormEmberTests {
    private enum Trial {
        DRY, GRIEF_RULE, GRIEF_EVENT, PROJECTILE, START, REMOVE_TARGET, BREAK, STORAGE, PAIRED, SELF,
        STANDARD, FIRE_TICK, NO_FLOOR, DUPLICATE, PLACE, BOND_RETURN, PAIR_ENTERS, VEHICLE, PERMISSIONS, GRIEF_AFTER,
        SPREAD_AFTER, STORAGE_AFTER, CARGO_ENTERS, REPLACE, ACCEPT
    }
    private final UUID stage=UUID.randomUUID();
    private static final Vec3 SOUTH=new Vec3(0,0,1);
    private GameTestHelper h;
    private ServerLevel level;
    private ServerPlayer op,partner;
    private BlockPos site;
    private Trial trial;
    private boolean permitted=true;
    private int starts,breaks,placements,notified,griefVeto;
    private ItemEntity cargo;
    private Entity boat;

    @SubscribeEvent public void onContact(ProjectileImpactEvent e) {
        if (trial==Trial.PROJECTILE && e.getProjectile().getOwner()==op) e.setCanceled(true);
    }

    @SubscribeEvent public void onGrief(EntityMobGriefingEvent e) {
        if (e.getEntity() instanceof WitherSkull skull && skull.getOwner()==op
                && (trial==Trial.GRIEF_EVENT || trial==Trial.GRIEF_AFTER && placements!=0)) {
            griefVeto++;
            e.setCanGrief(false);
        }
    }

    @SubscribeEvent public void onStart(ExplosionEvent.Start e) {
        if (e.getExplosion().getIndirectSourceEntity()==op) {
            starts++;
            if (trial==Trial.START) e.setCanceled(true);
        }
    }

    @SubscribeEvent public void onSelect(ExplosionEvent.Detonate e) {
        if (e.getExplosion().getIndirectSourceEntity()!=op) return;
        if (trial==Trial.REMOVE_TARGET) e.getAffectedBlocks().remove(site);
        if (trial==Trial.DUPLICATE) e.getAffectedBlocks().add(site);
    }

    @SubscribeEvent public void onBreak(BlockEvent.BreakEvent e) {
        if (e.getPlayer()!=op) return;
        breaks++;
        if (trial==Trial.BREAK) e.setCanceled(true);
    }

    private void bind(UUID id) {
        StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(id));
    }

    @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent e) {
        if (e.getEntity()!=op || !site.equals(e.getPos())) return;
        placements++;
        h.assertTrue(e.getPlacedBlock().is(Blocks.FIRE) && e.getState().is(Blocks.FIRE)
                && e.getPlacedAgainst().is(Blocks.BEDROCK) && level.getBlockState(site).isAir()
                && e.getBlockSnapshot().getCurrentState().isAir() && e.getBlockSnapshot().getState().isAir(),
                "Real fire was written before placement approval");
        switch (trial) {
            case PLACE -> e.setCanceled(true);
            case BOND_RETURN -> {
                bind(op.getUUID());
                bind(null);
            }
            case PAIR_ENTERS -> partner.setPos(Vec3.atCenterOf(site).add(17,0,0));
            case VEHICLE -> {
                var at=Vec3.atCenterOf(site).add(23,0,0);
                boat=EntityType.BOAT.create(level);
                boat.setPos(at);
                partner.setPos(at);
                h.assertTrue(level.addFreshEntity(boat) && partner.startRiding(boat,true),"Ride setup");
                var danger=new net.minecraft.world.phys.AABB(site).inflate(StormImpact.REACH);
                h.assertTrue(partner.getRootVehicle()==boat && danger.intersects(boat.getBoundingBox())
                        && !danger.intersects(partner.getBoundingBox()),"Only vehicle should cross the boundary");
            }
            case PERMISSIONS -> permitted=false;
            case SPREAD_AFTER -> level.getGameRules().getRule(GameRules.RULE_DOFIRETICK).set(true,level.getServer());
            case STORAGE_AFTER -> level.setBlock(site.south(),Blocks.BARREL.defaultBlockState(),18);
            case CARGO_ENTERS -> {
                cargo=new ItemEntity(level,site.getX()+.5,site.getY(),site.getZ()+.5,new ItemStack(Items.DIAMOND,3));
                h.assertTrue(level.addFreshEntity(cargo),"No actual cargo");
            }
            case REPLACE -> level.setBlock(site,Blocks.COBBLESTONE.defaultBlockState(),18);
            default -> {}
        }
    }

    @SubscribeEvent public void onUpdate(BlockEvent.NeighborNotifyEvent e) {
        if (e.getLevel()==level && e.getPos().equals(site) && e.getState().is(Blocks.FIRE)) notified++;
    }

    private void one(Trial which,StormEmberTrial.Result expected,int requests) {
        trial=which;
        starts=breaks=placements=notified=griefVeto=0;
        permitted=true;
        boolean pair=which==Trial.PAIRED || which==Trial.PAIR_ENTERS || which==Trial.VEHICLE;
        var aim=Vec3.atCenterOf(site);
        op.setPos(aim.add(35,0,0));
        partner.setPos(aim.add(which==Trial.PAIRED?17:32,0,0));
        bind(pair?partner.getUUID():null);
        var rules=level.getGameRules();
        rules.getRule(GameRules.RULE_DOFIRETICK).set(which==Trial.FIRE_TICK,level.getServer());
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(which!=Trial.GRIEF_RULE,level.getServer());
        if (which==Trial.STORAGE) level.setBlock(site.south(),Blocks.BARREL.defaultBlockState(),18);
        level.setBlock(site.below(),(which==Trial.NO_FLOOR?Blocks.AIR:Blocks.BEDROCK).defaultBlockState(),18);
        level.setBlock(site,Blocks.STONE.defaultBlockState(),18);
        try {
            Vec3 muzzle=aim.add(0,0,-22);
            h.assertTrue(StormShot.launch(op,stage,1,muzzle,SOUTH,site,true,true)==null,"Legacy switch ignited");
            var test=StormEmberTrial.launch(op,stage,1,site,muzzle,SOUTH,which!=Trial.DRY,which!=Trial.STANDARD);
            h.assertTrue(test!=null,"Flight rejected "+which);
            var actual=test.tick();
            boolean lit=level.getBlockState(site).is(Blocks.FIRE);
            boolean queued=level.getBlockTicks().hasScheduledTick(site,Blocks.FIRE);
            LogUtils.getLogger().info("STORM_EMBER trial={} result={} starts={} breaks={} griefVeto={} "
                    +"places={} notifications={} queued={} lit={}",which,actual,starts,breaks,griefVeto,
                    placements,notified,queued,lit);
            h.assertTrue(actual==expected && placements==requests && lit==(which==Trial.ACCEPT)
                    && test.tick()==StormEmberTrial.Result.CLOSED && placements==requests,"Outcome "+which);
            if (which!=Trial.ACCEPT) h.assertTrue(!queued && notified==0,"Transient fire "+which);
            else h.assertTrue(queued && notified>0,"Fire never reached the world");
            if (expected==StormEmberTrial.Result.NO_BLAST) {
                h.assertTrue(level.getBlockState(site).is(Blocks.STONE),"Unexpected removal "+which);
            } else if (which==Trial.REPLACE) {
                h.assertTrue(level.getBlockState(site).is(Blocks.COBBLESTONE),"Replaced material lost");
            } else if (!lit) h.assertTrue(level.getBlockState(site).isAir(),"Unexpected residue");
            if (which==Trial.GRIEF_EVENT || which==Trial.GRIEF_AFTER)
                h.assertTrue(griefVeto>0,"Missing grief check");
            if (which==Trial.BREAK) h.assertTrue(breaks==1,"Missing break check");
            if (which==Trial.STORAGE || which==Trial.STORAGE_AFTER)
                h.assertTrue(level.getBlockState(site.south()).is(Blocks.BARREL),"Storage changed");
            if (boat!=null) h.assertTrue(boat.isAlive() && !boat.isOnFire(),"Vehicle harmed");
            if (cargo!=null) h.assertTrue(cargo.isAlive() && !cargo.isOnFire()
                    && cargo.getItem().getCount()==3,"Affected cargo");
            h.assertTrue(partner.isAlive() && !partner.isOnFire() && partner.getHealth()==partner.getMaxHealth(),
                    "Affected protected player");
            h.assertTrue(op.isAlive() && !op.isOnFire() && op.getHealth()==op.getMaxHealth(),"Affected owner");
        } finally {
            if (boat!=null) {
                partner.stopRiding();
                boat.discard();
                boat=null;
            }
            if (cargo!=null) cargo.discard();
            cargo=null;
            level.setBlock(site,Blocks.AIR.defaultBlockState(),3);
            if (which==Trial.STORAGE || which==Trial.STORAGE_AFTER) level.setBlock(site.south(),Blocks.AIR.defaultBlockState(),18);
        }
    }

    private void ownArm(CompoundTag template) {
        var storage=level.getDataStorage();
        var frame=StormStage.currentWork(level,stage,1).frame();
        var point=new org.joml.Vector3d(-948.5,-333.5,245.5);
        frame.project(frame.rig().bind(2,point.x,point.y,point.z),point);
        var aligned=template.copy();
        aligned.putLong("Origin",site.subtract(BlockPos.containing(point.x,point.y,point.z)).asLong());
        storage.set(StormStage.FILE,StormStage.read(aligned,level.registryAccess()));
        StormStage.update(level);
        h.assertTrue(!StormStage.currentWork(level,stage,1).clearBody(level,site,0),"Missing arm overlap");
        one(Trial.SELF,StormEmberTrial.Result.NO_BLAST,0);
        storage.set(StormStage.FILE,StormStage.read(template,level.registryAccess()));
        StormStage.update(level);
    }

    private void run(GameTestHelper helper) {
        h=helper;
        level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"Disposable GameTest only");
        site=h.absolutePos(new BlockPos(1,1,1)).atY(292);
        for (int x=-2;x<=2;x++) for (int z=-3;z<=2;z++)
            level.getChunk((site.getX()>>4)+x,(site.getZ()>>4)+z);
        for (var p:BlockPos.betweenClosed(site.offset(-3,-2,-3),site.offset(3,3,3)))
            h.assertTrue(level.getBlockState(p).is(Blocks.AIR),"Fixture occupied");
        var storage=level.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        tag.putLong("Origin",site.offset(site.getX()>0?-9000:9000,-150,0).asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(stage,null).save());
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"EmberTrial")) {
            @Override protected int getPermissionLevel() { return permitted?2:0; }
        };
        op.setPos(Vec3.atCenterOf(site).add(35,0,0));
        op.setGameMode(GameType.CREATIVE);
        level.addNewPlayer(op);
        partner=PlayerFixture.make(level,"EmberRider");
        partner.setPos(Vec3.atCenterOf(site).add(32,0,0));
        level.addNewPlayer(partner);
        var rules=level.getGameRules();
        boolean grief=rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        boolean spread=rules.getBoolean(GameRules.RULE_DOFIRETICK);
        boolean drops=rules.getBoolean(GameRules.RULE_DOBLOCKDROPS);
        NeoForge.EVENT_BUS.register(this);
        try {
            storage.set(StormStage.FILE,StormStage.read(tag,level.registryAccess()));
            StormAssets.load().join();
            StormStage.update(level);
            // Every scenario runs synchronously and cleans up before the next world tick.
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(false,level.getServer());
            for (Trial t:Trial.values()) switch (t) {
                case DRY,GRIEF_RULE,GRIEF_EVENT,PROJECTILE,START,REMOVE_TARGET,BREAK,STORAGE,PAIRED ->
                        one(t,StormEmberTrial.Result.NO_BLAST,0);
                case SELF -> ownArm(tag);
                case STANDARD,FIRE_TICK,NO_FLOOR,DUPLICATE -> one(t,StormEmberTrial.Result.TERRAIN_ONLY,0);
                case ACCEPT -> one(t,StormEmberTrial.Result.LIT,1);
                default -> one(t,StormEmberTrial.Result.TERRAIN_ONLY,1);
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(this);
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(drops,level.getServer());
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(grief,level.getServer());
            rules.getRule(GameRules.RULE_DOFIRETICK).set(spread,level.getServer());
            level.setBlock(site.below(),Blocks.AIR.defaultBlockState(),18);
            level.removePlayerImmediately(partner,Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            storage.set(StormStage.FILE,previous);
        }
        h.succeed();
    }

    @GameTest(template="joint",batch="shotEmber",timeoutTicks=150)
    public static void ignitionRequiresSpecificApproval(GameTestHelper h) {
        new StormEmberTests().run(h);
    }
}
